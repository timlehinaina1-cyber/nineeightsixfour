package com.nineeightsixfour.app.storage

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Bookmark(
    val url: String,
    val title: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class HistoryEntry(
    val url: String,
    val title: String,
    val visitedAt: Long = System.currentTimeMillis()
)

class BrowserStorage(context: Context) {

    private val prefs = context.getSharedPreferences("nineeightsixfour_browser", Context.MODE_PRIVATE)

    fun getBookmarks(): List<Bookmark> {
        val raw = prefs.getString(KEY_BOOKMARKS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Bookmark(
                    url = o.getString("url"),
                    title = o.optString("title", o.getString("url")),
                    createdAt = o.optLong("createdAt", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveBookmarks(items: List<Bookmark>) {
        val arr = JSONArray()
        items.forEach { b ->
            arr.put(JSONObject().apply {
                put("url", b.url)
                put("title", b.title)
                put("createdAt", b.createdAt)
            })
        }
        prefs.edit().putString(KEY_BOOKMARKS, arr.toString()).apply()
    }

    fun toggleBookmark(url: String, title: String): List<Bookmark> {
        val current = getBookmarks().toMutableList()
        val existingIdx = current.indexOfFirst { it.url == url }
        if (existingIdx >= 0) {
            current.removeAt(existingIdx)
        } else {
            current.add(0, Bookmark(url = url, title = title.ifBlank { url }))
        }
        saveBookmarks(current)
        return current
    }

    fun removeBookmark(url: String): List<Bookmark> {
        val updated = getBookmarks().filterNot { it.url == url }
        saveBookmarks(updated)
        return updated
    }

    fun getHistory(): List<HistoryEntry> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                HistoryEntry(
                    url = o.getString("url"),
                    title = o.optString("title", o.getString("url")),
                    visitedAt = o.optLong("visitedAt", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveHistory(items: List<HistoryEntry>) {
        val arr = JSONArray()
        items.forEach { h ->
            arr.put(JSONObject().apply {
                put("url", h.url)
                put("title", h.title)
                put("visitedAt", h.visitedAt)
            })
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    fun addHistory(url: String, title: String): List<HistoryEntry> {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return getHistory()
        val current = getHistory().toMutableList()
        current.removeAll { it.url == url }
        current.add(0, HistoryEntry(url = url, title = title.ifBlank { url }))
        val trimmed = current.take(MAX_HISTORY)
        saveHistory(trimmed)
        return trimmed
    }

    fun removeHistory(url: String): List<HistoryEntry> {
        val updated = getHistory().filterNot { it.url == url }
        saveHistory(updated)
        return updated
    }

    fun clearHistory(): List<HistoryEntry> {
        prefs.edit().remove(KEY_HISTORY).apply()
        return emptyList()
    }

    companion object {
        private const val KEY_BOOKMARKS = "bookmarks_json"
        private const val KEY_HISTORY = "history_json"
        private const val MAX_HISTORY = 150
    }
}
