package com.fetchly.browser

import android.content.res.ColorStateList
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.PopupMenu
import java.util.Collections

class Tab(val web: WebView) { val media: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet()) }
class Row(val root: LinearLayout, val title: TextView, val bar: ProgressBar, val info: TextView, val pause: TextView, val cancel: TextView)

class MainActivity : AppCompatActivity() {
    companion object { var pendingTabs: List<String>? = null; var pendingCur = 0; var dlInstance: Downloader? = null
        const val HOME = "https://www.google.com" }

    private lateinit var prefs: SharedPreferences
    private lateinit var dl: Downloader
    private val tabs = mutableListOf<Tab>()
    private var cur = 0
    private var screen = "web"
    private val h = Handler(Looper.getMainLooper())
    private lateinit var webHost: FrameLayout
    private lateinit var dlScroll: ScrollView; private lateinit var dlList: LinearLayout; private lateinit var dlEmpty: TextView
    private lateinit var setScroll: ScrollView; private lateinit var setBox: LinearLayout
    private lateinit var tabScroll: ScrollView; private lateinit var tabGrid: GridLayout
    private lateinit var addr: EditText; private lateinit var shieldBtn: TextView; private lateinit var tabBtn: TextView
    private lateinit var fab: Button
    private lateinit var listScroll: ScrollView; private lateinit var listBox: LinearLayout
    private lateinit var starBtn: TextView; private lateinit var store: Store
    private val segs = mutableListOf<TextView>()
    private val rows = LinkedHashMap<DlItem, Row>()
    private var accent = 0; private var bg = 0; private var surf = 0; private var surfHi = 0; private var txt = 0; private var muted = 0
    private var blocked = 0

    private val blockedHosts = listOf("doubleclick.net", "googlesyndication.com", "adservice.google.com", "googleadservices.com",
        "adnxs.com", "taboola.com", "outbrain.com", "scorecardresearch.com", "facebook.net")
    private val mediaExt = listOf(".mp4", ".webm", ".mkv", ".mov", ".m4v", ".mp3", ".m4a", ".ogg", ".m3u8")
    private val accents = listOf("#FB542B", "#7B3FF2", "#1E88E5", "#12A150", "#E91E63")

