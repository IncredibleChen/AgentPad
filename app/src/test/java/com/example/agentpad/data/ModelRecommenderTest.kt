package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelRecommenderTest {

    private fun model(
        id: String,
        name: String = id,
        tier: String = "Q4",
        tierLabel: String = "均衡",
        sizeGb: Double = 10.0,
        vision: Boolean = false,
    ) = MobiInferCatalogEntry(
        id = id, name = name, family = "F", params = "p", tier = tier, tierLabel = tierLabel, desc = "",
        sizeBytes = (sizeGb * 1_000_000_000.0).toLong(), repo = "owner/$id", quant = tier, vision = vision,
        modelFile = "models/a.gguf", mmprojFile = if (vision) "models/mmproj.gguf" else null,
        draftFile = null, expertsDir = null, expertLayers = 0, files = listOf("models/a.gguf"),
    )

    private val catalog = listOf(
        model("qwen4-q2k", "Qwen4-35B", tierLabel = "极速", sizeGb = 25.5, vision = true),
        model("qwen35-q3km", "Qwen3.5-35B", tierLabel = "均衡", sizeGb = 20.2, vision = true),
        model("qwen3-30b", "Qwen3-30B", tierLabel = "均衡", sizeGb = 20.3, vision = false),
        model("qwen35-q2k", "Qwen3.5-35B", tierLabel = "极速", sizeGb = 14.9, vision = true),
        model("minicpm-q3k", "MiniCPM5-15B", tierLabel = "极速", sizeGb = 7.1, vision = false),
    )

    @Test
    fun emptyCatalogYieldsNoRecommendation() {
        val r = ModelRecommender.recommend(emptyList(), 16000, 100_000_000_000L)
        assertNull(r.primaryId)
        assertNull(r.alternativeId)
        assertTrue(r.reason.isNotBlank())
    }

    @Test
    fun largeRamPicksFastVisionPrimaryAndBalancedVisionAlternative() {
        val r = ModelRecommender.recommend(catalog, physicalRamMb = 16000, freeStorageBytes = 200_000_000_000L)
        assertEquals("qwen35-q2k", r.primaryId)
        assertEquals("qwen35-q3km", r.alternativeId)
        assertEquals(listOf("qwen35-q2k", "qwen35-q3km"), r.ids)
        assertTrue(r.reason.contains("16GB"))
    }

    @Test
    fun smallRamFallsBackToSmallestFastModels() {
        val r = ModelRecommender.recommend(catalog, physicalRamMb = 12000, freeStorageBytes = 200_000_000_000L)
        assertEquals("minicpm-q3k", r.primaryId)
        // 次选为其余模型里体积最小的（14.9GB 的极速视觉包）
        assertEquals("qwen35-q2k", r.alternativeId)
    }

    @Test
    fun storageBudgetFiltersOversizedModelsWithTenPercentHeadroom() {
        // 可用 20GB → 预算 18GB：20.2GB/25.5GB 超预算，14.9GB 与 7.1GB 可装
        val r = ModelRecommender.recommend(catalog, physicalRamMb = 16000, freeStorageBytes = 20_000_000_000L)
        assertEquals("qwen35-q2k", r.primaryId)
        // 备选均衡档 20.2GB 超预算，回退到下一个可装且不同于首推的模型
        assertEquals("minicpm-q3k", r.alternativeId)
    }

    @Test
    fun noFittingModelSuggestsSmallestWithClearReason() {
        val r = ModelRecommender.recommend(catalog, physicalRamMb = 16000, freeStorageBytes = 2_000_000_000L)
        assertEquals("minicpm-q3k", r.primaryId)
        assertNull(r.alternativeId)
        assertTrue(r.reason.contains("空间不足"))
    }

    @Test
    fun equalOrUnknownRamUsesConservativePath() {
        val unknownRam = ModelRecommender.recommend(catalog, physicalRamMb = 0, freeStorageBytes = 0L)
        assertEquals("minicpm-q3k", unknownRam.primaryId)
        assertNotNull(unknownRam.alternativeId)
        assertTrue(unknownRam.reason.contains("未知内存"))
    }
}
