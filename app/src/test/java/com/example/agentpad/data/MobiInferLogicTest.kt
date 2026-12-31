package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MobiInferLogicTest {

    private fun entry(
        id: String = "qwen-demo",
        repo: String = "owner/repo",
        files: List<String> = listOf("models/a.gguf", "experts-htp-tiled/layer_000.bin"),
        modelFile: String = "models/a.gguf",
        mmprojFile: String? = "models/mmproj-F16.gguf",
        expertsDir: String? = "experts-htp-tiled",
    ) = MobiInferCatalogEntry(
        id = id, name = "Demo", family = "Qwen", params = "4B", tier = "Q4", tierLabel = "均衡",
        desc = "", sizeBytes = 100L, repo = repo, quant = "Q4", vision = mmprojFile != null,
        modelFile = modelFile, mmprojFile = mmprojFile, draftFile = null, expertsDir = expertsDir,
        expertLayers = 1, files = files,
    )

    @Test
    fun safeRelPathAcceptsNormalRelativePathsAndNormalizesSeparators() {
        assertEquals("models/a.gguf", MobiInferLogic.safeRelPath("models/a.gguf"))
        assertEquals("models/a.gguf", MobiInferLogic.safeRelPath(" models\\a.gguf "))
        assertEquals("a/b/c.bin", MobiInferLogic.safeRelPath("a/b/c.bin"))
    }

    @Test
    fun safeRelPathRejectsTraversalAbsoluteDriveAndControlChars() {
        val bad = listOf(
            "", "   ", "/etc/passwd", "C:/Windows/x", "c:\\x", "../x", "a/../../x", "a/./b",
            "a//b", "a/", "a/\u0000b", "a/\nb", ".", "..",
        )
        for (p in bad) assertNull("应拒绝非法路径: [$p]", MobiInferLogic.safeRelPath(p))
    }

    @Test
    fun safeSegmentSanitizesDisplayNamesAndRejectsDotSegments() {
        assertEquals("mmproj-F16.gguf", MobiInferLogic.safeSegment("mmproj-F16.gguf"))
        assertEquals("a_b_c", MobiInferLogic.safeSegment("a/b:c"))
        assertEquals(".._x", MobiInferLogic.safeSegment("../x"))
        assertEquals("name", MobiInferLogic.safeSegment("name..."))
        assertNull(MobiInferLogic.safeSegment(".."))
        assertNull(MobiInferLogic.safeSegment("."))
        assertNull(MobiInferLogic.safeSegment("   "))
        assertNull(MobiInferLogic.safeSegment("..."))
    }

    @Test
    fun safeIdOnlyAcceptsSingleSafeSegment() {
        assertNotNull(MobiInferLogic.safeId("qwen4-35b-a3b-q2k"))
        assertNotNull(MobiInferLogic.safeId("import-demo_1"))
        assertNull(MobiInferLogic.safeId("../x"))
        assertNull(MobiInferLogic.safeId("a/b"))
        assertNull(MobiInferLogic.safeId("a b"))
        assertNull(MobiInferLogic.safeId(""))
        assertNull(MobiInferLogic.safeId("-leading-dash"))
        assertNull(MobiInferLogic.safeId("a".repeat(65)))
    }

    @Test
    fun sanitizeEntryAcceptsValidCatalogEntry() {
        val clean = MobiInferLogic.sanitizeEntry(entry(), requireRepo = true)
        assertNotNull(clean)
        assertEquals("qwen-demo", clean!!.id)
        assertEquals(listOf("models/a.gguf", "experts-htp-tiled/layer_000.bin"), clean.files)
    }

    @Test
    fun sanitizeEntryRejectsTraversalInAnyField() {
        assertNull(MobiInferLogic.sanitizeEntry(entry(files = listOf("models/a.gguf", "../evil.bin"))))
        assertNull(MobiInferLogic.sanitizeEntry(entry(modelFile = "../a.gguf")))
        assertNull(MobiInferLogic.sanitizeEntry(entry(mmprojFile = "models/../../x.gguf")))
        assertNull(MobiInferLogic.sanitizeEntry(entry(expertsDir = "/abs")))
        assertNull(MobiInferLogic.sanitizeEntry(entry(id = "../bad")))
        assertNull(MobiInferLogic.sanitizeEntry(entry(repo = "owner/../../x")))
    }

    @Test
    fun sanitizeEntryRequiresModelFileInFilesAndRepoForDownload() {
        assertNull(MobiInferLogic.sanitizeEntry(entry(modelFile = "models/other.gguf")))
        assertNull(MobiInferLogic.sanitizeEntry(entry(repo = ""), requireRepo = true))
        // 本地导入目录没有下载仓库：requireRepo=false 时允许
        val imported = MobiInferLogic.sanitizeEntry(entry(repo = "", mmprojFile = null, expertsDir = null), requireRepo = false)
        assertNotNull(imported)
        // 重复文件路径会被去重
        val dup = MobiInferLogic.sanitizeEntry(entry(files = listOf("models/a.gguf", "models/a.gguf")), requireRepo = true)
        assertEquals(listOf("models/a.gguf"), dup!!.files)
    }

    @Test
    fun memoryFailureOnlyMatchesDecodeOrAllocationErrors() {
        assertTrue(MobiInferLogic.looksLikeMemoryFailure("Decode preparation failed: llama_decode failed"))
        assertTrue(MobiInferLogic.looksLikeMemoryFailure("llama_decode returned -2"))
        assertTrue(MobiInferLogic.looksLikeMemoryFailure("Out of memory while allocating KV cache"))
        assertTrue(MobiInferLogic.looksLikeMemoryFailure("failed to allocate 512 MB"))
        assertTrue(MobiInferLogic.looksLikeMemoryFailure("memory or backend sync error"))
        // 任意 HTTP 500 不再被误判为内存不足（避免普通服务端错误触发分钟级卸载重载）
        assertFalse(MobiInferLogic.looksLikeMemoryFailure("请求失败（HTTP 500）：internal server error"))
        assertFalse(MobiInferLogic.looksLikeMemoryFailure("请求失败（HTTP 502）：bad gateway"))
        assertFalse(MobiInferLogic.looksLikeMemoryFailure("llama_decode returned -1"))
        assertFalse(MobiInferLogic.looksLikeMemoryFailure(""))
    }

    @Test
    fun retryGateRequiresFirstAttemptNoOutputAndMemoryError() {
        val oom = "Decode preparation failed"
        assertTrue(MobiInferLogic.canRetryAfterMemoryFailure(attempt = 0, sawAnyOutput = false, message = oom))
        assertFalse(MobiInferLogic.canRetryAfterMemoryFailure(attempt = 0, sawAnyOutput = true, message = oom))
        assertFalse(MobiInferLogic.canRetryAfterMemoryFailure(attempt = 1, sawAnyOutput = false, message = oom))
        assertFalse(MobiInferLogic.canRetryAfterMemoryFailure(attempt = 0, sawAnyOutput = false, message = "HTTP 500"))
    }

    @Test
    fun runtimeProfileMapsLoopbackEndpointAndGatesVisionByModelCapability() {
        val base = ProviderProfile(
            id = "p-local",
            name = "本地档",
            baseUrl = "",
            apiKey = "",
            model = "qwen-demo",
            toolCalling = true,
            vision = true,
            reasoning = true,
            streaming = false,
            systemPrompt = "sys",
            contextInput = 16384,
            contextOutput = 8192,
            temperature = 0.7f,
            maxTokens = 2048,
            timeoutSec = 60,
        )
        val visionEntry = entry().copy(id = "qwen-demo", vision = true, mmprojFile = "models/mmproj-F16.gguf")
        val textEntry = entry().copy(id = "qwen-demo", vision = false, mmprojFile = null)

        val r = MobiInferLogic.buildRuntimeProfile(base, 18282, "secret-key", "served-model", visionEntry)
        assertEquals("http://127.0.0.1:18282/v1", r.baseUrl)
        assertEquals("secret-key", r.apiKey)
        assertEquals("served-model", r.model)
        assertTrue(r.vision)
        assertTrue(r.toolCalling)
        assertTrue(r.streaming)
        assertEquals("sys", r.systemPrompt)
        assertEquals(16384, r.contextInput)
        assertEquals(2048, r.maxTokens)
        assertEquals(300, r.timeoutSec) // 本地长解码至少 300s 超时

        // apiModelId 为空时回退为目录条目 id
        assertEquals("qwen-demo", MobiInferLogic.buildRuntimeProfile(base, 18283, "k", "", textEntry).model)
        // 模型不具备视觉投影时，即使配置档开启图片输入也不会向本地服务发送图片
        assertFalse(MobiInferLogic.buildRuntimeProfile(base, 18283, "k", "", textEntry).vision)
        // 配置档本身关闭图片输入时同样不启用视觉
        assertFalse(MobiInferLogic.buildRuntimeProfile(base.copy(vision = false), 18283, "k", "", visionEntry).vision)
        // 较长的自定义超时保留（仅抬高下限）
        assertEquals(600, MobiInferLogic.buildRuntimeProfile(base.copy(timeoutSec = 600), 18282, "k", "", visionEntry).timeoutSec)
    }

    @Test
    fun prefillReportingIsThrottledButAlwaysReportsStartAndFinish() {
        assertTrue(MobiInferLogic.shouldReportPrefill(0, 0, 5, 1000))
        assertFalse(MobiInferLogic.shouldReportPrefill(5, 1000, 5, 1000))
        // 步进小于总量 1/50 不刷新
        assertFalse(MobiInferLogic.shouldReportPrefill(5, 1000, 15, 1000))
        assertTrue(MobiInferLogic.shouldReportPrefill(5, 1000, 25, 1000))
        // 总量变化（重新开始）与完成时必定上报
        assertTrue(MobiInferLogic.shouldReportPrefill(900, 1000, 1, 500))
        assertTrue(MobiInferLogic.shouldReportPrefill(999, 1000, 1000, 1000))
    }
}
