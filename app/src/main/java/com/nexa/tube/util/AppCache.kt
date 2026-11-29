package com.nexa.tube.util

import android.content.Context
import com.nexa.tube.download.DlState
import com.nexa.tube.download.Downloads
import com.nexa.tube.update.UpdateState
import com.nexa.tube.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 1.0.6 — Settings › Storage: the app's cache (thumbnail / image cache, web sign-in page cache,
 * leftover temporary files) and "Clear cache".
 *
 * Only the cache folders are touched. Downloaded videos / music (in the phone's Movies and Music
 * folders), the library (history, favourites, playlists, subscriptions), settings and the
 * Google sign-in are never counted or deleted. Temporary files of a download that is running
 * right now, and an app update that is being downloaded, are skipped.
 */
object AppCache {
    private fun busyDirs(): Set<String> {
        val out = HashSet<String>()
        val dlBusy = runCatching { Downloads.tasks.value.any { it.state == DlState.RUNNING || it.state == DlState.MUXING || it.state == DlState.QUEUED || it.state == DlState.PAUSED } }.getOrDefault(true)
        if (dlBusy) out += "dl"
        val st = Updater.state.value
        if (st is UpdateState.Downloading || st is UpdateState.ReadyToInstall) out += "updates"
        return out
    }

    private fun roots(ctx: Context): List<File> = listOfNotNull(ctx.cacheDir, runCatching { ctx.externalCacheDir }.getOrNull())

    private fun sizeOf(f: File): Long = if (f.isDirectory) (f.listFiles()?.sumOf { sizeOf(it) } ?: 0L) else f.length()

    /** Bytes the cache uses now (what "Clear cache" can free). */
    suspend fun size(ctx: Context): Long = withContext(Dispatchers.IO) {
        val busy = busyDirs()
        roots(ctx).sumOf { r -> r.listFiles()?.filter { it.name !in busy }?.sumOf { sizeOf(it) } ?: 0L }
    }

    /** Deletes the cache (see the class note for what is never touched). Returns the bytes freed. */
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    suspend fun clear(ctx: Context): Long {
        val before = size(ctx)
        // Image cache through Coil itself, so the open cache journal stays consistent.
        runCatching {
            val loader = coil.Coil.imageLoader(ctx)
            loader.memoryCache?.clear()
            withContext(Dispatchers.IO) { loader.diskCache?.clear() }
        }
        withContext(Dispatchers.IO) {
            val busy = busyDirs()
            for (r in roots(ctx)) r.listFiles()?.forEach { f ->
                if (f.name in busy || f.name == "img") return@forEach
                runCatching { if (f.isDirectory) f.deleteRecursively() else f.delete() }
            }
        }
        return (before - size(ctx)).coerceAtLeast(0L)
    }

    /** "12.4 MB" style text (Bengali digits when the app is in Bengali). */
    fun format(bytes: Long): String {
        val s = when {
            bytes >= 1L shl 30 -> "%.2f GB".format(bytes / (1L shl 30).toDouble())
            bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
            bytes >= 1L shl 10 -> "%.0f KB".format(bytes / (1L shl 10).toDouble())
            else -> "$bytes B"
        }
        return num(s)
    }
}
