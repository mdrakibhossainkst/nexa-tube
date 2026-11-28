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
        // Our own logo in the status bar while playing. The channel has DEFAULT importance (LOW
        // "silent" notifications lose their status-bar icon on many phones) but is completely silent.
        // 1.0.3: phones vibrated on every new video/Short/song — an Android channel keeps the sound and
        // vibration it was FIRST created with (later code changes are ignored), so 1.0.3 uses a brand
        // new channel id and deletes every older one; on top of that each notification is forced silent
        // and "alert only once" (see SilentProvider).
        if (android.os.Build.VERSION.SDK_INT >= 26) runCatching {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            OLD_CHANNELS.forEach { id -> runCatching { nm.deleteNotificationChannel(id) } }
            nm.createNotificationChannel(android.app.NotificationChannel(CHANNEL, com.nexa.tube.util.tr("চলমান ভিডিও ও গান", "Now playing"),
                android.app.NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null); enableVibration(false); vibrationPattern = null; enableLights(false); setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            })
        }
        val base = androidx.media3.session.DefaultMediaNotificationProvider.Builder(this).setChannelId(CHANNEL).build().apply {
            setSmallIcon(com.nexa.tube.R.drawable.ic_stat_nexatube)
        }
        setMediaNotificationProvider(SilentProvider(base, getColor(com.nexa.tube.R.color.nexa_brand)))
    }

    /** Wraps Media3's notification so it can never make a sound or vibrate, and tints it in our brand colour. */
    private class SilentProvider(
        private val base: androidx.media3.session.MediaNotification.Provider,
        private val brand: Int,
    ) : androidx.media3.session.MediaNotification.Provider by base {
        override fun createNotification(
            mediaSession: MediaSession,
            customLayout: com.google.common.collect.ImmutableList<androidx.media3.session.CommandButton>,
            actionFactory: androidx.media3.session.MediaNotification.ActionFactory,
            onNotificationChangedCallback: androidx.media3.session.MediaNotification.Provider.Callback,
        ): androidx.media3.session.MediaNotification {
            val cb = androidx.media3.session.MediaNotification.Provider.Callback { n -> onNotificationChangedCallback.onNotificationChanged(silence(n)) }
            return silence(base.createNotification(mediaSession, customLayout, actionFactory, cb))
        }

        @Suppress("DEPRECATION")
        private fun silence(m: androidx.media3.session.MediaNotification): androidx.media3.session.MediaNotification {
            val n = m.notification
            n.sound = null
            n.vibrate = null
            n.defaults = 0
            n.flags = n.flags or android.app.Notification.FLAG_ONLY_ALERT_ONCE
            n.color = brand
            return m
        }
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

    companion object {
        const val CHANNEL = "playback_v3_silent"
        /** Every playback channel id an older NexaTube (or Media3's default) may have created. */
        val OLD_CHANNELS = listOf("playback_v2", "playback_v1", "playback", "now_playing", "default_channel_id", "media3_default")
    }

    override fun onDestroy() {
        session?.release()
        session = null
        super.onDestroy()
    }
}
