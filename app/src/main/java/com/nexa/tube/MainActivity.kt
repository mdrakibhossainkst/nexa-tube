package com.nexa.tube

import android.view.WindowManager

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.nexa.tube.ui.components.GlassIconButton
import androidx.compose.ui.draw.drawWithContent
import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.nexa.tube.data.InnerTube
import com.nexa.tube.data.VideoItem
import com.nexa.tube.player.PlayerController
import com.nexa.tube.ui.Nav
import com.nexa.tube.ui.Screen
import com.nexa.tube.ui.components.*
import com.nexa.tube.ui.screens.*
import com.nexa.tube.ui.theme.LocalGlass
import com.nexa.tube.ui.theme.NexaTheme
import com.nexa.tube.util.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

class MainActivity : FragmentActivity() {
    private var inPip by mutableStateOf(false)
    private var fsOn by mutableStateOf(false)
    // Portrait fullscreen (drag down from the watch-page title): bars hidden, portrait held.
    private var portraitOn by mutableStateOf(false)
    private var portraitLocked = false
    private var locked by mutableStateOf(false)
    private var lastBackground = 0L
    // Deep-link/share target held until the cold-start splash has fully gone,
    // so its video never shows or sounds over the splash (owner report).
    private var pendingLink: com.nexa.tube.util.YouTubeLinks.Target? = null
    private var pendingLinkFromStart = false

