package com.watermelon.app.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

object AppUpdater {
    private val RELEASES_API = com.watermelon.data.BuildConfig.WATERMELON_API_URL.trimEnd('/') + "/releases"

    data class UpdateInfo(
        val version: String,
        val changelog: String,
        val downloadUrl: String
    )

    /** Like [checkForUpdate] but tells "no update" (success null) apart from "couldn't check" (failure). */
    suspend fun checkForUpdateResult(currentVersion: String): Result<UpdateInfo?> = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 15000
                useCaches = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-cache")
            }
            if (connection.responseCode != 200) return@withContext Result.failure(IllegalStateException("HTTP ${connection.responseCode}"))
            val releases = org.json.JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
            if (releases.length() == 0) return@withContext Result.success(null)
            val json = releases.getJSONObject(0)
            val tag = json.getString("tag_name")
            val assets = json.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") }
                ?.getString("browser_download_url").orEmpty()
            Result.success(
                if (apk.isNotEmpty() && isNewerVersion(currentVersion, tag)) UpdateInfo(tag, json.optString("body", ""), apk) else null
            )
        } catch (e: Exception) {
            Timber.e(e, "Check for update failed")
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    suspend fun checkForUpdate(currentVersion: String): UpdateInfo? = checkForUpdateResult(currentVersion).getOrNull()

    private fun isNewerVersion(current: String, latest: String): Boolean {
        val cleanCurrent = current.trim().removePrefix("v").removePrefix("V")
        val cleanLatest = latest.trim().removePrefix("v").removePrefix("V")

        val currentParts = cleanCurrent.split(".").mapNotNull { it.toIntOrNull() }
        val latestParts = cleanLatest.split(".").mapNotNull { it.toIntOrNull() }

        val maxLength = maxOf(currentParts.size, latestParts.size)
        for (i in 0 until maxLength) {
            val currentPart = currentParts.getOrNull(i) ?: 0
            val latestPart = latestParts.getOrNull(i) ?: 0
            if (latestPart > currentPart) return true
            if (currentPart > latestPart) return false
        }
        return false
    }

    /** The release's APK, downloaded or already here from last time; null if it couldn't be downloaded. */
    suspend fun downloadApk(
        context: Context,
        info: UpdateInfo,
        onProgress: (Int) -> Unit
    ): File? = withContext(Dispatchers.IO) {
        // Named after its version, so an older download is never installed as the new release.
        val apkFile = File(context.cacheDir, "update-${info.version.replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk")
        val partFile = File(context.cacheDir, "${apkFile.name}.part")
        context.cacheDir.listFiles { f -> f.name.startsWith("update") && ".apk" in f.name && f != apkFile }?.forEach { it.delete() }
        if (apkFile.exists()) return@withContext apkFile

        var connection: HttpURLConnection? = null
        try {
            var urlString = info.downloadUrl
            var redirectCount = 0
            val maxRedirects = 5

            while (redirectCount < maxRedirects) {
                val url = URL(urlString)
                connection = url.openConnection() as HttpURLConnection
                connection.connectTimeout = 15000
                connection.readTimeout = 15000
                connection.instanceFollowRedirects = true
                connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36")

                val responseCode = connection.responseCode
                if (responseCode == HttpURLConnection.HTTP_MOVED_TEMP ||
                    responseCode == HttpURLConnection.HTTP_MOVED_PERM ||
                    responseCode == HttpURLConnection.HTTP_SEE_OTHER ||
                    responseCode == 307 || responseCode == 308
                ) {
                    urlString = connection.getHeaderField("Location")
                    connection.disconnect()
                    redirectCount++
                    continue
                }

                if (responseCode == HttpURLConnection.HTTP_OK) {
                    val contentLength = connection.contentLengthLong

                    val input = BufferedInputStream(connection.inputStream)
                    val output = FileOutputStream(partFile)
                    val data = ByteArray(8192)
                    var total: Long = 0
                    var count = 0

                    while (coroutineContext.isActive && input.read(data).also { count = it } != -1) {
                        total += count
                        if (contentLength > 0) {
                            val progress = ((total * 100) / contentLength).toInt()
                            onProgress(progress)
                        }
                        output.write(data, 0, count)
                    }

                    output.flush()
                    output.close()
                    input.close()

                    if (!coroutineContext.isActive) {
                        partFile.delete()
                        return@withContext null
                    }
                    // Only a complete file gets the real name.
                    if ((contentLength > 0 && total != contentLength) || !partFile.renameTo(apkFile)) {
                        partFile.delete()
                        return@withContext null
                    }

                    return@withContext apkFile
                } else {
                    return@withContext null
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "APK download failed")
        } finally {
            connection?.disconnect()
        }
        return@withContext null
    }

    fun installApk(context: Context, apkFile: File) {
        if (!apkFile.exists()) {
            Timber.e("Installer APK file does not exist")
            return
        }

        try {
            val authority = "${context.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, apkFile)

            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Timber.e(e, "Failed to launch package installer")
        }
    }
}
