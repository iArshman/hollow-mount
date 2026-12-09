package com.hollow.mount.isolation.feature.files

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
import com.hollow.mount.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground Service (`dataSync`) modeled on Findex's FileOperationForegroundService.
 * Drains [FileOperationQueue] on `Dispatchers.IO`, posts throttled progress notifications (500ms)
 * with a live Cancel action, and stops itself cleanly once the queue empties.
 */
class FileOperationForegroundService : Service() {

    companion object {
        const val ACTION_START = "com.hollow.mount.action.FILE_OP_START"
        const val ACTION_CANCEL = "com.hollow.mount.action.FILE_OP_CANCEL"
        private const val CHANNEL_ID = "hollow_file_operations"
        private const val NOTIFICATION_ID = 4107
        private const val NOTIF_THROTTLE_MS = 500L
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runnerJob: Job? = null
    private var currentTaskJob: Job? = null
    private var lastStartId: Int = 0
    private var lastNotifAt: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        FileOperationQueue.setCancelCallback {
            currentTaskJob?.cancel()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_CANCEL) {
            currentTaskJob?.cancel()
            return START_NOT_STICKY
        }

        startForegroundSafely(buildNotification("File operation", "Preparing...", 0, true))

        if (runnerJob?.isActive != true) {
            runnerJob = serviceScope.launch {
                drainQueue()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun drainQueue() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            while (true) {
                val task = FileOperationQueue.poll() ?: break
                lastNotifAt = 0L
                val job = serviceScope.launch {
                    val result = FileOperationExecutor.execute(applicationContext, task) { active ->
                        FileOperationQueue.publishActive(active)
                        val now = System.currentTimeMillis()
                        if (now - lastNotifAt >= NOTIF_THROTTLE_MS) {
                            lastNotifAt = now
                            val detail = if (active.currentItemName.isNotBlank()) {
                                "${active.currentItemName} • ${active.percentInt}%"
                            } else {
                                "${active.percentInt}%"
                            }
                            try {
                                nm.notify(
                                    NOTIFICATION_ID,
                                    buildNotification(
                                        title = active.title,
                                        text = detail,
                                        percent = active.percentInt,
                                        indeterminate = active.totalBytes == 0L && active.totalItems <= 1
                                    )
                                )
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    FileOperationQueue.publishResult(result)
                }
                currentTaskJob = job
                job.join()
                currentTaskJob = null
            }
        } finally {
            FileOperationQueue.publishActive(null)
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Throwable) {
            }
            stopSelf(lastStartId)
        }
    }

    private fun startForegroundSafely(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Throwable) {
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "File Operations",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Progress for background copy, move, archive, and cleanup tasks"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(
        title: String,
        text: String,
        percent: Int,
        indeterminate: Boolean
    ): Notification {
        val cancelIntent = Intent(this, FileOperationForegroundService::class.java).apply {
            action = ACTION_CANCEL
        }
        val cancelPending = PendingIntent.getService(
            this,
            1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, percent.coerceIn(0, 100), indeterminate)
            .addAction(0, "Cancel", cancelPending)
            .build()
    }

    override fun onDestroy() {
        FileOperationQueue.setCancelCallback(null)
        serviceScope.cancel()
        super.onDestroy()
    }
}