    override fun onCreate(savedInstanceState: Bundle?) {
        com.nexa.tube.security.TamperGuard.verify(this)
        // 2.2.5 report 26: a TV is fixed landscape — adopt it from the first frame
        // instead of starting portrait and fighting the system configuration.
        if (isTv()) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        PlayerController.init(this)
        startKeepScreenOn()
        com.nexa.tube.ui.components.YouTubeImport.init(this)
        locked = NexaApp.settings.value.appLock && NexaApp.settings.value.pinHash != null
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        if (Build.VERSION.SDK_INT < 29 && ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 8)
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (fsOn) { setFullscreen(false); return }
                // Portrait fullscreen is left through the player's own BackHandler (it animates
                // the stage back); this only runs if that handler is not composed.
                if (portraitOn) { setPortraitFullscreen(false); return }
                if (!Nav.back()) { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
            }
        })
        com.nexa.tube.ui.SplashGate.reset()
        handleIntent(intent)
        // Release a held deep link once the splash is completely gone (and the
        // app lock, if any, is open). Home still preloads under the splash.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                snapshotFlow { com.nexa.tube.ui.SplashGate.finished.value && !locked }.first { it }
                pendingLink?.let { target ->
                    pendingLink = null
                    android.util.Log.i("NexaLink", "splash finished, opening held link")
                    openLinkTarget(target, pendingLinkFromStart)
                }
            }
        }
        setContent {
            val s by NexaApp.settings.state.collectAsState()
            val dark = com.nexa.tube.ui.theme.isAppDark(s.themeMode)
            androidx.compose.runtime.SideEffect {
                // Status / navigation bar icons follow the app's own theme, not only the phone's.
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark
                }
            }
            NexaTheme(s.themeMode, s.palette) {
                Box(Modifier.fillMaxSize()) {
                    key(s.language) {
                        when {
                            locked -> LockScreen(this@MainActivity) { locked = false }
                            inPip -> PipContent()
                            else -> Root(fsOn, portraitOn, ::setFullscreen, ::setPortraitFullscreen, ::enterPip)
                        }
                    }
                    // 2.1.7 splash: app logo + Nexa Software Hub logo + "A product of Nexa Software Hub".
                    if (!inPip) com.nexa.tube.ui.SplashOverlay(dark)
                    // 3.0.3: one-time prompt — youtube.com belongs to Google, so
                    // Android needs the phone owner's one-time approval before
                    // YouTube links can open here. Ask once after the splash;
                    // "Later" (or opening the setting) never asks again. The
                    // Settings button stays for anyone who changes their mind.
                    val splashDone = com.nexa.tube.ui.SplashGate.finished.value
                    var linkPromptTick by remember { mutableIntStateOf(0) }
                    DisposableEffect(Unit) {
                        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) linkPromptTick++
                        }
                        lifecycle.addObserver(observer)
                        onDispose { lifecycle.removeObserver(observer) }
                    }
                    val linkPrefs = remember { getSharedPreferences("nexatube_links", MODE_PRIVATE) }
                    var linkPromptDone by remember { mutableStateOf(linkPrefs.getBoolean("yt_link_prompt_done", false)) }
                    val linkState = remember(linkPromptTick, splashDone) {
                        com.nexa.tube.util.YouTubeLinkSettings.state(this@MainActivity)
                    }
                    if (splashDone && !locked && !inPip && !linkPromptDone &&
                        (linkState == com.nexa.tube.util.YouTubeLinkSettings.State.OFF ||
                            linkState == com.nexa.tube.util.YouTubeLinkSettings.State.PARTLY_ON)
                    ) {
                        AlertDialog(
                            onDismissRequest = {
                                linkPrefs.edit().putBoolean("yt_link_prompt_done", true).apply()
                                linkPromptDone = true
                            },
                            title = { Text(com.nexa.tube.util.tr("YouTube লিংক NexaTube-এ খুলুন", "Open YouTube links in NexaTube")) },
                            text = {
                                Text(com.nexa.tube.util.tr(
                                    "কেউ YouTube ভিডিওর লিংক পাঠালে সেটা NexaTube-এই খুলতে ফোন থেকে একবার অনুমতি লাগবে। নিচের বাটনে চাপ দিয়ে youtube.com ও youtu.be চালু করে দিন — তারপর থেকে লিংক সরাসরি NexaTube-এ খুলবে।",
                                    "To open shared YouTube links in NexaTube, your phone needs your one-time permission. Tap below and turn on youtube.com and youtu.be — after that, links open straight in NexaTube."
                                ))
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    linkPrefs.edit().putBoolean("yt_link_prompt_done", true).apply()
                                    linkPromptDone = true
                                    com.nexa.tube.util.YouTubeLinkSettings.open(this@MainActivity)
                                }) { Text(com.nexa.tube.util.tr("অনুমতি দিন", "Allow")) }
                            },
                            dismissButton = {
                                TextButton(onClick = {
                                    linkPrefs.edit().putBoolean("yt_link_prompt_done", true).apply()
                                    linkPromptDone = true
                                }) { Text(com.nexa.tube.util.tr("পরে", "Later")) }
                            },
                        )
                    }
                }
            }
        }
    }

    /**
     * 1.0.4 owner rule: while a VIDEO or a SHORT plays inside the app, the screen never turns off by
     * itself (only when he switches it off). Audio only / Music: the phone's normal screen timeout.
     * Outside the app the flag has no effect (it belongs to this window), so the normal timeout applies.
     */
    private var keepOn = false
    private val keepScope = kotlinx.coroutines.MainScope()
    private fun syncKeepScreenOn() {
        val n = PlayerController.now.value
        val want = n != null && !n.audioOnly && n.error == null && PlayerController.player.isPlaying
        if (want == keepOn) return
        keepOn = want
        if (want) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    private val keepListener = object : androidx.media3.common.Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) { syncKeepScreenOn(); refreshPipParams() }
    }
    /** 2.2.0 PiP fix: auto-enter params must be refreshed when playback starts/changes,
     *  not only onResume — otherwise Android 12+ still holds autoEnter=false from before
     *  the video started and leaving the app makes the video disappear instead of PiP. */
    fun refreshPipParams() {
        if (Build.VERSION.SDK_INT >= 26) runCatching { setPictureInPictureParams(pipParams()!!) }
    }
    private fun startKeepScreenOn() {
        PlayerController.player.addListener(keepListener)
        keepScope.launch { PlayerController.now.collect { syncKeepScreenOn(); refreshPipParams() } }
    }

    override fun onDestroy() {
        keepScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        runCatching { PlayerController.player.removeListener(keepListener) }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        i ?: return
        // Used by the CI emulator test to take the same screenshots in light and dark mode.
        i.getStringExtra("nexaTheme")?.let { t ->
            runCatching { com.nexa.tube.data.ThemeMode.valueOf(t) }.getOrNull()?.let { m -> NexaApp.settings.update { it.copy(themeMode = m) } }
        }
        // Automated check (CI emulator): download one video as MP3 to prove the on-phone MP3 path.
        i.getStringExtra("nexaTestMp3")?.takeIf { Regex("[A-Za-z0-9_-]{11}").matches(it) }?.let { id ->
            com.nexa.tube.download.Downloads.enqueue(id, "NexaTube MP3 check $id", "NexaTube", "", true, com.nexa.tube.download.Downloads.AUDIO_MP3)
        }
        i.getStringExtra("nexaTestDownload")?.let { Regex("([A-Za-z0-9_-]{11}):(\\d{3,4})").matchEntire(it) }?.let { m ->
            val (id, h) = m.destructured
            com.nexa.tube.download.Downloads.enqueue(id, "NexaTube DL check $id $h", "NexaTube", "", false, h.toInt())
        }
        i.getStringExtra("nexaTestMp3File")?.takeIf { Regex("[A-Za-z0-9_.-]{1,64}").matches(it) && !it.contains("..") }?.let {
            com.nexa.tube.download.Downloads.selfTestMp3(it)
        }
        i.getStringExtra("nexaLang")?.let { l -> if (l == "bn" || l == "en") NexaApp.settings.update { it.copy(language = l) } }
        i.getStringExtra("nexaTab")?.let { t ->
            when (t) { "subs" -> Nav.go(Screen.Subscriptions); "library" -> Nav.go(Screen.Library); "music" -> Nav.go(Screen.Music); "home" -> Nav.go(Screen.Home); "shorts" -> Nav.go(Screen.Shorts) }
        }
        if (i.getBooleanExtra("openPlayer", false) && PlayerController.now.value != null) Nav.playerExpanded.value = true
        // 2.1.7: tapped the update notification — bring the update popup up at once.
        if (i.getBooleanExtra("openUpdate", false)) com.nexa.tube.update.Updater.onAppOpened()
        // 2.1.7 CI emulator proof: update popup / download-progress screenshots.
        if (i.getBooleanExtra("nexaTestUpdatePopup", false)) window.decorView.postDelayed({ com.nexa.tube.update.Updater.testShowPopup() }, 2200)
        if (i.getBooleanExtra("nexaTestUpdateProgress", false)) window.decorView.postDelayed({ com.nexa.tube.update.Updater.testShowProgress() }, 2200)
        if (i.getBooleanExtra("openDownloads", false)) Nav.go(Screen.Downloads)
        if (i.getBooleanExtra("openQueue", false) && PlayerController.now.value != null) { Nav.playerExpanded.value = true; Nav.queueRequest.value = true }
        if (i.getBooleanExtra("openComments", false) && PlayerController.now.value != null) { Nav.playerExpanded.value = true; Nav.commentsRequest.value = true }
        if (i.getBooleanExtra("openSettings", false)) Nav.go(Screen.Settings)
        // 1.0.11 CI emulator checks: open a channel page (tabs / playlists) and the download quality sheet.
        i.getStringExtra("openChannel")?.takeIf { Regex("UC[A-Za-z0-9_-]{22}").matches(it) }?.let { Nav.go(Screen.Channel(it, "")) }
        i.getStringExtra("openDownloadSheet")?.takeIf { Regex("[A-Za-z0-9_-]{11}").matches(it) }?.let { vid ->
            Nav.playerExpanded.value = false; Nav.menuDownload.value = true; Nav.menuFor.value = VideoItem(id = vid, title = "NexaTube download sheet check", channel = "NexaTube")
        }
        // 1.0.7 CI emulator checks: the Google sign-in window (diagnostics in logcat, optional header-echo page /
        // forced identity) and the comment write box with the keyboard (posting itself still needs a real sign-in).
        i.getStringExtra("nexaSignInProbe")?.let { probe ->
            val yt = com.nexa.tube.ui.components.YouTubeImport
            yt.open.value = false
            yt.testDiag.value = true
            yt.testUrl.value = when (probe) { "headers" -> "https://httpbin.org/headers"; "headers2" -> "https://postman-echo.com/headers"; else -> null }
            yt.testIdent.value = when (i.getStringExtra("nexaSignInMode")) { "chrome" -> com.nexa.tube.ui.components.YouTubeImport.Ident.CHROME; "webview" -> com.nexa.tube.ui.components.YouTubeImport.Ident.WEBVIEW; else -> null }
            Nav.go(Screen.Library)
            yt.addMode.value = false
            window.decorView.postDelayed({ yt.open.value = true }, 400)
        }
        if (i.getBooleanExtra("nexaTestComposer", false)) com.nexa.tube.ui.screens.CommentsUi.forceComposer.value = true
        // 2.1.0 CI checks: short sleep timer (seconds) so the smoke test can watch playback stop.
        i.getStringExtra("nexaTestSleepSeconds")?.toIntOrNull()?.takeIf { it in 1..120 }?.let { PlayerController.sleepTimerSeconds(it) }
        val text = when (i.action) {
            Intent.ACTION_VIEW -> i.dataString
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        val target = com.nexa.tube.util.YouTubeLinks.parse(text)
        if (target == null) {
            android.util.Log.i("NexaLink", "unroutable link, staying on Home")
            return
        }
        // 2.0.0 test hook (smoke test only): reopen a video from the start instead of resuming.
        val fromStart = i.getBooleanExtra("nexaTestFromStart", false)
        if (com.nexa.tube.ui.SplashGate.finished.value && !locked) {
            openLinkTarget(target, fromStart)
        } else {
            // Cold start (or lock screen): hold it — no player, no sound —
            // until the splash has completely finished.
            android.util.Log.i("NexaLink", "holding link until splash finishes: $target")
            pendingLink = target
            pendingLinkFromStart = fromStart
        }
    }

    private fun openLinkTarget(target: com.nexa.tube.util.YouTubeLinks.Target, fromStart: Boolean) {
        when (target) {
            is com.nexa.tube.util.YouTubeLinks.Target.Video -> {
                android.util.Log.i("NexaLink", "video ${target.id} short=${target.isShort} music=${target.isMusic} startMs=${target.startMs}")
                val v = VideoItem(id = target.id, title = "", isShort = target.isShort, isMusic = target.isMusic)
                PlayerController.play(
                    v,
                    audio = if (target.isMusic) true else null,
                    fromStart = fromStart,
                    startMs = target.startMs.takeIf { it > 0 },
                )
                Nav.playerExpanded.value = true
            }
            is com.nexa.tube.util.YouTubeLinks.Target.Playlist -> {
                android.util.Log.i("NexaLink", "playlist ${target.id}")
                Nav.go(Screen.YtPlaylist(target.id, tr("প্লেলিস্ট", "Playlist")))
            }
            is com.nexa.tube.util.YouTubeLinks.Target.Channel -> {
                android.util.Log.i("NexaLink", "channel ${target.id}")
                Nav.go(Screen.Channel(target.id, ""))
            }
        }
    }

    fun setFullscreen(on: Boolean) {
        fsOn = on
        // Landscape fullscreen takes over from portrait fullscreen (bars stay hidden).
        if (on) { portraitOn = false; portraitLocked = false }
        requestedOrientation = when {
            on -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            isTv() -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        // 1.0.11 item 1: true edge-to-edge fullscreen. The picture also draws into the camera cutout
        // area (SHORT_EDGES / ALWAYS) and the fullscreen container takes no system-bar or cutout insets,
        // so there is no black gap on any side (only the video's own aspect letterbox remains).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            // (same mode enableEdgeToEdge() uses, so the normal portrait layout is unchanged when leaving fullscreen)
            lp.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (on) { c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; c.hide(WindowInsetsCompat.Type.systemBars()) }
        else c.show(WindowInsetsCompat.Type.systemBars())
        android.util.Log.i("NexaGesture", "fullscreen=$on")
    }

    /**
     * Portrait fullscreen from the watch page (drag down on the title, like the official
     * YouTube app): the video stage fills the portrait screen, so the system bars hide and the
     * orientation is held in portrait while it lasts. The lock is only taken when the phone is
     * already portrait, so a title drag in landscape never rotates the screen.
     */
    fun setPortraitFullscreen(on: Boolean) {
        if (isTv()) return // 2.2.6 report 27: TV is fixed landscape, never portrait
        portraitOn = on
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            if (!isTv() && resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                portraitLocked = true
            }
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            if (portraitLocked) {
                requestedOrientation = if (isTv()) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                portraitLocked = false
            }
            if (!fsOn) c.show(WindowInsetsCompat.Type.systemBars())
        }
        android.util.Log.i("NexaGesture", "portraitFullscreen=$on")
    }

    private fun pipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < 26) return null
        val vs = PlayerController.player.videoSize
        val aspect = if (vs.width > 0 && vs.height > 0) {
            val r = vs.width.toFloat() / vs.height
            when { r > 2.39f -> Rational(239, 100); r < 0.42f -> Rational(42, 100); else -> Rational(vs.width, vs.height) }
        } else Rational(16, 9)
        val b = PictureInPictureParams.Builder().setAspectRatio(aspect)
        // Source rect = whole window: seamless shrink into PiP, user can then resize/move it.
        runCatching { b.setSourceRectHint(android.graphics.Rect(0, 0, window.decorView.width, window.decorView.height)) }
        if (Build.VERSION.SDK_INT >= 31) {
            val now = PlayerController.now.value
            b.setAutoEnterEnabled(!isTv() && NexaApp.settings.value.autoPip && now != null && !now.audioOnly && PlayerController.player.isPlaying)
            b.setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

    private fun isTv(): Boolean {
        val ui = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK
        return ui == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION || packageManager.hasSystemFeature("android.software.leanback")
    }
    fun enterPip() {
        // 2.2.1 report 21: TVs often lack PiP (or PiP vanishes on Home) — use the
        // small overlay bubble there; ask for overlay permission if not granted.
        if (isTv() || !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            if (com.nexa.tube.player.OverlayBubbleService.canDraw(this)) {
                com.nexa.tube.player.OverlayBubbleService.start(this)
                moveTaskToBack(true)
            } else {
                Nav.toast.value = tr("ছোট জানালার জন্য অন্য অ্যাপের ওপরে দেখানোর অনুমতি দিন", "Allow display over other apps for the small window")
                runCatching { startActivity(com.nexa.tube.player.OverlayBubbleService.permissionIntent(this)) }
            }
            return
        }
        if (Build.VERSION.SDK_INT >= 26) runCatching { enterPictureInPictureMode(pipParams()!!) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val now = PlayerController.now.value
        // 2.2.3 report 24: music/audio on TV (often degoogled, no notification panel)
        // also gets the floating bubble on exit, not only video.
        if (Build.VERSION.SDK_INT >= 26 && NexaApp.settings.value.autoPip && now != null && PlayerController.player.isPlaying &&
            (!now.audioOnly || isTv() || !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE))) enterPip()
    }

    override fun onStart() {
        super.onStart()
        PlayerController.uiVisible = true
        // Owner rule (1.0.3): the update popup shows on EVERY app open until the latest version is installed.
        com.nexa.tube.update.Updater.onAppOpened()
    }

    override fun onResume() {
        super.onResume()
        com.nexa.tube.player.OverlayBubbleService.stop(this)
        if (Build.VERSION.SDK_INT >= 26) runCatching { setPictureInPictureParams(pipParams()!!) }
        val s = NexaApp.settings.value
        if (s.appLock && s.pinHash != null && lastBackground > 0 && System.currentTimeMillis() - lastBackground > 30_000) locked = true
        // Update check when the app comes back (at most every 10 min) and every 45 min while open.
        com.nexa.tube.update.Updater.backgroundCheck()
        keepScope.launch { runCatching { com.nexa.tube.stats.ProblemReport.checkSolved(this@MainActivity) } }
        keepScope.launch { runCatching { com.nexa.tube.stats.Announcements.check(this@MainActivity, force = true) } }
        // Signed in with Google once: new YouTube subscriptions come in by themselves (max every 12 h).
        com.nexa.tube.ui.components.YouTubeImport.autoSync(this)
        updateTimer?.cancel()
        updateTimer = kotlinx.coroutines.MainScope().launch {
            while (true) { delay(com.nexa.tube.update.Updater.RECHECK_MS); com.nexa.tube.update.Updater.backgroundCheck(force = true) }
        }
    }
    private var updateTimer: kotlinx.coroutines.Job? = null

    override fun onPause() {
        super.onPause()
        if (Build.VERSION.SDK_INT >= 26) runCatching { setPictureInPictureParams(pipParams()!!) }
    }

    override fun onStop() {
        super.onStop()
        PlayerController.uiVisible = false
        updateTimer?.cancel(); updateTimer = null
        lastBackground = System.currentTimeMillis()
        // Background play turned off: pause when the app leaves the screen (PiP is still "on screen").
        if (!NexaApp.settings.value.backgroundPlay && !inPip && !com.nexa.tube.player.OverlayBubbleService.canDraw(this)) PlayerController.player.pause()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) {
            PlayerController.stop() // PiP X pressed: close for good, never reopen big
        }
        // Tapping the small PiP video brings the app back: that same video opens
        // big (YouTube-like), it does not stay a mini player. No splash either —
        // SplashGate keeps it cold-start only.
        if (!isInPictureInPictureMode && lifecycle.currentState != Lifecycle.State.CREATED &&
            PlayerController.now.value != null) {
            Nav.miniOpen()
        }
    }
}

