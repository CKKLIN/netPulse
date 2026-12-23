package com.netpulse.app

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Collects anonymous device/launch statistics and reports them to the
 * Application-Usage-Statistics repository (GitHub / Gitee Contents API).
 */
object UsageStatsReporter {
    private const val TAG = "UsageStats"
    private const val SCHEMA_VERSION = "1.0.0"
    private const val PREFS_NAME = "netpulse_usage_stats"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_INSTALLED_AT = "installed_at"
    private const val KEY_LAUNCH_COUNT = "launch_count"
    private const val KEY_RECENT_LAUNCHES = "recent_launches"
    private const val MAX_RECENT_LAUNCHES = 20
    private const val HTTP_TIMEOUT_MS = 6000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var reportedThisProcess = false

    private data class NetworkInfo(
        val ip: String = "",
        val country: String = "",
        val region: String = "",
        val city: String = "",
        val isp: String = "",
        val updatedAt: String = ""
    )

    private data class RemoteFileState(
        val sha: String?,
        val payload: JSONObject?
    )

    fun reportLaunchAsync(context: Context) {
        if (reportedThisProcess) return
        reportedThisProcess = true
        val appContext = context.applicationContext
        scope.launch {
            runCatching {
                reportLaunchInternal(appContext)
            }.onFailure { err ->
                AppLogger.w(TAG, "Usage stats report skipped/failed: ${err.message}")
            }
        }
    }

    private fun reportLaunchInternal(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = nowIso8601()
        val deviceId = getOrCreateDeviceId(context, prefs)
        val installedAt = prefs.getString(KEY_INSTALLED_AT, null)?.takeIf { it.isNotBlank() }
            ?: now.also { prefs.edit().putString(KEY_INSTALLED_AT, it).apply() }

        val localLaunchCount = prefs.getInt(KEY_LAUNCH_COUNT, 0) + 1
        val localRecent = loadRecentLaunches(prefs.getString(KEY_RECENT_LAUNCHES, null))
        localRecent.add(0, now)
        while (localRecent.size > MAX_RECENT_LAUNCHES) {
            localRecent.removeAt(localRecent.lastIndex)
        }

        prefs.edit()
            .putInt(KEY_LAUNCH_COUNT, localLaunchCount)
            .putString(KEY_RECENT_LAUNCHES, JSONArray(localRecent).toString())
            .apply()

        val token = BuildConfig.USAGE_STATS_TOKEN.trim()
        val repo = BuildConfig.USAGE_STATS_REPO.trim()
        if (token.isEmpty() || repo.isEmpty()) {
            AppLogger.i(TAG, "Recorded local launch #$localLaunchCount for $deviceId (remote token not configured)")
            return
        }

        val appId = BuildConfig.USAGE_STATS_APP_ID
        val appVersion = BuildConfig.VERSION_NAME
        val provider = BuildConfig.USAGE_STATS_PROVIDER.trim().lowercase(Locale.US)
        val branch = BuildConfig.USAGE_STATS_BRANCH.trim().ifEmpty { "main" }
        val filePath = "apps/$appId/devices/$deviceId.json"

        val remote = fetchRemoteFile(provider, repo, branch, filePath, token)
        val remoteJson = remote.payload
        val mergedInstalledAt = remoteJson?.optString("installedAt")?.takeIf { it.isNotBlank() } ?: installedAt
        val mergedLaunchCount = if (remoteJson != null) {
            maxOf(localLaunchCount, remoteJson.optInt("launchCount", 0) + 1)
        } else {
            localLaunchCount
        }
        val mergedRecent = mergeRecentLaunches(
            now = now,
            local = localRecent,
            remote = remoteJson?.optJSONArray("recentLaunches")
        )

        val network = fetchNetworkInfo(now)
        val payload = buildPayload(
            appId = appId,
            appVersion = appVersion,
            deviceId = deviceId,
            installedAt = mergedInstalledAt,
            lastSeenAt = now,
            launchCount = mergedLaunchCount,
            recentLaunches = mergedRecent,
            context = context,
            network = network
        )

        val commitMsg = if (remote.sha == null) {
            "stats($appId): register device $deviceId"
        } else {
            "stats($appId): ping $deviceId ($appVersion)"
        }

        val ok = uploadRemoteFile(
            provider = provider,
            repo = repo,
            branch = branch,
            filePath = filePath,
            token = token,
            sha = remote.sha,
            commitMessage = commitMsg,
            jsonContent = payload.toString(2) + "\n"
        )
        if (ok) {
            AppLogger.i(TAG, "Uploaded usage stats ($commitMsg)")
        } else {
            AppLogger.w(TAG, "Failed to upload usage stats ($commitMsg)")
        }
    }

