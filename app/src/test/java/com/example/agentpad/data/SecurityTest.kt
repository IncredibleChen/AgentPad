package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityTest {

    @Test
    fun networkGuardAllowsHttpsAndLoopbackHttpOnly() {
        assertNull(NetworkGuard.validateBaseUrl("https://api.example.com/v1"))
        assertNull(NetworkGuard.validateBaseUrl("http://127.0.0.1:18181/v1"))
        assertNull(NetworkGuard.validateBaseUrl("http://localhost:8080/v1"))
        assertNull(NetworkGuard.validateBaseUrl("http://10.0.2.2:8080/v1"))
        assertNull(NetworkGuard.validateBaseUrl("https://example.org:8443/v1"))
        assertNotNull(NetworkGuard.validateBaseUrl("http://api.example.com/v1"))
        assertNotNull(NetworkGuard.validateBaseUrl("http://192.168.1.10:18181/v1"))
        assertNotNull(NetworkGuard.validateBaseUrl("https://user:pass@api.example.com/v1"))
        assertNotNull(NetworkGuard.validateBaseUrl("ftp://example.com/v1"))
        assertNotNull(NetworkGuard.validateBaseUrl(""))
        assertTrue(NetworkGuard.isLoopbackHost("LOCALHOST."))
    }

    @Test
    fun toolUrlFollowsSameOutboundPolicyAndBlocksMetadataEndpoints() {
        // 与远程 API 一致：仅 https 或本机回环 http
        assertNull(NetworkGuard.validateToolUrl("https://api.example.com/tools/weather"))
        assertNull(NetworkGuard.validateToolUrl("http://127.0.0.1:9000/action"))
        assertNotNull(NetworkGuard.validateToolUrl("http://api.example.com/tools/weather"))
        assertNotNull(NetworkGuard.validateToolUrl("http://192.168.1.20:8080/action"))
        assertNotNull(NetworkGuard.validateToolUrl("file:///etc/passwd"))
        // 链路本地 / 云元数据端点（含 https）一律拒绝
        assertNotNull(NetworkGuard.validateToolUrl("https://169.254.169.254/latest/meta-data"))
        assertNotNull(NetworkGuard.validateToolUrl("https://metadata.google.internal/computeMetadata/v1"))
        assertNotNull(NetworkGuard.validateToolUrl("https://[fe80::1]/x"))
        assertNotNull(NetworkGuard.validateToolUrl("https://100.100.100.200/latest/meta-data"))
    }

    @Test
    fun settingsSanitizerClampsOnlyMobiInferEngineFields() {
        val raw = AppSettings(
            miContextSize = 100,
            miMemoryBudgetMb = -5,
            miMaxTokens = 99_999,
            miTemperature = 3f,
        )
        val clean = LocalParamBounds.sanitizeSettingsValue(raw)
        assertEquals(4096, clean.miContextSize)
        assertEquals(0, clean.miMemoryBudgetMb)
        assertEquals(32768, clean.miMaxTokens)
        assertEquals(2f, clean.miTemperature, 0f)

        val upper = LocalParamBounds.sanitizeSettingsValue(
            AppSettings(miContextSize = 999_999, miMemoryBudgetMb = 40_000, miMaxTokens = 1, miTemperature = -1f),
        )
        assertEquals(131072, upper.miContextSize)
        assertEquals(32768, upper.miMemoryBudgetMb)
        assertEquals(256, upper.miMaxTokens)
        assertEquals(0f, upper.miTemperature, 0f)

        // 合法值保持不变
        val valid = AppSettings(miContextSize = 16384, miMemoryBudgetMb = 8000, miMaxTokens = 2048, miTemperature = 0.7f)
        assertEquals(valid, LocalParamBounds.sanitizeSettingsValue(valid))
    }
}
