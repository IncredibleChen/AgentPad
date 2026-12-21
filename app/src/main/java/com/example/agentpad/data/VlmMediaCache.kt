package com.example.agentpad.data

import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * VLM 历史图片压缩缓存（应用私有 cache/geniex_media）。
 *
 * - 文件名按「会话 ID 哈希 + 附件 ID 哈希」确定性生成，同一附件在后续轮次直接命中，跳过 Base64 读取/解码/缩放/编码；
 * - 保留 [MAX_FILES_PER_SESSION] / [MAX_BYTES_PER_SESSION] 的单会话上限，并按 LRU 驱逐；
 * - 全局再设 [MAX_TOTAL_FILES] / [MAX_TOTAL_BYTES] 上限，避免多会话无限占用缓存；
 * - 会话删除/清空、附件删除、内存压力时由 ViewModel/引擎联动清理。
 */
object VlmMediaCache {
    const val MAX_FILES_PER_SESSION: Int = 24
    const val MAX_BYTES_PER_SESSION: Long = 32L * 1024 * 1024
    const val MAX_TOTAL_FILES: Int = 64
    const val MAX_TOTAL_BYTES: Long = 96L * 1024 * 1024

    fun mediaDir(cacheDir: File): File = File(cacheDir, "geniex_media")

    fun fileBaseName(conversationId: String?, ref: AttachmentRef): String {
        val session = shortHash(conversationId?.takeIf { it.isNotBlank() } ?: "global")
        val attachment = shortHash(ref.id)
        return "vlm_${session}_$attachment"
    }

    /** 命中并刷新 LRU 时间戳；文件不存在/为空返回 null。 */
    @Synchronized
    fun lookup(dir: File, conversationId: String?, ref: AttachmentRef): File? {
        val file = File(dir, "${fileBaseName(conversationId, ref)}.jpg")
        if (file.isFile && file.length() > 0L) {
            runCatching { file.setLastModified(System.currentTimeMillis()) }
            return file
        }
        return null
    }

    /** 新写入文件后执行单会话与全局 LRU 限额清理（保留刚生成的 [keep]）。 */
    @Synchronized
    fun afterStore(dir: File, conversationId: String?, keep: File?) {
        val sessionPrefix = "vlm_${shortHash(conversationId?.takeIf { it.isNotBlank() } ?: "global")}_"
        val all = dir.listFiles()?.filter { it.isFile && it.name.startsWith("vlm_") } ?: return
        val sessionFiles = all.filter { it.name.startsWith(sessionPrefix) }.sortedBy { it.lastModified() }
        evict(sessionFiles, MAX_FILES_PER_SESSION, MAX_BYTES_PER_SESSION, keep)
        val remaining = all.filter { it.exists() }.sortedBy { it.lastModified() }
        evict(remaining, MAX_TOTAL_FILES, MAX_TOTAL_BYTES, keep)
    }

    @Synchronized
    fun clearConversation(cacheDir: File, conversationId: String?) {
        val dir = mediaDir(cacheDir)
        val prefix = "vlm_${shortHash(conversationId?.takeIf { it.isNotBlank() } ?: "global")}_"
        dir.listFiles()?.filter { it.isFile && it.name.startsWith(prefix) }?.forEach { runCatching { it.delete() } }
    }

    @Synchronized
    fun clearAttachment(cacheDir: File, attachmentId: String) {
        val dir = mediaDir(cacheDir)
        val suffix = "_${shortHash(attachmentId)}.jpg"
        dir.listFiles()?.filter { it.isFile && it.name.startsWith("vlm_") && it.name.endsWith(suffix) }
            ?.forEach { runCatching { it.delete() } }
    }

    /** 清理非当前会话的压缩缓存（内存压力 / 后台）。 */
    @Synchronized
    fun clearOtherSessions(cacheDir: File, keepConversationId: String?) {
        val dir = mediaDir(cacheDir)
        val prefix = "vlm_${shortHash(keepConversationId?.takeIf { it.isNotBlank() } ?: "global")}_"
        dir.listFiles()?.filter { it.isFile && it.name.startsWith("vlm_") && !it.name.startsWith(prefix) }
            ?.forEach { runCatching { it.delete() } }
    }

    @Synchronized
    fun clearAll(cacheDir: File) {
        val dir = mediaDir(cacheDir)
        if (!dir.exists()) return
        dir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
    }

    private fun evict(files: List<File>, maxFiles: Int, maxBytes: Long, keep: File?) {
        var count = files.size
        var bytes = files.sumOf { it.length() }
        for (f in files) {
            if (count <= maxFiles && bytes <= maxBytes) break
            if (keep != null && f.absolutePath == keep.absolutePath) continue
            val len = f.length()
            if (runCatching { f.delete() }.getOrDefault(false)) {
                count--
                bytes -= len
            }
        }
    }

    private fun shortHash(text: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(16)
        for (i in 0 until 8) sb.append(String.format(Locale.US, "%02x", digest[i].toInt() and 0xff))
        return sb.toString()
    }
}
