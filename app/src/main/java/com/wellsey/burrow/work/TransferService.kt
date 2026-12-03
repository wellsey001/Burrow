package com.wellsey.burrow.work

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.wellsey.burrow.BurrowApp
import com.wellsey.burrow.MainActivity
import com.wellsey.burrow.R
import com.wellsey.burrow.data.Progress
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps Burrow running while a copy, move, upload or download is going, even with the app in the
 * background or swiped away, and shows its progress (with a Cancel button) as a notification.
 */
class TransferService : Service() {
    companion object {
        private const val CHANNEL = "transfers"
        private const val CHANNEL_DONE = "transfers_done"
        private const val ID = 41
        private const val ID_DONE = 42
        private const val ACTION_CANCEL = "com.wellsey.burrow.CANCEL_TASK"

        fun start(ctx: Context) {
            try {
                ctx.startForegroundService(Intent(ctx, TransferService::class.java))
            } catch (_: Exception) {
                // Not allowed right now (e.g. started from the background); the job still runs
                // while Burrow is open.
            }
        }
    }

    private var watcher: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val nm by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channels()
        if (intent?.action == ACTION_CANCEL) {
            Tasks.all.forEach { it.cancel() }
        }
        // Android requires this within a few seconds of starting, even if the job just finished.
        try {
            startForeground(ID, progressNotification(current()), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (_: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        holdLocks()
        if (watcher?.isActive != true) {
            watcher = Tasks.scope.launch {
                // Let a job that's just been launched register as busy
                delay(300)
                while (Tasks.busy) {
                    nm?.notify(ID, progressNotification(current()))
                    delay(700)
                }
                finish()
            }
        }
        return START_NOT_STICKY
    }

    private fun current(): Progress? = Tasks.all.firstNotNullOfOrNull { it.progress.value }

    private fun finish() {
        val done = Tasks.all.mapNotNull { it.lastMessage }.lastOrNull()
        stopForeground(STOP_FOREGROUND_REMOVE)
        // On screen, the app already says it's done; otherwise leave a note in the shade.
        if (done != null && !BurrowApp.isVisible) {
            nm?.notify(
                ID_DONE,
                NotificationCompat.Builder(this, CHANNEL_DONE)
                    .setSmallIcon(R.drawable.ic_transfer)
                    .setContentTitle(done)
                    .setContentIntent(openApp())
                    .setAutoCancel(true)
                    .build(),
            )
        }
        stopSelf()
    }

    private fun progressNotification(p: Progress?): Notification {
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_transfer)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openApp())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(
                0, "Cancel",
                PendingIntent.getService(
                    this, 1, Intent(this, TransferService::class.java).setAction(ACTION_CANCEL),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        if (p == null) {
            b.setContentTitle("Finishing up…").setProgress(0, 0, true)
        } else {
            val pct = if (p.total > 0) (p.fraction * 100).toInt() else -1
            b.setContentTitle(if (pct >= 0) "${p.title} · $pct%" else p.title)
            if (p.detail.isNotBlank()) b.setContentText(p.detail)
            if (pct >= 0) b.setProgress(100, pct, false) else b.setProgress(0, 0, true)
        }
        return b.build()
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun channels() {
        val m = nm ?: return
        if (m.getNotificationChannel(CHANNEL) == null) {
            m.createNotificationChannel(
                NotificationChannel(CHANNEL, "Transfers in progress", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows copies, moves, uploads and downloads while they run"
                    setShowBadge(false)
                },
            )
        }
        if (m.getNotificationChannel(CHANNEL_DONE) == null) {
            m.createNotificationChannel(
                NotificationChannel(CHANNEL_DONE, "Finished transfers", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Tells you when a transfer finishes while Burrow is in the background"
                },
            )
        }
    }

    /** Keeps the CPU and Wi-Fi awake with the screen off, so the transfer doesn't stall. */
    @Suppress("DEPRECATION")
    private fun holdLocks() {
        if (wake == null) {
            wake = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Burrow:transfer")
                ?.apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        }
        if (wifi == null) {
            wifi = applicationContext.getSystemService(WifiManager::class.java)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Burrow:transfer")
                ?.apply { setReferenceCounted(false); acquire() }
        }
    }

    override fun onDestroy() {
        watcher?.cancel()
        runCatching { wake?.release() }
        runCatching { wifi?.release() }
        super.onDestroy()
    }
}
