package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VlmMediaCacheTest {

    @Test
    fun cacheHitReusesSameFileAndEvictsOverSessionLimit() {
        val cacheDir = File("build/vlm-cache-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val dir = VlmMediaCache.mediaDir(cacheDir).apply { mkdirs() }
            val ref = AttachmentRef(id = "attachment-1", name = "photo.jpg", kind = FileKind.IMAGE)
            assertNull(VlmMediaCache.lookup(dir, "conv-a", ref))

            val file = File(dir, "${VlmMediaCache.fileBaseName("conv-a", ref)}.jpg")
            file.writeBytes(ByteArray(16) { 1 })
            assertNotNull(VlmMediaCache.lookup(dir, "conv-a", ref))
            assertEquals(file.absolutePath, VlmMediaCache.lookup(dir, "conv-a", ref)?.absolutePath)
            // 不同会话生成独立文件
            assertNull(VlmMediaCache.lookup(dir, "conv-b", ref))

            // 单会话超过张数上限后按 LRU 驱逐最旧文件
            val refs = (0 until VlmMediaCache.MAX_FILES_PER_SESSION + 2).map {
                AttachmentRef(id = "att-$it", name = "p$it.jpg", kind = FileKind.IMAGE)
            }
            val files = refs.mapIndexed { i, r ->
                File(dir, "${VlmMediaCache.fileBaseName("conv-evict", r)}.jpg").apply {
                    writeBytes(ByteArray(8))
                    setLastModified(1_000L + i)
                }
            }
            VlmMediaCache.afterStore(dir, "conv-evict", files.last())
            val remaining = dir.listFiles()?.filter { it.name.startsWith("vlm_") && it.name != file.name } ?: emptyList()
            assertTrue(remaining.size <= VlmMediaCache.MAX_FILES_PER_SESSION)
            assertEquals(false, files.first().exists())
            assertEquals(true, files.last().exists())

            // 删除指定附件缓存（跨会话）
            val sharedRef = AttachmentRef(id = "shared-att", name = "s.jpg", kind = FileKind.IMAGE)
            val sharedA = File(dir, "${VlmMediaCache.fileBaseName("conv-a", sharedRef)}.jpg").apply { writeBytes(ByteArray(4)) }
            val sharedB = File(dir, "${VlmMediaCache.fileBaseName("conv-b", sharedRef)}.jpg").apply { writeBytes(ByteArray(4)) }
            assertTrue(sharedA.exists() && sharedB.exists())
            VlmMediaCache.clearAttachment(cacheDir, sharedRef.id)
            assertEquals(false, sharedA.exists())
            assertEquals(false, sharedB.exists())

            // 会话清理只删除对应会话文件
            val convA = File(dir, "${VlmMediaCache.fileBaseName("conv-clear-a", sharedRef)}.jpg").apply { writeBytes(ByteArray(4)) }
            val convB = File(dir, "${VlmMediaCache.fileBaseName("conv-clear-b", sharedRef)}.jpg").apply { writeBytes(ByteArray(4)) }
            VlmMediaCache.clearConversation(cacheDir, "conv-clear-a")
            assertEquals(false, convA.exists())
            assertTrue(convB.exists())
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