    private fun buildPayload(
        appId: String,
        appVersion: String,
        deviceId: String,
        installedAt: String,
        lastSeenAt: String,
        launchCount: Int,
        recentLaunches: List<String>,
        context: Context,
        network: NetworkInfo
    ): JSONObject {
        val deviceName = runCatching {
            Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL.orEmpty()

        val arch = Build.SUPPORTED_ABIS.firstOrNull()
            ?: System.getProperty("os.arch")
            ?: "unknown"

        val deviceObj = JSONObject().apply {
            put("username", Build.USER?.takeIf { it.isNotBlank() } ?: "android")
            put("computerName", deviceName)
            put("manufacturer", Build.MANUFACTURER.orEmpty())
            put("model", Build.MODEL.orEmpty())
            put("os", "Android ${Build.VERSION.RELEASE ?: "unknown"} (API ${Build.VERSION.SDK_INT})")
            put("arch", arch)
        }

        val networkObj = JSONObject().apply {
            put("ip", network.ip)
            put("country", network.country)
            put("region", network.region)
            put("city", network.city)
            put("isp", network.isp)
            put("updatedAt", network.updatedAt)
        }

        return JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("appId", appId)
            put("appVersion", appVersion)
            put("deviceId", deviceId)
            put("installedAt", installedAt)
            put("lastSeenAt", lastSeenAt)
            put("launchCount", launchCount)
            put("recentLaunches", JSONArray(recentLaunches))
            put("device", deviceObj)
            put("network", networkObj)
        }
    }

    private fun getOrCreateDeviceId(
        context: Context,
        prefs: android.content.SharedPreferences
    ): String {
        prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.length in 16..32 }?.let { return it }

        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull()

