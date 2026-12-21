package com.example.agentpad.data

import org.json.JSONObject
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
        assertNotNull(NetworkGuard.validateBaseUrl("http://api.example.com/v1"))
        assertNotNull(NetworkGuard.validateBaseUrl("http://192.168.1.10:18181/v1"))
        assertNotNull(NetworkGuard.validateBaseUrl("https://user:pass@api.example.com/v1"))
        assertNotNull(NetworkGuard.validateBaseUrl("ftp://example.com/v1"))
        assertNotNull(NetworkGuard.validateBaseUrl(""))
        assertTrue(NetworkGuard.isLoopbackHost("LOCALHOST."))
    }

    @Test
    fun inferenceSettingsDefaultsAndRoundTrip() {
        val defaults = AppSettings()
        assertEquals(6, defaults.localThreads)
        assertEquals(6, defaults.localThreadsBatch)
        assertTrue(defaults.localFlashAttention)
        assertEquals(KvCacheType.Q8_0, defaults.localKvCacheType)
        assertTrue(defaults.localUseMmap)
        assertTrue(defaults.compactToolResults)
        val restored = AppSettings.fromJson(JSONObject(defaults.toJson().toString()))
        assertEquals(6, restored.localThreads)
        assertEquals(6, restored.localThreadsBatch)
        assertTrue(restored.localFlashAttention)
        assertEquals(KvCacheType.Q8_0, restored.localKvCacheType)
        assertTrue(restored.localUseMmap)
        assertTrue(restored.compactToolResults)
        // 越界值会夹到 2..8，非法枚举回落到 Q8_0
        val bad = JSONObject().put("localThreads", 99).put("localKvCacheType", "NOPE").put("localFlashAttention", false)
        val sanitized = AppSettings.fromJson(bad)
        assertEquals(8, sanitized.localThreads)
        assertEquals(KvCacheType.Q8_0, sanitized.localKvCacheType)
        assertEquals(false, sanitized.localFlashAttention)
        // 额外验证：https 任意端口通过、非回环 http 被拒绝
        assertNull(NetworkGuard.validateBaseUrl("https://example.org:8443/v1"))
        assertNotNull(NetworkGuard.validateBaseUrl("http://example.org/v1"))
    }
}
