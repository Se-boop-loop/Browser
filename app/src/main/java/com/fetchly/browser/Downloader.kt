package com.fetchly.browser

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class Opt(val label: String, val url: String, val hls: Boolean, val ext: String)

class DlItem(val name: String, val url: String, val hls: Boolean, val headers: Map<String, String>) {
    val done = AtomicLong(0)
    @Volatile var total = -1L
    @Volatile var state = "Queued"
    @Volatile var paused = false
    @Volatile var cancel = false
    @Volatile var error: String? = null
    @Volatile var speed = 0L
    var probed = false
    var ranged = false
    var segPos = LongArray(0); var segEnd = LongArray(0)
    var hlsSegs: List<String> = emptyList(); @Volatile var hlsIdx = 0
    var tmp: File? = null
    var savedUri: Uri? = null
    private var prevB = 0L; private var prevT = 0L

    fun percent(): Int = if (hls) { if (hlsSegs.isEmpty()) 0 else hlsIdx * 100 / hlsSegs.size }
        else if (total > 0) (done.get() * 100 / total).toInt() else 0

    fun tick() {
        val now = System.currentTimeMillis(); val b = done.get()
        if (prevT != 0L && now > prevT) speed = (b - prevB) * 1000 / (now - prevT)
        prevB = b; prevT = now
        if (state != "Downloading") speed = 0
    }
}

class Downloader(private val ctx: Context) {
    val items = CopyOnWriteArrayList<DlItem>()
    private val prefs = ctx.getSharedPreferences("fetchly", 0)
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val pool = Executors.newCachedThreadPool()

    private fun req(h: Map<String, String>, url: String, range: String? = null) = Request.Builder().url(url).apply {
        h.forEach { (k, v) -> if (v.isNotEmpty()) header(k, v) }
        if (range != null) header("Range", range)
    }.build()

    private fun text(url: String, h: Map<String, String>) = client.newCall(req(h, url)).execute().use { it.body!!.string() }