        val seed = if (!androidId.isNullOrBlank() && androidId != "9774d56d682e549c") {
            "netpulse:$androidId"
        } else {
            "netpulse:${UUID.randomUUID()}"
        }
        val hash = sha256Hex(seed).substring(0, 16)
        prefs.edit().putString(KEY_DEVICE_ID, hash).apply()
        return hash
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(Locale.US, it) }
    }

    private fun nowIso8601(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        return fmt.format(Date())
    }

    private fun loadRecentLaunches(rawJson: String?): MutableList<String> {
        if (rawJson.isNullOrBlank()) return mutableListOf()
        return runCatching {
            val arr = JSONArray(rawJson)
            MutableList(arr.length()) { idx -> arr.optString(idx) }
                .filter { it.isNotBlank() }
                .toMutableList()
        }.getOrDefault(mutableListOf())
    }

    private fun mergeRecentLaunches(
        now: String,
        local: List<String>,
        remote: JSONArray?
    ): List<String> {
        val merged = linkedSetOf<String>()
        merged.add(now)
        local.forEach { if (it.isNotBlank()) merged.add(it) }
        if (remote != null) {
            for (i in 0 until remote.length()) {
                val item = remote.optString(i)
                if (item.isNotBlank()) merged.add(item)
            }
        }
        return merged.sortedDescending().take(MAX_RECENT_LAUNCHES)
    }

    private fun fetchNetworkInfo(now: String): NetworkInfo {
        runCatching {
            val resp = httpRequest("GET", "https://ipwho.is/?lang=zh-CN", emptyMap(), null)
            if (resp.first in 200..299) {
                val json = JSONObject(resp.second)
                if (json.optBoolean("success", false)) {
                    val conn = json.optJSONObject("connection")
                    return NetworkInfo(
                        ip = json.optString("ip"),
                        country = json.optString("country"),
                        region = json.optString("region"),
                        city = json.optString("city"),
                        isp = conn?.optString("isp").orEmpty(),
                        updatedAt = now
                    )
                }
            }
        }
        runCatching {
            val resp = httpRequest("GET", "https://api.ipify.org?format=json", emptyMap(), null)
            if (resp.first in 200..299) {
                val json = JSONObject(resp.second)
                return NetworkInfo(
                    ip = json.optString("ip"),
                    updatedAt = now
                )
            }
        }
        return NetworkInfo(updatedAt = now)
    }

    private fun fetchRemoteFile(
        provider: String,
        repo: String,
        branch: String,
        filePath: String,
        token: String
    ): RemoteFileState {
        return runCatching {
            val url = if (provider == "gitee") {
                "https://gitee.com/api/v5/repos/$repo/contents/$filePath?ref=$branch&access_token=$token"
            } else {
                "https://api.github.com/repos/$repo/contents/$filePath?ref=$branch"
            }
            val headers = if (provider == "gitee") {
                emptyMap()
            } else {
                mapOf(
                    "Authorization" to "Bearer $token",
                    "Accept" to "application/vnd.github+json"
                )
            }
            val (code, body) = httpRequest("GET", url, headers, null)
            if (code !in 200..299 || body.isBlank()) {
                return RemoteFileState(null, null)
            }
            val json = JSONObject(body)
            val sha = json.optString("sha").takeIf { it.isNotBlank() } ?: return RemoteFileState(null, null)
            val encoded = json.optString("content").replace("\n", "").replace("\r", "")
            val decodedPayload = if (encoded.isNotBlank()) {
                runCatching {
                    val bytes = Base64.decode(encoded, Base64.DEFAULT)
                    JSONObject(String(bytes, StandardCharsets.UTF_8))
                }.getOrNull()
            } else {
                null
            }
            RemoteFileState(sha, decodedPayload)
        }.getOrDefault(RemoteFileState(null, null))
    }

    private fun uploadRemoteFile(
        provider: String,
        repo: String,
        branch: String,
        filePath: String,
        token: String,
        sha: String?,
        commitMessage: String,
        jsonContent: String
    ): Boolean {
        val base64Content = Base64.encodeToString(
            jsonContent.toByteArray(StandardCharsets.UTF_8),
            Base64.NO_WRAP
        )
        val bodyJson = JSONObject().apply {
            put("message", commitMessage)
            put("content", base64Content)
            put("branch", branch)
            if (sha != null) put("sha", sha)
            if (provider == "gitee") put("access_token", token)
        }

        val (method, url, headers) = if (provider == "gitee") {
            val m = if (sha == null) "POST" else "PUT"
            Triple(
                m,
                "https://gitee.com/api/v5/repos/$repo/contents/$filePath",
                mapOf("Content-Type" to "application/json; charset=UTF-8")
            )
        } else {
            Triple(
                "PUT",
                "https://api.github.com/repos/$repo/contents/$filePath",
                mapOf(
                    "Authorization" to "Bearer $token",
                    "Accept" to "application/vnd.github+json",
                    "Content-Type" to "application/json; charset=UTF-8"
                )
            )
        }

        val (code, _) = httpRequest(method, url, headers, bodyJson.toString())
        return code in 200..299
    }

    private fun httpRequest(
        method: String,
        urlString: String,
        headers: Map<String, String>,
        body: String?
    ): Pair<Int, String> {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = HTTP_TIMEOUT_MS
            readTimeout = HTTP_TIMEOUT_MS
            setRequestProperty("User-Agent", "NetPulse/${BuildConfig.VERSION_NAME}")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) {
                doOutput = true
            }
        }
        try {
            if (body != null) {
                OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                    writer.write(body)
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let {
                BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).use { reader ->
                    reader.readText()
                }
            }.orEmpty()
            return code to text
        } finally {
            conn.disconnect()
        }
    }
}
