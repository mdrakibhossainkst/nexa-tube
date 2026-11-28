package com.nexa.tube.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.nexa.tube.BuildConfig
import com.nexa.tube.data.InnerTube
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Request
import org.json.JSONObject
import java.io.File

/** A published NexaTube release (from GitHub "latest"; drafts are never seen). */
data class Release(val version: String, val notes: String, val apkUrl: String?, val apkSize: Long, val pageUrl: String)

sealed class UpdateState {
    object Idle : UpdateState()
    object Checking : UpdateState()
    data class UpToDate(val checkedAt: Long) : UpdateState()
    data class Available(val release: Release) : UpdateState()
    data class Downloading(val release: Release, val progress: Float) : UpdateState()
    data class ReadyToInstall(val release: Release, val file: File) : UpdateState()
    data class Failed(val message: String) : UpdateState()
}

/**
 * In-app updater, same behaviour as Nexa TG Drive:
 *  - Settings shows the current version, "latest" status, Check + Update buttons.
 *  - While the app is open it re-checks (every 45 min, at most every 10 min on return);
 *    when a new release is published a popup appears inside the app.
 *  - After updating, the first open shows "What's New".
 */
object Updater {
    private const val API = "https://api.github.com/repos/mdrakibhossainkst/nexa-tube/releases/latest"
    const val RECHECK_MS = 45 * 60 * 1000L
    const val MIN_GAP_MS = 10 * 60 * 1000L

    val currentVersion: String get() = BuildConfig.VERSION_NAME
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    /** Set when a background check finds a version the user has not dismissed yet → popup. */
    private val _popup = MutableStateFlow<Release?>(null)
    val popup: StateFlow<Release?> = _popup.asStateFlow()
    private var lastCheck = 0L
    private var dismissedVersion: String? = null
    private var downloadJob: Job? = null

    /** "1.0.10" > "1.0.9"; ignores a leading "v" and any "-suffix". */
    fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(remote); val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun parseRelease(json: String): Release? {
        val o = JSONObject(json)
        if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
        val tag = o.optString("tag_name").ifEmpty { return null }
        val assets = o.optJSONArray("assets")
        var url: String? = null; var size = 0L
        if (assets != null) for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk", true)) { url = a.optString("browser_download_url"); size = a.optLong("size"); break }
        }
        return Release(tag.removePrefix("v"), o.optString("body").trim(), url, size, o.optString("html_url"))
    }

    private fun fetchLatest(): Release? {
        val req = Request.Builder().url(API).header("Accept", "application/vnd.github+json").header("User-Agent", "NexaTube/$currentVersion").build()
        InnerTube.http.newCall(req).execute().use { r ->
            if (r.code == 404) return null // nothing published yet
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            return parseRelease(r.body?.string().orEmpty())
        }
    }

    /** Manual check from Settings. */
    fun check() {
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading) return
        _state.value = UpdateState.Checking
        scope.launch {
            lastCheck = System.currentTimeMillis()
            _state.value = runCatching { fetchLatest() }.fold(
                onSuccess = { rel -> if (rel != null && isNewer(rel.version, currentVersion)) UpdateState.Available(rel) else UpdateState.UpToDate(System.currentTimeMillis()) },
                onFailure = { UpdateState.Failed(it.message ?: "Network error") },
            )
        }
    }

    /** Quiet check (app start / back to foreground / timer). Shows the popup for a new version. */
    fun backgroundCheck(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastCheck < MIN_GAP_MS) return
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.ReadyToInstall) return
        lastCheck = now
        scope.launch {
            val rel = runCatching { fetchLatest() }.getOrNull() ?: return@launch
            if (isNewer(rel.version, currentVersion)) {
                if (_state.value !is UpdateState.Downloading) _state.value = UpdateState.Available(rel)
                if (dismissedVersion != rel.version) _popup.value = rel
            } else if (_state.value is UpdateState.Idle) _state.value = UpdateState.UpToDate(now)
        }
    }

    /** "Later" only hides the popup until the app is opened again (owner rule 1.0.3). */
    fun dismissPopup() { dismissedVersion = _popup.value?.version; _popup.value = null }

    /**
     * Every time the app is opened (cold start or back from the background) the popup comes back
     * while the installed version is older than the latest release — until the user updates.
     */
    fun onAppOpened() {
        dismissedVersion = null
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.ReadyToInstall) return
        val known = (_state.value as? UpdateState.Available)?.release
        if (known != null && isNewer(known.version, currentVersion)) _popup.value = known
        backgroundCheck(force = true)
    }

    /** Downloads the APK (with progress) and opens Android's installer. */
    fun downloadAndInstall(context: Context, rel: Release) {
        val ctx = context.applicationContext
        val url = rel.apkUrl ?: run { openPage(ctx, rel.pageUrl); return }
        _popup.value = null
        downloadJob?.cancel()
        _state.value = UpdateState.Downloading(rel, 0f)
        downloadJob = scope.launch {
            try {
                val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                val out = File(dir, "NexaTube-${rel.version}.apk")
                val req = Request.Builder().url(url).header("User-Agent", "NexaTube/$currentVersion").build()
                InnerTube.http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
                    val body = r.body ?: throw java.io.IOException("empty")
                    val total = body.contentLength().takeIf { it > 0 } ?: rel.apkSize
                    out.outputStream().use { os ->
                        body.byteStream().use { ins ->
                            val buf = ByteArray(64 * 1024); var done = 0L; var lastPct = -1
                            while (true) {
                                ensureActive()
                                val n = ins.read(buf); if (n < 0) break
                                os.write(buf, 0, n); done += n
                                val pct = if (total > 0) (done * 100 / total).toInt() else 0
                                if (pct != lastPct) { lastPct = pct; _state.value = UpdateState.Downloading(rel, pct / 100f) }
                            }
                        }
                    }
                }
                _state.value = UpdateState.ReadyToInstall(rel, out)
                withContext(Dispatchers.Main) { install(ctx, out) }
            } catch (e: CancellationException) {
                _state.value = UpdateState.Available(rel)
            } catch (e: Exception) {
                _state.value = UpdateState.Failed(e.message ?: "Download failed")
            }
        }
    }

    fun install(context: Context, file: File) {
        val ctx = context.applicationContext
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            // Android asks once: "Allow NexaTube to install apps". The user comes back and taps Update again.
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun openPage(ctx: Context, url: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // ------------------------------------------------------------ What's New
    /** Returns the version whose notes should be shown now (first open after an update), once. */
    fun whatsNewToShow(context: Context): String? {
        val p = context.getSharedPreferences("nexatube_update", Context.MODE_PRIVATE)
        val seen = p.getString("seenVersion", null)
        p.edit().putString("seenVersion", currentVersion).apply()
        // Fresh install: nothing to announce. Updated: show this version's notes.
        return if (seen != null && seen != currentVersion) currentVersion else null
    }
}
