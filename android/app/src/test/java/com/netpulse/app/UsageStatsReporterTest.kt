package com.netpulse.app

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageStatsReporterTest {

    @Test
    fun normalizeRepo_handlesShortAndFullUrls() {
        assertEquals(
            "CKKLIN/Application-Usage-Statistics",
            UsageStatsReporter.normalizeRepo("CKKLIN/Application-Usage-Statistics")
        )
        assertEquals(
            "CKKLIN/Application-Usage-Statistics",
            UsageStatsReporter.normalizeRepo("https://github.com/CKKLIN/Application-Usage-Statistics.git")
        )
        assertEquals(
            "ckklin/application-usage-statistics",
            UsageStatsReporter.normalizeRepo("https://gitee.com/ckklin/application-usage-statistics.git/")
        )
    }

    @Test
    fun sha256Hex_matchesSpecLengthAndLowercaseHex() {
        val deviceId = UsageStatsReporter.sha256Hex("netpulse:sample-android-id").substring(0, 16)
        assertEquals(16, deviceId.length)
        assertTrue(deviceId.matches(Regex("^[0-9a-f]{16}$")))
    }

    @Test
    fun nowFormatted_matchesExpectedPattern() {
        val now = UsageStatsReporter.nowFormatted()
        assertTrue(
            "Expected yyyy-MM-dd HH:mm:ss, got: $now",
            now.matches(Regex("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}$"))
        )
    }

    @Test
    fun mergeRecentLaunches_sortsFormattedAndLegacyTimestampsAndCapsAt20() {
        val remote = JSONArray(
            listOf(
                "2026-12-23T08:00:00+00:00", // 16:00:00+08:00
                "2026-12-23 15:00:00"
            )
        )
        val local = (1..25).map { idx ->
            val minute = idx.toString().padStart(2, '0')
            "2026-12-23 14:$minute:00"
        }
        val merged = UsageStatsReporter.mergeRecentLaunches(
            now = "2026-12-23 17:00:00",
            local = local,
            remote = remote
        )

        assertEquals(20, merged.size)
        assertEquals("2026-12-23 17:00:00", merged[0])
        assertEquals("2026-12-23 15:00:00", merged[2])
        assertTrue(merged.all { it.matches(Regex("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}$")) })
    }

    @Test
    fun normalizeTimestamp_convertsIso8601ToStandardFormat() {
        val normalized = UsageStatsReporter.normalizeTimestamp("2026-12-23T17:48:09+08:00")
        assertTrue(normalized.matches(Regex("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}$")))
        assertEquals(
            "2026-12-23 18:14:58",
            UsageStatsReporter.normalizeTimestamp("2026-12-23 18:14:58")
        )
    }
}
