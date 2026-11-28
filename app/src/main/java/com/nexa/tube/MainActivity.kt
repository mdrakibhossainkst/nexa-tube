package com.nexa.tube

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
    private var locked by mutableStateOf(false)
    private var lastBackground = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        PlayerController.init(this)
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
                if (!Nav.back()) { isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true }
            }
        })
        handleIntent(intent)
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
                key(s.language) {
                    when {
                        locked -> LockScreen(this@MainActivity) { locked = false }
                        inPip -> PipContent()
                        else -> Root(fsOn, ::setFullscreen, ::enterPip)
                    }
                }
            }
        }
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
        i.getStringExtra("nexaLang")?.let { l -> if (l == "bn" || l == "en") NexaApp.settings.update { it.copy(language = l) } }
        i.getStringExtra("nexaTab")?.let { t ->
            when (t) { "subs" -> Nav.go(Screen.Subscriptions); "library" -> Nav.go(Screen.Library); "music" -> Nav.go(Screen.Music); "home" -> Nav.go(Screen.Home) }
        }
        if (i.getBooleanExtra("openPlayer", false) && PlayerController.now.value != null) Nav.playerExpanded.value = true
        if (i.getBooleanExtra("openDownloads", false)) Nav.go(Screen.Downloads)
        val text = when (i.action) {
            Intent.ACTION_VIEW -> i.dataString
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        val id = extractVideoId(text) ?: return
        val isShort = text.contains("/shorts/")
        val isMusic = text.contains("music.youtube.com")
        val v = VideoItem(id = id, title = "", isShort = isShort, isMusic = isMusic)
        PlayerController.play(v, audio = if (isMusic) true else null)
        Nav.playerExpanded.value = true
    }

    private fun extractVideoId(text: String): String? {
        val re = Regex("""(?:youtu\.be/|[?&]v=|/shorts/|/live/|/embed/)([A-Za-z0-9_-]{11})""")
        return re.find(text)?.groupValues?.get(1)
    }

    fun setFullscreen(on: Boolean) {
        fsOn = on
        requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (on) { c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; c.hide(WindowInsetsCompat.Type.systemBars()) }
        else c.show(WindowInsetsCompat.Type.systemBars())
    }

    private fun pipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < 26) return null
        val b = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= 31) {
            val now = PlayerController.now.value
            b.setAutoEnterEnabled(NexaApp.settings.value.autoPip && now != null && !now.audioOnly && PlayerController.player.isPlaying)
            b.setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

    fun enterPip() {
        if (Build.VERSION.SDK_INT >= 26 && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            runCatching { enterPictureInPictureMode(pipParams()!!) }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val now = PlayerController.now.value
        if (Build.VERSION.SDK_INT in 26..30 && NexaApp.settings.value.autoPip && now != null && !now.audioOnly && PlayerController.player.isPlaying) enterPip()
    }

    override fun onResume() {
        super.onResume()
        if (Build.VERSION.SDK_INT >= 26) runCatching { setPictureInPictureParams(pipParams()!!) }
        val s = NexaApp.settings.value
        if (s.appLock && s.pinHash != null && lastBackground > 0 && System.currentTimeMillis() - lastBackground > 30_000) locked = true
        // Update check when the app comes back (at most every 10 min) and every 45 min while open.
        com.nexa.tube.update.Updater.backgroundCheck()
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
        updateTimer?.cancel(); updateTimer = null
        lastBackground = System.currentTimeMillis()
        // Background play turned off: pause when the app leaves the screen (PiP is still "on screen").
        if (!NexaApp.settings.value.backgroundPlay && !inPip) PlayerController.player.pause()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED && !NexaApp.settings.value.backgroundPlay) {
            PlayerController.player.pause() // PiP window was closed
        }
    }
}

@Composable
private fun PipContent() {
    Box(Modifier.fillMaxSize().background(Color.Black)) { VideoSurface(Modifier.fillMaxSize()) }
}

private data class Tab(val screen: Screen, val icon: ImageVector, val label: () -> String)