    private val treePicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            prefs.edit().putString("tree", uri.toString()).apply(); buildSettings()
        }
    }

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()
    private fun round(c: Int, r: Int = 14) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
    private fun tv(t: String, s: Float, c: Int) = TextView(this).apply { text = t; textSize = s; setTextColor(c) }
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private fun curTab() = tabs[cur]

    override fun onCreate(b: Bundle?) {
        prefs = getSharedPreferences("fetchly", 0)
        AppCompatDelegate.setDefaultNightMode(when (prefs.getInt("theme", 0)) { 1 -> AppCompatDelegate.MODE_NIGHT_NO; 2 -> AppCompatDelegate.MODE_NIGHT_YES; else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM })
        super.onCreate(b)
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        accent = Color.parseColor(accents[prefs.getInt("accent", 0)])
        bg = if (dark) 0xFF17171E.toInt() else 0xFFF4F4F7.toInt(); surf = if (dark) 0xFF22222C.toInt() else 0xFFFFFFFF.toInt()
        surfHi = if (dark) 0xFF2E2E3A.toInt() else 0xFFE9E9F0.toInt(); txt = if (dark) 0xFFF2F2F6.toInt() else 0xFF1C1C24.toInt()
        muted = if (dark) 0xFF9A9AAB.toInt() else 0xFF6B6B7A.toInt()
        dl = dlInstance ?: Downloader(applicationContext).also { dlInstance = it }
        store = Store(applicationContext)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        buildUi()
        val p = pendingTabs
        if (p != null) { p.forEach { newTab(it) }; select(pendingCur.coerceIn(0, tabs.size - 1)); pendingTabs = null; buildSettings(); show("settings") } else newTab(HOME)
        h.post(object : Runnable { override fun run() { tick(); h.postDelayed(this, 500) } })
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg); fitsSystemWindows = true }
        val content = FrameLayout(this)
        webHost = FrameLayout(this)
        dlList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12)) }
        dlEmpty = tv("No downloads yet.\nOpen a page with a video and tap the Download button.", 14f, muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(60), 0, 0) }
        dlList.addView(dlEmpty)
        dlScroll = ScrollView(this).apply { addView(dlList) }
        setBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(24)) }
        setScroll = ScrollView(this).apply { addView(setBox) }
        tabGrid = GridLayout(this).apply { columnCount = 2 }
        tabScroll = ScrollView(this).apply { addView(tabGrid); setPadding(dp(12), dp(12), dp(12), dp(12)) }
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12)) }
        listScroll = ScrollView(this).apply { addView(listBox) }
        fab = Button(this).apply { text = "⬇ Download"; setTextColor(Color.WHITE); background = round(accent, 28); visibility = View.GONE
            setOnClickListener { startDownloadFlow(curTab().media.toList()) } }
        content.addView(webHost); content.addView(dlScroll); content.addView(setScroll); content.addView(tabScroll); content.addView(listScroll)
        content.addView(fab, FrameLayout.LayoutParams(-2, dp(48), Gravity.END or Gravity.BOTTOM).apply { setMargins(0, 0, dp(16), dp(16)) })
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        // address bar
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(surf); setPadding(dp(10), dp(8), dp(10), 0) }
        val urlRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = round(surfHi, 24); setPadding(dp(12), 0, dp(6), 0) }
        shieldBtn = tv("🛡", 18f, accent).apply { setPadding(0, dp(10), dp(8), dp(10)); setOnClickListener { toggleShield() } }
        addr = EditText(this).apply { hint = "Search Google or enter address"; setHintTextColor(muted); setTextColor(txt); background = null; maxLines = 1
            textSize = 15f; imeOptions = EditorInfo.IME_ACTION_GO; inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
            setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_GO) { open(text.toString()); true } else false } }
        tabBtn = tv("1", 12f, txt).apply { gravity = Gravity.CENTER; background = GradientDrawable().apply { setStroke(dp(2), txt); cornerRadius = dp(6).toFloat() }
            setOnClickListener { if (screen == "tabs") show("web") else { buildTabs(); show("tabs") } } }
        val menu = tv("⋮", 22f, txt).apply { setPadding(dp(14), dp(8), dp(10), dp(8)); setOnClickListener { showMenu(it) } }
        starBtn = tv("☆", 20f, accent).apply { setPadding(dp(8), dp(8), dp(10), dp(8)); setOnClickListener {
            val u = curTab().web.url
            if (u.isNullOrBlank()) toast("Open a page first") else { toast(if (store.toggleBookmark(curTab().web.title ?: u, u)) "Bookmark added" else "Bookmark removed"); updateStar() } } }
        urlRow.addView(shieldBtn); urlRow.addView(addr, LinearLayout.LayoutParams(0, -2, 1f)); urlRow.addView(starBtn)
        urlRow.addView(tabBtn, LinearLayout.LayoutParams(dp(26), dp(26))); urlRow.addView(menu)
        bottom.addView(urlRow, LinearLayout.LayoutParams(-1, dp(48)))

        // segment bar: Web | Downloads | Settings
        val bar = LinearLayout(this)
        listOf("web" to "🌐 Web", "dl" to "⬇ Downloads", "settings" to "⚙ Settings").forEach { (k, label) ->
            val t = tv(label, 14f, muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(14)); tag = k
                setOnClickListener { if (k == "settings") buildSettings(); show(k) } }
            segs.add(t); bar.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        }
        bottom.addView(bar)
        root.addView(bottom)
        setContentView(root)
    }

    // ---------- tabs ----------
    private fun newTab(url: String?): Tab {
        val w = WebView(this)
        w.settings.javaScriptEnabled = true; w.settings.domStorageEnabled = true
        w.settings.setSupportMultipleWindows(true); w.settings.javaScriptCanOpenWindowsAutomatically = true
        val tab = Tab(w)
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                val host = r.url.host ?: ""
                if (prefs.getBoolean("shield", true) && blockedHosts.any { host.endsWith(it) }) {
                    blocked++; runOnUiThread { shieldBtn.text = "🛡$blocked" }; return WebResourceResponse("text/plain", "utf-8", null)
                }
                val path = r.url.path?.lowercase() ?: ""
                if (mediaExt.any { path.endsWith(it) }) { tab.media.add(r.url.toString()); runOnUiThread { updateFab() } }
                return null
            }
            override fun onPageFinished(v: WebView, u: String) {
                if (u.startsWith("http")) store.addHistory(v.title ?: u, u)
                if (tab === tabs.getOrNull(cur)) updateStar()
            }
            override fun onPageStarted(v: WebView, u: String, f: android.graphics.Bitmap?) {
                tab.media.clear(); if (tab === tabs.getOrNull(cur)) { addr.setText(u); updateFab(); updateStar() }
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(v: WebView, d: Boolean, u: Boolean, m: Message): Boolean {
                val t = newTab(null); (m.obj as WebView.WebViewTransport).webView = t.web; m.sendToTarget(); return true
            }
        }
        w.setDownloadListener { u, _, _, _, _ -> startDownloadFlow(listOf(u)) }
        tabs.add(tab); if (url != null) w.loadUrl(url)
        select(tabs.size - 1)
        return tab
    }

    private fun select(i: Int) {
        cur = i; webHost.removeAllViews(); webHost.addView(tabs[i].web, ViewGroup.LayoutParams(-1, -1))
        addr.setText(tabs[i].web.url ?: ""); show("web"); updateStar()
    }

    private fun closeTab(i: Int) {
        val t = tabs.removeAt(i); t.web.destroy()
        if (tabs.isEmpty()) newTab(HOME) else select(minOf(cur, tabs.size - 1).let { if (i < cur) cur - 1 else it })
        buildTabs(); show("tabs")
    }

    private fun buildTabs() {
        tabGrid.removeAllViews()
        val w = (resources.displayMetrics.widthPixels - dp(48)) / 2
        tabs.forEachIndexed { i, t ->
            val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(8), dp(12))
                background = GradientDrawable().apply { setColor(surf); cornerRadius = dp(16).toFloat(); setStroke(dp(2), if (i == cur) accent else surfHi) }
                setOnClickListener { select(i) } }
            val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(tv(if (t.web.url == null) "New tab" else (Uri.parse(t.web.url).host ?: ""), 12f, muted).apply { maxLines = 1 }, LinearLayout.LayoutParams(0, -2, 1f))
            top.addView(tv("✕", 16f, txt).apply { setPadding(dp(10), dp(6), dp(6), dp(6)); setOnClickListener { closeTab(i) } })
            card.addView(top)
            card.addView(tv(t.web.title ?: "New tab", 14f, txt).apply { maxLines = 3; setPadding(0, dp(8), 0, dp(24)) })
            tabGrid.addView(card, GridLayout.LayoutParams().apply { width = w; setMargins(dp(4), dp(4), dp(4), dp(4)) })
        }
        val add = tv("+  New tab", 15f, Color.WHITE).apply { gravity = Gravity.CENTER; background = round(accent, 16); setOnClickListener { newTab(HOME) } }
        tabGrid.addView(add, GridLayout.LayoutParams().apply { width = w; height = dp(56); setMargins(dp(4), dp(4), dp(4), dp(4)) })
    }

    private fun showMenu(v: View) {
        val m = PopupMenu(this, v)
        listOf("Back", "Forward", "Reload", "New tab", "Home (Google)", "Bookmarks", "History").forEachIndexed { i, s -> m.menu.add(0, i, i, s) }
        m.setOnMenuItemClickListener {
            val w = curTab().web
            if (it.itemId >= 5) { buildList(it.itemId == 5); show(if (it.itemId == 5) "bm" else "hist"); return@setOnMenuItemClickListener true }
            when (it.itemId) { 0 -> if (w.canGoBack()) w.goBack(); 1 -> if (w.canGoForward()) w.goForward(); 2 -> w.reload(); 3 -> newTab(HOME); 4 -> w.loadUrl(HOME) }
            show("web"); true
        }
        m.show()
    }

    private fun open(q: String) {
        val t = q.trim(); if (t.isEmpty()) return
        curTab().web.loadUrl(when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.contains(".") && !t.contains(" ") -> "https://$t"
            else -> "https://www.google.com/search?q=" + Uri.encode(t) })
        addr.clearFocus(); show("web")
    }

    private fun toggleShield() {
        val on = !prefs.getBoolean("shield", true); prefs.edit().putBoolean("shield", on).apply()
        shieldBtn.text = if (on) "🛡$blocked" else "🛡off"; toast(if (on) "Shields on" else "Shields off")
    }

    private fun show(s: String) {
        screen = s
        webHost.visibility = if (s == "web") View.VISIBLE else View.GONE
        dlScroll.visibility = if (s == "dl") View.VISIBLE else View.GONE
        setScroll.visibility = if (s == "settings") View.VISIBLE else View.GONE
        tabScroll.visibility = if (s == "tabs") View.VISIBLE else View.GONE
        listScroll.visibility = if (s == "bm" || s == "hist") View.VISIBLE else View.GONE
        segs.forEach { val on = it.tag == s || (s == "tabs" && it.tag == "web")
            it.setTextColor(if (on) accent else muted); it.setTypeface(null, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL) }
        tabBtn.text = tabs.size.toString(); updateFab()
    }

    private fun updateFab() { fab.visibility = if (screen == "web" && tabs.isNotEmpty() && curTab().media.isNotEmpty()) View.VISIBLE else View.GONE }

    private fun updateStar() { starBtn.text = if (tabs.isNotEmpty() && store.isBookmarked(curTab().web.url ?: "")) "★" else "☆" }

    private fun buildList(isBm: Boolean) {
        listBox.removeAllViews()
        val data = (if (isBm) store.bookmarks() else store.history()).take(200)
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), 0, 0, dp(8)) }
        head.addView(tv(if (isBm) "Bookmarks" else "History", 20f, txt).apply { setTypeface(null, android.graphics.Typeface.BOLD) }, LinearLayout.LayoutParams(0, -2, 1f))
        if (!isBm) head.addView(tv("Clear all", 14f, accent).apply { setPadding(dp(8), dp(8), dp(8), dp(8)); setOnClickListener { store.clearHistory(); buildList(false) } })
        listBox.addView(head)
        if (data.isEmpty()) listBox.addView(tv(if (isBm) "No bookmarks yet.\nTap ☆ in the address bar to save a page." else "No history yet.", 14f, muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(40), 0, 0) })
        data.forEach { e ->
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = round(surf, 14); setPadding(dp(16), dp(10), dp(6), dp(10))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }; setOnClickListener { open(e.url) } }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(tv(e.title.ifBlank { e.url }, 15f, txt).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            col.addView(tv(e.url, 12f, muted).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(tv("✕", 16f, muted).apply { setPadding(dp(14), dp(10), dp(10), dp(10)); setOnClickListener { store.remove(isBm, e.url); buildList(isBm); updateStar() } })
            listBox.addView(row)
        }
    }

    // ---------- download flow ----------
    private fun startDownloadFlow(urls: List<String>) {
        val w = curTab().web
        val hdr = mapOf("Cookie" to (CookieManager.getInstance().getCookie(urls[0]) ?: ""), "User-Agent" to w.settings.userAgentString, "Referer" to (w.url ?: ""))
        val title = (w.title ?: "").replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(60)
        toast("Checking available qualities…")
        Thread {
            val opts = dl.probe(urls, hdr)
            runOnUiThread { if (opts.isEmpty()) toast("Nothing downloadable found") else downloadDialog(opts, hdr, title) }
        }.start()
    }

    private fun downloadDialog(opts: List<Opt>, hdr: Map<String, String>, title: String) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), 0) }
        val first = opts[0]
        val name = EditText(this).apply { setText(if (title.isNotEmpty()) title else URLUtil.guessFileName(first.url, null, null).substringBeforeLast('.')); hint = "File name" }
        val spin = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, opts.map { it.label }) }
        box.addView(tv("File name (you can edit)", 12f, muted)); box.addView(name)
        box.addView(tv("Quality / format", 12f, muted).apply { setPadding(0, dp(14), 0, 0) }); box.addView(spin)
        AlertDialog.Builder(this).setTitle("Download").setView(box).setNegativeButton("Cancel", null)
            .setPositiveButton("Download") { _, _ ->
                val o = opts[spin.selectedItemPosition]
                var n = name.text.toString().trim().ifEmpty { "download" }
                if (!n.substringAfterLast('.', "").equals(o.ext, true)) n = "$n.${o.ext}"
                dl.add(DlItem(n, o.url, o.hls, hdr)); toast("Added to Downloads"); show("dl")
            }.show()
    }

    // ---------- downloads screen ----------
    private fun makeRow(d: DlItem): Row {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(surf, 16); setPadding(dp(16), dp(14), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) } }
        val title = tv(d.name, 15f, txt).apply { maxLines = 2; setTypeface(null, android.graphics.Typeface.BOLD) }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progressTintList = ColorStateList.valueOf(accent)
            layoutParams = LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(10) } }
        val info = tv("", 12f, muted).apply { setPadding(0, dp(6), 0, dp(4)) }
        val btns = LinearLayout(this)
        val pause = tv("", 14f, accent).apply { setPadding(0, dp(8), dp(24), dp(8)); setTypeface(null, android.graphics.Typeface.BOLD) }
        val cancel = tv("", 14f, muted).apply { setPadding(0, dp(8), 0, dp(8)) }
        pause.setOnClickListener { when (d.state) { "Downloading" -> dl.pause(d); "Paused", "Failed" -> dl.resume(d); "Done" -> openFile(d) } }
        cancel.setOnClickListener { if (d.state == "Done") dl.items.remove(d) else dl.cancel(d) }
        btns.addView(pause); btns.addView(cancel)
        root.addView(title); root.addView(bar); root.addView(info); root.addView(btns)
        return Row(root, title, bar, info, pause, cancel)
    }

    private fun openFile(d: DlItem) {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(d.name.substringAfterLast('.').lowercase()) ?: "*/*"
        try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(d.savedUri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
        catch (e: Exception) { toast("No app found to open this file") }
    }

    private fun tick() {
        dl.items.forEach { it.tick() }
        val active = dl.items.count { it.state == "Downloading" }
        segs[1].text = if (active > 0) "⬇ Downloads ($active)" else "⬇ Downloads"
        if (screen != "dl") return
        rows.keys.filter { it !in dl.items }.forEach { dlList.removeView(rows.remove(it)!!.root) }
        dl.items.reversed().forEach { d -> if (d !in rows) { val r = makeRow(d); rows[d] = r; dlList.addView(r.root, 0) } }
        dlEmpty.visibility = if (dl.items.isEmpty()) View.VISIBLE else View.GONE
        rows.forEach { (d, r) ->
            val st = d.state; val pct = d.percent()
            r.bar.progress = pct
            r.info.text = when (st) {
                "Done" -> "Done · ${fmt(d.done.get())}"
                "Failed" -> "Failed · ${d.error ?: "error"}"
                "Paused" -> "Paused · $pct% · ${fmt(d.done.get())}"
                "Saving" -> "Saving to your folder…"
                else -> "$pct% · ${fmt(d.done.get())}" + (if (!d.hls && d.total > 0) " / ${fmt(d.total)}" else "") + " · ${fmt(d.speed)}/s"
            }
            r.pause.text = when (st) { "Downloading" -> "⏸ Pause"; "Paused", "Failed" -> "▶ Resume"; "Done" -> "Open"; else -> "…" }
            r.cancel.text = if (st == "Done") "Remove from list" else "✕ Cancel"
        }
    }

    // ---------- settings ----------
    private fun buildSettings() {
        setBox.removeAllViews()
        fun head(t: String) = setBox.addView(tv(t.uppercase(), 12f, muted).apply { setPadding(dp(4), dp(18), 0, dp(6)) })
        fun item(t: String, sub: String, f: () -> Unit) = setBox.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(surf, 16); setPadding(dp(16), dp(14), dp(16), dp(14)); setOnClickListener { f() }
            addView(tv(t, 16f, txt)); addView(tv(sub, 13f, muted)) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        head("Library")
        item("Bookmarks", "${store.bookmarks().size} saved") { buildList(true); show("bm") }
        item("History", "${store.history().size} pages") { buildList(false); show("hist") }
        head("Downloads")
        val tree = prefs.getString("tree", null)
        item("Default download location", if (tree == null) "Downloads/Fetchly (default) · tap to choose a folder" else Uri.parse(tree).lastPathSegment ?: tree) { treePicker.launch(null) }
        if (tree != null) item("Reset to default location", "Downloads/Fetchly") { prefs.edit().remove("tree").apply(); buildSettings() }
        val c = prefs.getInt("conns", 8)
        item("Speed: $c connections per file", "More connections can be faster on big files. Tap to change (4 / 8 / 16).") {
            prefs.edit().putInt("conns", when (c) { 4 -> 8; 8 -> 16; else -> 4 }).apply(); buildSettings() }
        head("Privacy")
        val sh = prefs.getBoolean("shield", true)
        item("Shields (ad & tracker blocking)", if (sh) "ON · tap to turn off" else "OFF · tap to turn on") { toggleShield(); buildSettings() }
        head("Look")
        val th = prefs.getInt("theme", 0)
        item("Theme", listOf("System default", "Light", "Dark")[th] + " · tap to change") {
            prefs.edit().putInt("theme", (th + 1) % 3).apply(); restart() }
        val row = LinearLayout(this).apply { background = round(surf, 16); setPadding(dp(16), dp(14), dp(16), dp(14)); gravity = Gravity.CENTER_VERTICAL }
        row.addView(tv("Accent color", 16f, txt), LinearLayout.LayoutParams(0, -2, 1f))
        accents.forEachIndexed { i, col ->
            row.addView(View(this).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(col))
                if (i == prefs.getInt("accent", 0)) setStroke(dp(3), txt) }
                setOnClickListener { prefs.edit().putInt("accent", i).apply(); restart() } }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { leftMargin = dp(8) })
        }
        setBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        head("About")
        setBox.addView(tv("Fetchly v0.3 · only download content you have the right to save.", 13f, muted).apply { setPadding(dp(4), 0, 0, 0) })
    }

    private fun restart() { pendingTabs = tabs.map { it.web.url ?: HOME }; pendingCur = cur; recreate() }

    @Deprecated("back")
    override fun onBackPressed() {
        when { screen != "web" -> show("web"); curTab().web.canGoBack() -> curTab().web.goBack()
            tabs.size > 1 -> closeTab(cur).also { show("web") }; else -> super.onBackPressed() }
    }
}
