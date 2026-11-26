package com.hollow.mount.isolation.util

import com.hollow.mount.BuildConfig
import kotlinx.coroutines.Dispatchers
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
    const val REPO_URL = "https://github.com/irexanon/hollow-mount"
    const val RELEASES_URL = "$REPO_URL/releases"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/irexanon/hollow-mount/releases/latest"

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
            if (code == 404) {
                return@withContext UpdateCheckResult.Error(
                    message = "No public GitHub release found yet. Make sure the repository is public or check Releases directly.",
                    releaseUrl = RELEASES_URL
                )
            }
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Error(
                    message = "GitHub returned HTTP $code while checking for updates.",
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
                UpdateCheckResult.UpdateAvailable(
                    currentVersion = current,
                    latestVersion = latest,
                    releaseName = releaseName,
                    changelog = changelog,
                    downloadUrl = apkDownloadUrl,
                    apkSizeBytes = apkSize,
                    releaseUrl = releaseUrl
                )
            } else {
                UpdateCheckResult.UpToDate(
                    currentVersion = current,
                    latestVersion = latest.ifBlank { current },
                    releaseUrl = releaseUrl
                )
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error(
                message = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Unable to reach GitHub. Check your internet connection.",
                releaseUrl = RELEASES_URL
            )
        } finally {
            connection?.disconnect()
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
