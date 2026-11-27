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
        return if (s.dataSaver && isMetered(context)) s.dataSaverQuality else s.quality
    }

    fun bestAudio(info: StreamInfo, lowData: Boolean = false): StreamFormat? {
        val audios = info.formats.filter { it.audioOnly }
        val m4a = audios.filter { it.mime.startsWith("audio/mp4") }
        val pool = if (m4a.isNotEmpty()) m4a else audios
        return if (lowData) pool.minByOrNull { it.bitrate } else pool.maxByOrNull { it.bitrate }
    }

    /** AAC/m4a only (for files that must open everywhere). */
    fun bestM4a(info: StreamInfo): StreamFormat? =
        info.formats.filter { it.audioOnly && it.mime.startsWith("audio/mp4") }.maxByOrNull { it.bitrate }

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
