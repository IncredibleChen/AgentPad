# AgentPad

[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2027)-3DDC84?logo=android&logoColor=white)](https://developer.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![GenieX](https://img.shields.io/badge/GenieX-0.13.0-8A2BE2)](https://github.com/qualcomm/GenieX)
[![License](https://img.shields.io/badge/License-Third--party%20notices-lightgrey)](#第三方组件与许可)

AgentPad 是一款面向 Android 平板/手机的本地优先 AI 助手：既支持 OpenAI 兼容的远程 API，也内置 **Qualcomm GenieX 0.13.0** 本地推理（Hexagon NPU / Adreno GPU / CPU），支持 **VLM 图片理解**、**工具调用**、**Word / Excel / PPT 文档 Agent**，交互与三栏文档编辑区向 WorkBuddy / WPS AI 靠拢。

> 当前版本：**v0.2.0**（versionCode 2）。仅支持 `arm64-v8a`，推荐骁龙 8 Elite（SM8750）等具备 Hexagon NPU 的设备。

---

## 功能特性

### 本地 AI（GenieX 0.13.0）
- 接入 `geniex-android-aar-v0.13.0.aar`（`llama.cpp` + QAIRT/QNN 双运行时），保留外部 `llama-server` 备用引擎。
- 计算单元可选 **AUTO / NPU / GPU / CPU**；AUTO 按 NPU → GPU → CPU 依次回退，不默认启用实验性 Hybrid。
- 预设模型一键部署/卸载（Qwen3-4B / 1.7B / Qwen3.5 等，默认国内镜像 `hf-mirror.com`，可切回官方源），支持本地 `.gguf` 文件导入；
- **本地 GGUF 导入（v0.2.0）**：导入卡片提供「主模型（必选）」与「mmproj 多模态投影（可选）」两个文件选择框——先选 `.gguf` 主模型，图文模型再选 `mmproj.gguf`（文件名含 `mmproj`，如 `mmproj-F16.gguf`），点「开始导入」后主模型与 mmproj 复制到同一暂存目录（mmproj 规范化为 `mmproj-*.gguf`），由 GenieX LOCALFS 一次导入并按 VLM 自动配置图片输入；纯文本模型可留空 mmproj，仍按 LLM 加载。
- **VLM 图片理解**：Base64 图片解码后缩放为临时 JPEG 供原生层读取，按附件哈希缓存复用，限制单图体积/像素与缓存上限；Gemma 4 多模态模型默认优先 CPU ViT 以降低 HTP 争抢。
- **工具调用**：支持 Qwen3 / Qwen3.5 JSON 与 XML 工具格式、Gemma 4 格式；内置时间、计算器、联网搜索，以及文档工具。
- **多步 Agent**：流式输出、工具循环、工具结果按动态 Token 预算压缩与 `read_document` 分页续读；`ChatTemplateGrammar` 约束解码及失败回退。

### 可调推理参数面板
「模型设置 → 本地模型 → 引擎与参数」提供基础参数常驻 + 高级参数折叠的安全可控面板：

- **需重载生效**：计算单元、上下文 `nCtx`（2K/4K/6K/8K 及自定义）、Decode `nThreads`、Prefill `nThreadsBatch`、`power_mode`、`load_mode`、`nBatch`/`nUBatch`、`nGpuLayers`、`nSeqMax`。
- **下一轮生效**：`maxTokens`、思考开关/等级、`temperature`、`topP`、`topK`、`minP`、`repetitionPenalty`、`presencePenalty`、`frequencyPenalty`、`seed`、最大工具调用轮数、长工具结果压缩、工具轮强制关闭思考。
- 所有数值带边界校验、非法值拒绝保存，留空时按模型家族/任务自动推荐；支持「应用并立即重载」与恢复推荐默认值。
- 明确标注生效范围：Flash Attention / KV Cache 量化仅对 `llama-server` 生效；`Use mmap` 仅 CPU 推理桥接生效；`power_mode` 仅 Hexagon NPU/HTP 生效。

### 文档 Agent（Word / Excel / PPT）
- 支持 `.docx` / `.xlsx` / `.pptx` 的解析、读取、创建、无损修改与导出。
- AI 可直接调用 `create_document` 从零创建 Word / Excel / PPT，并打开到右侧多标签编辑区。
- 工具：`list_documents`、`open_document`、`read_document`、`propose_edits`、`export_document`。
- 右侧编辑区支持 AI 与用户同时编辑（Word 段落、Excel 单元格、PPT 标题与要点），三栏宽度可长按分隔线拖动调整。
- 每次修改自动备份旧版本，可从标题栏备份菜单恢复历史版本；同一批 `ops` 按读取时的段落编号快照解析，删除/插入段落不会导致后续定位符错位。

### 远程 API 与联网搜索
- 兼容 OpenAI Chat Completions 接口，支持流式输出、工具调用、视觉输入与模型列表获取。
- 可配置多个模型配置档（Provider Profile），本地模型与远程模型统一在会话内切换。
- 支持博查 Bocha / Tavily 联网搜索；开启后按需检索并把标题、链接、摘要注入上下文并标注来源。

### 安全与隐私
- API Key / HF Token / 搜索 Key 使用 Android Keystore + AES 加密保存（`KeyVault`）。
- `NetworkGuard` 限制远程 API 仅允许 HTTPS；明文 HTTP 仅允许本机回环地址（`localhost` / `127.0.0.1` / `::1` / `10.0.2.2`）。
- `allowBackup=false`，明确排除云备份与设备迁移；网络日志脱敏。
- 高危/外发工具（`propose_edits`、`export_document`、`web_search`）执行前阻塞式弹窗，完整展示未截断目标与参数：
  - 支持「本次允许 / 拒绝」；拒绝会向模型回传 `用户拒绝了本次操作`。
  - 支持 **一键信任并自动执行 AI 所有操作**（弹窗卡片或设置页按钮），可在设置中随时关闭。
- 导出文件名统一清洗，写文件前进行 canonical path 前缀校验，防止路径穿越。

### 其他
- 三栏 WorkBuddy 风格布局、对话/思考过程展示、Markdown 渲染与任意片段长按选择复制。
- 会话与定时任务本地保存，支持技能/模板/扩展中心、资料库文件引用。
- 适配系统内存压力与温控：`onTrimMemory` 清理缓存/释放空闲模型；热状态升高时暂停自动预热并降低线程上限。
- 推理性能埋点：冷加载耗时、TTFT、Decode 速度、token 数、后端标签、PSS、可用内存与热状态，统一输出到 Logcat `AgentPadPerf`。

---

## 技术栈与工程结构

- **语言 / UI**：Kotlin 2.2.10、Jetpack Compose（BOM 2026.02.01）、Material 3
- **构建**：Android Gradle Plugin 9.5.3、Gradle 9.6、JDK 25、compileSdk/targetSdk 37、minSdk 27
- **原生**：NDK 28.2.13676358、CMake 3.22.1；`app/src/main/cpp` 为 GenieX C API mmap 桥接
- **网络 / 解析**：OkHttp 4.12、PDFBox-Android 2.0.27.0、组织自带的 OOXML 解析/生成器
- **本地推理**：GenieX Android AAR v0.13.0（`app/libs/geniex-android-aar-v0.13.0.aar`）

```text
app/src/main/java/com/example/agentpad/
├── AppViewModel.kt              # 全局状态、会话、工具确认、参数与模型管理
├── MainActivity.kt
├── data/
│   ├── AiClient.kt              # 远程 OpenAI 兼容客户端 / llama-server 备用引擎
│   ├── LocalEngine.kt           # GenieX 本地引擎、VLM、工具循环、性能埋点
│   ├── LocalModels.kt           # 本地模型预设、推理选项
│   ├── LocalSampling.kt         # 输出预算、采样预设、工具结果压缩与分页
│   ├── LocalParamBounds.kt      # 参数边界、power_mode 枚举、设置清洗
│   ├── Models.kt                # 会话/配置/设置数据模型与持久化
│   ├── Security.kt              # NetworkGuard、KeyVault、脱敏
│   ├── SessionLifecycle.kt      # 模型加载/生成/释放锁序
│   ├── LocalTools.kt            # 内置工具与多格式工具调用解析
│   ├── ToolConfirmation.kt      # 工具确认内容构造与信任判断
│   ├── VlmMediaCache.kt         # VLM 临时图片缓存
│   ├── WebSearch.kt             # 博查 / Tavily 搜索
│   └── office/
│       ├── OfficeEngine.kt      # OOXML 解析、无损补丁、Diff
│       ├── OoxmlBuilder.kt      # 从零生成 docx/xlsx/pptx
│       ├── DocumentManager.kt   # 文档工作区、SAF 导入、版本备份、文档工具
│       └── DocumentModels.kt
├── ui/                          # 聊天、文档面板、模型设置、本地模型、参数面板等 Compose UI
└── ...
app/src/main/cpp/                # geniex_mmap_bridge.cpp / geniex.h / CMakeLists.txt
app/src/main/assets/skills/      # 文档 Agent 技能说明
app/src/test/                    # 46 项 JVM 单元测试
```

---

## 快速开始

### 环境要求
- Android Studio（支持 AGP 9.5.3）
- **JDK 25**（Gradle 9.6 工具链要求，可用 Android Studio 内置 JBR 或自行安装）
- Android SDK Platform 37、Build-Tools、NDK `28.2.13676358`、CMake `3.22.1`
- 本地 `local.properties` 指向 SDK 路径（已被 `.gitignore` 忽略，需自行创建）

### 构建与测试

```bash
# 运行全部单元测试（46 项）
./gradlew :app:testDebugUnitTest

# 构建 Debug APK
./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk

# 构建 Release APK（未签名；发布资产已在 GitHub Releases 提供签名版）
./gradlew :app:assembleRelease
```

Windows 下可使用 `gradlew.bat`。若 Gradle 找不到 JDK，请设置 `JAVA_HOME` 指向 JDK 25。

### 使用本地模型
1. 打开「模型设置 → 本地模型」，在预设列表选择模型（如 Qwen3-4B Q4_0）点击部署，等待下载并自动冷加载/预热。
2. 或在「本地 GGUF 导入」卡片中选择主模型 `.gguf` 文件，图文（VLM）模型再选择可选的 `mmproj.gguf` 投影文件，然后点「开始导入」（自动复制到应用私有目录、导入、加载并试跑）。
3. 新建对话，在输入区模型芯片选择已部署本地模型即可提问；VLM 模型支持附加图片，开启工具后可使用文档 Agent。

> 模型文件体积较大，不随仓库分发；请通过应用内下载或自行准备兼容的 GGUF 文件。

---

## 下载

- **Releases**：前往 [Releases](../../releases) 页面下载最新 `AgentPad-v0.2.0.apk`（上一版本 `AgentPad-v0.1.0.apk` 仍可在 Releases 中获取）。
- 该 APK 为 Release 构建并使用 Android 调试证书签名，适合侧载体验；如需发布到应用商店请替换为自有签名。
- 支持 Android 8.0（API 27）及以上 `arm64-v8a` 设备。

---

## 测试

仓库包含 46 项 JVM 单元测试，覆盖：

- OOXML 解析、无损修改、从零创建与段落快照编号（`OfficeEngineTest`、`OoxmlBuilderTest`）
- 本地采样与输出预算、工具上下文压缩（`LocalSamplingTest`、`ToolContextBudgetTest`）
- 对话/模型生命周期锁序（`SessionLifecycleTest`）
- 工具参数解析与确认/信任策略（`LocalToolsTest`、`ToolConfirmationTest`）
- 参数边界与持久化（`LocalParamsTest`）、网络与设置安全（`SecurityTest`）
- VLM 媒体缓存（`VlmMediaCacheTest`）、文档文件名校验（`DocumentSanitizeTest`）
- GGUF 导入草稿与 mmproj 文件名校验（`LocalGgufDraftTest`）

```bash
./gradlew :app:testDebugUnitTest
```

---

## 已知限制

- 仅打包 `arm64-v8a` 原生库；x86_64 模拟器无法运行 GenieX（会因 CPU 特性缺失触发 `SIGILL`），请使用真机测试本地模型。
- GenieX v0.13.0 的 Java `ModelConfig` 未开放 Flash Attention 与 KV Cache 量化字段，相关选项仅作用于 `llama-server` 推荐参数；`load_mode=mmap` 桥接仅对 CPU 候选生效。
- `power_mode` 仅对 Hexagon NPU/HTP 生效，切换后只影响新建 HTP 会话；`nGpuLayers` 在 `qairt` 运行时固定为 0。
- 未启用 `spec_*` 投机解码；`nBatch` / `nUBatch` 等参数请保持在面板校验范围内。
- 本地模型运行需要设备具备足够可用内存；长上下文/多步工具任务建议 4096 或 8192 上下文并关注内存与温控提示。
- 文档导出到下载目录依赖系统 MediaStore / 存储权限行为；Android 8/9 写入应用专属外部文档目录。

---

## 第三方组件与许可

- **Qualcomm GenieX Android SDK v0.13.0**（`app/libs/geniex-android-aar-v0.13.0.aar`）：遵循其上游 [BSD-3-Clause](https://github.com/qualcomm/GenieX/blob/main/LICENSE) 许可；内含 `llama.cpp`、QAIRT/QNN 等组件，详见上游项目。
- AndroidX / Jetpack Compose / Material 3、Kotlin Coroutines：Apache-2.0
- OkHttp：Apache-2.0
- PDFBox-Android：Apache-2.0

本仓库未附带额外的项目级开源许可证；如需再分发，请同时遵守上述第三方组件许可条款。
