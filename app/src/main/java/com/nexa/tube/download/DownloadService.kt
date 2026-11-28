package com.nexa.tube.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.nexa.tube.MainActivity
import com.nexa.tube.R
import com.nexa.tube.util.num
import com.nexa.tube.util.tr
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

/** Foreground service so downloads keep going with the screen off / app closed. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    private val seenActive = HashSet<String>()

    override fun onCreate() {
        super.onCreate()
        Downloads.init(this)
        channel(this)
        val n = summary(emptyList())
        if (Build.VERSION.SDK_INT >= 29) ServiceCompat.startForeground(this, ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID, n)
        scope.launch {
            Downloads.tasks.collectLatest { list ->
                val nm = getSystemService(NotificationManager::class.java)
                // finished / failed since last time -> their own lasting notification
                list.filter { it.key in seenActive && it.state !in ACTIVE }.forEach { t ->
                    seenActive.remove(t.key)
                    when (t.state) {
                        DlState.DONE -> nm.notify(t.key.hashCode(), finished(t))
                        DlState.FAILED -> nm.notify(t.key.hashCode(), failed(t))
                        else -> {}
                    }
                }
                val active = list.filter { it.state in ACTIVE }
                active.forEach { seenActive.add(it.key) }
                if (active.isEmpty()) {
                    delay(800)
                    if (Downloads.activeCount == 0) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
                } else {
                    nm.notify(ID, summary(active))
                    delay(700)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val key = intent?.getStringExtra("key")
        when (intent?.action) {
            ACT_PAUSE -> key?.let { Downloads.pause(it) }
            ACT_RESUME -> key?.let { Downloads.resume(it) }
            ACT_CANCEL -> key?.let { Downloads.cancel(it) }
            ACT_RETRY -> key?.let { k -> getSystemService(NotificationManager::class.java).cancel(k.hashCode()); Downloads.tasks.value.firstOrNull { it.key == k }?.let { Downloads.retry(it) } }
        }
        return START_NOT_STICKY
    }

    private fun act(action: String, key: String, req: Int): PendingIntent =
        PendingIntent.getService(this, req, Intent(this, DownloadService::class.java).setAction(action).putExtra("key", key), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun openApp(): PendingIntent = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).putExtra("openDownloads", true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun summary(active: List<DownloadTask>): Notification {
        val b = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_download)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true).setContentIntent(openApp())
            .setPriority(NotificationCompat.PRIORITY_DEFAULT).setCategory(NotificationCompat.CATEGORY_PROGRESS)
        if (active.isEmpty()) return b.setContentTitle(tr("ডাউনলোড প্রস্তুত হচ্ছে…", "Preparing download…")).setProgress(0, 0, true).build()
        val t = active.first()
        val line = statusLine(t)
        b.setContentTitle(t.title).setContentText(line).setSubText(if (active.size > 1) tr("${num(active.size)}টি ডাউনলোড চলছে", "${active.size} downloads") else null)
            .setStyle(NotificationCompat.BigTextStyle().bigText(line))
        if (t.state == DlState.MUXING && !t.audioOnly || t.state == DlState.QUEUED || (t.total <= 0 && t.state == DlState.RUNNING)) b.setProgress(0, 0, true)
        else b.setProgress(1000, (t.progress * 1000).toInt(), false)
        if (t.state == DlState.RUNNING) b.addAction(0, tr("থামান", "Pause"), act(ACT_PAUSE, t.key, t.key.hashCode() * 4))
        b.addAction(0, tr("বাতিল", "Cancel"), act(ACT_CANCEL, t.key, t.key.hashCode() * 4 + 1))
        return b.build()
    }

    private fun finished(t: DownloadTask): Notification {
        val mime = if (t.audioOnly) (if (t.height == Downloads.AUDIO_M4A) "audio/mp4" else "audio/mpeg") else "video/mp4"
        val view = t.uri?.let {
            PendingIntent.getActivity(this, t.key.hashCode(), Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse(it), mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        } ?: openApp()
        val where = if (t.audioOnly) tr("Music/NexaTube-এ সেভ হয়েছে — চাপলে চালু হবে", "Saved to Music/NexaTube — tap to play")
            else tr("গ্যালারিতে সেভ হয়েছে (Movies/NexaTube) — চাপলে খুলবে", "Saved to Gallery (Movies/NexaTube) — tap to open")
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(t.title).setContentText(where).setStyle(NotificationCompat.BigTextStyle().bigText(where))
            .setAutoCancel(true).setContentIntent(view).build()
    }

    private fun failed(t: DownloadTask): Notification {
        val msg = tr("ডাউনলোড হয়নি: ", "Download failed: ") + (t.error ?: "")
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(t.title).setContentText(msg).setStyle(NotificationCompat.BigTextStyle().bigText(msg))
            .setAutoCancel(true).setContentIntent(openApp())
            .addAction(0, tr("আবার চেষ্টা", "Retry"), act(ACT_RETRY, t.key, t.key.hashCode() * 4 + 2)).build()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val ID = 4201
        // New channel id: Android never lets an app raise an existing channel's importance, and the
        // old "downloads" channel (LOW) hid the status-bar icon. DEFAULT shows the icon; sound and
        // vibration are switched off so it stays silent.
        private const val CHANNEL = "downloads_v2"
        const val ACT_PAUSE = "com.nexa.tube.dl.PAUSE"; const val ACT_RESUME = "com.nexa.tube.dl.RESUME"
        const val ACT_CANCEL = "com.nexa.tube.dl.CANCEL"; const val ACT_RETRY = "com.nexa.tube.dl.RETRY"
        private val ACTIVE = setOf(DlState.RUNNING, DlState.QUEUED, DlState.MUXING)
        fun mb(b: Long) = "%.1f".format(b / 1048576.0)
        /** "45% · 12.3 / 80.0 MB · 1.2 MB/s" */
        fun statusLine(t: DownloadTask): String = when (t.state) {
            DlState.QUEUED -> tr("অপেক্ষায়…", "Waiting…")
            DlState.MUXING -> if (t.audioOnly) tr("MP3 বানানো হচ্ছে… ", "Converting to MP3… ") + num((t.progress * 100).toInt()) + "%" else tr("ভিডিও ও শব্দ জোড়া লাগানো হচ্ছে…", "Merging video and audio…")
            DlState.RUNNING -> buildString {
                append(num((t.progress * 100).toInt())).append("%")
                if (t.total > 0) append(" · ").append(num(mb(t.bytes))).append(" / ").append(num(mb(t.total))).append(" MB")
                if (t.speed > 0) append(" · ").append(num(if (t.speed >= 1048576) mb(t.speed) + " MB/s" else "${t.speed / 1024} KB/s"))
                else if (t.progress > 0f) append(tr(" · সংযোগের অপেক্ষায়…", " · waiting for connection…"))
            }
            DlState.PAUSED -> tr("থামানো আছে — ", "Paused — ") + num((t.progress * 100).toInt()) + "%"
            DlState.DONE -> tr("সম্পন্ন — গ্যালারিতে আছে", "Done — in your Gallery")
            DlState.FAILED -> tr("ব্যর্থ", "Failed") + (t.error?.let { ": $it" } ?: "")
            DlState.CANCELED -> tr("বাতিল", "Cancelled")
        }
        fun channel(c: Context) {
            if (Build.VERSION.SDK_INT >= 26) {
                val nm = c.getSystemService(NotificationManager::class.java)
                runCatching { nm.deleteNotificationChannel("downloads") }
                nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("ডাউনলোড", "Downloads"), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setSound(null, null); enableVibration(false); vibrationPattern = longArrayOf(0); setShowBadge(true)
                })
            }
        }
        fun start(c: Context) {
            val i = Intent(c, DownloadService::class.java)
            runCatching { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) }
        }
        fun refresh(c: Context) { /* service observes Downloads.tasks itself */ }
    }
}
