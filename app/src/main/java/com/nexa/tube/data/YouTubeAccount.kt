package com.nexa.tube.data

import android.util.Log
import com.nexa.tube.ui.components.YouTubeImport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 1.0.5 — the YouTube account (same Google sign-in as "Import from YouTube") used for
 * personalised Home recommendations and the YouTube watch history.
 *
 * The session is the cookie the sign-in left in the WebView cookie store; requests carry the
 * same SAPISIDHASH authorisation as the subscription import and go only to youtube.com.
 * Whenever anything fails, callers fall back silently to the on-device feed.
 */
object YouTubeAccount {
    private const val TAG = "NexaTube"

    /** True while this phone holds a YouTube session. */
    val signedIn: Boolean get() = runCatching { YouTubeImport.signedIn.value }.getOrDefault(false)

    /** Signed in AND the user allows account use (Settings toggle, not in kids mode). */
    fun enabled(s: Settings): Boolean = s.useYouTubeAccount && !s.kidsMode && signedIn

    /** The session cookie, or null when signed out. Read on the main thread (WebView cookie store). */
    suspend fun cookie(): String? {
        if (!signedIn) return null
        return runCatching { withContext(Dispatchers.Main.immediate) { YouTubeImport.youtubeCookies() } }.getOrNull()
    }

    /** The session cookie only when [enabled]; else null. */
    suspend fun cookieIfEnabled(s: Settings): String? = if (enabled(s)) cookie() else null

    fun log(what: String, e: Throwable?) {
        Log.w(TAG, "YouTube account $what failed, using the on-device feed" + (e?.let { ": ${it.javaClass.simpleName}: ${it.message}" } ?: ": empty response"))
    }
}
