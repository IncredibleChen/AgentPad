package com.example.agentpad.data

import com.geniex.sdk.LlmWrapper
import com.geniex.sdk.VlmWrapper
import com.geniex.sdk.bean.LlmCreateInput
import com.geniex.sdk.bean.VlmCreateInput
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * GenieX mmap 桥接。
 *
 * GenieX Android SDK 0.13.0 的 Java `ModelConfig` 没有暴露 C API 已支持的 `load_mode` 字段
 * （Android JNI `extract_model_config` 未读取它，插件在 Android 上默认走 `LLAMA_LOAD_MODE_NONE`）。
 * 本桥接通过 `libgeniex_mmap.so` 调用已加载的 `libgeniex.so` C API，在创建 LLM / VLM 句柄时
 * 显式传入 `load_mode = "mmap"`，再把句柄交给官方 `LlmWrapper` / `VlmWrapper`（反射设置其私有 handle），
 * 之后的对话模板、流式生成、停止、销毁等仍完全走官方 SDK 实现。
 *
 * 仅在 CPU 推理候选上启用；若创建失败或桥接库不可用，调用方会自动回退官方 builder（无 mmap）。
 */
object GenieXMmapBridge {
    private val libraryLoaded: Boolean = runCatching { System.loadLibrary("geniex_mmap") }.isSuccess

    @JvmStatic
    private external fun nativeAvailable(): Boolean

    @JvmStatic
    private external fun nativeCreateLlm(input: LlmCreateInput, loadMode: String): Long

    @JvmStatic
    private external fun nativeCreateVlm(input: VlmCreateInput, loadMode: String): Long

    @JvmStatic
    private external fun nativeDestroyLlm(handle: Long): Int

    @JvmStatic
    private external fun nativeDestroyVlm(handle: Long): Int

    private val nativeSupported: Boolean by lazy {
        if (!libraryLoaded) false else runCatching { nativeAvailable() }.getOrDefault(false)
    }

    /** 仅当桥接库已加载且已加载的 libgeniex.so 为受支持的 0.13.x 版本时可用。 */
    fun available(): Boolean = libraryLoaded && nativeSupported

    /** 使用指定 load_mode（如 "mmap"）创建 LLM 句柄并包装为官方 [LlmWrapper]。 */
    fun createLlm(input: LlmCreateInput, loadMode: String = "mmap"): Result<LlmWrapper> = runCatching {
        check(available()) { "mmap 桥接不可用（未加载或 GenieX 运行时版本不匹配）" }
        val handle = nativeCreateLlm(input, loadMode)
        check(handle != 0L) { "GenieX C API 创建 LLM 失败" }
        try {
            val cls = LlmWrapper::class.java
            val ctor = cls.getDeclaredConstructor(CoroutineDispatcher::class.java).apply { isAccessible = true }
            val wrapper = ctor.newInstance(Dispatchers.IO)
            cls.getDeclaredField("handle").apply { isAccessible = true }.setLong(wrapper, handle)
            wrapper
        } catch (t: Throwable) {
            runCatching { nativeDestroyLlm(handle) }
            throw IllegalStateException("包装 mmap LLM 句柄失败：${t.message ?: t.javaClass.simpleName}", t)
        }
    }

    /** 使用指定 load_mode（如 "mmap"）创建 VLM 句柄并包装为官方 [VlmWrapper]。 */
    fun createVlm(input: VlmCreateInput, loadMode: String = "mmap"): Result<VlmWrapper> = runCatching {
        check(available()) { "mmap 桥接不可用（未加载或 GenieX 运行时版本不匹配）" }
        val handle = nativeCreateVlm(input, loadMode)
        check(handle != 0L) { "GenieX C API 创建 VLM 失败" }
        try {
            val cls = VlmWrapper::class.java
            val ctor = cls.getDeclaredConstructor(CoroutineDispatcher::class.java).apply { isAccessible = true }
            val wrapper = ctor.newInstance(Dispatchers.IO)
            cls.getDeclaredField("handle").apply { isAccessible = true }.setLong(wrapper, handle)
            wrapper
        } catch (t: Throwable) {
            runCatching { nativeDestroyVlm(handle) }
            throw IllegalStateException("包装 mmap VLM 句柄失败：${t.message ?: t.javaClass.simpleName}", t)
        }
    }
}
