package com.muerzhi.app

import android.content.Context
import org.json.JSONArray

object BypassRuleStore {
    private const val PREFS_NAME = "muerzhi_bypass_rules"
    private const val KEY_MANUAL_DOMAINS = "manual_domains"
    private const val KEY_AUTO_BYPASS_ENABLED = "auto_bypass_enabled"

    fun normalizeDomainPattern(raw: String): String {
        var s = raw.trim().lowercase()
        if (s.isEmpty()) return ""
        s = s.removePrefix("https://").removePrefix("http://")
        s = s.substringBefore('/').substringBefore('?').substringBefore('#')
        if (s.startsWith("*.")) {
            s = s.removePrefix("*.")
        } else if (s.startsWith(".")) {
            s = s.removePrefix(".")
        }
        val colonIdx = s.lastIndexOf(':')
        if (colonIdx > 0 && !s.substring(0, colonIdx).contains(':')) {
            val portPart = s.substring(colonIdx + 1)
            if (portPart.isNotEmpty() && portPart.all { it.isDigit() }) {
                s = s.substring(0, colonIdx)
            }
        }
        return s.trim()
    }

    fun matchesDomain(host: String, pattern: String): Boolean {
        val h = normalizeDomainPattern(host)
        val p = normalizeDomainPattern(pattern)
        if (h.isEmpty() || p.isEmpty()) return false
        return h == p || h.endsWith(".$p")
    }

    fun getManualDomains(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_MANUAL_DOMAINS, "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val item = normalizeDomainPattern(arr.optString(i))
                    if (item.isNotEmpty()) add(item)
                }
            }.distinct().sorted()
        }.getOrDefault(emptyList())
    }

    fun saveManualDomains(context: Context, domains: List<String>) {
        val cleaned = domains.map(::normalizeDomainPattern)
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_MANUAL_DOMAINS, JSONArray(cleaned).toString()).apply()
        NativeBridge.setManualBypassDomains(cleaned)
    }

    fun addManualDomain(context: Context, raw: String): String? {
        val normalized = normalizeDomainPattern(raw)
        if (normalized.isEmpty()) return null
        val current = getManualDomains(context).toMutableList()
        if (!current.contains(normalized)) {
            current.add(normalized)
            saveManualDomains(context, current)
        }
        return normalized
    }

    fun removeManualDomain(context: Context, domain: String) {
        val normalized = normalizeDomainPattern(domain)
        val updated = getManualDomains(context).filterNot { it == normalized }
        saveManualDomains(context, updated)
    }

    fun isAutoBypassEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_AUTO_BYPASS_ENABLED, true)
    }

    fun setAutoBypassEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_AUTO_BYPASS_ENABLED, enabled).apply()
        NativeBridge.setAutoBypassEnabled(enabled)
    }

    fun syncToNative(context: Context) {
        if (!NativeBridge.isLoaded) return
        NativeBridge.setManualBypassDomains(getManualDomains(context))
        NativeBridge.setAutoBypassEnabled(isAutoBypassEnabled(context))
    }
}