    // Finds the available qualities for the detected links
    fun probe(urls: List<String>, h: Map<String, String>): List<Opt> {
        val out = mutableListOf<Opt>()
        for (u in urls.take(12)) try {
            val ext = u.substringBefore('?').substringAfterLast('.', "mp4").lowercase().take(5)
            if (ext == "m3u8") {
                val t = text(u, h); val ls = t.lines(); val base = URI(u)
                if (t.contains("#EXT-X-STREAM-INF")) {
                    ls.forEachIndexed { i, l ->
                        if (l.startsWith("#EXT-X-STREAM-INF")) {
                            val res = Regex("RESOLUTION=\\d+x(\\d+)").find(l)?.groupValues?.get(1)
                            val bw = Regex("BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull()
                            val next = ls.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                            if (next != null) out.add(Opt((if (res != null) "${res}p" else "Stream") + (if (bw != null) " · ~${bw / 1000} kbps" else "") + " (HLS)",
                                base.resolve(next.trim()).toString(), true, "ts"))
                        }
                    }
                } else out.add(Opt("Stream (HLS)", u, true, "ts"))
            } else {
                var size = -1L
                try { client.newCall(req(h, u).newBuilder().head().build()).execute().use { size = it.header("Content-Length")?.toLongOrNull() ?: -1 } } catch (_: Exception) {}
                out.add(Opt(ext.uppercase() + " · " + fmt(size), u, false, ext))
            }
        } catch (_: Exception) {}
        return out.sortedByDescending { Regex("(\\d+)p").find(it.label)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
    }

    fun add(d: DlItem) { items.add(0, d); run(d) }
    fun pause(d: DlItem) { d.paused = true; d.state = "Paused" }
    fun resume(d: DlItem) { if (d.state == "Paused" || d.state == "Failed") run(d) }
    fun cancel(d: DlItem) { d.cancel = true; d.state = "Cancelled"; d.tmp?.delete(); items.remove(d) }

    private fun run(d: DlItem) {
        d.paused = false; d.error = null; d.state = "Downloading"
        try { ctx.startForegroundService(android.content.Intent(ctx, DownloadService::class.java)) } catch (_: Exception) {}
        pool.submit {
            try {
                val complete = if (d.hls) hls(d) else direct(d)
                if (complete && !d.cancel) finish(d)
            } catch (e: Exception) { if (!d.paused && !d.cancel) { d.state = "Failed"; d.error = e.message } }
        }
    }

    private fun direct(d: DlItem): Boolean {
        val tmp = d.tmp ?: File(ctx.cacheDir, "dl_${System.nanoTime()}.part").also { d.tmp = it }
        if (!d.probed) {
            client.newCall(req(d.headers, d.url, "bytes=0-0")).execute().use { r ->
                if (r.code == 206) { d.ranged = true; d.total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1 }
                else if (r.isSuccessful) { d.total = r.body!!.contentLength() } else { throw IOException("HTTP ${r.code}") }
            }
            if (d.total <= 0) d.ranged = false
            val n = if (d.ranged && d.total > 2_000_000) prefs.getInt("conns", 8) else 1
            if (d.total > 0) RandomAccessFile(tmp, "rw").use { it.setLength(d.total) }
            val chunk = if (d.total > 0) d.total / n else 0
            d.segPos = LongArray(n) { it * chunk }
            d.segEnd = LongArray(n) { if (it == n - 1) d.total - 1 else (it + 1) * chunk - 1 }
            d.probed = true
        }
        if (!d.ranged) { d.done.set(0); d.segPos[0] = 0; tmp.delete() }
        val n = d.segPos.size
        val jobs = (0 until n).map { i -> pool.submit { worker(d, tmp, i) } }
        jobs.forEach { it.get() }
        if (d.paused || d.cancel) return false
        if ((0 until n).all { d.segPos[it] > d.segEnd[it] }) return true
        throw IOException("Incomplete download")
    }

    private fun worker(d: DlItem, tmp: File, i: Int) {
        var tries = 0
        while (!d.paused && !d.cancel && (d.segEnd[i] < 0 || d.segPos[i] <= d.segEnd[i])) {
            try {
                RandomAccessFile(tmp, "rw").use { raf ->
                    raf.seek(d.segPos[i])
                    val range = if (d.ranged) "bytes=${d.segPos[i]}-${d.segEnd[i]}" else null
                    client.newCall(req(d.headers, d.url, range)).execute().use { r ->
                        if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                        val src = r.body!!.byteStream(); val buf = ByteArray(128 * 1024)
                        while (!d.paused && !d.cancel) {
                            val n = src.read(buf)
                            if (n < 0) { if (!d.ranged) d.segEnd[i] = d.segPos[i] - 1; break }
                            raf.write(buf, 0, n); d.segPos[i] += n.toLong(); d.done.addAndGet(n.toLong())
                            if (d.ranged && d.segPos[i] > d.segEnd[i]) break
                        }
                    }
                }
                if (!d.ranged) return
            } catch (e: Exception) { if (++tries > 3) throw e; Thread.sleep(800) }
        }
    }

    private fun hls(d: DlItem): Boolean {
        if (d.hlsSegs.isEmpty()) {
            val t = text(d.url, d.headers)
            if (t.contains("#EXT-X-KEY") && !t.contains("METHOD=NONE")) throw IOException("Encrypted stream not supported")
            if (t.contains("#EXT-X-MAP")) throw IOException("fMP4 stream not supported yet")
            val base = URI(d.url)
            d.hlsSegs = t.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { base.resolve(it.trim()).toString() }
            d.tmp = File(ctx.cacheDir, "dl_${System.nanoTime()}.part")
        }
        val segs = d.hlsSegs
        FileOutputStream(d.tmp!!, true).use { out ->
            while (d.hlsIdx < segs.size) {
                if (d.paused || d.cancel) return false
                val batch = (d.hlsIdx until minOf(d.hlsIdx + 6, segs.size)).map { i ->
                    pool.submit<ByteArray> { client.newCall(req(d.headers, segs[i])).execute().use { it.body!!.bytes() } } }
                for (f in batch) { val bytes = f.get(); out.write(bytes); d.done.addAndGet(bytes.size.toLong()); d.hlsIdx++ }
            }
        }
        return true
    }

    private fun finish(d: DlItem) {
        d.state = "Saving"
        val tmp = d.tmp!!
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(d.name.substringAfterLast('.', "").lowercase())
            ?: if (d.hls) "video/mp2t" else "application/octet-stream"
        val tree = prefs.getString("tree", null)
        val uri: Uri = if (tree != null) DocumentFile.fromTreeUri(ctx, Uri.parse(tree))!!.createFile(mime, d.name)!!.uri
        else ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, d.name); put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/Fetchly") })!!
        ctx.contentResolver.openOutputStream(uri)!!.use { o -> FileInputStream(tmp).use { it.copyTo(o, 256 * 1024) } }
        tmp.delete(); d.savedUri = uri; d.state = "Done"
    }
}

fun fmt(b: Long): String = when {
    b < 0 -> "size unknown"; b < 1024 -> "$b B"; b < 1048576 -> "%.0f KB".format(b / 1024.0)
    b < 1073741824 -> "%.1f MB".format(b / 1048576.0); else -> "%.2f GB".format(b / 1073741824.0)
}
