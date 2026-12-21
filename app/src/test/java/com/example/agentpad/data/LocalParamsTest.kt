package com.example.agentpad.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalParamsTest {

    @Test
    fun boundsValidateEdgesAndRejectIllegalValues() {
        assertNull(LocalParamBounds.validateContext(1024))
        assertNull(LocalParamBounds.validateContext(8192))
        assertNotNull(LocalParamBounds.validateContext(1023))
        assertNotNull(LocalParamBounds.validateContext(8193))

        assertNull(LocalParamBounds.validateThreads(1))
        assertNull(LocalParamBounds.validateThreads(8))
        assertNotNull(LocalParamBounds.validateThreads(0))
        assertNotNull(LocalParamBounds.validateThreads(9))

        assertNull(LocalParamBounds.validateMaxTokens(64))
        assertNull(LocalParamBounds.validateMaxTokens(4096))
        assertNotNull(LocalParamBounds.validateMaxTokens(63))
        assertNotNull(LocalParamBounds.validateMaxTokens(4097))

        assertNull(LocalParamBounds.validateNBatch(64))
        assertNull(LocalParamBounds.validateNBatch(8192))
        assertNotNull(LocalParamBounds.validateNBatch(63))
        assertNull(LocalParamBounds.validateNUBatch(32))
        assertNull(LocalParamBounds.validateNUBatch(4096))
        assertNotNull(LocalParamBounds.validateNUBatch(31))
        assertNull(LocalParamBounds.validateBatchPair(2048, 512))
        assertNull(LocalParamBounds.validateBatchPair(64, 64))
        assertNotNull(LocalParamBounds.validateBatchPair(1024, 2048))

        assertNull(LocalParamBounds.validateNGpuLayers(-1))
        assertNull(LocalParamBounds.validateNGpuLayers(0))
        assertNull(LocalParamBounds.validateNGpuLayers(256))
        assertNotNull(LocalParamBounds.validateNGpuLayers(-2))
        assertNotNull(LocalParamBounds.validateNGpuLayers(257))

        assertNull(LocalParamBounds.validateNSeqMax(1))
        assertNull(LocalParamBounds.validateNSeqMax(4))
        assertNotNull(LocalParamBounds.validateNSeqMax(0))
        assertNotNull(LocalParamBounds.validateNSeqMax(5))

        assertNull(LocalParamBounds.validateMaxToolRounds(1))
        assertNull(LocalParamBounds.validateMaxToolRounds(8))
        assertNotNull(LocalParamBounds.validateMaxToolRounds(0))
        assertNotNull(LocalParamBounds.validateMaxToolRounds(9))

        assertNull(LocalParamBounds.validateToolCompactCap(0))
        assertNull(LocalParamBounds.validateToolCompactCap(128))
        assertNull(LocalParamBounds.validateToolCompactCap(2048))
        assertNotNull(LocalParamBounds.validateToolCompactCap(127))
        assertNotNull(LocalParamBounds.validateToolCompactCap(2049))

        assertNull(LocalParamBounds.validateTemperature(0f))
        assertNull(LocalParamBounds.validateTemperature(2f))
        assertNotNull(LocalParamBounds.validateTemperature(-0.1f))
        assertNotNull(LocalParamBounds.validateTemperature(2.1f))
        assertNotNull(LocalParamBounds.validateTemperature(Float.NaN))

        assertNull(LocalParamBounds.validateTopP(0.01f))
        assertNull(LocalParamBounds.validateTopP(1f))
        assertNotNull(LocalParamBounds.validateTopP(0f))
        assertNotNull(LocalParamBounds.validateTopP(1.1f))
        assertNull(LocalParamBounds.validateTopK(0))
        assertNull(LocalParamBounds.validateTopK(256))
        assertNotNull(LocalParamBounds.validateTopK(-1))
        assertNotNull(LocalParamBounds.validateTopK(257))

        assertNull(LocalParamBounds.validateMinP(0f))
        assertNull(LocalParamBounds.validateMinP(1f))
        assertNotNull(LocalParamBounds.validateMinP(1.2f))

        assertNull(LocalParamBounds.validateRepetitionPenalty(0.5f))
        assertNull(LocalParamBounds.validateRepetitionPenalty(2f))
        assertNotNull(LocalParamBounds.validateRepetitionPenalty(0.4f))
        assertNotNull(LocalParamBounds.validateRepetitionPenalty(2.1f))
        assertNull(LocalParamBounds.validatePresencePenalty(0f))
        assertNull(LocalParamBounds.validatePresencePenalty(2f))
        assertNotNull(LocalParamBounds.validatePresencePenalty(2.1f))
        assertNull(LocalParamBounds.validateFrequencyPenalty(0f))
        assertNull(LocalParamBounds.validateFrequencyPenalty(2f))
        assertNotNull(LocalParamBounds.validateFrequencyPenalty(-0.1f))

        assertNull(LocalParamBounds.validateSeed(0))
        assertNull(LocalParamBounds.validateSeed(Int.MAX_VALUE))
        assertNotNull(LocalParamBounds.validateSeed(-1))
    }

    @Test
    fun powerModeAliasesMatchOfficialEnumValues() {
        val expected = mapOf(
            "low_power_saver" to 0,
            "power_saver" to 1,
            "high_power_saver" to 2,
            "low_balanced" to 3,
            "balanced" to 4,
            "high_performance" to 5,
            "sustained_high_performance" to 6,
            "burst" to 7,
        )
        assertEquals(8, PowerMode.entries.size)
        expected.forEach { (alias, cValue) ->
            val mode = PowerMode.fromAliasOrDefault(alias)
            assertEquals(alias, mode.wire)
            assertEquals(cValue, mode.cValue)
        }
        assertEquals(PowerMode.BURST, PowerMode.fromAliasOrDefault(null))
        assertEquals(PowerMode.BURST, PowerMode.fromAliasOrDefault(""))
        assertEquals(PowerMode.BURST, PowerMode.fromAliasOrDefault(" default "))
        assertEquals(PowerMode.BURST, PowerMode.fromAliasOrDefault("nope"))
        assertEquals(PowerMode.BURST, PowerMode.fromAliasOrDefault("BURST"))
    }

    @Test
    fun contextMemoryWarningOnlyTriggersForLargeWindowOnTightRam() {
        val ram12 = 12L * 1024 * 1024 * 1024
        val ram16 = 16L * 1024 * 1024 * 1024
        assertNull(LocalParamBounds.contextMemoryWarning(6144, "local/qwen3.5-9b-ud-q4_k_xl", ram12))
        assertNotNull(LocalParamBounds.contextMemoryWarning(6192, "local/qwen3.5-9b-ud-q4_k_xl", ram12))
        assertNotNull(LocalParamBounds.contextMemoryWarning(8192, "local/qwen3.5-9b-ud-q4_k_xl", ram12))
        assertNull(LocalParamBounds.contextMemoryWarning(8192, "unsloth/qwen3-4b", ram16))
    }

    @Test
    fun newSettingsFieldsPersistRoundTripAndSanitizeOutOfRange() {
        val defaults = AppSettings()
        assertEquals(2048, defaults.localNBatch)
        assertEquals(512, defaults.localNUBatch)
        assertEquals(-1, defaults.localNGpuLayers)
        assertEquals(1, defaults.localNSeqMax)
        assertEquals(PowerMode.BURST, defaults.localPowerMode)
        assertEquals(4, defaults.localMaxToolRounds)
        assertEquals(0, defaults.localCompactToolMaxTokens)
        assertEquals(false, defaults.localForceNoThinkingOnTool)

        val custom = AppSettings(
            localContext = 6144,
            localCompute = LocalCompute.NPU,
            localThreads = 4,
            localThreadsBatch = 8,
            localNBatch = 1024,
            localNUBatch = 256,
            localNGpuLayers = 12,
            localNSeqMax = 2,
            localPowerMode = PowerMode.POWER_SAVER,
            localMaxToolRounds = 6,
            localCompactToolMaxTokens = 512,
            localForceNoThinkingOnTool = true,
        )
        val restored = AppSettings.fromJson(JSONObject(custom.toJson().toString()))
        assertEquals(6144, restored.localContext)
        assertEquals(LocalCompute.NPU, restored.localCompute)
        assertEquals(4, restored.localThreads)
        assertEquals(8, restored.localThreadsBatch)
        assertEquals(1024, restored.localNBatch)
        assertEquals(256, restored.localNUBatch)
        assertEquals(12, restored.localNGpuLayers)
        assertEquals(2, restored.localNSeqMax)
        assertEquals(PowerMode.POWER_SAVER, restored.localPowerMode)
        assertEquals("power_saver", restored.toJson().optString("localPowerMode"))
        assertEquals(6, restored.localMaxToolRounds)
        assertEquals(512, restored.localCompactToolMaxTokens)
        assertEquals(true, restored.localForceNoThinkingOnTool)

        val opts = restored.localInferenceOptions()
        assertEquals(4, opts.threads)
        assertEquals(8, opts.threadsBatch)
        assertEquals(1024, opts.nBatch)
        assertEquals(256, opts.nUBatch)
        assertEquals(12, opts.nGpuLayers)
        assertEquals(2, opts.nSeqMax)
        assertEquals(PowerMode.POWER_SAVER, opts.powerMode)

        val dirty = JSONObject()
            .put("localContext", 999)
            .put("localThreads", 0)
            .put("localThreadsBatch", 99)
            .put("localNBatch", 10)
            .put("localNUBatch", 99999)
            .put("localNGpuLayers", -9)
            .put("localNSeqMax", 99)
            .put("localPowerMode", "not_a_mode")
            .put("localMaxToolRounds", -2)
            .put("localCompactToolMaxTokens", 99999)
            .put("localForceNoThinkingOnTool", true)
        val sanitized = AppSettings.fromJson(dirty)
        assertEquals(LocalParamBounds.DEFAULT_CONTEXT, sanitized.localContext)
        assertEquals(1, sanitized.localThreads)
        assertEquals(8, sanitized.localThreadsBatch)
        assertEquals(64, sanitized.localNBatch)
        assertEquals(64, sanitized.localNUBatch)
        assertTrue(sanitized.localNUBatch <= sanitized.localNBatch)
        assertEquals(-1, sanitized.localNGpuLayers)
        assertEquals(4, sanitized.localNSeqMax)
        assertEquals(PowerMode.BURST, sanitized.localPowerMode)
        assertEquals(1, sanitized.localMaxToolRounds)
        assertEquals(2048, sanitized.localCompactToolMaxTokens)
        assertTrue(sanitized.localForceNoThinkingOnTool)

        val dirtyOpts = LocalInferenceOptions(
            threads = 0, threadsBatch = 99, nBatch = 10, nUBatch = 99999,
            nGpuLayers = -9, nSeqMax = 99, powerMode = PowerMode.HIGH_PERFORMANCE,
        ).sanitized()
        assertEquals(1, dirtyOpts.threads)
        assertEquals(8, dirtyOpts.threadsBatch)
        assertEquals(64, dirtyOpts.nBatch)
        assertEquals(64, dirtyOpts.nUBatch)
        assertEquals(-1, dirtyOpts.nGpuLayers)
        assertEquals(4, dirtyOpts.nSeqMax)
        assertEquals(PowerMode.HIGH_PERFORMANCE, dirtyOpts.powerMode)
    }

    @Test
    fun nullableSamplingOverridesRoundTripAndAutoDefaults() {
        val auto = ProviderProfile(name = "local-auto")
        val autoJson = JSONObject(auto.toJson().toString())
        assertTrue(!autoJson.has("temperature"))
        assertTrue(!autoJson.has("topP"))
        assertTrue(!autoJson.has("topK"))
        assertTrue(!autoJson.has("seed"))
        val autoRestored = ProviderProfile.fromJson(autoJson)
        assertNull(autoRestored.temperature)
        assertNull(autoRestored.topP)
        assertNull(autoRestored.topK)
        assertNull(autoRestored.minP)
        assertNull(autoRestored.repetitionPenalty)
        assertNull(autoRestored.presencePenalty)
        assertNull(autoRestored.frequencyPenalty)
        assertNull(autoRestored.seed)

        val explicit = ProviderProfile(
            name = "local-explicit",
            temperature = 0.85f,
            topP = 0.75f,
            topK = 33,
            minP = 0.07f,
            repetitionPenalty = 1.2f,
            presencePenalty = 0.4f,
            frequencyPenalty = 0.3f,
            seed = 12345,
        )
        val restored = ProviderProfile.fromJson(JSONObject(explicit.toJson().toString()))
        assertEquals(0.85f, restored.temperature ?: 0f, 0.001f)
        assertEquals(0.75f, restored.topP ?: 0f, 0.001f)
        assertEquals(33, restored.topK)
        assertEquals(0.07f, restored.minP ?: 0f, 0.001f)
        assertEquals(1.2f, restored.repetitionPenalty ?: 0f, 0.001f)
        assertEquals(0.4f, restored.presencePenalty ?: 0f, 0.001f)
        assertEquals(0.3f, restored.frequencyPenalty ?: 0f, 0.001f)
        assertEquals(12345, restored.seed)

        // 非法持久化值回落/夹紧
        val bad = ProviderProfile.fromJson(
            JSONObject()
                .put("temperature", 99.0)
                .put("topP", -1.0)
                .put("topK", 999)
                .put("repetitionPenalty", 9.0)
                .put("seed", -5),
        )
        assertEquals(2.0f, bad.temperature ?: 0f, 0.001f)
        assertEquals(0.01f, bad.topP ?: 0f, 0.001f)
        assertEquals(256, bad.topK)
        assertEquals(2.0f, bad.repetitionPenalty ?: 0f, 0.001f)
        assertNull(bad.seed)

        // 自动推荐值不因面板新增覆盖项而改变家族/任务默认
        assertEquals(0.6f, localAutoTemperature(LocalModelFamily.QWEN3, LocalTaskMode.CHAT, true), 0.001f)
        assertEquals(0.7f, localAutoTemperature(LocalModelFamily.QWEN3, LocalTaskMode.CHAT, false), 0.001f)
        assertEquals(1.0f, localAutoTemperature(LocalModelFamily.QWEN35, LocalTaskMode.CHAT, true), 0.001f)
        assertEquals(0.2f, localAutoTemperature(LocalModelFamily.QWEN3, LocalTaskMode.STRICT, false), 0.001f)
        assertEquals("0.6", formatParamFloat(0.6f))
        assertEquals("1", formatParamFloat(1.0f))
    }
}
