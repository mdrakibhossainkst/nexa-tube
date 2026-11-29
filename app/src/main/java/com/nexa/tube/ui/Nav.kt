package com.nexa.tube.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import com.nexa.tube.data.VideoItem

sealed class Screen {
    data object Home : Screen()
    data object Shorts : Screen()
    data object Music : Screen()
    data object Library : Screen()
    data object Search : Screen()
    data class Channel(val id: String, val name: String) : Screen()
    data class Playlist(val id: String) : Screen()
    data object History : Screen()
    data object Favorites : Screen()
    data object Subscriptions : Screen()
    data object Downloads : Screen()
    data object Settings : Screen()
    data object About : Screen()
    data object Equalizer : Screen()
}

/** Tiny back-stack navigator (no extra library). */
object Nav {
    val tab = mutableStateOf<Screen>(Screen.Home)
    val stack = mutableStateListOf<Screen>()
    val playerExpanded = mutableStateOf(false)
    val menuFor = mutableStateOf<VideoItem?>(null)
    val playlistPickerFor = mutableStateOf<VideoItem?>(null)
    val toast = mutableStateOf<String?>(null)
    /** Top-bar Cast button asks the open player to show its Cast sheet. */
    val castRequest = mutableStateOf(false)
    /** 1.0.6: open the comments sheet of the playing video (used by the CI emulator check). */
    val commentsRequest = mutableStateOf(false)

    val current: Screen get() = stack.lastOrNull() ?: tab.value

    fun go(s: Screen) {
        // Tabs of the Liquid Glass bar: Home, Shorts, Music, Subs, Library.
        if (s is Screen.Home || s is Screen.Music || s is Screen.Subscriptions || s is Screen.Library || s is Screen.Shorts) { stack.clear(); tab.value = s }
        else stack.add(s)
        playerExpanded.value = false
    }

    /** @return true if handled. */
    fun back(): Boolean {
        if (menuFor.value != null) { menuFor.value = null; return true }
        if (playlistPickerFor.value != null) { playlistPickerFor.value = null; return true }
        if (playerExpanded.value) { playerExpanded.value = false; return true }
        if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); return true }
        if (tab.value != Screen.Home) { tab.value = Screen.Home; return true }
        return false
    }

    fun toast(msg: String) { toast.value = msg }
}