@Composable
private fun Root(fullscreen: Boolean, setFullscreen: (Boolean) -> Unit, enterPip: () -> Unit) {
    val kidsOn = NexaApp.settings.state.collectAsState().value.kidsMode
    val tabs = listOf(
        Tab(Screen.Home, Icons.Rounded.Home) { tr("হোম", "Home") },
        Tab(Screen.Shorts, Icons.Rounded.Bolt) { tr("শর্টস", "Shorts") },
        Tab(Screen.Music, Icons.Rounded.LibraryMusic) { tr("মিউজিক", "Music") },
        Tab(Screen.Subscriptions, Icons.Rounded.Subscriptions) { tr("সাবস্ক্রিপশন", "Subs") },
        Tab(Screen.Library, Icons.Rounded.VideoLibrary) { tr("লাইব্রেরি", "Library") },
    ).filter { !(it.screen == Screen.Subscriptions && kidsOn) }
    val current = Nav.current
    val expanded by Nav.playerExpanded
    val now by PlayerController.now.collectAsState()
    val snack = remember { SnackbarHostState() }
    val toast by Nav.toast
    LaunchedEffect(toast) { toast?.let { snack.showSnackbar(it); Nav.toast.value = null } }
    val g = LocalGlass.current
    val isShorts = current is Screen.Shorts
    val showTopBar = current is Screen.Home || current is Screen.Subscriptions

    Box(Modifier.fillMaxSize()) {
        GlassBackground {
            Scaffold(
                containerColor = Color.Transparent,
                topBar = {
                    if (showTopBar) Row(
                        Modifier.fillMaxWidth().background(g.bar).statusBarsPadding().padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.foundation.Image(painterResource(R.drawable.nexatube_mark), null, Modifier.size(30.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("NexaTube", style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = (-0.5).sp),
                            color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
                        IconButton(onClick = { SearchCache.music = false; Nav.go(Screen.Search) }) { Icon(Icons.Rounded.Search, tr("খুঁজুন", "Search"), tint = MaterialTheme.colorScheme.onBackground) }
                        IconButton(onClick = { Nav.go(Screen.Downloads) }) { Icon(Icons.Rounded.Download, tr("ডাউনলোড", "Downloads"), tint = MaterialTheme.colorScheme.onBackground) }
                        IconButton(onClick = { Nav.go(Screen.Settings) }) { Icon(Icons.Rounded.Settings, tr("সেটিংস", "Settings"), tint = MaterialTheme.colorScheme.onBackground) }
                    }
                },
                bottomBar = {
                    Column {
                        if (now != null && !isShorts) MiniPlayer()
                        val cs = MaterialTheme.colorScheme
                        if (!isShorts) HorizontalDivider(thickness = 0.5.dp, color = cs.outlineVariant)
                        NavigationBar(containerColor = if (isShorts) Color.Black else cs.background, tonalElevation = 0.dp) {
                            tabs.forEach { t ->
                                val sel = Nav.stack.isEmpty() && Nav.tab.value == t.screen
                                NavigationBarItem(
                                    selected = sel, onClick = { Nav.go(t.screen) },
                                    icon = { Icon(t.icon, null) }, label = { Text(t.label(), maxLines = 1, fontSize = 12.sp) },
                                    colors = if (isShorts) NavigationBarItemDefaults.colors(
                                        selectedIconColor = Color.Black, selectedTextColor = Color.White, indicatorColor = Color.White,
                                        unselectedIconColor = Color.White.copy(alpha = 0.75f), unselectedTextColor = Color.White.copy(alpha = 0.75f),
                                    ) else NavigationBarItemDefaults.colors(
                                        selectedIconColor = cs.onSecondaryContainer, selectedTextColor = cs.onBackground, indicatorColor = cs.secondaryContainer,
                                        unselectedIconColor = cs.onSurfaceVariant, unselectedTextColor = cs.onSurfaceVariant,
                                    ),
                                )
                            }
                        }
                    }
                },
                snackbarHost = { SnackbarHost(snack) },
            ) { pad ->
                AnimatedContent(targetState = current, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { scr ->
                    when (scr) {
                        Screen.Home -> HomeScreen(pad)
                        Screen.Shorts -> ShortsScreen(pad)
                        Screen.Music -> MusicScreen(pad)
                        Screen.Library -> LibraryScreen(pad)
                        Screen.Search -> SearchScreen(pad)
                        is Screen.Channel -> ChannelScreen(scr.id, scr.name, pad)
                        is Screen.Playlist -> PlaylistScreen(scr.id, pad)
                        Screen.History -> HistoryScreen(pad)
                        Screen.Favorites -> FavoritesScreen(pad)
                        Screen.Subscriptions -> SubscriptionsScreen(pad)
                        Screen.Downloads -> DownloadsScreen(pad)
                        Screen.Settings -> SettingsScreen(pad)
                        Screen.About -> AboutScreen(pad)
                        Screen.Equalizer -> EqualizerScreen(pad)
                    }
                }
            }
        }
        AnimatedVisibility(expanded && now != null, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                PlayerScreen(fullscreen, setFullscreen, enterPip)
            }
        }
        ItemMenuSheet()
        PlaylistPickerSheet()
        com.nexa.tube.update.UpdatePopup()
        com.nexa.tube.update.WhatsNewDialog()
        KidsLimitDialog()
    }
}
