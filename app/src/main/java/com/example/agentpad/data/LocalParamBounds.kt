package com.example.agentpad.data

import java.util.Locale

/**
 * HTP 功耗/频率档位（GenieX v0.13.0 `geniex_PowerMode` 真实枚举，仅 Hexagon NPU/HTP 生效）。
 * [wire] 与官方 `power_mode` 别名字符串一致；[cValue] 与 `geniex.h` 的枚举数值一致，便于核对桥接映射。
 */
enum class PowerMode(
    val wire: String,
    val label: String,
    val desc: String,
    val cValue: Int,
) {
    BURST("burst", "Burst（默认）", "最高瞬时性能，吞吐最好但发热/耗电最高", 7),
    SUSTAINED_HIGH_PERFORMANCE("sustained_high_performance", "持续高性能", "尽量维持高性能并延缓降频，适合长时生成", 6),
    HIGH_PERFORMANCE("high_performance", "高性能", "性能优先，功耗与温度低于 Burst", 5),
    BALANCED("balanced", "均衡", "性能与功耗折中", 4),
    LOW_BALANCED("low_balanced", "低均衡", "略偏省电的均衡档", 3),
    HIGH_POWER_SAVER("high_power_saver", "高省电", "明显限制功耗，适合轻负载", 2),
    POWER_SAVER("power_saver", "省电", "省电优先，生成速度下降", 1),
    LOW_POWER_SAVER("low_power_saver", "极致省电", "最低功耗档，速度最慢", 0);

    companion object {
        /** 与 `power_mode_alias.h` 一致：空串 / default → BURST；未知别名回退 BURST。 */
        fun fromAliasOrDefault(alias: String?): PowerMode {
            val s = alias?.trim()?.lowercase(Locale.US).orEmpty()
            if (s.isEmpty() || s == "default") return BURST
            return entries.firstOrNull { it.wire == s } ?: BURST
        }
    }
}

/** 引擎与参数面板的边界校验与默认值：UI、持久化清洗、引擎加载前防御共用同一套规则。 */
object LocalParamBounds {
    const val CONTEXT_MIN = 1024
    const val CONTEXT_MAX = 8192
    const val CONTEXT_WARN_THRESHOLD = 6192
    val CONTEXT_PRESETS = listOf(2048, 4096, 6144, 8192)
    const val DEFAULT_CONTEXT = 4096

    const val THREADS_MIN = 1
    const val THREADS_MAX = 8
    const val DEFAULT_THREADS = 6

    const val NBATCH_MIN = 64
    const val NBATCH_MAX = 8192
    const val NBATCH_DEFAULT = 2048
    const val NUBATCH_MIN = 32
    const val NUBATCH_MAX = 4096
    const val NUBATCH_DEFAULT = 512

    const val NGPU_LAYERS_MIN = -1
    const val NGPU_LAYERS_MAX = 256
    const val NGPU_LAYERS_DEFAULT = -1

    const val NSEQ_MAX_MIN = 1
    const val NSEQ_MAX_MAX = 4
    const val NSEQ_MAX_DEFAULT = 1

    const val MAX_TOKENS_MIN = 64
    const val MAX_TOKENS_MAX = 4096
    const val MAX_TOKENS_DEFAULT = 2048

    const val MAX_TOOL_ROUNDS_MIN = 1
    const val MAX_TOOL_ROUNDS_MAX = 8
    const val MAX_TOOL_ROUNDS_DEFAULT = 4

    const val TOOL_COMPACT_CAP_AUTO = 0
    const val TOOL_COMPACT_CAP_MIN = 128
    const val TOOL_COMPACT_CAP_MAX = 2048

    const val TEMPERATURE_MIN = 0f
    const val TEMPERATURE_MAX = 2f
    const val TOP_P_MIN = 0.01f
    const val TOP_P_MAX = 1f
    const val TOP_K_MIN = 0
    const val TOP_K_MAX = 256
    const val MIN_P_MIN = 0f
    const val MIN_P_MAX = 1f
    const val REPETITION_PENALTY_MIN = 0.5f
    const val REPETITION_PENALTY_MAX = 2f
    const val PENALTY_MIN = 0f
    const val PENALTY_MAX = 2f
    const val SEED_MIN = 0
    const val SEED_MAX = Int.MAX_VALUE

