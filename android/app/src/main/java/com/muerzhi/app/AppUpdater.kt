package com.muerzhi.app

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkUrl: String,
    val apkName: String,
    val apkSizeBytes: Long,
    val sha256Url: String? = null
)

sealed interface UpdateCheckResult {
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class UpdateAvailable(val currentVersion: String, val release: ReleaseInfo) : UpdateCheckResult
    data class Error(val message: String, val fallbackUrl: String) : UpdateCheckResult
}

sealed interface DownloadResult {
    data class Success(val apkFile: File) : DownloadResult
    data class Failure(val message: String, val fallbackUrl: String) : DownloadResult
}

object AppUpdater {
    private const val TAG = "AppUpdater"
    private const val PREFS_NAME = "muerzhi_updater"
    private const val KEY_LAST_AUTO_CHECK_MS = "last_auto_check_ms"
    private const val KEY_IGNORED_VERSION = "ignored_version"
    private const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
    private const val CONNECT_TIMEOUT_MS = 8000
    private const val READ_TIMEOUT_MS = 15000
    private const val MAX_REDIRECTS = 6

    fun releasesPageUrl(): String =
        "https://github.com/${BuildConfig.GITHUB_UPDATE_REPO}/releases/latest"

    fun shouldAutoCheck(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastCheck = prefs.getLong(KEY_LAST_AUTO_CHECK_MS, 0L)
        return nowMs - lastCheck >= AUTO_CHECK_INTERVAL_MS
    }

