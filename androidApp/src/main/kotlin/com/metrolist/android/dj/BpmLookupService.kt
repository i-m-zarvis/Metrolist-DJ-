package com.metrolist.android.dj

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Resolves BPM metadata from Deezer and caches successful lookups by YouTube video ID. */
internal class BpmLookupService(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build(),
) {
    private val cache = ConcurrentHashMap<String, Float>()

    suspend fun lookup(videoId: String, artist: String, title: String): Float? {
        if (videoId.isBlank()) return null
        cache[videoId]?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val cleanArtist = cleanMetadata(artist)
                val cleanTitle = cleanMetadata(title)
                if (cleanTitle.isBlank()) return@runCatching null
                val query = buildString {
                    if (cleanArtist.isNotBlank()) append("artist:\"").append(cleanArtist).append("\" ")
                    append("track:\"").append(cleanTitle).append("\"")
                }
                val searchUrl = "https://api.deezer.com/search?q=" +
                    URLEncoder.encode(query, Charsets.UTF_8.name()) + "&limit=1"
                val id = getJson(searchUrl).optJSONArray("data")?.optJSONObject(0)?.optLong("id") ?: 0L
                if (id <= 0L) return@runCatching null
                val bpm = getJson("https://api.deezer.com/track/$id").optDouble("bpm", 0.0).toFloat()
                bpm.takeIf { it.isFinite() && it > 0f }?.also { cache[videoId] = it }
            }.getOrNull()
        }
    }

    fun cached(videoId: String): Float? = cache[videoId]

    private fun getJson(url: String): JSONObject {
        val request = Request.Builder().url(url).header("User-Agent", "Metrolist-DJ/1.0").get().build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Deezer returned HTTP ${response.code}" }
            return JSONObject(checkNotNull(response.body).string())
        }
    }

    private fun cleanMetadata(value: String): String =
        value
            .replace(Regex("\\s*[([][^)\\]]*(?:official|lyrics|audio|video|visualizer|4k|hd)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("\\s+(?:ft\\.?|feat\\.?|featuring)\\s+.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
}