    fun validateContext(tokens: Int): String? =
        if (tokens in CONTEXT_MIN..CONTEXT_MAX) null else "上下文长度需为 $CONTEXT_MIN–$CONTEXT_MAX 的整数"

    fun validateThreads(threads: Int): String? =
        if (threads in THREADS_MIN..THREADS_MAX) null else "线程数需为 $THREADS_MIN–$THREADS_MAX 的整数"

    fun validateMaxTokens(tokens: Int): String? =
        if (tokens in MAX_TOKENS_MIN..MAX_TOKENS_MAX) null else "输出上限需为 $MAX_TOKENS_MIN–$MAX_TOKENS_MAX 的整数"

    fun validateNBatch(nBatch: Int): String? =
        if (nBatch in NBATCH_MIN..NBATCH_MAX) null else "nBatch 需为 $NBATCH_MIN–$NBATCH_MAX 的整数（默认 $NBATCH_DEFAULT）"

    fun validateNUBatch(nUBatch: Int): String? =
        if (nUBatch in NUBATCH_MIN..NUBATCH_MAX) null else "nUBatch 需为 $NUBATCH_MIN–$NUBATCH_MAX 的整数（默认 $NUBATCH_DEFAULT）"

    /** 成对校验：nUBatch 不能大于 nBatch；不合法时不保存。 */
    fun validateBatchPair(nBatch: Int, nUBatch: Int): String? {
        validateNBatch(nBatch)?.let { return it }
        validateNUBatch(nUBatch)?.let { return it }
        if (nUBatch > nBatch) return "nUBatch 不能大于 nBatch（当前 $nUBatch > $nBatch）"
        return null
    }

    fun validateNGpuLayers(layers: Int): String? =
        if (layers == -1 || layers in 0..NGPU_LAYERS_MAX) null else "nGpuLayers 需为 -1（全部层）或 0–$NGPU_LAYERS_MAX 的整数"

    fun validateNSeqMax(seqMax: Int): String? =
        if (seqMax in NSEQ_MAX_MIN..NSEQ_MAX_MAX) null else "nSeqMax 需为 $NSEQ_MAX_MIN–$NSEQ_MAX_MAX 的整数（默认 1）"

    fun validateMaxToolRounds(rounds: Int): String? =
        if (rounds in MAX_TOOL_ROUNDS_MIN..MAX_TOOL_ROUNDS_MAX) null else "最大工具调用轮数需为 $MAX_TOOL_ROUNDS_MIN–$MAX_TOOL_ROUNDS_MAX 的整数"

    fun validateToolCompactCap(tokens: Int): String? =
        if (tokens == TOOL_COMPACT_CAP_AUTO || tokens in TOOL_COMPACT_CAP_MIN..TOOL_COMPACT_CAP_MAX) null
        else "工具结果 token 上限留空/0=自动，或填 $TOOL_COMPACT_CAP_MIN–$TOOL_COMPACT_CAP_MAX"

    fun validateTemperature(v: Float): String? =
        if (v.isFinite() && v in TEMPERATURE_MIN..TEMPERATURE_MAX) null else "temperature 需在 0.0–2.0 之间"

    fun validateTopP(v: Float): String? =
        if (v.isFinite() && v in TOP_P_MIN..TOP_P_MAX) null else "topP 需在 0.01–1.0 之间"

    fun validateTopK(v: Int): String? =
        if (v in TOP_K_MIN..TOP_K_MAX) null else "topK 需为 $TOP_K_MIN–$TOP_K_MAX 的整数（0=不限制）"

    fun validateMinP(v: Float): String? =
        if (v.isFinite() && v in MIN_P_MIN..MIN_P_MAX) null else "minP 需在 0.0–1.0 之间"

    fun validateRepetitionPenalty(v: Float): String? =
        if (v.isFinite() && v in REPETITION_PENALTY_MIN..REPETITION_PENALTY_MAX) null else "repetitionPenalty 需在 0.5–2.0 之间"

