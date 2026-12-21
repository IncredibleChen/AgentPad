package com.example.agentpad.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSamplingTest {

    @Test
    fun outputBudgetKeepsToolReplySpaceButRespectsContextSafety() {
        // 默认 ctx=4096：即使思考关闭/开启，工具与回复基准空间不少于 2048
        val plain = localOutputBudget(
            configuredMaxTokens = 2048,
            configuredContextTokens = 4096,
            thinking = false,
            effort = Effort.MEDIUM,
            promptTokens = 800,
        )
        assertEquals(2048, plain)
        val thinking = localOutputBudget(
            configuredMaxTokens = 2048,
            configuredContextTokens = 4096,
            thinking = true,
            effort = Effort.MEDIUM,
            promptTokens = 800,
        )
        assertTrue(thinking > plain)
        assertTrue(thinking <= 4096 - 800 - 256)

        // 小上下文 2048 不再被 ctx/4 压到 512
        val smallCtx = localOutputBudget(
            configuredMaxTokens = 1024,
            configuredContextTokens = 2048,
            thinking = false,
            effort = Effort.LOW,
            promptTokens = 400,
        )
        assertTrue(smallCtx >= 1024)

        // 提示词很长时始终给上下文留出安全余量
        val longPrompt = localOutputBudget(
            configuredMaxTokens = 4096,
            configuredContextTokens = 4096,
            thinking = true,
            effort = Effort.HIGH,
            promptTokens = 3000,
        )
        assertTrue(longPrompt <= 4096 - 3000 - 256)
        assertTrue(longPrompt >= 256)
    }

    @Test
    fun samplingSeparatesQwen3Qwen35AndStrictToolTasks() {
        val qwen3Thinking = localSamplingPreset(
            family = LocalModelFamily.QWEN3,
            mode = LocalTaskMode.CHAT,
            thinking = true,
            profileTemperature = null,
            overrideMinP = null,
            overridePresencePenalty = null,
        )
        assertEquals(0.6f, qwen3Thinking.temperature, 0.001f)
        assertEquals(0.95f, qwen3Thinking.topP, 0.001f)
        assertEquals(20, qwen3Thinking.topK)
        assertEquals(0f, qwen3Thinking.presencePenalty, 0.001f)
        assertEquals(0f, qwen3Thinking.frequencyPenalty, 0.001f)

        val qwen35Thinking = localSamplingPreset(
            family = LocalModelFamily.QWEN35,
            mode = LocalTaskMode.CHAT,
            thinking = true,
            profileTemperature = null,
            overrideMinP = null,
            overridePresencePenalty = null,
        )
        assertEquals(1.0f, qwen35Thinking.temperature, 0.001f)
        assertEquals(0.95f, qwen35Thinking.topP, 0.001f)
        assertEquals(1.5f, qwen35Thinking.presencePenalty, 0.001f)

        val strictTool = localSamplingPreset(
            family = LocalModelFamily.QWEN35,
            mode = LocalTaskMode.STRICT,
            thinking = false,
            profileTemperature = null,
            overrideMinP = null,
            overridePresencePenalty = null,
        )
        assertTrue(strictTool.temperature <= 0.2f)
        assertEquals(0.8f, strictTool.topP, 0.001f)
        assertEquals(0f, strictTool.presencePenalty, 0.001f)

        val overridden = localSamplingPreset(
            family = LocalModelFamily.QWEN3,
            mode = LocalTaskMode.STRICT,
            thinking = true,
            profileTemperature = 0.7f,
            overrideMinP = 0.05f,
            overridePresencePenalty = 0.8f,
            overrideTopP = 0.85f,
            overrideTopK = 12,
            overrideRepetitionPenalty = 1.15f,
            overrideFrequencyPenalty = 0.35f,
        )
        assertEquals(0.7f, overridden.temperature, 0.001f)
        assertEquals(0.85f, overridden.topP, 0.001f)
        assertEquals(12, overridden.topK)
        assertEquals(0.05f, overridden.minP, 0.001f)
        assertEquals(0.8f, overridden.presencePenalty, 0.001f)
        assertEquals(1.15f, overridden.repetitionPenalty, 0.001f)
        assertEquals(0.35f, overridden.frequencyPenalty, 0.001f)
    }

    @Test
    fun taskModeDetectsCodingAndToolFollowUp() {
        assertEquals(LocalTaskMode.CHAT, classifyLocalTask("unsloth/Qwen3-4B-GGUF", "今天天气怎么样？", toolFollowUp = false))
        assertEquals(
            LocalTaskMode.STRICT,
            classifyLocalTask("unsloth/Qwen3-4B-GGUF", "帮我写一段 Kotlin 代码解析 JSON", toolFollowUp = false),
        )
        assertEquals(
            LocalTaskMode.STRICT,
            classifyLocalTask("unsloth/Qwen3-Coder-30B-GGUF", "你好", toolFollowUp = false),
        )
        assertEquals(
            LocalTaskMode.STRICT,
            classifyLocalTask("unsloth/Qwen3-4B-GGUF", "总结文档", toolFollowUp = true),
        )
        assertEquals(LocalModelFamily.QWEN35, localModelFamily("unsloth/Qwen3.5-9B-GGUF"))
        assertEquals(LocalModelFamily.QWEN3, localModelFamily("unsloth/Qwen3-4B-GGUF"))
        assertFalse(AppSettings().autoExecuteTools)
        val settings = AppSettings(autoExecuteTools = true)
        assertTrue(AppSettings.fromJson(JSONObject(settings.toJson().toString())).autoExecuteTools)

        val profile = ProviderProfile(name = "local", minP = 0.05f, presencePenalty = 1.2f)
        val restored = ProviderProfile.fromJson(JSONObject(profile.toJson().toString()))
        assertEquals(0.05f, restored.minP ?: 0f, 0.001f)
        assertEquals(1.2f, restored.presencePenalty ?: 0f, 0.001f)
    }

    @Test
    fun ggufQuantDetectionAndCompactToolResultAreDeterministic() {
        assertEquals("Q4_K_M", detectGgufQuant("Qwen3-4B-Instruct-Q4_K_M.gguf"))
        assertEquals("Q4_0", detectGgufQuant("gemma-4-E2B-it-Q4_0.gguf"))
        assertEquals("IQ4_XS", detectGgufQuant("model-IQ4_XS.gguf"))
        assertEquals("Q8_0", detectGgufQuant("Qwen3.5-9B-Q8_0.gguf"))
        assertEquals(null, detectGgufQuant("gemma-3-4b-it.gguf"))

        val longResult = "A".repeat(3000) + "MIDDLE" + "B".repeat(5000)
        val compacted = compactToolResultForContext(longResult)
        assertEquals(compacted, compactToolResultForContext(longResult))
        assertTrue(compacted.length < longResult.length)
        assertTrue(compacted.startsWith("A".repeat(100)))
        assertTrue(compacted.endsWith("B".repeat(100)))
        assertTrue(compacted.contains("工具结果过长已压缩"))
        assertEquals("short", compactToolResultForContext("short"))

        val stats = LocalRunStats(
            modelKey = "m",
            backendLabel = "Hexagon NPU",
            ttftMs = 120,
            tokensPerSec = 18.5f,
            generatedTokens = 64,
            loadMs = 2500,
            decodeTimeMs = 3400,
            decodeSource = "sdk_decode_time",
            pssMb = 512,
            availMemMb = 4096,
            thermalLabel = "NONE",
        )
        val line = stats.perfLine()
        assertTrue(line.contains("冷加载 2500ms"))
        assertTrue(line.contains("PSS 512MB"))
        assertTrue(line.contains("热 NONE"))
    }
}