@Composable
private fun PipContent() {
    Box(Modifier.fillMaxSize().background(Color.Black)) { VideoSurface(Modifier.fillMaxSize()) }
}

private data class Tab(val screen: Screen, val icon: ImageVector, val outlined: ImageVector, val label: () -> String)

@Composable
private fun Root(fullscreen: Boolean, portraitFullscreen: Boolean, setFullscreen: (Boolean) -> Unit, setPortraitFullscreen: (Boolean) -> Unit, enterPip: () -> Unit) {
    val kidsOn = NexaApp.settings.state.collectAsState().value.kidsMode
    // 2.1.0 Design A Crystal Clear: floating glass capsule (Home, Shorts, Music, Subs, Library)
    // + a separate round glass search button, exactly as in the approved samples.
    val tabs = listOf(
        Tab(Screen.Home, Icons.Filled.Home, Icons.Outlined.Home) { tr("হোম", "Home") },
        Tab(Screen.Shorts, Icons.Filled.Bolt, Icons.Outlined.Bolt) { tr("শর্টস", "Shorts") },
        Tab(Screen.Music, Icons.Filled.MusicNote, Icons.Outlined.MusicNote) { tr("মিউজিক", "Music") },
        Tab(Screen.Subscriptions, Icons.Filled.Subscriptions, Icons.Outlined.Subscriptions) { tr("সাবস্ক্রিপশন", "Subs") },
        Tab(Screen.Library, Icons.Filled.VideoLibrary, Icons.Outlined.VideoLibrary) { tr("লাইব্রেরি", "Library") },
    ).filter { !(it.screen == Screen.Subscriptions && kidsOn) }
    val current = Nav.current
    val expanded by Nav.playerExpanded
    // 1.0.11 hotfix: once the player is small (mini player), never stay in fullscreen/landscape, so a tap on
    // the mini player always opens the normal full player.
    LaunchedEffect(expanded) { if (!expanded) { if (fullscreen) setFullscreen(false); if (portraitFullscreen) setPortraitFullscreen(false) } }
    val now by PlayerController.now.collectAsState()
    val snack = remember { SnackbarHostState() }
    val toast by Nav.toast
    LaunchedEffect(toast) { toast?.let { snack.showSnackbar(it); Nav.toast.value = null } }
    val g = LocalGlass.current
    val isShorts = current is Screen.Shorts
    val showTopBar = current is Screen.Home || current is Screen.Subscriptions
    val hazeState = remember { dev.chrisbanes.haze.HazeState() }

    // 2.1.9 air-mouse / TV-remote navigation: nothing holds key focus when the
    // app opens, so the first D-pad press used to do nothing on the main page.
    // Catch that first press here and move focus into the page; after that
    // Compose's own spatial (2-D) focus search walks the cards, chips and tabs,
    // and OK/Enter activates the focused item (clickable handles it).
    val focusManager = LocalFocusManager.current
    var anyFocus by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalHaze provides hazeState) {
    Box(
        Modifier.fillMaxSize().focusGroup()
            .onFocusChanged { anyFocus = it.hasFocus }
            .onPreviewKeyEvent { e ->
                val navKey = e.key == Key.DirectionUp || e.key == Key.DirectionDown ||
                    e.key == Key.DirectionLeft || e.key == Key.DirectionRight ||
                    e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                if (navKey && e.type == KeyEventType.KeyDown && !anyFocus) {
                    focusManager.moveFocus(FocusDirection.Down)
                    true
                } else false
            },
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = { if (showTopBar) GlassTopBar(home = current is Screen.Home && !kidsOn) },
            bottomBar = {},
            snackbarHost = { SnackbarHost(snack) { d -> GlassSnackbar(d.visuals.message) } },
        ) { scaffoldPad ->
            // The floating capsule + search button overlay the page; reserve room so the last row
            // can always scroll clear of them.
            val pad = PaddingValues(top = scaffoldPad.calculateTopPadding(), bottom = scaffoldPad.calculateBottomPadding() + 104.dp)
            Box(Modifier.fillMaxSize()) {
                GlassBackground {
                    AnimatedContent(targetState = current, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { scr ->
                        when (scr) {
                            Screen.Home -> HomeScreen(pad)
                            Screen.Shorts -> ShortsScreen(pad)
                            Screen.Music -> MusicScreen(pad)
                            Screen.Library -> LibraryScreen(pad)
                            Screen.Search -> SearchScreen(pad)
                            is Screen.Channel -> ChannelScreen(scr.id, scr.name, pad)
                            is Screen.Playlist -> PlaylistScreen(scr.id, pad)
                            is Screen.YtPlaylist -> YtPlaylistScreen(scr.id, scr.title, pad)
                            Screen.History -> HistoryScreen(pad)
                            Screen.Favorites -> FavoritesScreen(pad)
                            Screen.WatchLater -> WatchLaterScreen(pad)
                            Screen.Subscriptions -> SubscriptionsScreen(pad)
                            Screen.Downloads -> DownloadsScreen(pad)
                            Screen.Settings -> SettingsScreen(pad)
                            Screen.ReportProblem -> ReportProblemScreen(pad)
                            Screen.About -> AboutScreen(pad)
                            Screen.Equalizer -> EqualizerScreen(pad)
                        }
                    }
                }
            }
        }
        // Design A floating capsule tab bar + separate round glass search button.
        if (!expanded) {
            val cs = MaterialTheme.colorScheme
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                    .padding(start = 14.dp, end = 14.dp, bottom = 5.dp), // 2.2.6 report 27: sit close to the bottom edge
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.weight(1f).height(NAV_BAR_HEIGHT)
                        .liquidGlass(RoundedCornerShape(50), tint = if (isShorts) Color(0xFF17171F).copy(alpha = 0.66f) else g.barTint, elevation = 16.dp)
                        .consumeAllTouches().padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    tabs.forEach { t ->
                        val sel = Nav.stack.isEmpty() && Nav.tab.value == t.screen
                        val fg = when {
                            sel -> com.nexa.tube.ui.theme.YtRed
                            isShorts -> Color.White.copy(alpha = 0.82f)
                            else -> cs.onBackground.copy(alpha = 0.82f)
                        }
                        Column(
                            Modifier.weight(1f).fillMaxHeight().padding(vertical = 5.dp)
                                .then(if (sel) Modifier.clip(RoundedCornerShape(50)).background(g.selGrad) else Modifier)
                                .focusProperties { up = com.nexa.tube.ui.RemoteFocus.homeContent }.remoteFocus(RoundedCornerShape(50)).clickable { Nav.tabTapped(t.screen) }.semantics { contentDescription = t.label() },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(if (sel) t.icon else t.outlined, null, Modifier.size(22.dp), tint = fg)
                            Text(t.label(), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                fontSize = 10.sp, lineHeight = 12.sp, color = fg,
                                fontWeight = if (sel) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Medium)
                        }
                    }
                }
                Box(
                    Modifier.size(NAV_BAR_HEIGHT)
                        .liquidGlass(CircleShape, tint = if (isShorts) Color(0xFF17171F).copy(alpha = 0.66f) else g.barTint, elevation = 16.dp)
                        .focusProperties { up = com.nexa.tube.ui.RemoteFocus.homeContent }.remoteFocus(CircleShape).clickable { SearchCache.music = false; Nav.go(Screen.Search) }
                        .semantics { contentDescription = tr("খুঁজুন", "Search") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Search, null, Modifier.size(26.dp),
                        tint = if (isShorts) Color.White else cs.onBackground)
                }
            }
        }
        // Floating mini popup: a small video-only window above the capsule bar.
        AnimatedVisibility(now != null && !isShorts && !expanded, enter = fadeIn() + scaleIn(initialScale = 0.85f), exit = fadeOut() + scaleOut(targetScale = 0.85f),
            modifier = Modifier.align(Alignment.BottomEnd)) {
            CompositionLocalProvider(LocalHaze provides null) { FloatingMiniPlayer() }
        }
        AnimatedVisibility(expanded && now != null, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            CompositionLocalProvider(LocalHaze provides null) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    PlayerScreen(fullscreen, portraitFullscreen, setFullscreen, setPortraitFullscreen, enterPip)
                }
            }
        }
        CompositionLocalProvider(LocalHaze provides null) {
            // 1.0.7: comments sheet (player + Shorts) in the app's own window: keyboard-aware, reaches the bottom edge
            CommentsHost()
            ItemMenuSheet()
            PlaylistPickerSheet()
            com.nexa.tube.update.UpdatePopup()
            com.nexa.tube.update.UpdateProgressDialog()
            com.nexa.tube.update.WhatsNewDialog()
            com.nexa.tube.ui.components.YouTubeImport.Host()
            KidsLimitDialog()
        }
    }
    }
}

