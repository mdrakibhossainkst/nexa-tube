package com.nexa.tube.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.nexa.tube.BuildConfig
import com.nexa.tube.data.InnerTube
import com.nexa.tube.util.tr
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
    /** 1.0.6: our own website answers with the latest version (no GitHub API rate limit). */
    const val SITE_API = "https://nexatube.pages.dev/api/latest"
    /** Fallback 2: GitHub's public "latest release" page redirect (not the rate-limited API). */
    const val GH_LATEST = "https://github.com/mdrakibhossainkst/nexa-tube/releases/latest"
    const val GH_DOWNLOAD = "https://github.com/mdrakibhossainkst/nexa-tube/releases/download"
    /** Fallback 3 (old route): GitHub API, 60 requests per hour per IP — shared mobile IPs often get 403. */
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
    @Volatile private var lastQuietOk = false
    private var dismissedVersion: String? = null
    private var downloadJob: Job? = null
    private var quietJob: Job? = null
    private var netWatch: Job? = null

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

    private val VERSION_RE = Regex("""^\d+(\.\d+){1,3}$""")
    private fun cleanVersion(v: String?): String? = v?.trim()?.removePrefix("v")?.takeIf { VERSION_RE.matches(it) }
    fun githubApkUrl(version: String, name: String = "NexaTube-$version.apk") = "$GH_DOWNLOAD/v$version/$name"
    private fun pageFor(version: String) = "https://github.com/mdrakibhossainkst/nexa-tube/releases/tag/v$version"

    /** Result of one source: a release, or "nothing published yet". */
    sealed class Found { data class Rel(val release: Release) : Found(); object NoRelease : Found() }

    /** (a) nexatube.pages.dev/api/latest → {released, version, date, name, size, apk_url, notes, page, files{…}}. */
    fun parseSite(json: String): Found {
        val o = JSONObject(json)
        if (o.has("released") && !o.optBoolean("released", true)) return Found.NoRelease
        val v = cleanVersion(o.optString("version")) ?: throw java.io.IOException("bad version")
        val name = o.optString("name").takeIf { it.endsWith(".apk", true) } ?: "NexaTube-$v.apk"
        val apk = o.optString("apk_url").takeIf { it.startsWith("https://") } ?: githubApkUrl(v, name)
        val notes = if (o.isNull("notes")) "" else o.optString("notes").trim()
        val page = o.optString("page").takeIf { it.startsWith("https://") } ?: pageFor(v)
        return Found.Rel(Release(v, notes, apk, o.optLong("size", 0L).coerceAtLeast(0L), page))
    }

    /** (b) Location header of github.com/…/releases/latest → …/releases/tag/v1.2.3. */
    fun parseGithubLocation(location: String?): Found {
        val loc = location ?: throw java.io.IOException("no redirect")
        val tag = Regex("""/releases/tag/([^/?#]+)""").find(loc)?.groupValues?.get(1)
            ?: return if (loc.trimEnd('/').endsWith("/releases")) Found.NoRelease else throw java.io.IOException("bad redirect")
        val v = cleanVersion(java.net.URLDecoder.decode(tag, "UTF-8")) ?: throw java.io.IOException("bad tag")
        return Found.Rel(Release(v, "", githubApkUrl(v), 0L, pageFor(v)))
    }

    /** (c) GitHub API JSON (old route). */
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

    /** An HTTP answer that is not a success (403 rate limit, 5xx …). */
    class HttpFail(val code: Int) : java.io.IOException("HTTP $code")

    private fun ua() = "NexaTube/$currentVersion (Android)"
    private val noRedirect by lazy { InnerTube.http.newBuilder().followRedirects(false).followSslRedirects(false).build() }

    private fun fromSite(): Found {
        val req = Request.Builder().url(SITE_API).header("Accept", "application/json").header("User-Agent", ua())
            .header("Cache-Control", "no-cache").build()
        InnerTube.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw HttpFail(r.code)
            return parseSite(r.body?.string().orEmpty())
        }
    }

    private fun fromGithubRedirect(): Found {
        val req = Request.Builder().url(GH_LATEST).head().header("User-Agent", ua()).build()
        noRedirect.newCall(req).execute().use { r ->
            if (r.code == 404) return Found.NoRelease
            if (r.code !in 300..399) throw HttpFail(r.code)
            return parseGithubLocation(r.header("Location"))
        }
    }

    private fun fromGithubApi(): Found {
        val req = Request.Builder().url(API).header("Accept", "application/vnd.github+json").header("User-Agent", ua()).build()
        InnerTube.http.newCall(req).execute().use { r ->
            if (r.code == 404) return Found.NoRelease // nothing published yet
            if (!r.isSuccessful) throw HttpFail(r.code)
            return parseRelease(r.body?.string().orEmpty())?.let { Found.Rel(it) } ?: Found.NoRelease
        }
    }

    /**
     * Asks the three sources in order (website → GitHub page redirect → GitHub API), each with one
     * retry. The first answer wins. If all fail, the most useful error is thrown.
     */
    private suspend fun fetchLatest(): Release? {
        var firstErr: Throwable? = null
        for (src in listOf(::fromSite, ::fromGithubRedirect, ::fromGithubApi)) {
            for (attempt in 0..1) {
                try {
                    return when (val f = src()) { is Found.Rel -> f.release; Found.NoRelease -> null }
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    if (firstErr == null || (firstErr !is HttpFail && e is HttpFail)) firstErr = e
                    if (attempt == 0) delay(1200)
                }
            }
        }
        throw firstErr ?: java.io.IOException("update check failed")
    }

    /** Real reason for the Settings card; "No internet" only when the phone really has no working network. */
    fun failureMessage(e: Throwable): String = when {
        !com.nexa.tube.util.Net.validated() -> tr("ইন্টারনেট সংযোগ নেই — সংযোগ ফিরলে নিজে থেকেই আবার দেখবে", "No internet — it will check again by itself when you're back online")
        e is HttpFail && (e.code == 403 || e.code == 429 || e.code >= 500) ->
            tr("আপডেট সার্ভার এখন ব্যস্ত (HTTP ${e.code}) — এক মিনিট পরে আবার চেষ্টা করুন", "Update server busy (HTTP ${e.code}) — try again in a minute")
        e is HttpFail -> tr("আপডেট সার্ভার উত্তর দেয়নি (HTTP ${e.code}) — একটু পরে আবার চেষ্টা করুন", "Update server didn't answer (HTTP ${e.code}) — try again shortly")
        com.nexa.tube.util.Net.isNetworkError(e) -> tr("আপডেট সার্ভারে পৌঁছানো যায়নি (${e.javaClass.simpleName}) — আবার চেষ্টা করুন", "Couldn't reach the update server (${e.javaClass.simpleName}) — try again")
        else -> tr("আপডেটের তথ্য পড়া যায়নি (${e.message ?: e.javaClass.simpleName}) — আবার চেষ্টা করুন", "Couldn't read the update info (${e.message ?: e.javaClass.simpleName}) — try again")
    }

    /** Manual check from Settings. */
    fun check() {
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading) return
        _state.value = UpdateState.Checking
        scope.launch {
            lastCheck = System.currentTimeMillis()
            _state.value = try {
                val rel = fetchLatest()
                lastQuietOk = true
                if (rel != null && isNewer(rel.version, currentVersion)) UpdateState.Available(rel) else UpdateState.UpToDate(System.currentTimeMillis())
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                UpdateState.Failed(failureMessage(e))
            }
        }
    }

    /**
     * Quiet check (app open / back to foreground / timer). Shows the popup for a new version.
     * 1.0.6: retries with backoff (now, +5 s, +15 s, +40 s) and again as soon as the network comes back,
     * so the popup reliably appears on every open while an update exists.
     */
    fun backgroundCheck(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastCheck < MIN_GAP_MS && lastQuietOk) return
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.ReadyToInstall) return
        if (quietJob?.isActive == true) return
        lastCheck = now
        watchNetwork()
        quietJob = scope.launch {
            val waits = longArrayOf(0, 5_000, 15_000, 40_000)
            for (w in waits) {
                if (w > 0) delay(w)
                val rel = try { fetchLatest() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    lastQuietOk = false
                    android.util.Log.w("NexaTube", "update check failed: ${e.javaClass.simpleName}: ${e.message}")
                    continue
                }
                lastQuietOk = true
                if (rel != null && isNewer(rel.version, currentVersion)) {
                    if (_state.value !is UpdateState.Downloading && _state.value !is UpdateState.ReadyToInstall) _state.value = UpdateState.Available(rel)
                    if (dismissedVersion != rel.version) _popup.value = rel
                } else if (_state.value is UpdateState.Idle || _state.value is UpdateState.Failed) _state.value = UpdateState.UpToDate(System.currentTimeMillis())
                return@launch
            }
        }
    }

    /** When the phone gets its network back after a failed quiet check, check again at once. */
    private fun watchNetwork() {
        if (netWatch?.isActive == true) return
        netWatch = scope.launch {
            var was = com.nexa.tube.util.Net.online.value
            com.nexa.tube.util.Net.online.collect { on ->
                if (on && !was && !lastQuietOk) { delay(1500); backgroundCheck(force = true) }
                was = on
            }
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
                _state.value = UpdateState.Failed(if (!com.nexa.tube.util.Net.validated()) failureMessage(e) else tr("আপডেট ডাউনলোড হয়নি (${e.message ?: e.javaClass.simpleName}) — আবার 'আপডেট করুন' চাপুন", "Update download failed (${e.message ?: e.javaClass.simpleName}) — tap Update again"))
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
