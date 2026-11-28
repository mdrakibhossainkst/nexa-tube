package com.nexa.tube.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import com.nexa.tube.data.StreamFormat
import com.nexa.tube.data.StreamInfo

/**
 * NexaTube's own DASH manifest, written from the player response (no third-party extractor).
 *
 * Why: playing a whole video file as ONE long HTTP request gets throttled by YouTube's servers
 * (the owner saw constant buffering). With a DASH manifest the player fetches the stream in
 * small byte-range segments (~5 s each, read from the file's own index), keeps a healthy buffer,
 * and switches quality on its own: it starts at a quality the connection can take right away,
 * steps up when the network is fast and steps down when it gets slow.
 */
@UnstableApi
object Dash {
    /** Audio of ONE language only (the original unless the user picked a dub), so no surprise language switches. */
    fun build(info: StreamInfo, audioOnly: Boolean, maxHeight: Int, audioTrackId: String?, lowDataAudio: Boolean): DashManifest? {
        val durMs = (info.formats.maxOfOrNull { it.approxDurationMs } ?: 0L).takeIf { it > 0 } ?: (info.lengthSec * 1000L)
        if (durMs <= 0) return null
        fun ok(f: StreamFormat) = f.initRange != null && f.indexRange != null && f.codecs.isNotEmpty()

        var audios = StreamPicker.audioPool(info, audioTrackId).filter(::ok)
        val m4a = audios.filter { it.mime.startsWith("audio/mp4") }
        if (m4a.isNotEmpty()) audios = m4a
        if (lowDataAudio && audios.isNotEmpty()) audios = listOf(audios.minBy { it.bitrate })
        if (audios.isEmpty()) return null

        val videos: List<StreamFormat> = if (audioOnly) emptyList() else videoFamily(info, maxHeight).filter(::ok)
        if (!audioOnly && videos.isEmpty()) return null

        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.append("""<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011" type="static" minBufferTime="PT1.5S" mediaPresentationDuration="PT${"%.3f".format(java.util.Locale.US, durMs / 1000.0)}S">""")
        sb.append("<Period>")
        if (videos.isNotEmpty()) {
            val mime = videos.first().mime.substringBefore(";").trim()
            sb.append("""<AdaptationSet id="0" contentType="video" mimeType="$mime" subsegmentAlignment="true">""")
            for (v in videos) {
                sb.append("""<Representation id="v${v.itag}" bandwidth="${v.bitrate.coerceAtLeast(1)}" codecs="${x(v.codecs)}" width="${v.width}" height="${v.height}"""")
                if (v.fps > 0) sb.append(""" frameRate="${v.fps}"""")
                sb.append(">")
                rep(sb, v)
                sb.append("</Representation>")
            }
            sb.append("</AdaptationSet>")
        }
        val a0 = audios.first()
        val lang = a0.audioTrackId?.substringBefore(".")?.takeIf { it.isNotBlank() } ?: "und"
        sb.append("""<AdaptationSet id="1" contentType="audio" mimeType="${a0.mime.substringBefore(";").trim()}" lang="${x(lang)}" subsegmentAlignment="true">""")
        sb.append("""<Role schemeIdUri="urn:mpeg:dash:role:2011" value="main"/>""")
        for (a in audios) {
            sb.append("""<Representation id="a${a.itag}" bandwidth="${a.bitrate.coerceAtLeast(1)}" codecs="${x(a.codecs)}" audioSamplingRate="44100">""")
            sb.append("""<AudioChannelConfiguration schemeIdUri="urn:mpeg:dash:23003:3:audio_channel_configuration:2011" value="2"/>""")
            rep(sb, a)
            sb.append("</Representation>")
        }
        sb.append("</AdaptationSet>")
        sb.append("</Period></MPD>")
        return runCatching {
            DashManifestParser().parse(Uri.parse("https://www.youtube.com/nexatube/${info.id}.mpd"), sb.toString().byteInputStream())
        }.getOrNull()
    }

    /**
     * Video formats of ONE codec family, so quality changes never re-create the decoder:
     * H.264 when it reaches the wanted height (best hardware support), otherwise VP9
     * (YouTube only offers 1440p / 4K as VP9). AV1 is never used.
     */
    fun videoFamily(info: StreamInfo, maxHeight: Int): List<StreamFormat> {
        val v = info.formats.filter { it.videoOnly && !it.isAv1 && it.height > 0 }
        val avc = v.filter { it.isAvc }
        val vp9 = v.filter { it.mime.contains("vp9") || it.mime.contains("vp09") }
        val avcMax = avc.maxOfOrNull { it.height } ?: 0
        val vp9Max = vp9.maxOfOrNull { it.height } ?: 0
        val fam = when {
            avc.isEmpty() -> vp9
            maxHeight > avcMax && vp9Max > avcMax -> vp9
            else -> avc
        }
        // Keep one entry per height (prefer ≤30 fps unless only 60 fps exists), lowest first.
        return fam.groupBy { it.height }.values.map { same -> same.firstOrNull { it.fps <= 30 } ?: same.first() }.sortedBy { it.height }
    }

    private fun rep(sb: StringBuilder, f: StreamFormat) {
        sb.append("<BaseURL>").append(x(f.url)).append("</BaseURL>")
        sb.append("""<SegmentBase indexRange="${f.indexRange!!.first}-${f.indexRange.last}"><Initialization range="${f.initRange!!.first}-${f.initRange.last}"/></SegmentBase>""")
    }

    private fun x(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}

/**
 * Fallback for formats without an index: reads an open-ended stream as a chain of 10 MB
 * byte-range requests instead of one long request (YouTube throttles long single requests;
 * downloads already use the same idea and run at full speed). Transparent to the player.
 */
@UnstableApi
class ChunkedDataSource(private val upstream: HttpDataSource, private val chunk: Long = 10L * 1024 * 1024) : DataSource {
    private var spec: DataSpec? = null
    private var pos = 0L          // absolute position of the next byte to read
    private var end = C.LENGTH_UNSET.toLong() // absolute end (exclusive), -1 when unknown
    private var chunkLeft = 0L
    private var open = false

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        pos = dataSpec.position
        end = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.position + dataSpec.length else -1L
        openChunk()
        // Total length learnt from the first chunk's Content-Range header.
        return if (end >= 0) end - dataSpec.position else C.LENGTH_UNSET.toLong()
    }

    private fun openChunk() {
        val base = spec!!
        val want = if (end >= 0) minOf(chunk, end - pos) else chunk
        val s = base.buildUpon().setPosition(pos).setLength(want).build()
        val got = upstream.open(s)
        open = true
        chunkLeft = if (got != C.LENGTH_UNSET.toLong()) got else want
        if (end < 0) {
            val cr = upstream.responseHeaders.entries.firstOrNull { it.key.equals("Content-Range", true) }?.value?.firstOrNull()
            cr?.substringAfterLast('/')?.trim()?.toLongOrNull()?.let { end = it }
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (end >= 0 && pos >= end) return C.RESULT_END_OF_INPUT
        if (chunkLeft <= 0) {
            upstream.close(); open = false
            if (end >= 0 && pos >= end) return C.RESULT_END_OF_INPUT
            openChunk()
        }
        val n = upstream.read(buffer, offset, minOf(length.toLong(), chunkLeft).toInt())
        if (n == C.RESULT_END_OF_INPUT) {
            // Server ended this chunk early: continue with the next one if more is expected.
            if (end >= 0 && pos < end) { chunkLeft = 0; return read(buffer, offset, length) }
            return C.RESULT_END_OF_INPUT
        }
        pos += n; chunkLeft -= n
        return n
    }

    override fun getUri(): Uri? = upstream.uri
    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders
    override fun close() { if (open) { open = false; upstream.close() } }

    class Factory(private val up: HttpDataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = ChunkedDataSource(up.createDataSource())
    }
}