    fun markAutoChecked(context: Context, nowMs: Long = System.currentTimeMillis()) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_AUTO_CHECK_MS, nowMs)
            .apply()
    }

    fun isVersionIgnored(context: Context, versionName: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_IGNORED_VERSION, null) == versionName
    }

    fun ignoreVersion(context: Context, versionName: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_IGNORED_VERSION, versionName)
            .apply()
    }

    suspend fun checkForUpdate(
        currentVersion: String = BuildConfig.VERSION_NAME
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val fallbackUrl = releasesPageUrl()
        val apiUrl = "https://api.github.com/repos/${BuildConfig.GITHUB_UPDATE_REPO}/releases/latest"
        var conn: HttpURLConnection? = null
        try {
            conn = openConnectionWithRedirects(apiUrl) { c ->
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("User-Agent", "MUERZHI-Android/$currentVersion")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return@withContext UpdateCheckResult.UpToDate(currentVersion)
            }
            if (code !in 200..299) {
                val detail = if (code == 403 || code == 429) {
                    "GitHub API 请求受限 (HTTP $code)，请稍后重试或前往浏览器查看"
                } else {
                    "检查更新失败 (HTTP $code)"
                }
                return@withContext UpdateCheckResult.Error(detail, fallbackUrl)
            }

            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use {
                it.readText()
            }
            val release = parseLatestReleaseJson(body)
                ?: return@withContext UpdateCheckResult.Error("未找到可用的 APK 安装包", fallbackUrl)

            if (compareSemanticVersions(release.versionName, currentVersion) > 0) {
                UpdateCheckResult.UpdateAvailable(currentVersion, release)
            } else {
                UpdateCheckResult.UpToDate(currentVersion)
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "Check update failed: ${e.message}")
            UpdateCheckResult.Error("网络请求失败：${e.message ?: "连接超时"}", fallbackUrl)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun downloadApk(
        context: Context,
        release: ReleaseInfo,
        onProgress: (Float) -> Unit
    ): DownloadResult = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        updatesDir.listFiles()?.forEach { old ->
            runCatching { old.delete() }
        }

        val partFile = File(updatesDir, "${release.apkName}.part")
        val targetFile = File(updatesDir, release.apkName)
        var conn: HttpURLConnection? = null
        try {
            val expectedSha256 = release.sha256Url?.let { fetchExpectedSha256(it) }

            conn = openConnectionWithRedirects(release.apkUrl) { c ->
                c.setRequestProperty("User-Agent", "MUERZHI-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext DownloadResult.Failure(
                    "下载失败 (HTTP $code)",
                    release.htmlUrl
                )
            }

            val totalBytes = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L

            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        if (totalBytes > 0L) {
                            onProgress((downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                        } else {
                            onProgress(-1f)
                        }
                    }
                    output.flush()
                }
            }

            if (expectedSha256 != null) {
                val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                    runCatching { partFile.delete() }
                    return@withContext DownloadResult.Failure(
                        "安装包完整性校验失败 (SHA-256 不匹配)",
                        release.htmlUrl
                    )
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }

            DownloadResult.Success(targetFile)
        } catch (e: Exception) {
            AppLogger.w(TAG, "Download APK failed: ${e.message}")
            runCatching { partFile.delete() }
            DownloadResult.Failure(
                "下载中断：${e.message ?: "请检查网络连接"}",
                release.htmlUrl
            )
        } finally {
            conn?.disconnect()
        }
    }

    fun canInstallPackages(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun buildInstallPermissionIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun isApkSignatureCompatible(context: Context, apkFile: File): Boolean? {
        return runCatching {
            val pm = context.packageManager
            val installedDigests = getInstalledCertDigests(pm, context.packageName)
            val archiveInfo = getArchiveCertInfo(pm, apkFile.absolutePath) ?: return null
            if (archiveInfo.first != null && archiveInfo.first != context.packageName) {
                return false
            }
            val archiveDigests = archiveInfo.second
            if (installedDigests.isEmpty() || archiveDigests.isEmpty()) return null
            installedDigests.any { it in archiveDigests }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun getInstalledCertDigests(pm: PackageManager, pkgName: String): Set<String> {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    pkgName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        } else {
            pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES)
        }
        return extractCertDigests(info)
    }

    @Suppress("DEPRECATION")
    private fun getArchiveCertInfo(pm: PackageManager, apkPath: String): Pair<String?, Set<String>>? {
        var info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkPath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
            }
        } else {
            pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
        }
        var digests = extractCertDigests(info)
        if (digests.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val legacyInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkPath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNATURES.toLong())
                )
            } else {
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
            }
            if (info == null) info = legacyInfo
            digests = extractCertDigests(legacyInfo)
        }
        if (info == null) return null
        return info.packageName to digests
    }

    @Suppress("DEPRECATION")
    private fun extractCertDigests(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val signers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val si = info.signingInfo
            when {
                si == null -> info.signatures
                si.hasMultipleSigners() -> si.apkContentsSigners
                else -> si.signingCertificateHistory ?: si.apkContentsSigners
            }
        } else {
            info.signatures
        } ?: return emptySet()

        val md = MessageDigest.getInstance("SHA-256")
        return signers.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            true
        }.getOrElse { err ->
            AppLogger.w(TAG, "Launch installer failed: ${err.message}")
            false
        }
    }

    fun openUrlInBrowser(context: Context, url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    internal fun parseLatestReleaseJson(jsonText: String): ReleaseInfo? {
        val obj = JSONObject(jsonText)
        if (obj.optBoolean("draft", false)) return null

        val tagName = obj.optString("tag_name", "").trim()
        if (tagName.isBlank()) return null

        val versionName = tagName.removePrefix("v").removePrefix("V").trim()
        if (versionName.isBlank()) return null

        val htmlUrl = obj.optString("html_url", releasesPageUrl())
        val body = obj.optString("body", "").trim()
        val assets = obj.optJSONArray("assets") ?: return null

        var apkUrl = ""
        var apkName = ""
        var apkSize = 0L
        var sha256Url: String? = null

        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "")
            val url = asset.optString("browser_download_url", "")
            if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank() && apkUrl.isEmpty()) {
                apkUrl = url
                apkName = name
                apkSize = asset.optLong("size", 0L)
            } else if (name.endsWith(".sha256", ignoreCase = true) && url.isNotBlank() && sha256Url == null) {
                sha256Url = url
            }
        }

        if (apkUrl.isEmpty()) return null

        return ReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            releaseNotes = body,
            htmlUrl = htmlUrl,
            apkUrl = apkUrl,
            apkName = apkName,
            apkSizeBytes = apkSize,
            sha256Url = sha256Url
        )
    }

    internal fun compareSemanticVersions(remote: String, current: String): Int {
        val rClean = remote.trim().removePrefix("v").removePrefix("V")
        val cClean = current.trim().removePrefix("v").removePrefix("V")

        val rParts = rClean.substringBefore("-").split(".").map { it.toIntOrNull() ?: 0 }
        val cParts = cClean.substringBefore("-").split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, cParts.size)

        for (i in 0 until maxLen) {
            val rv = rParts.getOrElse(i) { 0 }
            val cv = cParts.getOrElse(i) { 0 }
            if (rv != cv) return rv.compareTo(cv)
        }

        val rPre = rClean.substringAfter("-", "")
        val cPre = cClean.substringAfter("-", "")
        return when {
            rPre.isEmpty() && cPre.isNotEmpty() -> 1
            rPre.isNotEmpty() && cPre.isEmpty() -> -1
            else -> rPre.compareTo(cPre)
        }
    }

    private fun fetchExpectedSha256(url: String): String? {
        return runCatching {
            val conn = openConnectionWithRedirects(url) { c ->
                c.setRequestProperty("User-Agent", "MUERZHI-Android/${BuildConfig.VERSION_NAME}")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val text = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use {
                    it.readText()
                }
                Regex("\\b[0-9a-fA-F]{64}\\b").find(text)?.value?.lowercase()
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun openConnectionWithRedirects(
        startUrl: String,
        configure: (HttpURLConnection) -> Unit
    ): HttpURLConnection {
        var currentUrl = startUrl
        repeat(MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                configure(this)
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Redirect without Location header")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects")
    }
}
