package com.example.agentpad.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MemoryGuardTest {

    private fun conv(
        id: String,
        chars: Int,
        status: MessageStatus = MessageStatus.DONE,
        title: String = "会话$id",
    ): Conversation = Conversation(
        id = id,
        title = title,
        messages = listOf(
            ChatMessage(id = "$id-u", role = Role.USER, content = "问".repeat(chars / 2)),
            ChatMessage(id = "$id-a", role = Role.ASSISTANT, content = "答".repeat(chars - chars / 2), status = status),
        ),
        updatedAt = 1_000L,
    )

    // ---------- 压力分级 ----------

    @Test
    fun classifyUsesRatioAndAbsoluteFloors() {
        // 12 GB 设备：可用 3 GB（25%）正常
        assertEquals(MemoryPressure.NORMAL, MemoryPressure.classify(3072, 12288))
        // 可用 1100 MB（9%）→ 偏高
        assertEquals(MemoryPressure.ELEVATED, MemoryPressure.classify(1100, 12288))
        // 可用 800 MB：比例 6.5% 但低于绝对下限 768MB 以上仍按比例判偏高
        assertEquals(MemoryPressure.ELEVATED, MemoryPressure.classify(800, 12288))
        // 16GB 设备可用 700MB（4.3%）：同时低于绝对下限 384 之上、但比例 <= 6% → 危险
        assertEquals(MemoryPressure.CRITICAL, MemoryPressure.classify(700, 16384))
        // 小内存设备：总量 4GB 可用 300MB → 低于 CRITICAL 下限 384 → 危险
        assertEquals(MemoryPressure.CRITICAL, MemoryPressure.classify(300, 4096))
        // 小内存设备：4GB 可用 800MB（19.5%）→ 高于 768 → 正常
        assertEquals(MemoryPressure.NORMAL, MemoryPressure.classify(800, 4096))
    }

    @Test
    fun classifyHonorsLowMemoryFlagAndUnknownTotal() {
        assertEquals(MemoryPressure.CRITICAL, MemoryPressure.classify(4096, 12288, lowMemory = true))
        assertEquals(MemoryPressure.NORMAL, MemoryPressure.classify(0, 0))
        assertEquals(MemoryPressure.CRITICAL, MemoryPressure.classify(0, 12288))
    }

    @Test
    fun vitalsExposeValidityAndRatio() {
        val unknown = MemoryVitals()
        assertFalse(unknown.valid)
        val ok = MemoryVitals(totalMb = 12288, availMb = 3072, pssMb = 256)
        assertTrue(ok.valid)
        assertEquals(0.25f, ok.availRatio, 0.0001f)
        assertEquals(MemoryPressure.NORMAL, ok.pressure)
    }

    @Test
    fun formatMbAndChipLabel() {
        assertEquals("2.0 GB", MemoryGuard.formatMb(2048))
        assertEquals("1.2 GB", MemoryGuard.formatMb(1229))
        assertEquals("380 MB", MemoryGuard.formatMb(380))
        assertEquals("0 MB", MemoryGuard.formatMb(-5))
        assertEquals("剩余 1.5 GB", MemoryGuard.chipLabel(MemoryVitals(totalMb = 8192, availMb = 1536)))
        assertEquals("剩余内存 —", MemoryGuard.chipLabel(MemoryVitals()))
    }

    // ---------- 换出策略 ----------

    @Test
    fun candidatesExcludeCurrentSwappedStreamingAndSmall() {
        val current = conv("cur", 8000)
        val big = conv("big", 5000)
        val medium = conv("mid", 3000)
        val tiny = conv("tiny", 300)
        val already = conv("already", 6000).copy(swapped = true)
        val streaming = conv("streaming", 6000, status = MessageStatus.STREAMING)
        val list = listOf(current, tiny, medium, big, already, streaming)
        val picked = MemorySwapPolicy.candidates(list, currentId = "cur")
        assertEquals(listOf("big", "mid"), picked.map { it.id })
    }

    @Test
    fun candidatesSortedByContentSizeDescending() {
        val a = conv("a", 2000)
        val b = conv("b", 9000)
        val c = conv("c", 4000)
        assertEquals(listOf("b", "c", "a"), MemorySwapPolicy.candidates(listOf(a, b, c), null).map { it.id })
    }

    @Test
    fun contentCharsCountsContentAndReasoning() {
        val c = Conversation(
            id = "c1",
            messages = listOf(
                ChatMessage(id = "1", role = Role.USER, content = "abcd"),
                ChatMessage(id = "2", role = Role.ASSISTANT, content = "12345", reasoning = "思考内容"),
            ),
        )
        assertEquals(4 + 5 + 4, MemorySwapPolicy.contentChars(c))
    }

    @Test
    fun quotaMatchesPressureLevel() {
        assertEquals(0, MemorySwapPolicy.quotaFor(MemoryPressure.NORMAL))
        assertEquals(1, MemorySwapPolicy.quotaFor(MemoryPressure.ELEVATED))
        assertEquals(3, MemorySwapPolicy.quotaFor(MemoryPressure.CRITICAL))
    }

    @Test
    fun placeholderKeepsMetadataAndMessageSkeletonButDropsText() {
        val original = Conversation(
            id = "c-place",
            title = "鹈鹕骑自行车",
            project = "工作",
            updatedAt = 424242L,
            messages = listOf(
                ChatMessage(id = "u1", role = Role.USER, content = "很长的提问".repeat(100)),
                ChatMessage(id = "a1", role = Role.ASSISTANT, content = "很长的回答".repeat(100), reasoning = "思考".repeat(50)),
            ),
        )
        // 给最后一条消息挂一个附件引用，验证占位仍可供分组文件面板读取
        val withAttachment = original.copy(
            messages = original.messages.mapIndexed { i, m ->
                if (i == 1) m.copy(attachments = listOf(AttachmentRef(id = "att-1", name = "a.html", kind = FileKind.HTML))) else m
            },
        )
        val placeholder = MemorySwapPolicy.placeholderOf(withAttachment)
        assertTrue(placeholder.swapped)
        assertEquals("鹈鹕骑自行车", placeholder.title)
        assertEquals("工作", placeholder.project)
        assertEquals(424242L, placeholder.updatedAt)
        // 消息条数/角色/状态/附件保留（供会话列表与分组文件面板使用），正文与思考文本清空
        assertEquals(2, placeholder.messages.size)
        assertEquals(listOf("u1", "a1"), placeholder.messages.map { it.id })
        assertTrue(placeholder.messages.all { it.content.isEmpty() && it.reasoning.isEmpty() })
        assertEquals(listOf("att-1"), placeholder.messages[1].attachments.map { it.id })
        assertTrue(MemorySwapPolicy.contentChars(placeholder) == 0)
        assertFalse(withAttachment.messages[0].content.isEmpty())
    }

    // ---------- 磁盘换出仓库 ----------

    @Test
    fun swapStoreRoundTripsConversationAndMeasuresBytes() {
        val dir = File("build/memory-swap-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val store = ConversationSwapStore(dir)
            assertNull(store.load("missing"))
            assertEquals(0L, store.totalBytes())

            val original = conv("conv-rt", 4000, title = "历史会话")
            assertTrue(store.store(original))
            val loaded = store.load("conv-rt")
            assertNotNull(loaded)
            assertEquals(original.id, loaded!!.id)
            assertEquals(original.title, loaded.title)
            assertEquals(original.messages.size, loaded.messages.size)
            assertEquals(original.messages[1].content, loaded.messages[1].content)
            assertFalse(loaded.swapped)
            assertTrue(store.totalBytes() > 0L)
            // 磁盘文件里不应出现内存态 swapped 标记
            assertFalse(store.fileFor("conv-rt").readText().contains("\"swapped\""))

            // 二次覆盖写（内容增长）后仍读到最新版本，且不残留 .tmp
            val updated = original.copy(messages = original.messages + ChatMessage(id = "x", role = Role.USER, content = "追加"))
            assertTrue(store.store(updated))
            assertEquals(3, store.load("conv-rt")!!.messages.size)
            assertEquals(1, dir.listFiles()!!.count { it.name.endsWith(".json") })

            store.remove("conv-rt")
            assertNull(store.load("conv-rt"))
            assertEquals(0L, store.totalBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun swapStoreClearAllRemovesLeftoverFiles() {
        val dir = File("build/memory-swap-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val store = ConversationSwapStore(dir)
            assertTrue(store.store(conv("a", 1200)))
            assertTrue(store.store(conv("b", 1200)))
            assertTrue(store.totalBytes() > 0L)
            store.clearAll()
            assertEquals(0L, store.totalBytes())
            assertNull(store.load("a"))
            assertNull(store.load("b"))
            // 重复清空与目录不存在时不抛异常
            store.clearAll()
            ConversationSwapStore(File(dir, "missing")).clearAll()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun swapStoreSanitizesUnsafeConversationIds() {
        val dir = File("build/memory-swap-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val store = ConversationSwapStore(dir)
            val weird = conv("conv/../evil id", 1200)
            assertTrue(store.store(weird))
            // 文件仍落在 swap 目录内部，没有路径穿越
            val file = store.fileFor(weird.id)
            assertEquals(dir.canonicalPath, file.canonicalFile.parentFile.canonicalPath)
            assertNotNull(store.load(weird.id))
        } finally {
            dir.deleteRecursively()
        }
    }
}
