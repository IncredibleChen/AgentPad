package com.example.agentpad.data

/** 按设备内存与可用存储给出的模型推荐（纯逻辑，可在 JVM 单测覆盖）。 */
data class ModelRecommendation(
    val primaryId: String? = null,
    val alternativeId: String? = null,
    val reason: String = "",
) {
    val ids: List<String> get() = listOfNotNull(primaryId, alternativeId)
}

object ModelRecommender {
    /** 低于该物理内存视为「小内存设备」，优先推荐体积最小的高速包。 */
    private const val LARGE_RAM_MB = 15_000

    /**
     * 推荐策略：
     * - 只在可用存储能放下的模型里挑选（预留约 10% 余量；freeStorageBytes <= 0 表示未知，不过滤）；
     * - 大内存（≥15GB）：首推「极速 + 视觉」中体积最小者（体验 35B-A3B 级多模态），备选「均衡」档；
     * - 小内存：按体积从小到大列出两个可跑包，优先「极速」档；
     * - 没有候选时回退到目录中体积最小的模型并在 [ModelRecommendation.reason] 中说明存储不足。
     */
    fun recommend(
        catalog: List<MobiInferCatalogEntry>,
        physicalRamMb: Int,
        freeStorageBytes: Long,
    ): ModelRecommendation {
        if (catalog.isEmpty()) return ModelRecommendation(reason = "模型目录为空")
        val withSize = catalog.filter { it.sizeBytes > 0L }
        val budgetBytes = if (freeStorageBytes > 0L) (freeStorageBytes / 10L) * 9L else Long.MAX_VALUE
        val fit = withSize.filter { it.sizeBytes <= budgetBytes }.sortedBy { it.sizeBytes }
        val ramLabel = if (physicalRamMb > 0) "${(physicalRamMb + 512) / 1024}GB 内存" else "未知内存"
        val storageLabel = if (freeStorageBytes > 0) "可用存储 ${formatGb(freeStorageBytes)}" else "存储未知"
        if (fit.isEmpty()) {
            val smallest = withSize.minByOrNull { it.sizeBytes }
            return ModelRecommendation(
                primaryId = smallest?.id,
                reason = "$ramLabel · $storageLabel：空间不足以容纳任何模型，建议清理后先下载体积最小的 ${smallest?.let { "${it.name} ${it.tier}（${formatGb(it.sizeBytes)}）" } ?: "模型"}",
            )
        }

        fun isFast(e: MobiInferCatalogEntry) = e.tierLabel.contains("极速")
        fun isBalanced(e: MobiInferCatalogEntry) = e.tierLabel.startsWith("均衡")

        val largeRam = physicalRamMb >= LARGE_RAM_MB
        if (largeRam) {
            val primary = fit.filter { it.vision && isFast(it) }.minByOrNull { it.sizeBytes }
                ?: fit.filter { isFast(it) }.minByOrNull { it.sizeBytes }
                ?: fit.first()
            val alternative = fit.filter { it.vision && isBalanced(it) }.minByOrNull { it.sizeBytes }
                ?: fit.filter { isBalanced(it) }.minByOrNull { it.sizeBytes }
                ?: fit.firstOrNull { it.id != primary.id }
            val tradeoff = if (primary.vision) "首推支持图片理解的 35B 级 MoE 极速包" else "首推体积最小、加载最快的模型"
            return ModelRecommendation(
                primaryId = primary.id,
                alternativeId = alternative?.takeIf { it.id != primary.id }?.id,
                reason = "$ramLabel · $storageLabel：$tradeoff；想要更高精度可选均衡档",
            )
        }

        val fast = fit.filter { isFast(it) }
        val ordered = (fast + fit.filterNot { it.id in fast.map { f -> f.id } }).distinctBy { it.id }
        val primary = ordered.firstOrNull()
        val alternative = ordered.firstOrNull { it.id != primary?.id }
        return ModelRecommendation(
            primaryId = primary?.id,
            alternativeId = alternative?.id,
            reason = "$ramLabel · $storageLabel：优先推荐体积小、加载快的模型，降低内存与发热压力",
        )
    }

    private fun formatGb(bytes: Long): String = String.format(java.util.Locale.US, "%.1fGB", bytes / 1_000_000_000.0)
}
