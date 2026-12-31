package com.example.agentpad.data

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** 系统内存快照：聊天页「剩余内存」胶囊与自动换出策略共用。 */
data class MemoryVitals(
    val totalMb: Long = 0L,
    val availMb: Long = 0L,
    val pssMb: Long = 0L,
    val lowMemory: Boolean = false,
) {
    val pressure: MemoryPressure get() = MemoryPressure.classify(availMb, totalMb, lowMemory)
    val availRatio: Float get() = if (totalMb > 0L) availMb.toFloat() / totalMb.toFloat() else 1f
    val valid: Boolean get() = totalMb > 0L
}

enum class MemoryPressure {
    NORMAL, ELEVATED, CRITICAL;

    companion object {
        /** 可用内存占总内存比例阈值（与绝对下限同时生效，取更早触发者）。 */
        const val ELEVATED_RATIO = 0.12f
        const val CRITICAL_RATIO = 0.06f
        const val ELEVATED_FLOOR_MB = 768L
        const val CRITICAL_FLOOR_MB = 384L

        fun classify(availMb: Long, totalMb: Long, lowMemory: Boolean = false): MemoryPressure {
            if (lowMemory) return CRITICAL
            if (totalMb <= 0L) return NORMAL
            val ratio = availMb.toFloat() / totalMb.toFloat()
            return when {
                availMb <= CRITICAL_FLOOR_MB || ratio <= CRITICAL_RATIO -> CRITICAL
                availMb <= ELEVATED_FLOOR_MB || ratio <= ELEVATED_RATIO -> ELEVATED
                else -> NORMAL
            }
        }
    }
}

/** 系统内存采样与展示文案（纯格式化逻辑与系统 API 分离，便于单测）。 */
object MemoryGuard {
    private const val MB = 1024L * 1024L

    fun sample(context: Context): MemoryVitals {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        runCatching { am?.getMemoryInfo(mi) }
        val pssMb = runCatching {
            @Suppress("DEPRECATION")
            val infos = am?.getProcessMemoryInfo(intArrayOf(Process.myPid()))
            (infos?.firstOrNull()?.totalPss ?: 0) / 1024L
        }.getOrDefault(0L)
        return MemoryVitals(
            totalMb = mi.totalMem / MB,
            availMb = mi.availMem / MB,
            pssMb = pssMb,
            lowMemory = mi.lowMemory,
        )
    }

    /** 例：1.2 GB / 386 MB（不足 1 GB 显示 MB）。 */
    fun formatMb(mb: Long): String = if (mb >= 1024L) {
        String.format(Locale.US, "%.1f GB", mb / 1024f)
    } else {
        "${mb.coerceAtLeast(0L)} MB"
    }

    /** 聊天页胶囊文案：剩余 1.2 GB（采样失败显示 —）。 */
    fun chipLabel(v: MemoryVitals): String = if (v.valid) "剩余 ${formatMb(v.availMb)}" else "剩余内存 —"
}

/** 会话换出到存储的策略（纯函数，便于单测）。 */
object MemorySwapPolicy {
    /** 消息正文合计字符数低于此值的会话不换出（序列化/还原开销大于收益）。 */
    const val MIN_SWAP_CHARS = 1024

    /** 每次轮询在偏高压力 / 危险压力下最多换出的会话数。 */
    const val MAX_SWAPS_PER_ELEVATED_PASS = 1
    const val MAX_SWAPS_PER_CRITICAL_PASS = 3

    /** 手动「立即释放到存储」单次最多换出数量。 */
    const val MAX_MANUAL_SWAPS = 8

    fun contentChars(c: Conversation): Int = c.messages.sumOf { it.content.length + it.reasoning.length }

    /** 可换出候选（不含当前会话、不含已换出、不含流式中、正文足够大），按正文大小降序。 */
    fun candidates(conversations: List<Conversation>, currentId: String?): List<Conversation> =
        conversations.asSequence()
            .filter { it.id != currentId && !it.swapped }
            .filter { c -> c.messages.none { it.status == MessageStatus.STREAMING } }
            .filter { contentChars(it) >= MIN_SWAP_CHARS }
            .sortedByDescending { contentChars(it) }
            .toList()

    fun quotaFor(pressure: MemoryPressure): Int = when (pressure) {
        MemoryPressure.NORMAL -> 0
        MemoryPressure.ELEVATED -> MAX_SWAPS_PER_ELEVATED_PASS
        MemoryPressure.CRITICAL -> MAX_SWAPS_PER_CRITICAL_PASS
    }

    /**
     * 内存占位版：保留会话元数据与「消息骨架」（id/角色/状态/附件引用、条数），清空正文与思考文本。
     * 供会话列表继续展示与分组文件面板读取附件引用；正文完整保存在 swap 文件里，切回会话时整条恢复。
     */
    fun placeholderOf(c: Conversation): Conversation = c.copy(
        messages = c.messages.map { m ->
            ChatMessage(
                id = m.id,
                role = m.role,
                effort = m.effort,
                status = m.status,
                attachments = m.attachments,
            )
        },
        swapped = true,
    )
}

/**
 * 会话正文的磁盘换出仓库：内存紧张时把非当前会话的完整内容写到应用私有目录，内存中只留轻量占位；
 * 用户切回该会话或持久化时再从磁盘读回。相当于应用层的「内存 → 存储」换页。
 */
class ConversationSwapStore(private val dir: File) {
    fun fileFor(id: String): File = File(dir, safeName(id) + ".json")

    fun store(conv: Conversation): Boolean = runCatching {
        if (!dir.exists()) dir.mkdirs()
        val target = fileFor(conv.id)
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeText(conv.copy(swapped = false).toJson().toString())
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        true
    }.getOrDefault(false)

    fun load(id: String): Conversation? = runCatching {
        val f = fileFor(id)
        if (!f.exists()) return null
        Conversation.fromJson(JSONObject(f.readText()))
    }.getOrNull()

    fun remove(id: String) {
        runCatching { fileFor(id).delete() }
    }

    /** 清理全部 swap 文件：进程/页面重建时所有会话已从持久层完整载入，旧换出文件即成孤儿，启动时清掉避免磁盘残留。 */
    fun clearAll() {
        runCatching { dir.listFiles()?.forEach { it.delete() } }
    }

    fun totalBytes(): Long = runCatching {
        dir.listFiles()?.sumOf { it.length() } ?: 0L
    }.getOrDefault(0L)

    private fun safeName(id: String): String {
        val cleaned = id.map { ch ->
            if (ch.isLetterOrDigit() || ch == '-' || ch == '_') ch else '_'
        }.joinToString("")
        return cleaned + "_" + Integer.toHexString(id.hashCode())
    }
}
