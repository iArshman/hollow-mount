package com.hollow.mount.isolation.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.hollow.mount.BuildConfig
import com.hollow.mount.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

sealed class UpdateCheckResult {
    data object Checking : UpdateCheckResult()

    data class UpToDate(
        val currentVersion: String,
        val latestVersion: String,
        val releaseUrl: String
    ) : UpdateCheckResult()

    data class UpdateAvailable(
        val currentVersion: String,
        val latestVersion: String,
        val releaseName: String,
        val changelog: String,
        val downloadUrl: String,
        val apkSizeBytes: Long,
        val releaseUrl: String
    ) : UpdateCheckResult()

    data class Error(
        val message: String,
        val releaseUrl: String
    ) : UpdateCheckResult()
}

object AppUpdater {
    const val REPO_URL = "https://github.com/iArshman/hollow-mount"
    const val RELEASES_URL = "$REPO_URL/releases"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/iArshman/hollow-mount/releases/latest"
    private const val PREF_FILE = "hollow_updater_prefs"
    private const val KEY_LAST_CHECK_MS = "last_auto_check_ms"
    private const val KEY_LAST_NOTIFIED_VERSION = "last_notified_version"
    private const val AUTO_CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L // 12 hours
    private const val CHANNEL_ID = "hollow_app_updates"
    private const val NOTIFICATION_ID = 4109

    private val _availableUpdate = MutableStateFlow<UpdateCheckResult.UpdateAvailable?>(null)
    val availableUpdate: StateFlow<UpdateCheckResult.UpdateAvailable?> = _availableUpdate.asStateFlow()

    suspend fun checkLatestRelease(): UpdateCheckResult = withContext(Dispatchers.IO) {
        val current = normalizeVersion(BuildConfig.VERSION_NAME)
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "HollowMount/$current")
            }

            val code = connection.responseCode
            // If repository is private or has no public release yet (404), treat cleanly as up to date
            if (code == 404) {
                _availableUpdate.value = null
                return@withContext UpdateCheckResult.UpToDate(
                    currentVersion = current,
                    latestVersion = current,
                    releaseUrl = RELEASES_URL
                )
            }
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Error(
                    message = "Unable to check for updates right now. Please try again later.",
                    releaseUrl = RELEASES_URL
                )
            }

            val bodyText = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(bodyText)

            val rawTag = json.optString("tag_name", "").trim()
            val latest = normalizeVersion(rawTag)
            val releaseName = json.optString("name", "").ifBlank { "Hollow Mount v$latest" }
            val releaseUrl = json.optString("html_url", RELEASES_URL).ifBlank { RELEASES_URL }
            val changelog = json.optString("body", "").trim()

            var apkDownloadUrl = releaseUrl
            var apkSize = 0L
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    val url = asset.optString("browser_download_url", "")
                    if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                        apkDownloadUrl = url
                        apkSize = asset.optLong("size", 0L)
                        break
                    }
                }
            }

            if (latest.isNotBlank() && compareVersions(latest, current) > 0) {
                val update = UpdateCheckResult.UpdateAvailable(
                    currentVersion = current,
                    latestVersion = latest,
                    releaseName = releaseName,
                    changelog = changelog,
                    downloadUrl = apkDownloadUrl,
                    apkSizeBytes = apkSize,
                    releaseUrl = releaseUrl
                )
                _availableUpdate.value = update
                update
            } else {
                _availableUpdate.value = null
                UpdateCheckResult.UpToDate(
                    currentVersion = current,
                    latestVersion = latest.ifBlank { current },
                    releaseUrl = releaseUrl
                )
            }
        } catch (_: Exception) {
            UpdateCheckResult.Error(
                message = "Unable to check for updates. Please check your internet connection.",
                releaseUrl = RELEASES_URL
            )
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Silently checks for a newer GitHub release on app launch (throttled to once every 12h)
     * and posts a one-time system notification per new version if an update is available.
     */
    suspend fun checkInBackgroundAndNotify(context: Context, force: Boolean = false) {
        val prefs = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastCheck = prefs.getLong(KEY_LAST_CHECK_MS, 0L)
        if (!force && (now - lastCheck) < AUTO_CHECK_INTERVAL_MS) return

        prefs.edit().putLong(KEY_LAST_CHECK_MS, now).apply()
        val result = checkLatestRelease()
        if (result is UpdateCheckResult.UpdateAvailable) {
            val lastNotified = prefs.getString(KEY_LAST_NOTIFIED_VERSION, null)
            if (force || lastNotified != result.latestVersion) {
                if (postUpdateNotification(context, result)) {
                    prefs.edit().putString(KEY_LAST_NOTIFIED_VERSION, result.latestVersion).apply()
                }
            }
        }
    }

    private fun postUpdateNotification(context: Context, update: UpdateCheckResult.UpdateAvailable): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "App Updates",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifies when a new Hollow Mount release is available"
                }
                manager?.createNotificationChannel(channel)
            }

            val downloadIntent = Intent(Intent.ACTION_VIEW, Uri.parse(update.downloadUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                downloadIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_hollow)
                .setContentTitle("Hollow Mount v${update.latestVersion} Available")
                .setContentText("A new release is ready. Tap to download the update.")
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            true
        } catch (_: Throwable) {
            false
        }
    }

    internal fun normalizeVersion(raw: String): String {
        return raw.trim().removePrefix("v").removePrefix("V")
    }

    /** Returns > 0 if [remote] is newer than [local], 0 if equal, < 0 if older. */
    internal fun compareVersions(remote: String, local: String): Int {
        val rParts = normalizeVersion(remote).split(".", "-", "_").mapNotNull { it.toIntOrNull() }
        val lParts = normalizeVersion(local).split(".", "-", "_").mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r != l) return r.compareTo(l)
        }
        return 0
    }
}
