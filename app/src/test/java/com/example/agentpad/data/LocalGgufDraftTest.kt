package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalGgufDraftTest {

    @Test
    fun combinedBytesHandlesOptionalMmprojAndUnknownSizes() {
        assertEquals(100L, combinedGgufImportBytes(100L, null))
        assertEquals(160L, combinedGgufImportBytes(100L, 60L))
        // 主模型大小未知 → 无法估算
        assertEquals(-1L, combinedGgufImportBytes(0L, 60L))
        assertEquals(-1L, combinedGgufImportBytes(-1L, null))
        // 已选择 mmproj 但大小未知 → 无法估算
        assertEquals(-1L, combinedGgufImportBytes(100L, 0L))
        assertEquals(-1L, combinedGgufImportBytes(100L, -1L))
    }

    @Test
    fun draftKnownTotalIgnoresUnpickedMmproj() {
        val mainOnly = LocalGgufImportDraft(main = LocalGgufFile(name = "m.gguf", sizeBytes = 2048L))
        assertEquals(2048L, mainOnly.knownTotalBytes)
        assertFalse(mainOnly.mmproj.picked)

        val withMmproj = mainOnly.copy(mmproj = LocalGgufFile(uri = null, name = "mmproj-F16.gguf", sizeBytes = 512L))
        // uri 为空时 picked=false，不应参与合计
        assertEquals(2048L, withMmproj.knownTotalBytes)
    }

    @Test
    fun mmprojFileNameDetectionIsCaseInsensitiveAndPathSafe() {
        assertTrue(isMmprojFileName("mmproj-F16.gguf"))
        assertTrue(isMmprojFileName("MMPROJ-BF16.GGUF"))
        assertTrue(isMmprojFileName("models/gemma/mmproj-model-f16.gguf"))
        assertTrue(isMmprojFileName("C:/models/mmproj.gguf"))
        assertTrue(isMmprojFileName("C:/models/mmproj-F16.gguf"))
        assertFalse(isMmprojFileName("Qwen3-4B-Q4_0.gguf"))
        assertFalse(isMmprojFileName("gemma-4-E2B-it-Q4_0.gguf"))
    }

    @Test
    fun normalizeMmprojStagedNameProducesGenieXRecognizableLayout() {
        assertEquals("mmproj-F16.gguf", normalizeMmprojStagedName("mmproj-F16.gguf"))
        assertEquals("mmproj-F16.gguf", normalizeMmprojStagedName("MMPROJ-F16.GGUF"))
        assertEquals("mmproj-model.gguf", normalizeMmprojStagedName("mmproj.gguf"))
        assertEquals("mmproj-model.gguf", normalizeMmprojStagedName("mmproj-_.gguf"))
        // 缺少 mmproj 前缀时补齐，确保 LOCALFS 能按 mmproj-*.gguf 识别
        assertEquals("mmproj-vision-F16.gguf", normalizeMmprojStagedName("vision-F16.gguf"))
        assertEquals("mmproj-F16.gguf", normalizeMmprojStagedName("mmproj_F16.gguf"))
        // 去除路径与不安全的文件名字符
        assertEquals("mmproj-F16.gguf", normalizeMmprojStagedName("C:/Users/a b/mmproj F16.gguf"))
        assertEquals("mmproj-model.gguf", normalizeMmprojStagedName("   .gguf"))
        assertEquals("mmproj-model.gguf", normalizeMmprojStagedName("中文名.gguf"))
    }

    @Test
    fun backslashWindowsPathIsHandled() {
        assertEquals("mmproj-F16.gguf", normalizeMmprojStagedName("C:\\models\\mmproj-F16.gguf"))
        assertTrue(isMmprojFileName("C:\\models\\mmproj-F16.gguf"))
        assertTrue(isMmprojFileName("C:\\models\\mmproj.gguf"))
    }

    @Test
    fun quantDetectionStillWorksForMainModelNames() {
        assertEquals("Q4_0", detectGgufQuant("gemma-4-E2B-it-Q4_0.gguf"))
        assertEquals("Q4_K_M", detectGgufQuant("Qwen3-4B-Q4_K_M.gguf"))
    }
}
