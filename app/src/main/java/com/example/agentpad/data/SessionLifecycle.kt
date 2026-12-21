package com.example.agentpad.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 本地引擎会话生命周期槽：严格锁序 loadMutex -> genMutex。
 *
 * - [unloadLocked] 必须在持有 [loadMutex] 时调用：先摘除引用并标记 stopping，
 *   再调用 stopStream（必须放在获取 genMutex 之前，否则在途 generate 会持有 genMutex 造成死锁），
 *   随后通过 genMutex 等待在途 generate 彻底退出，最后 close 原生句柄。
 * - 生成路径只读取 [slot] 与 [genMutex]，不得在持有 genMutex 时反向获取 [loadMutex]。
 */
internal class SessionLifecycle<T : Any>(
    private val onStop: suspend (T) -> Unit,
    private val onClose: suspend (T) -> Unit,
) {
    val loadMutex = Mutex()
    val genMutex = Mutex()

    private val ref = AtomicReference<SessionSlot<T>?>(null)

    class SessionSlot<T : Any>(
        val value: T,
        private val onStop: suspend (T) -> Unit,
        private val onClose: suspend (T) -> Unit,
    ) {
        val stopping = AtomicBoolean(false)
        val closed = AtomicBoolean(false)
        private val ipcMutex = Mutex()

        /** 供显式 stop 与 release 共用；与 close 串行化，句柄关闭后不再触碰原生层。 */
        internal suspend fun stopStreamIfOpen() {
            ipcMutex.withLock {
                if (closed.get()) return
                runCatching { onStop(value) }
            }
        }

        /** 幂等关闭：无论 stopStream 是否并发，close 只执行一次，且在原生对象销毁后拒绝 stop。 */
        internal suspend fun closeOnce() {
            ipcMutex.withLock {
                if (!closed.compareAndSet(false, true)) return
                runCatching { onClose(value) }
            }
        }
    }

    fun slot(): SessionSlot<T>? = ref.get()

    fun value(): T? = ref.get()?.value

    /**
     * 卸载当前会话（必须在 [loadMutex] 内调用）。
     * [match] 返回 false 时保持现状并返回 false。
     */
    suspend fun unloadLocked(match: (T) -> Boolean = { true }): Boolean {
        val cur = ref.get() ?: return false
        if (!match(cur.value)) return false
        if (!ref.compareAndSet(cur, null)) return false
        cur.stopping.set(true)
        withContext(NonCancellable) {
            cur.stopStreamIfOpen()
            genMutex.withLock { /* 等待在途 generate 退出 */ }
            cur.closeOnce()
        }
        return true
    }

    /** 安装新会话（必须在 [loadMutex] 内且已卸载旧会话后调用）。 */
    fun install(value: T): SessionSlot<T> {
        val slot = SessionSlot(value, onStop, onClose)
        check(ref.compareAndSet(null, slot)) { "已有未卸载的本地会话" }
        return slot
    }
}
