package com.example.agentpad.data

/** 本地模型上下文档位：与 MobiInfer 引擎设置（8K / 16K / 32K / 64K / 128K）保持同一套。 */
val LOCAL_CONTEXT_LEVELS: List<Pair<Int, String>> = listOf(
    8192 to "8K",
    16384 to "16K",
    32768 to "32K",
    65536 to "64K",
    131072 to "128K",
)

/** 对话页上下文滑槽 / 档位、模型详情卡与设置页共用同一套档位（设置同步）。 */
fun contextLevelsFor(isLocal: Boolean): List<Pair<Int, String>> =
    if (isLocal) LOCAL_CONTEXT_LEVELS else CONTEXT_OPTIONS

/** 当前上下文 tokens 在 5 档中的最近档位下标（用于滑槽初始位置与档位高亮）。 */
fun nearestContextLevelIndex(levels: List<Pair<Int, String>>, contextTokens: Int): Int {
    if (levels.isEmpty()) return 0
    return levels.indices.minByOrNull { idx ->
        kotlin.math.abs(levels[idx].first.toLong() - contextTokens.toLong())
    } ?: 0
}
