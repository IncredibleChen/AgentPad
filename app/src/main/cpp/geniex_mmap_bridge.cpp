// GenieX mmap 桥接：Android SDK 0.13.0 的 Java ModelConfig 未暴露 load_mode 字段，
// 但 GenieX 的 C API（geniex_ModelConfig.load_mode）已支持 "none" / "mmap" / "mlock" / ...
// 这里直接调用已加载的 libgeniex.so 的 C API，在创建 LLM / VLM 句柄时传入 load_mode。
// 创建出的句柄与官方 SDK 的 handle 等价，可继续交给 LlmWrapper / VlmWrapper 使用。

#include <dlfcn.h>
#include <jni.h>
#include <android/log.h>

#include <cctype>
#include <cstring>
#include <deque>
#include <string>

#include "geniex.h"

namespace {

using ResolveDeviceFn = int32_t (*)(const geniex_ResolveDeviceInput*, geniex_ResolveDeviceOutput*);
using FreeFn = void (*)(void*);
using CreateLlmFn = int32_t (*)(const geniex_LlmCreateInput*, geniex_LLM**);
using CreateVlmFn = int32_t (*)(const geniex_VlmCreateInput*, geniex_VLM**);
using DestroyLlmFn = int32_t (*)(geniex_LLM*);
using DestroyVlmFn = int32_t (*)(geniex_VLM*);
using ErrorMessageFn = const char* (*)(geniex_ErrorCode);
using VersionFn = const char* (*)();

struct GenieXApi {
    void* lib = nullptr;
    ResolveDeviceFn resolveDevice = nullptr;
    FreeFn freeMem = nullptr;
    CreateLlmFn createLlm = nullptr;
    CreateVlmFn createVlm = nullptr;
    DestroyLlmFn destroyLlm = nullptr;
    DestroyVlmFn destroyVlm = nullptr;
    ErrorMessageFn errorMessage = nullptr;
    VersionFn version = nullptr;
    bool ok = false;
};

// 桥接按 GenieX Android AAR 0.13.x 的 C API / 字段布局编写；运行时版本不匹配时禁用桥接并回退官方 builder。
bool isSupportedVersion(const char* raw) {
    if (!raw) return false;
    const char* p = raw;
    while (*p == ' ' || *p == '\t' || *p == '\r' || *p == '\n') ++p;
    if (*p == 'v' || *p == 'V') ++p;
    return std::strncmp(p, "0.13.", 5) == 0;
}

GenieXApi loadApi() {
    GenieXApi a;
    void* h = dlopen("libgeniex.so", RTLD_NOW | RTLD_GLOBAL);
    if (!h) h = dlopen("libgeniex.so", RTLD_NOW);
    // dlopen 失败时退回进程全局符号表（个别 ROM 的链接命名空间差异）
    void* lookup = h ? h : RTLD_DEFAULT;
    a.lib = h;
    a.resolveDevice = reinterpret_cast<ResolveDeviceFn>(dlsym(lookup, "geniex_resolve_device"));
    a.freeMem = reinterpret_cast<FreeFn>(dlsym(lookup, "geniex_free"));
    a.createLlm = reinterpret_cast<CreateLlmFn>(dlsym(lookup, "geniex_llm_create"));
    a.createVlm = reinterpret_cast<CreateVlmFn>(dlsym(lookup, "geniex_vlm_create"));
    a.destroyLlm = reinterpret_cast<DestroyLlmFn>(dlsym(lookup, "geniex_llm_destroy"));
    a.destroyVlm = reinterpret_cast<DestroyVlmFn>(dlsym(lookup, "geniex_vlm_destroy"));
    a.errorMessage = reinterpret_cast<ErrorMessageFn>(dlsym(lookup, "geniex_get_error_message"));
    a.version = reinterpret_cast<VersionFn>(dlsym(lookup, "geniex_version"));
    const char* versionText = a.version ? a.version() : nullptr;
    const bool symbolsOk = a.resolveDevice && a.freeMem && a.createLlm && a.createVlm &&
                           a.destroyLlm && a.destroyVlm && a.errorMessage;
    const bool versionOk = isSupportedVersion(versionText);
    a.ok = symbolsOk && versionOk;
    if (!a.ok) {
        __android_log_print(
            ANDROID_LOG_WARN,
            "GenieXMmapBridge",
            "bridge disabled (version=%s, symbols=%d, expected=0.13.x)",
            versionText ? versionText : "unknown",
            symbolsOk ? 1 : 0);
    }
    return a;
}

GenieXApi& api() {
    static GenieXApi a = loadApi();
    return a;
}

std::string fromJava(JNIEnv* env, jstring js) {
    if (!js) return {};
    const char* chars = env->GetStringUTFChars(js, nullptr);
    if (!chars) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(js, chars);
    return out;
}

// 将字符串字段复制进 deque（引用稳定），返回 c_str；空串或字段缺失返回 nullptr。
const char* takeStr(JNIEnv* env, jobject obj, jclass cls, const char* name, std::deque<std::string>& keep) {
    jfieldID fid = env->GetFieldID(cls, name, "Ljava/lang/String;");
    if (!fid) {
        env->ExceptionClear();
        return nullptr;
    }
    jstring js = static_cast<jstring>(env->GetObjectField(obj, fid));
    if (!js) return nullptr;
    std::string s = fromJava(env, js);
    env->DeleteLocalRef(js);
    if (s.empty()) return nullptr;
    keep.push_back(std::move(s));
    return keep.back().c_str();
}

jint intField(JNIEnv* env, jobject obj, jclass cls, const char* name) {
    jfieldID fid = env->GetFieldID(cls, name, "I");
    if (!fid) {
        env->ExceptionClear();
        return 0;
    }
    return env->GetIntField(obj, fid);
}

jfloat floatField(JNIEnv* env, jobject obj, jclass cls, const char* name) {
    jfieldID fid = env->GetFieldID(cls, name, "F");
    if (!fid) {
        env->ExceptionClear();
        return 0.0f;
    }
    return env->GetFloatField(obj, fid);
}

geniex_PowerMode parsePowerMode(const std::string& mode) {
    std::string s;
    for (char c : mode) {
        if (!std::isspace(static_cast<unsigned char>(c))) {
            s.push_back(static_cast<char>(std::tolower(static_cast<unsigned char>(c))));
        }
    }
    if (s.empty() || s == "default") return GENIEX_POWER_MODE_BURST;
    if (s == "low_power_saver") return GENIEX_POWER_MODE_LOW_POWER_SAVER;
    if (s == "power_saver") return GENIEX_POWER_MODE_POWER_SAVER;
    if (s == "high_power_saver") return GENIEX_POWER_MODE_HIGH_POWER_SAVER;
    if (s == "low_balanced") return GENIEX_POWER_MODE_LOW_BALANCED;
    if (s == "balanced") return GENIEX_POWER_MODE_BALANCED;
    if (s == "high_performance") return GENIEX_POWER_MODE_HIGH_PERFORMANCE;
    if (s == "sustained_high_performance") return GENIEX_POWER_MODE_SUSTAINED_HIGH_PERFORMANCE;
    if (s == "burst") return GENIEX_POWER_MODE_BURST;
    return GENIEX_POWER_MODE_BURST;
}

// 读取 Java ModelConfig（与 Android JNI extract_model_config 字段保持一致）
void fillModelConfig(JNIEnv* env, jobject configObj, geniex_ModelConfig* out, std::deque<std::string>& keep) {
    jclass cls = env->GetObjectClass(configObj);
    out->n_ctx = intField(env, configObj, cls, "nCtx");
    out->n_threads = intField(env, configObj, cls, "nThreads");
    out->n_threads_batch = intField(env, configObj, cls, "nThreadsBatch");
    out->n_batch = intField(env, configObj, cls, "nBatch");
    out->n_ubatch = intField(env, configObj, cls, "nUBatch");
    out->n_seq_max = intField(env, configObj, cls, "nSeqMax");
    out->n_gpu_layers = intField(env, configObj, cls, "nGpuLayers");

    out->chat_template_path = takeStr(env, configObj, cls, "chat_template_path", keep);
    out->chat_template_content = takeStr(env, configObj, cls, "chat_template_content", keep);
    out->spec_type = takeStr(env, configObj, cls, "spec_type", keep);
    out->spec_draft_model = takeStr(env, configObj, cls, "spec_draft_model", keep);
    out->spec_n_max = intField(env, configObj, cls, "spec_n_max");
    out->spec_n_min = intField(env, configObj, cls, "spec_n_min");
    out->spec_p_min = floatField(env, configObj, cls, "spec_p_min");

    std::string power;
    jfieldID fid = env->GetFieldID(cls, "power_mode", "Ljava/lang/String;");
    if (fid) {
        jstring js = static_cast<jstring>(env->GetObjectField(configObj, fid));
        if (js) {
            power = fromJava(env, js);
            env->DeleteLocalRef(js);
        }
    } else {
        env->ExceptionClear();
    }
    out->power_mode = parsePowerMode(power);
    env->DeleteLocalRef(cls);
}

// 与 JNI 的 resolve_device 一致：调用 SDK 的 geniex_resolve_device 得到 device_id / n_gpu_layers
void resolveDevice(JNIEnv* env, const char* pluginId, const char* rawMode, geniex_ModelConfig* cfg,
                   std::deque<std::string>& keep, std::string* deviceIdOut) {
    if (!pluginId) return;
    GenieXApi& a = api();
    geniex_ResolveDeviceInput in{};
    in.plugin_id = pluginId;
    in.model_name = nullptr;
    in.mode = rawMode;
    in.ngl_default = cfg->n_gpu_layers;
    geniex_ResolveDeviceOutput out{};
    int32_t rc = a.resolveDevice(&in, &out);
    if (rc == GENIEX_SUCCESS) {
        if (out.device_id) {
            deviceIdOut->assign(out.device_id);
            a.freeMem(out.device_id);
        }
        if (out.warning) a.freeMem(out.warning);
        cfg->n_gpu_layers = out.ngl;
    }
    (void)keep;
}

void throwIllegalState(JNIEnv* env, const std::string& msg) {
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls) env->ThrowNew(cls, msg.c_str());
}

}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_agentpad_data_GenieXMmapBridge_nativeAvailable(JNIEnv* /*env*/, jclass /*clazz*/) {
    return api().ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_example_agentpad_data_GenieXMmapBridge_nativeCreateLlm(JNIEnv* env, jclass /*clazz*/, jobject inputObj,
                                                                jstring loadModeJs) {
    GenieXApi& a = api();
    if (!a.ok) {
        throwIllegalState(env, "GenieX C API 不可用（版本不兼容或符号未找到）");
        return 0;
    }
    try {
        std::deque<std::string> keep;
        jclass inCls = env->GetObjectClass(inputObj);

        const char* modelPath = takeStr(env, inputObj, inCls, "model_path", keep);
        const char* tokenizerPath = takeStr(env, inputObj, inCls, "tokenizer_path", keep);
        const char* runtimeId = takeStr(env, inputObj, inCls, "runtime_id", keep);
        const char* computeUnit = takeStr(env, inputObj, inCls, "compute_unit", keep);

        geniex_ModelConfig cfg{};
        jfieldID cfgFid = env->GetFieldID(inCls, "config", "Lcom/geniex/sdk/bean/ModelConfig;");
        if (cfgFid) {
            jobject cfgObj = env->GetObjectField(inputObj, cfgFid);
            if (cfgObj) {
                fillModelConfig(env, cfgObj, &cfg, keep);
                env->DeleteLocalRef(cfgObj);
            }
        } else {
            env->ExceptionClear();
        }

        std::string load = fromJava(env, loadModeJs);
        if (!load.empty()) {
            keep.push_back(load);
            cfg.load_mode = keep.back().c_str();
        }

        std::string deviceId;
        resolveDevice(env, runtimeId, computeUnit, &cfg, keep, &deviceId);
        if (!deviceId.empty()) {
            keep.push_back(deviceId);
        }

        geniex_LlmCreateInput in{};
        in.model_path = modelPath;
        in.tokenizer_path = tokenizerPath;
        in.config = cfg;
        in.plugin_id = runtimeId;
        in.device_id = deviceId.empty() ? nullptr : keep.back().c_str();

        geniex_LLM* handle = nullptr;
        int32_t rc = a.createLlm(&in, &handle);
        env->DeleteLocalRef(inCls);
        if (rc != GENIEX_SUCCESS || !handle) {
            const char* msg = a.errorMessage ? a.errorMessage(static_cast<geniex_ErrorCode>(rc)) : nullptr;
            throwIllegalState(env, std::string("GenieX 创建 LLM 失败：") + (msg ? msg : "unknown error"));
            return 0;
        }
        return reinterpret_cast<jlong>(handle);
    } catch (...) {
        throwIllegalState(env, "GenieX 创建 LLM 时发生原生异常");
        return 0;
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_example_agentpad_data_GenieXMmapBridge_nativeCreateVlm(JNIEnv* env, jclass /*clazz*/, jobject inputObj,
                                                                jstring loadModeJs) {
    GenieXApi& a = api();
    if (!a.ok) {
        throwIllegalState(env, "GenieX C API 不可用（版本不兼容或符号未找到）");
        return 0;
    }
    try {
        std::deque<std::string> keep;
        jclass inCls = env->GetObjectClass(inputObj);

        const char* modelPath = takeStr(env, inputObj, inCls, "model_path", keep);
        const char* mmprojPath = takeStr(env, inputObj, inCls, "mmproj_path", keep);
        const char* runtimeId = takeStr(env, inputObj, inCls, "runtime_id", keep);
        const char* computeUnit = takeStr(env, inputObj, inCls, "compute_unit", keep);
        const char* vitDevice = takeStr(env, inputObj, inCls, "vit_device_id", keep);

        geniex_ModelConfig cfg{};
        jfieldID cfgFid = env->GetFieldID(inCls, "config", "Lcom/geniex/sdk/bean/ModelConfig;");
        if (cfgFid) {
            jobject cfgObj = env->GetObjectField(inputObj, cfgFid);
            if (cfgObj) {
                fillModelConfig(env, cfgObj, &cfg, keep);
                env->DeleteLocalRef(cfgObj);
            }
        } else {
            env->ExceptionClear();
        }

        std::string load = fromJava(env, loadModeJs);
        if (!load.empty()) {
            keep.push_back(load);
            cfg.load_mode = keep.back().c_str();
        }

        std::string deviceId;
        resolveDevice(env, runtimeId, computeUnit, &cfg, keep, &deviceId);
        if (!deviceId.empty()) {
            keep.push_back(deviceId);
        }

        geniex_VlmCreateInput in{};
        in.model_path = modelPath;
        in.mmproj_path = mmprojPath;
        in.config = cfg;
        in.plugin_id = runtimeId;
        in.device_id = deviceId.empty() ? nullptr : keep.back().c_str();
        in.vit_device_id = vitDevice;
        in.tokenizer_path = nullptr;

        geniex_VLM* handle = nullptr;
        int32_t rc = a.createVlm(&in, &handle);
        env->DeleteLocalRef(inCls);
        if (rc != GENIEX_SUCCESS || !handle) {
            const char* msg = a.errorMessage ? a.errorMessage(static_cast<geniex_ErrorCode>(rc)) : nullptr;
            throwIllegalState(env, std::string("GenieX 创建 VLM 失败：") + (msg ? msg : "unknown error"));
            return 0;
        }
        return reinterpret_cast<jlong>(handle);
    } catch (...) {
        throwIllegalState(env, "GenieX 创建 VLM 时发生原生异常");
        return 0;
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_agentpad_data_GenieXMmapBridge_nativeDestroyLlm(JNIEnv* /*env*/, jclass /*clazz*/, jlong handle) {
    GenieXApi& a = api();
    if (!a.ok || handle == 0) return 0;
    return a.destroyLlm(reinterpret_cast<geniex_LLM*>(handle));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_agentpad_data_GenieXMmapBridge_nativeDestroyVlm(JNIEnv* /*env*/, jclass /*clazz*/, jlong handle) {
    GenieXApi& a = api();
    if (!a.ok || handle == 0) return 0;
    return a.destroyVlm(reinterpret_cast<geniex_VLM*>(handle));
}
