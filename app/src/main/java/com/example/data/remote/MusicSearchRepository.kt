package com.example.data.remote

import com.example.model.LrcLibResult
import com.example.model.SearchSongResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class MusicSearchRepository {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    suspend fun searchLrcLib(
        query: String,
        trackName: String = "",
        artistName: String = "",
        albumName: String = ""
    ): Result<List<LrcLibResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val urlBuilder = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
            if (query.isNotBlank()) urlBuilder.addQueryParameter("q", query.trim())
            if (trackName.isNotBlank()) urlBuilder.addQueryParameter("track_name", trackName.trim())
            if (artistName.isNotBlank()) urlBuilder.addQueryParameter("artist_name", artistName.trim())
            if (albumName.isNotBlank()) urlBuilder.addQueryParameter("album_name", albumName.trim())

            val request = Request.Builder()
                .url(urlBuilder.build())
                .header("User-Agent", "KaraokeStudioPro/1.0 (Android)")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("LRCLIB respondió con código ${response.code}")
                }
                val body = response.body?.string() ?: "[]"
                val arr = JSONArray(body)
                (0 until arr.length()).map { idx ->
                    val o = arr.getJSONObject(idx)
                    LrcLibResult(
                        id = o.optLong("id"),
                        trackName = o.optString("trackName", "Sin título"),
                        artistName = o.optString("artistName", "Desconocido"),
                        albumName = o.optString("albumName", ""),
                        durationSec = o.optDouble("duration", 0.0),
                        instrumental = o.optBoolean("instrumental", false),
                        plainLyrics = o.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" },
                        syncedLyrics = o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
                    )
                }
            }
        }
    }

    suspend fun searchDeezerSongs(query: String): Result<List<SearchSongResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://api.deezer.com/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", query.trim())
                .addQueryParameter("limit", "20")
                .build()

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "KaraokeStudioPro/1.0 (Android)")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Deezer respondió con código ${response.code}")
                }
                val body = response.body?.string() ?: "{}"
                val root = JSONObject(body)
                val data = root.optJSONArray("data") ?: JSONArray()
                (0 until data.length()).map { idx ->
                    val item = data.getJSONObject(idx)
                    val artistObj = item.optJSONObject("artist")
                    val albumObj = item.optJSONObject("album")
                    SearchSongResult(
                        id = item.optLong("id"),
                        title = item.optString("title", "Sin título"),
                        artist = artistObj?.optString("name", "Desconocido") ?: "Desconocido",
                        album = albumObj?.optString("title", "") ?: "",
                        durationSec = item.optInt("duration", 0),
                        coverUrl = albumObj?.optString("cover_medium")?.takeIf { it.isNotBlank() },
                        link = item.optString("link").takeIf { it.isNotBlank() }
                    )
                }
            }
        }
    }
}
