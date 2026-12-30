package com.muerzhi.app

import org.json.JSONArray
import org.json.JSONObject

data class SlabRef(val offset: Long, val len: Int)

data class CaptureItem(
    val id: Long,
    val timestampMs: Long,
    val uid: Int,
    val protocol: String,
    val method: String,
    val host: String,
    val path: String,
    val status: Int,
    val latencyMs: Long,
    val reqSize: Long,
    val resSize: Long,
    val reqHeaders: List<Pair<String, String>>,
    val resHeaders: List<Pair<String, String>>,
    val reqBodyRef: SlabRef?,
    val resBodyRef: SlabRef?
) {
    val isBypass: Boolean
        get() = protocol.equals("BYPASS", ignoreCase = true)

    val isTlsFailure: Boolean
        get() = protocol.equals("TLS-ERR", ignoreCase = true)

    val fullUrl: String
        get() = if (path.startsWith("http://", ignoreCase = true) || path.startsWith("https://", ignoreCase = true)) {
            path.removePrefix("http://").removePrefix("https://")
        } else {
            "$host$path"
        }
    val fullSchemeUrl: String
        get() = if (path.startsWith("http://", ignoreCase = true) || path.startsWith("https://", ignoreCase = true)) {
            path
        } else {
            "${if (protocol.equals("HTTPS", ignoreCase = true) || isBypass || isTlsFailure) "https" else "http"}://$host$path"
        }
    val contentType: String
        get() = resHeaders.firstOrNull { it.first.equals("content-type", ignoreCase = true) }?.second.orEmpty()
    val isImage: Boolean
        get() = contentType.contains("image/", ignoreCase = true) ||
            path.substringBefore('?').lowercase().let {
                it.endsWith(".png") || it.endsWith(".jpg") || it.endsWith(".jpeg") ||
                    it.endsWith(".webp") || it.endsWith(".gif")
            }
    val isVideo: Boolean
        get() = contentType.contains("video/", ignoreCase = true) ||
            path.substringBefore('?').lowercase().let {
                it.endsWith(".mp4") || it.endsWith(".webm") || it.endsWith(".mkv") || it.endsWith(".mov")
            }
}

object NativeBridge {
    @Volatile
    var isLoaded: Boolean = false
        private set

    init {
        try {
            System.loadLibrary("muerzhi_core")
            isLoaded = true
        } catch (_: UnsatisfiedLinkError) {
            isLoaded = false
        }
    }

    external fun nativeInit(dataDir: String): Int
    external fun nativeIsInitialized(): Boolean
    external fun nativeStartProxy(bindAddr: String): Int
    external fun nativeStop()
    external fun nativeGetCaPem(): String
    external fun nativeListCapturesJson(limit: Int, filter: String): String
    external fun nativeReadPayloadText(offset: Long, len: Int): String
    external fun nativeReadPayloadBytes(offset: Long, len: Int): ByteArray
    external fun nativeIsProxyActive(): Boolean
    external fun nativeClearCaptures()
    external fun nativeDecryptWeChatVideo(data: ByteArray, decodeKey: String): ByteArray
    external fun nativeGetTlsFailedUidsJson(): String
    external fun nativeSetBypassDomainsJson(domainsJson: String)
    external fun nativeGetBypassDomainsJson(): String
    external fun nativeGetAutoBypassDomainsJson(): String
    external fun nativeSetAutoBypassEnabled(enabled: Boolean)
    external fun nativeIsAutoBypassEnabled(): Boolean
    external fun nativeClearAutoBypass()
    external fun nativeRemoveAutoBypass(host: String)

    fun isEngineReady(): Boolean = isLoaded && runCatching { nativeIsInitialized() }.getOrDefault(false)

    fun getTlsFailedUids(): Set<Int> {
        if (!isLoaded) return emptySet()
        return runCatching {
            val arr = JSONArray(nativeGetTlsFailedUidsJson())
            HashSet<Int>(arr.length()).apply {
                for (i in 0 until arr.length()) {
                    add(arr.optInt(i))
                }
            }
        }.getOrDefault(emptySet())
    }

    fun setManualBypassDomains(domains: List<String>) {
        if (!isLoaded) return
        runCatching {
            nativeSetBypassDomainsJson(JSONArray(domains).toString())
        }
    }

    fun getManualBypassDomains(): List<String> {
        if (!isLoaded) return emptyList()
        return parseStringArrayJson(runCatching { nativeGetBypassDomainsJson() }.getOrDefault("[]"))
    }

    fun getAutoBypassDomains(): List<String> {
        if (!isLoaded) return emptyList()
        return parseStringArrayJson(runCatching { nativeGetAutoBypassDomainsJson() }.getOrDefault("[]"))
    }

    fun setAutoBypassEnabled(enabled: Boolean) {
        if (!isLoaded) return
        runCatching { nativeSetAutoBypassEnabled(enabled) }
    }

    fun isAutoBypassEnabled(): Boolean {
        if (!isLoaded) return true
        return runCatching { nativeIsAutoBypassEnabled() }.getOrDefault(true)
    }

    fun clearAutoBypassDomains() {
        if (!isLoaded) return
        runCatching { nativeClearAutoBypass() }
    }

    fun removeAutoBypassDomain(host: String) {
        if (!isLoaded) return
        runCatching { nativeRemoveAutoBypass(host) }
    }

    fun listCaptures(limit: Int = 200, filter: String = ""): List<CaptureItem> {
        if (!isLoaded) return emptyList()
        val raw = nativeListCapturesJson(limit, filter)
        val arr = JSONArray(raw)
        val result = ArrayList<CaptureItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            result.add(
                CaptureItem(
                    id = o.optLong("id"),
                    timestampMs = o.optLong("timestamp_ms"),
                    uid = o.optInt("uid"),
                    protocol = o.optString("protocol"),
                    method = o.optString("method"),
                    host = o.optString("host"),
                    path = o.optString("path"),
                    status = o.optInt("status"),
                    latencyMs = o.optLong("latency_ms"),
                    reqSize = o.optLong("req_size"),
                    resSize = o.optLong("res_size"),
                    reqHeaders = parseHeaders(o.optJSONArray("req_headers")),
                    resHeaders = parseHeaders(o.optJSONArray("res_headers")),
                    reqBodyRef = parseSlabRef(o.optJSONObject("req_body_ref")),
                    resBodyRef = parseSlabRef(o.optJSONObject("res_body_ref"))
                )
            )
        }
        return result
    }

    private fun parseStringArrayJson(raw: String): List<String> {
        return runCatching {
            val arr = JSONArray(raw)
            ArrayList<String>(arr.length()).apply {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseHeaders(arr: JSONArray?): List<Pair<String, String>> {
        if (arr == null) return emptyList()
        val list = ArrayList<Pair<String, String>>(arr.length())
        for (i in 0 until arr.length()) {
            val pair = arr.optJSONArray(i) ?: continue
            if (pair.length() >= 2) {
                list.add(pair.optString(0) to pair.optString(1))
            }
        }
        return list
    }

    private fun parseSlabRef(obj: JSONObject?): SlabRef? {
        if (obj == null) return null
        return SlabRef(obj.optLong("offset"), obj.optInt("len"))
    }
}
