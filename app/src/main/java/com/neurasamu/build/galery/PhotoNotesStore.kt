package com.neurasamu.build.galery

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class PhotoNoteEntry(
    val author: String,
    val text: String,
    val emoji: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

class PhotoNotesStore(private val context: Context) {

    companion object {
        private const val PREF_NAME = "samu_photo_notes_v1"
        private const val KEY_JSON = "notes_json"
        val quickEmojis = listOf("❤️", "🔥", "😂", "😮", "👏", "⭐")
    }

    private val notesMap = LinkedHashMap<String, MutableList<PhotoNoteEntry>>()
    private val emojiMap = LinkedHashMap<String, MutableMap<String, Int>>()

    init {
        loadAll()
    }

    fun keyFor(item: MediaItem): String {
        val clean = item.title.trim().lowercase().take(36)
        return "${clean}_${item.width}x${item.height}"
    }

    fun getNotes(photoKey: String): List<PhotoNoteEntry> = synchronized(this) {
        notesMap[photoKey]?.toList() ?: emptyList()
    }

    fun getEmojiCounts(photoKey: String): Map<String, Int> = synchronized(this) {
        emojiMap[photoKey]?.toMap() ?: emptyMap()
    }

    fun addNote(photoKey: String, author: String, text: String) {
        val clean = text.trim().take(80)
        if (clean.isEmpty()) return
        synchronized(this) {
            val list = notesMap.getOrPut(photoKey) { mutableListOf() }
            list.add(0, PhotoNoteEntry(author.take(14), clean))
            if (list.size > 16) list.removeAt(list.lastIndex)
            saveAllLocked()
        }
    }

    fun addEmoji(photoKey: String, emoji: String) {
        if (emoji.isBlank()) return
        synchronized(this) {
            val map = emojiMap.getOrPut(photoKey) { LinkedHashMap() }
            map[emoji] = (map[emoji] ?: 0) + 1
            saveAllLocked()
        }
    }

    fun formatSummary(photoKey: String): String {
        val emojis = getEmojiCounts(photoKey)
        val notes = getNotes(photoKey)
        val sb = StringBuilder()
        if (emojis.isNotEmpty()) {
            for ((e, c) in emojis) {
                if (sb.isNotEmpty()) sb.append("  ")
                sb.append("$e $c")
            }
        }
        if (notes.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append("\n")
            val top = notes.take(2)
            for (i in top.indices) {
                if (i > 0) sb.append("  ·  ")
                sb.append("📝 ${top[i].author}: ${top[i].text}")
            }
        }
        return sb.toString()
    }

    private fun loadAll() {
        try {
            val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getString(KEY_JSON, null) ?: return
            val root = JSONObject(raw)
            synchronized(this) {
                notesMap.clear()
                emojiMap.clear()
                val nObj = root.optJSONObject("notes")
                if (nObj != null) {
                    val keys = nObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val arr = nObj.optJSONArray(k) ?: continue
                        val list = mutableListOf<PhotoNoteEntry>()
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            list.add(
                                PhotoNoteEntry(
                                    author = o.optString("a", "User"),
                                    text = o.optString("t", ""),
                                    timestampMs = o.optLong("ts", 0L)
                                )
                            )
                        }
                        if (list.isNotEmpty()) notesMap[k] = list
                    }
                }
                val eObj = root.optJSONObject("emojis")
                if (eObj != null) {
                    val keys = eObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val em = eObj.optJSONObject(k) ?: continue
                        val map = LinkedHashMap<String, Int>()
                        val ek = em.keys()
                        while (ek.hasNext()) {
                            val emoji = ek.next()
                            val cnt = em.optInt(emoji, 0)
                            if (cnt > 0) map[emoji] = cnt
                        }
                        if (map.isNotEmpty()) emojiMap[k] = map
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun saveAllLocked() {
        try {
            val nObj = JSONObject()
            for ((k, list) in notesMap) {
                val arr = JSONArray()
                for (entry in list) {
                    arr.put(
                        JSONObject()
                            .put("a", entry.author)
                            .put("t", entry.text)
                            .put("ts", entry.timestampMs)
                    )
                }
                nObj.put(k, arr)
            }
            val eObj = JSONObject()
            for ((k, map) in emojiMap) {
                val em = JSONObject()
                for ((emoji, cnt) in map) em.put(emoji, cnt)
                eObj.put(k, em)
            }
            val root = JSONObject().put("notes", nObj).put("emojis", eObj)
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_JSON, root.toString())
                .apply()
        } catch (_: Throwable) {
        }
    }
}