/** Design A floating capsule height (without the gesture / navigation bar). */
val NAV_BAR_HEIGHT = 64.dp

/** Design A frosted top bar: logo + wordmark left, round glass Cast / Settings right, glass topic chips on Home. */
@Composable
private fun GlassTopBar(home: Boolean) {
    val cs = MaterialTheme.colorScheme
    val g = LocalGlass.current
    Column(
        Modifier.fillMaxWidth()
            .liquidGlass(RoundedCornerShape(0.dp), tint = g.topTint, elevation = 0.dp, rim = false)
            // Taps on the logo or empty parts of the bar must never reach the video cards scrolling behind it.
            .consumeAllTouches(),
    ) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(start = 14.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.foundation.Image(painterResource(R.drawable.nexatube_mark), null, Modifier.height(24.dp).width(32.dp))
            Spacer(Modifier.width(4.dp))
            Text("NexaTube", style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 20.sp, letterSpacing = (-0.6).sp),
                color = cs.onBackground, maxLines = 1, modifier = Modifier.weight(1f))
            GlassIconButton(Icons.Outlined.BugReport, tr("সমস্যা জানান", "Report a problem")) { Nav.go(Screen.ReportProblem) }
            Spacer(Modifier.width(8.dp))
            GlassIconButton(Icons.Outlined.Cast, tr("টিভিতে দেখুন", "Cast to TV")) {
                if (PlayerController.now.value != null) { Nav.playerExpanded.value = true; Nav.castRequest.value = true }
                else Nav.toast.value = tr("আগে একটি ভিডিও চালান, তারপর Cast চাপুন", "Play a video first, then tap Cast")
            }
            Spacer(Modifier.width(8.dp))
            GlassIconButton(Icons.Outlined.Settings, tr("সেটিংস", "Settings")) { Nav.go(Screen.Settings) }
            // Profile picture, like YouTube: tap to switch account (or continue with this
            // phone's Google account when signed out). Hidden in kids mode.
            val settings by NexaApp.settings.state.collectAsState()
            if (!settings.kidsMode) {
                Spacer(Modifier.width(8.dp))
                val yt = com.nexa.tube.ui.components.YouTubeImport
                val active = if (yt.signedIn.value) com.nexa.tube.data.YouTubeAccount.active else null
                if (active != null) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).clickable { yt.switchOpen.value = true }
                            .semantics { contentDescription = tr("প্রোফাইল — অ্যাকাউন্ট বদলান", "Profile — switch account") },
                        contentAlignment = Alignment.Center,
                    ) { Avatar(active.photo, active.label, 36.dp) }
                } else {
                    GlassIconButton(Icons.Outlined.AccountCircle, tr("প্রোফাইল — Google দিয়ে সাইন ইন", "Profile — sign in with Google")) {
                        yt.openSignIn()
                    }
                }
            }
        }
        if (home) {
            val topic = HomeCache.topic
            val chipsState = androidx.compose.foundation.lazy.rememberLazyListState()
            androidx.compose.foundation.lazy.LazyRow(
                state = chipsState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.mouseDragScroll(chipsState, horizontal = true),
            ) {
                item { Pill(tr("আপনার জন্য", "For you"), topic == null, { HomeCache.topic = null }, modifier = Modifier.focusProperties { down = com.nexa.tube.ui.RemoteFocus.homeContent }) }
                item { Pill(tr("শর্টস", "Shorts"), false, { Nav.go(Screen.Shorts) }, Icons.Outlined.Bolt, Modifier.focusProperties { down = com.nexa.tube.ui.RemoteFocus.homeContent }) }
                items(homeTopics.size) { i -> val (bn, en, q) = homeTopics[i]; Pill(tr(bn, en), topic == q, { HomeCache.topic = q }, modifier = Modifier.focusProperties { down = com.nexa.tube.ui.RemoteFocus.homeContent }) }
            }
        }
    }
}

/** In-app note (e.g. "Download started"): Crystal Clear glass snackbar above the capsule bar. */
@Composable
private fun GlassSnackbar(message: String) {
    val dark = LocalGlass.current.isDark
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).padding(bottom = 84.dp)
            .liquidGlass(RoundedCornerShape(20.dp), elevation = 14.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onBackground)
    }
}
