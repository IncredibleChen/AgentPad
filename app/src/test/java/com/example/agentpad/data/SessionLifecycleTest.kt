package com.example.agentpad.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class SessionLifecycleTest {

    @Test
    fun unloadStopsBeforeWaitingForGenerateAndClosesOnlyAfterItExits() = runBlocking {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val lifecycle = SessionLifecycle<String>(
            onStop = { events += "stop:$it" },
            onClose = { events += "close:$it" },
        )
        val slot = lifecycle.loadMutex.withLock { lifecycle.install("model-a") }
        assertFalse(slot.stopping.get())
        assertFalse(slot.closed.get())

        val generationEntered = CompletableDeferred<Unit>()
        val allowGenerationExit = CompletableDeferred<Unit>()
        val generate = launch {
            lifecycle.genMutex.withLock {
                generationEntered.complete(Unit)
                allowGenerationExit.await()
            }
        }
        generationEntered.await()

        val release = launch {
            lifecycle.loadMutex.withLock { lifecycle.unloadLocked() }
        }
        // stopStream 必须在等待 genMutex 之前被调用
        withTimeout(2_000) {
            while (events.none { it == "stop:model-a" }) delay(5)
        }
        assertNull(lifecycle.slot())
        assertTrue(slot.stopping.get())
        assertFalse("generate 尚未退出时不能 close", slot.closed.get())
        assertFalse(events.any { it.startsWith("close:") })

        allowGenerationExit.complete(Unit)
        generate.join()
        release.join()
        assertEquals(listOf("stop:model-a", "close:model-a"), events)
        assertTrue(slot.closed.get())

        // 重复 release 幂等：不会再次 stop/close
        lifecycle.loadMutex.withLock { lifecycle.unloadLocked() }
        assertEquals(listOf("stop:model-a", "close:model-a"), events)
    }

    @Test
    fun unloadWithNonMatchingKeyKeepsSessionUntouched() = runBlocking {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val lifecycle = SessionLifecycle<String>(
            onStop = { events += "stop:$it" },
            onClose = { events += "close:$it" },
        )
        val slot = lifecycle.loadMutex.withLock { lifecycle.install("model-a") }
        val removedOther = lifecycle.loadMutex.withLock { lifecycle.unloadLocked { it == "model-b" } }
        assertFalse(removedOther)
        assertTrue(lifecycle.slot() === slot)
        assertFalse(slot.stopping.get())
        assertFalse(slot.closed.get())
        assertTrue(events.isEmpty())

        val removedSelf = lifecycle.loadMutex.withLock { lifecycle.unloadLocked { it == "model-a" } }
        assertTrue(removedSelf)
        assertNull(lifecycle.slot())
        assertTrue(slot.stopping.get())
        assertTrue(slot.closed.get())
        assertEquals(listOf("stop:model-a", "close:model-a"), events)
    }
}
