package com.nexa.tube.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.nexa.tube.data.Settings
import com.nexa.tube.data.StreamFormat
import com.nexa.tube.data.StreamInfo

/** Chooses which streams to play / download for the current settings + network. */
object StreamPicker {

    fun isMetered(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return cm.isActiveNetworkMetered
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) || cm.isActiveNetworkMetered
    }

    fun targetHeight(context: Context, s: Settings, override: Int? = null): Int {
        override?.let { return it }
        return if (s.dataSaverQuality > 0 && isMetered(context)) s.dataSaverQuality else s.quality
    }

    /** One selectable audio language of a dubbed video. */
    data class AudioTrack(val id: String, val name: String, val original: Boolean)

    /**
     * Audio languages of this video (only when YouTube gives more than one). The original
     * language comes first; dubbed tracks follow in YouTube's order.
     */
    fun audioTracks(info: StreamInfo): List<AudioTrack> {
        val t = info.formats.filter { it.audioOnly && it.audioTrackId != null }
            .distinctBy { it.audioTrackId }
            .map { AudioTrack(it.audioTrackId!!, it.audioTrackName ?: it.audioTrackId!!, it.audioIsDefault) }
        return if (t.size < 2) emptyList() else t.sortedByDescending { it.original }
    }

    /** Id of the ORIGINAL audio language (never the app language, never a random dub). */
    fun originalTrackId(info: StreamInfo): String? = audioTracks(info).firstOrNull { it.original }?.id

    /** Audio formats of one language: [trackId] or, when null, the original language. Never DRC duplicates. */
    fun audioPool(info: StreamInfo, trackId: String? = null): List<StreamFormat> {
        val all = info.formats.filter { it.audioOnly }
        val clean = all.filter { !it.isDrc }.ifEmpty { all }
        val id = trackId ?: originalTrackId(info)
        val lang = if (id == null) clean.filter { it.audioIsDefault }.ifEmpty { clean } else clean.filter { it.audioTrackId == id }.ifEmpty { clean.filter { it.audioIsDefault } }.ifEmpty { clean }
        return lang
    }

    fun bestAudio(info: StreamInfo, lowData: Boolean = false, trackId: String? = null): StreamFormat? {
        val audios = audioPool(info, trackId)
        val m4a = audios.filter { it.mime.startsWith("audio/mp4") }
        val pool = if (m4a.isNotEmpty()) m4a else audios
        return if (lowData) pool.minByOrNull { it.bitrate } else pool.maxByOrNull { it.bitrate }
    }

    /** AAC/m4a only (for files that must open everywhere). */
    fun bestM4a(info: StreamInfo): StreamFormat? =
        audioPool(info).filter { it.mime.startsWith("audio/mp4") }.maxByOrNull { it.bitrate }

    fun muxed(info: StreamInfo): StreamFormat? = info.formats.filter { !it.audioOnly && !it.videoOnly }.maxByOrNull { it.height }

    /** Video-only stream closest to (not above) [height]; prefers H.264 then VP9; never AV1 (weak HW support). */
    fun bestVideo(info: StreamInfo, height: Int, mp4Only: Boolean = false): StreamFormat? {
        val vids = info.formats.filter { it.videoOnly && !it.isAv1 && (!mp4Only || it.isMp4) }
        if (vids.isEmpty()) return null
        val under = vids.filter { it.height in 1..height }
        val pool = if (under.isNotEmpty()) under else listOf(vids.minByOrNull { it.height }!!)
        val maxH = pool.maxOf { it.height }
        val top = pool.filter { it.height == maxH }
        return top.firstOrNull { it.isAvc && it.fps <= 30 } ?: top.firstOrNull { it.isAvc } ?: top.maxByOrNull { it.bitrate }
    }

    fun availableHeights(info: StreamInfo): List<Int> =
        info.formats.filter { it.videoOnly && !it.isAv1 && it.height > 0 }.map { it.height }.distinct().sortedDescending()
}
