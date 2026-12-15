package com.metrolist.android.dj

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class SavedTrackMemory(
    val mainCueMs: Long = 0L,
    val hotCuesMs: LongArray = LongArray(4) { -1L },
    val bpm: Float? = null,
)

/** Small, best-effort per-track memory. Corrupt entries are ignored rather than blocking playback. */
internal class DjTrackMemory(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "metrolist_dj_track_memory",
        Context.MODE_PRIVATE,
    )

    fun load(videoId: String): SavedTrackMemory? = runCatching {
        if (videoId.isBlank()) return@runCatching null
        val raw = preferences.getString(videoId, null) ?: return@runCatching null
        val json = JSONObject(raw)
        val cues = LongArray(4) { index ->
            val array = json.optJSONArray("hotCues")
            if (array != null && index < array.length()) array.optLong(index, -1L) else -1L
        }
        SavedTrackMemory(
            mainCueMs = json.optLong("mainCueMs", 0L).coerceAtLeast(0L),
            hotCuesMs = cues,
            bpm = if (json.has("bpm") && !json.isNull("bpm")) json.optDouble("bpm").toFloat().takeIf { it.isFinite() && it in 30f..300f } else null,
        )
    }.getOrNull()

    fun save(videoId: String, memory: SavedTrackMemory) {
        runCatching {
            if (videoId.isBlank()) return@runCatching
            val json = JSONObject()
                .put("mainCueMs", memory.mainCueMs.coerceAtLeast(0L))
                .put("hotCues", JSONArray().apply {
                    repeat(4) { index -> put(memory.hotCuesMs.getOrElse(index) { -1L }) }
                })
            memory.bpm?.takeIf { it.isFinite() && it in 30f..300f }?.let { json.put("bpm", it.toDouble()) }
            val editor = preferences.edit().putString(videoId, json.toString())
            // Keep the preference file bounded. The most recently written key is retained.
            val keys = preferences.all.keys
            if (keys.size >= MAX_ENTRIES && videoId !in keys) {
                keys.firstOrNull()?.let(editor::remove)
            }
            editor.apply()
        }
    }

    private companion object {
        const val MAX_ENTRIES = 500
    }
}
