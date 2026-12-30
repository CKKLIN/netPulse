package com.muerzhi.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BypassRuleStoreTest {

    @Test
    fun normalizeDomainPattern_stripsSchemesWildcardsPortsAndPaths() {
        assertEquals("api.douyin.com", BypassRuleStore.normalizeDomainPattern("https://Api.Douyin.Com:443/aweme/v1?x=1"))
        assertEquals("snssdk.com", BypassRuleStore.normalizeDomainPattern("*.snssdk.com"))
        assertEquals("example.org", BypassRuleStore.normalizeDomainPattern("  .Example.Org:8443  "))
        assertEquals("", BypassRuleStore.normalizeDomainPattern("   "))
    }

    @Test
    fun matchesDomain_matchesExactAndSubdomainsOnly() {
        assertTrue(BypassRuleStore.matchesDomain("aweme.snssdk.com", "snssdk.com"))
        assertTrue(BypassRuleStore.matchesDomain("snssdk.com", "snssdk.com"))
        assertFalse(BypassRuleStore.matchesDomain("fakesnssdk.com", "snssdk.com"))
    }
}
