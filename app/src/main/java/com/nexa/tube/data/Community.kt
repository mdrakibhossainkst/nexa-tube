package com.nexa.tube.data

import com.nexa.tube.util.objects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class Segment(val startMs: Long, val endMs: Long, val category: String)

data class Dislikes(val likes: Long, val dislikes: Long, val rating: Double)

data class DeArrowInfo(val title: String?, val thumbTimeSec: Double?)

/**
 * Community services used without accounts:
 *  - SponsorBlock (sponsor.ajay.app) - k-anonymous hash prefix lookup, so the
 *    server never learns the exact video id.
 *  - DeArrow (same server) - community titles/thumbnails.
 *  - Return YouTube Dislike (returnyoutubedislikeapi.com).
 *  - LRCLIB (lrclib.net) - synced lyrics.
 */
object Community {
    private val http get() = InnerTube.http
    private const val UA = "NexaTube/1.0 (Android; https://github.com/mdrakibhossainkst/nexa-tube)"

    val SB_CATEGORIES = listOf("sponsor", "selfpromo", "interaction", "intro", "outro", "preview", "music_offtopic", "filler")

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private suspend fun getText(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                if (r.isSuccessful) r.body?.string() else null
            }
        }.getOrNull()
    }

    suspend fun sponsorSegments(videoId: String, categories: Collection<String>): List<Segment> {
        if (categories.isEmpty()) return emptyList()
        val prefix = sha256(videoId).take(4)
        val url = "https://sponsor.ajay.app/api/skipSegments/$prefix".toHttpUrl().newBuilder()
            .addQueryParameter("categories", JSONArray(categories.toList()).toString())
            .addQueryParameter("actionTypes", JSONArray(listOf("skip")).toString())
            .build().toString()
        val txt = getText(url) ?: return emptyList()
        return runCatching {
            JSONArray(txt).objects().filter { it.optString("videoID") == videoId }
                .flatMap { it.optJSONArray("segments").objects() }
                .mapNotNull { s ->
                    val a = s.optJSONArray("segment") ?: return@mapNotNull null
                    Segment((a.optDouble(0) * 1000).toLong(), (a.optDouble(1) * 1000).toLong(), s.optString("category"))
                }
                .filter { it.endMs > it.startMs }
                .sortedBy { it.startMs }
        }.getOrDefault(emptyList())
    }

    suspend fun dislikes(videoId: String): Dislikes? {
        val txt = getText("https://returnyoutubedislikeapi.com/votes?videoId=$videoId") ?: return null
        return runCatching {
            val o = JSONObject(txt)
            Dislikes(o.optLong("likes"), o.optLong("dislikes"), o.optDouble("rating"))
        }.getOrNull()
    }

    suspend fun deArrow(videoId: String): DeArrowInfo? {
        val prefix = sha256(videoId).take(4)
        val txt = getText("https://sponsor.ajay.app/api/branding/$prefix") ?: return null
        return runCatching {
            val o = JSONObject(txt).optJSONObject(videoId) ?: return null
            val title = o.optJSONArray("titles").objects()
                .firstOrNull { it.optInt("votes") >= 0 && !it.optBoolean("original") }
                ?.optString("title")?.replace(">", "")?.trim()?.takeIf { it.isNotEmpty() }
            val thumb = o.optJSONArray("thumbnails").objects()
                .firstOrNull { it.optInt("votes") >= 0 && !it.optBoolean("original") }
                ?.let { if (it.has("timestamp")) it.optDouble("timestamp") else null }
            DeArrowInfo(title, thumb)
        }.getOrNull()
    }

    suspend fun lyrics(artist: String, track: String, durationSec: Int): Lyrics? {
        val clean = track.replace(Regex("""\s*[(\[].*?(official|video|audio|lyric|lyrics|mv|hd|4k).*?[)\]]""", RegexOption.IGNORE_CASE), "").trim()
        val get = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
            .addQueryParameter("artist_name", artist).addQueryParameter("track_name", clean)
            .apply { if (durationSec > 0) addQueryParameter("duration", durationSec.toString()) }
            .build().toString()
        var o: JSONObject? = getText(get)?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (o == null || (o.optString("syncedLyrics").isEmpty() && o.optString("plainLyrics").isEmpty())) {
            val search = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", "$artist $clean").build().toString()
            o = getText(search)?.let { t -> runCatching { JSONArray(t).objects().firstOrNull { it.optString("syncedLyrics").isNotEmpty() } ?: JSONArray(t).optJSONObject(0) }.getOrNull() }
        }
        o ?: return null
        val synced = parseLrc(o.optString("syncedLyrics"))
        val plain = o.optString("plainLyrics").takeIf { it.isNotBlank() }
        if (synced.isEmpty() && plain == null) return null
        return Lyrics(synced, plain)
    }

    fun parseLrc(lrc: String?): List<LyricLine> {
        if (lrc.isNullOrBlank()) return emptyList()
        val re = Regex("""\[(\d+):(\d{2})(?:[.:](\d{1,3}))?]""")
        val out = mutableListOf<LyricLine>()
        for (line in lrc.lines()) {
            val tags = re.findAll(line).toList()
            if (tags.isEmpty()) continue
            val text = line.substring(tags.last().range.last + 1).trim()
            for (t in tags) {
                val m = t.groupValues[1].toLong(); val s = t.groupValues[2].toLong()
                val fracStr = t.groupValues[3]
                val frac = when (fracStr.length) { 0 -> 0L; 1 -> fracStr.toLong() * 100; 2 -> fracStr.toLong() * 10; else -> fracStr.take(3).toLong() }
                out += LyricLine(m * 60_000 + s * 1000 + frac, text)
            }
        }
        return out.sortedBy { it.timeMs }
    }

    /** YouTube timed-text (srv3/xml) -> cues. */
    suspend fun captions(track: CaptionTrack): List<LyricLine> {
        val url = if (track.url.contains("fmt=")) track.url else track.url + "&fmt=srv3"
        val xml = getText(url) ?: return emptyList()
        val out = mutableListOf<LyricLine>()
        val re = Regex("""<p\s+t="(\d+)"(?:\s+d="(\d+)")?[^>]*>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
        for (m in re.findAll(xml)) {
            val text = m.groupValues[3].replace(Regex("<[^>]+>"), "").let { decodeEntities(it) }.trim()
            if (text.isNotEmpty()) out += LyricLine(m.groupValues[1].toLong(), text)
            m.groupValues[2].toLongOrNull()?.let { d -> out += LyricLine(m.groupValues[1].toLong() + d, "") }
        }
        if (out.isEmpty()) {
            val re2 = Regex("""<text start="([\d.]+)"(?: dur="([\d.]+)")?[^>]*>(.*?)</text>""", RegexOption.DOT_MATCHES_ALL)
            for (m in re2.findAll(xml)) {
                val st = (m.groupValues[1].toDouble() * 1000).toLong()
                out += LyricLine(st, decodeEntities(m.groupValues[3]).trim())
                m.groupValues[2].toDoubleOrNull()?.let { out += LyricLine(st + (it * 1000).toLong(), "") }
            }
        }
        return out.sortedBy { it.timeMs }
    }

    private fun decodeEntities(s: String) = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("\n", " ")
}
