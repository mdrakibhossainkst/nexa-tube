package com.nexa.tube.data

import org.json.JSONObject

fun thumbFor(id: String) = "https://i.ytimg.com/vi/$id/hqdefault.jpg"

data class VideoItem(
    val id: String,
    val title: String,
    val channel: String = "",
    val channelId: String? = null,
    val thumbnail: String = thumbFor(id),
    val durationText: String? = null,
    val durationSec: Int = 0,
    val viewsText: String? = null,
    val publishedText: String? = null,
    val isShort: Boolean = false,
    val isLive: Boolean = false,
    val isMusic: Boolean = false,
    val album: String? = null,
    val channelAvatar: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("title", title); put("channel", channel)
        channelId?.let { put("channelId", it) }
        put("thumbnail", thumbnail)
        durationText?.let { put("durationText", it) }
        put("durationSec", durationSec)
        viewsText?.let { put("viewsText", it) }
        publishedText?.let { put("publishedText", it) }
        put("isShort", isShort); put("isLive", isLive); put("isMusic", isMusic)
        album?.let { put("album", it) }
        channelAvatar?.let { put("channelAvatar", it) }
    }

    companion object {
        fun fromJson(o: JSONObject): VideoItem? {
            val id = o.optString("id"); if (id.isEmpty()) return null
            return VideoItem(
                id = id,
                title = o.optString("title"),
                channel = o.optString("channel"),
                channelId = o.optString("channelId").takeIf { it.isNotEmpty() },
                thumbnail = o.optString("thumbnail").ifEmpty { thumbFor(id) },
                durationText = o.optString("durationText").takeIf { it.isNotEmpty() },
                durationSec = o.optInt("durationSec"),
                viewsText = o.optString("viewsText").takeIf { it.isNotEmpty() },
                publishedText = o.optString("publishedText").takeIf { it.isNotEmpty() },
                isShort = o.optBoolean("isShort"),
                isLive = o.optBoolean("isLive"),
                isMusic = o.optBoolean("isMusic"),
                album = o.optString("album").takeIf { it.isNotEmpty() },
                channelAvatar = o.optString("channelAvatar").takeIf { it.isNotEmpty() },
            )
        }
    }
}

data class ChannelItem(
    val id: String,
    val name: String,
    val avatar: String? = null,
    val subscribers: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name)
        avatar?.let { put("avatar", it) }
        subscribers?.let { put("subscribers", it) }
    }

    companion object {
        fun fromJson(o: JSONObject): ChannelItem? {
            val id = o.optString("id"); if (id.isEmpty()) return null
            return ChannelItem(id, o.optString("name"), o.optString("avatar").takeIf { it.isNotEmpty() }, o.optString("subscribers").takeIf { it.isNotEmpty() })
        }
    }
}

data class StreamFormat(
    val itag: Int,
    val url: String,
    val mime: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrate: Int,
    val contentLength: Long,
    val audioOnly: Boolean,
    val videoOnly: Boolean,
    val qualityLabel: String?,
    /** Dubbed / multi-language audio: YouTube's track id (e.g. "en-US.4"), its name and whether it is the original. */
    val audioTrackId: String? = null,
    val audioTrackName: String? = null,
    val audioIsDefault: Boolean = true,
    /** Byte ranges of the init + index (sidx) boxes: lets the player stream in small adaptive DASH segments. */
    val initRange: LongRange? = null,
    val indexRange: LongRange? = null,
    val codecs: String = "",
    val approxDurationMs: Long = 0,
    val isDrc: Boolean = false,
) {
    val isMp4 get() = mime.startsWith("video/mp4") || mime.startsWith("audio/mp4")
    val isAvc get() = mime.contains("avc1")
    val isAv1 get() = mime.contains("av01")
}

data class CaptionTrack(val url: String, val lang: String, val name: String, val auto: Boolean)

data class Chapter(val startSec: Int, val title: String)

data class StreamInfo(
    val id: String,
    val title: String,
    val author: String,
    val channelId: String?,
    val lengthSec: Int,
    val viewCount: Long,
    val description: String,
    val keywords: List<String>,
    val thumbnail: String,
    val formats: List<StreamFormat>,
    val captions: List<CaptionTrack>,
    val isLive: Boolean,
    val hlsUrl: String?,
    val userAgent: String,
) {
    val chapters: List<Chapter> by lazy { parseChapters(description) }

    fun toItem(isMusic: Boolean = false) = VideoItem(
        id = id, title = title, channel = author, channelId = channelId,
        thumbnail = thumbnail, durationSec = lengthSec,
        durationText = if (lengthSec > 0) com.nexa.tube.util.formatDuration(lengthSec.toLong()) else null,
        isLive = isLive, isMusic = isMusic,
    )
}

data class WatchExtras(
    val related: List<VideoItem>,
    val channelAvatar: String?,
    val subscribersText: String?,
    val publishedText: String?,
    val title: String? = null,
    val channelName: String? = null,
    val channelId: String? = null,
    /** 1.0.6: comments entry (first-page token, count, or "comments are turned off"). */
    val comments: CommentsEntry? = null,
)

data class Page<T>(val items: List<T>, val continuation: String?)

/** One row of the YouTube Music home or a collection. */
data class MusicCard(
    val title: String,
    val subtitle: String,
    val thumbnail: String?,
    val videoId: String?,
    val browseId: String?,
)

data class MusicShelf(val title: String, val cards: List<MusicCard>)

data class LyricLine(val timeMs: Long, val text: String)

data class Lyrics(val synced: List<LyricLine>, val plain: String?)

/** Chapters from description timestamps ("0:00 Intro"). Needs >= 2 entries starting at 0. */
fun parseChapters(description: String): List<Chapter> {
    val re = Regex("""^\s*[\[(]?((?:\d{1,2}:)?\d{1,2}:\d{2})[\])]?\s*[-–—:|]?\s*(.+)$""")
    val out = mutableListOf<Chapter>()
    for (line in description.lines()) {
        val m = re.find(line) ?: continue
        val sec = com.nexa.tube.util.parseDuration(m.groupValues[1])
        val title = m.groupValues[2].trim()
        if (title.isNotEmpty() && (out.isEmpty() || sec > out.last().startSec)) out.add(Chapter(sec, title))
    }
    return if (out.size >= 2 && out.first().startSec == 0) out else emptyList()
}
