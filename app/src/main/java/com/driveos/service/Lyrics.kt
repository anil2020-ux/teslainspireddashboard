package com.driveos.service

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class LyricLine(val atMs: Long?, val words: String)
data class LyricsState(val song: String = "", val lines: List<LyricLine> = emptyList(), val note: String = "")

/** Words for the song that's playing, from the free LRCLIB library. Only the title and artist are sent. */
object Lyrics {
    val state = MutableStateFlow(LyricsState())
    private val stamp = Regex("^\\[(\\d+):(\\d+(?:\\.\\d+)?)]\\s*(.*)$")

    suspend fun load(title: String, artist: String, durationMs: Long) {
        val song = "$title|$artist"
        if (state.value.song == song && state.value.note != RETRY) return
        state.value = LyricsState(song, note = "Looking for lyrics")
        val found = withContext(Dispatchers.IO) { runCatching { find(title, artist, durationMs) } }
        if (state.value.song != song) return
        val lines = found.getOrNull().orEmpty()
        state.value = LyricsState(song, lines, when {
            found.isFailure -> RETRY
            lines.isEmpty() -> "No lyrics for this song"
            else -> ""
        })
    }

    private const val RETRY = "Couldn't get lyrics. Check the internet."

    private fun find(title: String, artist: String, durationMs: Long): List<LyricLine> {
        val who = "track_name=${Uri.encode(title)}&artist_name=${Uri.encode(artist)}"
        val exact = get("get?$who" + if (durationMs > 0) "&duration=${durationMs / 1000}" else "")
        if (exact != null) return read(JSONObject(exact))
        val list = JSONArray(get("search?$who") ?: return emptyList())
        val all = (0 until list.length()).map { list.getJSONObject(it) }
        // Timed words only count if the recording is about as long as this one
        val best = all.firstOrNull {
            !it.isNull("syncedLyrics") && durationMs > 0 && Math.abs(it.optDouble("duration") - durationMs / 1000.0) < 4
        }
        if (best != null) return read(best)
        return all.firstOrNull { !it.isNull("plainLyrics") }?.let { plain(it) }.orEmpty()
    }

    private fun read(o: JSONObject): List<LyricLine> {
        val timed = if (o.isNull("syncedLyrics")) emptyList() else o.optString("syncedLyrics").lines().mapNotNull { l ->
            stamp.find(l.trim())?.let { m ->
                LyricLine(m.groupValues[1].toLong() * 60_000 + (m.groupValues[2].toDouble() * 1000).toLong(), m.groupValues[3])
            }
        }
        return timed.ifEmpty { plain(o) }
    }

    private fun plain(o: JSONObject): List<LyricLine> =
        if (o.isNull("plainLyrics")) emptyList()
        else o.optString("plainLyrics").trim().lines().filter { it.isNotBlank() }.map { LyricLine(null, it) }

    /** Null when the library doesn't have it. */
    private fun get(path: String): String? {
        val c = URL("https://lrclib.net/api/$path").openConnection() as HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", "DriveOS (https://github.com/anil2020-ux/teslainspireddashboard)")
        return try {
            when (c.responseCode) {
                200 -> c.inputStream.bufferedReader().use { it.readText() }
                404 -> null
                else -> error("lyrics ${c.responseCode}")
            }
        } finally { c.disconnect() }
    }
}
