package com.example.agentpad.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalToolsTest {

    @Test
    fun invalidJsonArgumentsReturnExplicitErrorInsteadOfEmptyObject() = runBlocking {
        val res = LocalTools.execute(
            LocalToolCall(id = "call-1", name = LocalTools.CALCULATE, arguments = "{\"expression\":123"),
            AppSettings(),
        )
        assertEquals(LocalTools.INVALID_ARGS_ERROR, res)
        assertTrue(res.contains("不是合法 JSON"))
    }

    @Test
    fun blankArgumentsForNoArgToolStillWork() = runBlocking {
        val res = LocalTools.execute(
            LocalToolCall(id = "call-2", name = LocalTools.GET_TIME, arguments = ""),
            AppSettings(),
        )
        assertTrue(res.startsWith("当前本地时间"))
    }
}
