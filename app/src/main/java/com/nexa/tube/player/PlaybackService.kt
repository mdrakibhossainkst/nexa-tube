package com.nexa.tube.player

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.nexa.tube.MainActivity

/**
 * Keeps playback alive in the background and gives it a media notification,
 * lock-screen and headset controls. Next/previous go through our own queue.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        PlayerController.init(this)
        val queued = object : ForwardingPlayer(PlayerController.player) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT).add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS).add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()
            override fun isCommandAvailable(command: Int): Boolean = when (command) {
                Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
                else -> super.isCommandAvailable(command)
            }
            override fun hasNextMediaItem() = true
            override fun hasPreviousMediaItem() = true
            override fun seekToNext() = PlayerController.next()
            override fun seekToNextMediaItem() = PlayerController.next()
            override fun seekToPrevious() = PlayerController.previous()
            override fun seekToPreviousMediaItem() = PlayerController.previous()
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("openPlayer", true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, queued).setSessionActivity(open).build()
        // Our own logo in the status bar while playing. The channel is created here first with DEFAULT
        // importance (silent): Media3's own channel is LOW, and phones hide the status-bar icon of
        // LOW ("silent") notifications.
        if (android.os.Build.VERSION.SDK_INT >= 26) runCatching {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            nm.createNotificationChannel(android.app.NotificationChannel(CHANNEL, com.nexa.tube.util.tr("চলমান ভিডিও ও গান", "Now playing"),
                android.app.NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null); enableVibration(false); vibrationPattern = longArrayOf(0); setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            })
        }
        setMediaNotificationProvider(androidx.media3.session.DefaultMediaNotificationProvider.Builder(this).setChannelId(CHANNEL).build().apply {
            setSmallIcon(com.nexa.tube.R.drawable.ic_stat_nexatube)
        })
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = PlayerController.player
        // Background play off, or nothing playing: stop when the app is swiped away.
        if (!com.nexa.tube.NexaApp.settings.value.backgroundPlay || !p.playWhenReady || p.mediaItemCount == 0) {
            p.pause()
            stopSelf()
        }
    }

    companion object { const val CHANNEL = "playback_v2" }

    override fun onDestroy() {
        session?.release()
        session = null
        super.onDestroy()
    }
}
