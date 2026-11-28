package com.fetchly.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Entry(val title: String, val url: String, val time: Long)

class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("fetchly_data", 0)
    private fun load(k: String): MutableList<Entry> {
        val out = mutableListOf<Entry>()
        try { val a = JSONArray(p.getString(k, "[]")); for (i in 0 until a.length()) { val o = a.getJSONObject(i); out.add(Entry(o.getString("t"), o.getString("u"), o.getLong("d"))) } } catch (_: Exception) {}
        return out
    }
    private fun save(k: String, l: List<Entry>) {
        val a = JSONArray(); l.forEach { a.put(JSONObject().put("t", it.title).put("u", it.url).put("d", it.time)) }
        p.edit().putString(k, a.toString()).apply()
    }
    fun bookmarks() = load("bm")
    fun history() = load("hist")
    fun isBookmarked(u: String) = u.isNotEmpty() && load("bm").any { it.url == u }
    fun toggleBookmark(t: String, u: String): Boolean {
        val l = load("bm"); val ex = l.firstOrNull { it.url == u }
        return if (ex != null) { l.remove(ex); save("bm", l); false } else { l.add(0, Entry(t, u, System.currentTimeMillis())); save("bm", l); true }
    }
    fun remove(isBm: Boolean, u: String) { val k = if (isBm) "bm" else "hist"; save(k, load(k).filter { it.url != u }) }
    fun addHistory(t: String, u: String) {
        val l = load("hist"); l.removeAll { it.url == u }; l.add(0, Entry(t, u, System.currentTimeMillis())); save("hist", l.take(500))
    }
    fun clearHistory() = save("hist", emptyList())
}
