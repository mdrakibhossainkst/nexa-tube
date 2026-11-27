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

    override fun onCreate() {
        super.onCreate()
        Downloads.init(this)
        channel(this)
        val n = build(0, 0f)
        if (Build.VERSION.SDK_INT >= 29) ServiceCompat.startForeground(this, ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID, n)
        scope.launch {
            Downloads.tasks.collectLatest { list ->
                val active = list.filter { it.state == DlState.RUNNING || it.state == DlState.QUEUED || it.state == DlState.MUXING }
                if (active.isEmpty()) {
                    delay(800)
                    if (Downloads.activeCount == 0) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
                } else {
                    val p = active.map { it.progress }.average().toFloat()
                    getSystemService(NotificationManager::class.java).notify(ID, build(active.size, p))
                    delay(700)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    private fun build(count: Int, progress: Float): Notification {
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).putExtra("openDownloads", true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(tr("ডাউনলোড হচ্ছে", "Downloading"))
            .setContentText(if (count > 0) tr("${num(count)}টি ফাইল চলছে", "$count file(s) in progress") else tr("প্রস্তুত হচ্ছে…", "Preparing…"))
            .setProgress(100, (progress * 100).toInt(), count == 0)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setContentIntent(open)
            .build()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val ID = 4201
        private const val CHANNEL = "downloads"
        fun channel(c: Context) {
            if (Build.VERSION.SDK_INT >= 26) {
                val nm = c.getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("ডাউনলোড", "Downloads"), NotificationManager.IMPORTANCE_LOW))
            }
        }
        fun start(c: Context) {
            val i = Intent(c, DownloadService::class.java)
            runCatching { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) }
        }
        fun refresh(c: Context) { /* service observes Downloads.tasks itself */ }
    }
}