    fun validateFrequencyPenalty(v: Float): String? =
        if (v.isFinite() && v in PENALTY_MIN..PENALTY_MAX) null else "frequencyPenalty 需在 0.0–2.0 之间"

    fun validatePresencePenalty(v: Float): String? =
        if (v.isFinite() && v in PENALTY_MIN..PENALTY_MAX) null else "presencePenalty 需在 0.0–2.0 之间"

    fun validateSeed(v: Int): String? =
        if (v in SEED_MIN..SEED_MAX) null else "seed 需为 $SEED_MIN–$SEED_MAX 的整数（留空=随机）"

    /**
     * 12GB 左右运存跑 8B/9B 模型时，上下文 ≥6192 的可用内存压力提示（不阻止保存，仅提示风险）。
     */
    fun contextMemoryWarning(contextTokens: Int, modelKey: String, totalRamBytes: Long): String? {
        if (contextTokens < CONTEXT_WARN_THRESHOLD) return null
        val key = modelKey.lowercase(Locale.US)
        val largeModel = Regex("""(?:^|[/_-])(?:7|8|9|13|14)b(?:[/_.-]|$)""").containsMatchIn(key) ||
            key.contains("9b") || key.contains("8b") || key.contains("7b")
        val ramGb = if (totalRamBytes > 0L) totalRamBytes / (1024.0 * 1024.0 * 1024.0) else 12.0
        if (!largeModel && ramGb > 12.8) return null
        return "内存风险提示：约 ${"%.0f".format(Locale.US, ramGb)}GB 运存运行 ${if (largeModel) "8B/9B " else ""}模型并把上下文设为 $contextTokens（≥$CONTEXT_WARN_THRESHOLD）时，" +
            "权重 + KV/运行时缓冲可能挤占可用内存，导致加载失败、被系统回收或降速；若出现压力请降到 4096 或改用 4B 模型。"
    }

    /** 设置/配置脏数据清洗（读取旧版本或越界 JSON 时使用，保证不把非法值传给原生层）。 */
    fun sanitizeSettingsValue(raw: AppSettings): AppSettings {
        val ctx = raw.localContext.takeIf { it in CONTEXT_MIN..CONTEXT_MAX } ?: DEFAULT_CONTEXT
        val nBatch = raw.localNBatch.coerceIn(NBATCH_MIN, NBATCH_MAX)
        val nUBatch = raw.localNUBatch.coerceIn(NUBATCH_MIN, minOf(NUBATCH_MAX, nBatch))
        val gpu = raw.localNGpuLayers.takeIf { it == -1 || it in 0..NGPU_LAYERS_MAX } ?: NGPU_LAYERS_DEFAULT
        val cap = when {
            raw.localCompactToolMaxTokens == TOOL_COMPACT_CAP_AUTO -> TOOL_COMPACT_CAP_AUTO
            else -> raw.localCompactToolMaxTokens.coerceIn(TOOL_COMPACT_CAP_MIN, TOOL_COMPACT_CAP_MAX)
        }
        return raw.copy(
            localContext = ctx,
            localThreads = raw.localThreads.coerceIn(THREADS_MIN, THREADS_MAX),
            localThreadsBatch = raw.localThreadsBatch.coerceIn(THREADS_MIN, THREADS_MAX),
            localNBatch = nBatch,
            localNUBatch = nUBatch,
            localNGpuLayers = gpu,
            localNSeqMax = raw.localNSeqMax.coerceIn(NSEQ_MAX_MIN, NSEQ_MAX_MAX),
            localMaxToolRounds = raw.localMaxToolRounds.coerceIn(MAX_TOOL_ROUNDS_MIN, MAX_TOOL_ROUNDS_MAX),
            localCompactToolMaxTokens = cap,
        )
    }
}

/** UI 数字框的稳定文本格式：0.6 → "0.6"，1.0 → "1"，避免输入时被强制补零导致光标跳动。 */
internal fun formatParamFloat(v: Float): String {
    if (!v.isFinite()) return ""
    if (v == v.toLong().toFloat()) return v.toLong().toString()
    return String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')
}
