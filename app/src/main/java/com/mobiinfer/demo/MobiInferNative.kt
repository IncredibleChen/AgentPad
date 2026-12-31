package com.mobiinfer.demo

/**
 * Slim JNI surface over MobiInfer's prebuilt `libmobiinfer.so` (v0.5.12).
 *
 * The class name and package MUST stay `com.mobiinfer.demo.LlamaEngine` because the native
 * library exports name-mangled `Java_com_mobiinfer_demo_LlamaEngine_*` entry points.
 * Only the lifecycle / local-API subset used by AgentPad is declared here.
 */
class LlamaEngine {

    external fun init(nativeLibDir: String, allowHtp: Boolean, probePath: String)
    external fun nativeGetActiveBackend(): String
    external fun nativeGetBackendDescription(): String
    external fun nativeIsLowVmem(): Boolean
    external fun setDmaPaceModeNative(mode: Int)
    external fun getDmaPaceModeNative(): Int

    external fun load(modelPath: String, expertsPath: String?, memoryBudgetMb: Int, contextSize: Int): Int
    external fun loadMmproj(mmprojPath: String, imageMaxSliceNums: Int): Int
    external fun setImageTokenLimitsNative(minTokens: Int, maxTokens: Int)
    external fun setImageMaxSliceNumsNative(n: Int)
    external fun setElasticResizeEnabledNative(enabled: Boolean)
    external fun setMinicpmvVersionNative(version: Int)
    external fun setEnableThinkingNative(enable: Boolean)
    external fun setSamplingTemperatureNative(temp: Float)
    external fun prepare(): Int
    external fun lastErrorNative(): String
    external fun systemInfo(): String
    external fun chatTemplateNative(): String?
    external fun setToolSchemasNative(toolSchemasJson: String?)

    external fun startLocalApiNative(port: Int, key: String): Int
    external fun startLocalApiWithHostNative(host: String, port: Int, key: String): Int
    external fun rebindLocalApiNative(host: String, port: Int, key: String): Int
    external fun localApiPortNative(): Int
    external fun localApiBindHostNative(): String
    external fun localApiInternalTokenNative(): String
    external fun stopLocalApiNative()
    external fun getLocalApiTelemetryJsonNative(): String
    external fun resetLocalApiTelemetryNative()

    external fun nativeSetCacheDir(cacheDir: String)
    external fun nativeMoeStats(): String
    external fun nativeCancelGeneration()
    external fun fullReset()
    external fun readPerformanceStatsNative(): DoubleArray
    external fun nativeConfigureKvSnapshots(snapshotDir: String, enabled: Boolean, maxBytes: Long)
    external fun nativeGetKvSnapshotStats(): LongArray
    external fun nativeClearKvSnapshots(): Boolean
    external fun nativePressureStep(lowMb: Int, highMb: Int, needMb: Int, cooldownMs: Int, requestedAtMs: Long): LongArray
    external fun nativePressureNotify(requestedAtMs: Long)
    external fun nativePressureCancel()
    external fun nativePressureHandledAtMs(): Long
    external fun unload()
    external fun shutdown()

    /** 原生 prefill 进度回调桥（由 MobiInferHost 注册；native 侧按 (IIIJ)V 缓存）。 */
    @Volatile
    var progressListener: ((processed: Int, total: Int, cache: Int, elapsedMs: Long) -> Unit)? = null

    fun onPrefillProgressFromNative(processed: Int, total: Int, cache: Int, elapsedMs: Long) {
        progressListener?.invoke(processed, total, cache, elapsedMs)
    }
}
