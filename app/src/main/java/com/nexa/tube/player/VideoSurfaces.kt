package com.nexa.tube.player

import android.view.View
import androidx.media3.ui.PlayerView

/**
 * Black-screen fix (1.0.4, item 12): exactly ONE PlayerView owns the player's picture at a time.
 *
 * The app has several video views that can exist at the same moment (full player, floating mini
 * player, Shorts page, picture-in-picture). They all share one ExoPlayer, and ExoPlayer can draw
 * into only one surface. Before, the view that attached LAST silently took the picture; when it
 * went away (animation ended, PiP closed, page changed) nobody gave the picture back, so the
 * view still on screen stayed black while the sound went on. Now the views form a stack: the
 * newest visible one owns the picture and when it goes away the one below gets it back.
 */
object VideoSurfaces {
    private val stack = ArrayList<PlayerView>()

    val current: PlayerView? get() = stack.lastOrNull()

    fun attach(v: PlayerView) {
        stack.remove(v); stack.add(v)
        for (o in stack) if (o !== v && o.player != null) o.player = null
        if (v.player !== PlayerController.player) v.player = PlayerController.player
    }

    fun detach(v: PlayerView) {
        val wasOwner = stack.lastOrNull() === v
        stack.remove(v)
        v.player = null
        if (wasOwner) current?.let { it.player = null; it.player = PlayerController.player }
    }

    /** Hands the picture to the owning view again (fresh surface binding). */
    fun rebind(): Boolean {
        val v = current ?: return false
        v.player = null; v.player = PlayerController.player
        return true
    }

    /** True when the owning view is really on screen (attached, shown, has a size). */
    fun ownerOnScreen(): Boolean {
        val v = current ?: return false
        return v.isAttachedToWindow && v.isShown && v.width > 0 && v.height > 0 && v.windowVisibility == View.VISIBLE
    }
}
