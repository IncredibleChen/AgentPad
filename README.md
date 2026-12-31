# AgentPad

[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2027)-3DDC84?logo=android&logoColor=white)](https://developer.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![MobiInfer](https://img.shields.io/badge/MobiInfer-0.5.12-8A2BE2)](https://github.com/IPADS-SAI/Mobiinfer-Android)
[![License](https://img.shields.io/badge/License-Third--party%20notices-lightgrey)](#第三方组件与许可)

AgentPad 是一款面向 Android 平板/手机的本地优先 AI 助手：既支持 OpenAI 兼容的远程 API，也内置 **MobiInfer 0.5.12** 本地推理（Hexagon NPU，本机 `127.0.0.1` OpenAI 兼容服务），支持 **VLM 图片理解**、**工具调用**、**多引擎联网搜索 / 深研模式**、**Word / Excel / PPT 文档 Agent** 与右侧栏多类型文件预览。

> 当前版本：**v0.3.1**（versionCode 4）。仅支持 `arm64-v8a`，本地推理要求设备具备可用的 Hexagon NPU（推荐骁龙 8 Elite / SM8750 等）。

---

## 功能特性

### 本地 AI（MobiInfer 0.5.12）
- 原生库内置在 `app/src/main/jniLibs/arm64-v8a`（`libmobiinfer.so`、`libllama.so`、`libggml-*.so`、HTP 变体等），经精简 JNI 表面 `com.mobiinfer.demo.LlamaEngine` 调用，不再依赖 GenieX AAR 与 `cpp/` mmap 桥接。
- `MobiInferHost` 负责模型目录、下载、导入、加载与生命周期：加载后在 `127.0.0.1:18282-18285` 启动本机 OpenAI 兼容服务，AgentPad 以普通本地配置档接入（随机 Bearer Key），上层 `LocalEngine` 接口保持不变。
- **模型目录**：内置 `assets/mobiinfer_catalog.json`（12 个模型包），可从 GitHub / jsDelivr 远程刷新；条目在入库前会校验 id、仓库名与全部文件相对路径，拒绝路径穿越。
- **断点续传下载**：从 ModelScope 解析文件列表与大小，`Range` 续传 + 大小校验；25 GB 级模型包由前台服务 `MobiInferDownloadService` 在后台/锁屏时继续下载并展示通知进度。
- **本地目录导入**：通过 SAF 目录树导入已下载的模型目录，先复制到临时目录、校验文件名与剩余空间后再原子改名生效；取消或失败自动清理临时文件，不留下半成品目录。
- **内存与稳定性**：原生 `nativePressureStep` 每秒巡检可用内存并联动专家缓存 / KV 回收；请求前预检；预填充进度节流上报；启动时配置 KV 快照（2.5 GiB 上限）；上下文因内存不足自动降档（8K/4K 等）后重试；仅在「首轮且尚未产生任何输出」时才重试，避免工具已执行后重跑造成重复副作用。
- **模型推荐与上次使用**：按本机物理内存与可用存储自动给出首推 / 备选模型（在模型列表中标记「推荐」，并在顶部提供一键下载 / 加载卡片）；成功加载过的模型持久化为「上次使用」，重启后提示可直接继续加载。
- **能力**：多模态投影 `loadMmproj`、思考模式开关、弹性专家缓存、KV 快照复用；`仅 NPU` 后端校验（非 NPU 后端将拒绝加载并提示）。

### 引擎设置与推理参数
- 「模型设置 → 本地模型」提供 MobiInfer 引擎总开关、上下文长度（4K–128K）、内存预算、思考模式、弹性专家缓存与模型卡片（下载 / 继续 / 取消 / 导入 / 加载 / 重载 / 卸载 / 删除）。
- 关闭引擎总开关会调用 `MobiInferHost.shutdown()`：卸载模型、停止本地服务、释放原生实例与后台压力轮询。
- 本地配置档仍支持温度、最大输出、Top-P / Top-K / Min-P、重复 / 存在 / 频率惩罚、随机种子等采样参数（带边界校验，非法值拒绝保存）；提示词增强、检索词规划等辅助调用若指向未加载的本地模型，会自动改用当前已加载模型，避免为辅助任务卸载并重载主模型。

### 联网搜索与深研
- 多引擎并行：必应直连解析、360 直连解析、百度（隐藏 WebView 渲染 + DOM 提取，受限时自动回退）、博查 Bocha / Tavily / 百度千帆 API；结果按 URL 归一化去重并按相关性过滤。
- **AI 检索词规划**：可先让当前模型生成 1–4 条短检索式，失败/超时回退静态关键词规则；**深研模式**支持多查询拆分、并发检索、按站点多样性聚合，并注入带编号来源的参考资料块。
- 「联网搜索」可在设置页配置各引擎开关与 Key、结果条数、正文抽取与深研开关。

### 文档 Agent（Word / Excel / PPT 与常见文件）
- 支持 `.docx` / `.xlsx` / `.pptx` 的解析、读取、创建、无损修改与导出。
- **常见文件创建（create_document 扩展）**：除 Office 外还支持创建 HTML/SVG、Markdown、JSON、YAML、XML、CSS、JS/TS 等代码与配置、TXT/CSV，PNG/JPG/WebP/GIF/BMP（content 传 base64 / data URL），以及 PDF（文本自动排版 A4 多页，内置 STSong-Light 中英文字体）。文本类文件可直接在右侧标签页预览，支持 `set_content` / `replace_text` / `append_text` 文本 op 修改并自动备份版本。
- 工具：`list_documents`、`open_document`、`read_document`、`propose_edits`、`export_document`；右侧编辑区支持 AI 与用户同时编辑，三栏宽度可长按分隔线拖动调整；每次修改自动备份，可从标题栏备份菜单恢复历史版本。

### 文件类型与右侧栏预览
- 除 Office 外支持 `.txt/.log/.csv/.tsv`、Markdown、HTML/SVG、JSON、YAML、XML、CSS、JS/TS 及多种语言源码、常见图片（PNG / JPG / WebP / GIF / BMP / HEIC）与 PDF（单文件 ≤ 20 MB）；导入资料库后自动识别类型标签并提取正文。
- 右侧栏以标签页形式预览：HTML/SVG 用内嵌 WebView 离线渲染；JSON 自动格式化与语法着色；Markdown 复用对话区富文本渲染；其余以等宽只读展示；图片降采样；PDF 用系统 `PdfRenderer` 渲染前 3 页并标注总页数。支持刷新与「外部打开」（FileProvider）。

### 上下文、内存与性能
- **上下文管理与自动压缩**：对话页输入区「上下文」胶囊提供 5 档滑槽与预设，超出窗口预算时保留最近几轮与当前提问完整，较早对话按档位逐级压缩为「开头 + 结尾 + 省略标注」短摘要；工具结果按动态 token 预算压缩与分页续读。
- **内存监控与换出**：每 3 秒采样系统可用内存；非当前会话在内存紧张时把完整正文写到应用私有 swap 文件、内存仅保留轻量占位，切回会话自动读回；写盘持久化前强制用 swap 文件回填，绝不把占位空壳写入持久层。进入前台时清理本应用预览缓存并换出非当前会话（不再尝试结束其它应用的后台进程，该能力在 Android 14+ 已被系统限制且徒增权限）。
- **界面收集**：根界面使用 `collectAsStateWithLifecycle`，退到后台停止订阅状态流；流式输出按 ~40ms 合并刷新，持久化写盘走后台串行队列。
- 适配系统内存压力与温控：`onTrimMemory` 清理缓存/释放空闲模型；热状态升高时暂停自动预热并降低线程上限提示。
- 推理性能埋点输出到 Logcat `AgentPadPerf`；本地模型页展示预填充进度与原生遥测的 prefill / decode 速率与 token 数。

### 安全与隐私
- API Key / HF Token / 搜索 Key 使用 Android Keystore + AES 加密保存（`KeyVault`）。
- 网络出站统一策略 `NetworkGuard`：远程 API 与自定义 HTTP 工具仅允许 HTTPS；明文 HTTP 仅允许本机回环地址（`localhost` / `127.0.0.1` / `::1` / `10.0.2.2`）；自定义工具额外拒绝链路本地与云元数据地址（`169.254.*`、`fe80::`、`100.100.100.200`、`metadata.google.internal` 等），且不自动跟随重定向，避免把连接器鉴权头带到其它主机。
- 目录与导入防护：远程模型目录条目、SAF 导入文件名与路径在落盘/加载前统一校验（拒绝 `..`、绝对路径、盘符、控制字符），导入采用临时目录 + 原子改名；导出文件名清洗与 canonical path 前缀校验。
- `allowBackup=false`，明确排除云备份与设备迁移；网络日志脱敏。
- 高危/外发工具（`propose_edits`、`export_document`、`web_search`、自定义 HTTP 工具）执行前阻塞式确认弹窗，支持「本次允许 / 拒绝」与「一键信任并自动执行」，可在设置中随时关闭。

### 其他
- 三栏 WorkBuddy 风格布局、对话/思考过程展示、Markdown 渲染与长按选择复制。
- **星星增强提示词**：可选择「跟随当前模型」或指定配置档，把草稿改写为更清晰具体的提示词并回填输入框；增强期间草稿或会话变化则只提示、不覆盖。
- 会话与定时任务本地保存，支持技能包（`SKILL.md` / zip 导入）、连接器与自定义 HTTP 工具、扩展中心、资料库文件引用。

---

## 技术栈与工程结构

- **语言 / UI**：Kotlin 2.2.10、Jetpack Compose（BOM 2026.02.01）、Material 3
- **构建**：Android Gradle Plugin 9.5.3、Gradle 9.6、JDK 25、compileSdk/targetSdk 37、minSdk 27
- **网络 / 解析**：OkHttp 4.12、PDFBox-Android 2.0.27.0、自研 OOXML 解析/生成器
- **本地推理**：MobiInfer 0.5.12 预编译原生库（`app/src/main/jniLibs/arm64-v8a`）

```text
app/src/main/java/com/example/agentpad/
├── AppViewModel.kt              # 全局状态门面、会话编排、工具确认（内存 / 本地模型 / 检索已拆出控制器）
├── AppUiState.kt                # AppUiState、Destination、StreamingDraft（独立轻量流式草稿）
├── ConversationMemoryController.kt # 内存采样、会话换出 / 读回、前台释放、持久化回填
├── MobiInferController.kt       # 引擎开关、目录刷新、下载 / 导入 / 加载 / 卸载、参数与配置档激活
├── ChatSearchCoordinator.kt     # 多引擎检索扇出、深研聚合、参考资料块构造
├── MainActivity.kt
├── data/
│   ├── MobiInferHost.kt         # MobiInfer 引擎宿主：目录/下载/导入/加载/压力回调/本机服务
│   ├── MobiInferLogic.kt        # 纯逻辑：路径与目录条目校验、内存失败判定、重试门控、进度节流、运行时配置映射
│   ├── ModelRecommender.kt      # 按内存与可用存储推荐模型（首推 / 备选）
│   ├── MobiInferDownloadService.kt # 模型下载前台服务
│   ├── LocalEngine.kt           # LocalEngine 接口 + llama-server 备用引擎
│   ├── LocalModels.kt / LocalParamBounds.kt / LocalSampling.kt # 参数边界、采样与工具结果压缩分页
│   ├── AiClient.kt              # OpenAI 兼容客户端：流式、工具循环、内联工具标记过滤
│   ├── Models.kt                # 会话/配置/设置数据模型与持久化
│   ├── Security.kt / KeyVault.kt # 出站网络策略、Keystore 加密
│   ├── MemoryGuard.kt           # 内存分级、会话换出策略与磁盘 swap 仓库
│   ├── ContextCompaction.kt / ContextSettings.kt # 较早对话自动压缩与上下文档位
│   ├── WebSearch.kt / WebViewBaiduSearch.kt / BaiduWebViewParser.kt / DeepSearch.kt / SearchPlanner.kt / SearchRelevance.kt # 多引擎检索与深研
│   ├── LocalTools.kt / ToolConfirmation.kt / CustomTool.kt / Connector.kt / SkillPack.kt / Skills.kt
│   ├── FileStore.kt / FileClassification.kt / FilePreview.kt / PromptEnhance.kt / VlmMediaCache.kt
│   └── office/                  # OfficeEngine / OoxmlBuilder / DocumentManager / DocumentFileBuilder / DocumentModels
├── com/mobiinfer/demo/MobiInferNative.kt # JNI 表面 com.mobiinfer.demo.LlamaEngine
└── ui/                          # 聊天、文档面板、文件预览、模型设置、本地模型等 Compose UI
app/src/main/jniLibs/arm64-v8a/  # MobiInfer 0.5.12 原生库（llama.cpp / ggml / HTP 变体）
app/src/main/assets/             # mobiinfer_catalog.json、内置技能说明
app/src/test/                    # 33 个测试类、203 项 JVM 单元测试
```

---

## 快速开始

### 环境要求
- Android Studio（支持 AGP 9.5.3）
- **JDK 25**（Gradle 9.6 工具链要求，可用 Android Studio 内置 JBR 或自行安装）
- Android SDK Platform 37、Build-Tools
- 本地 `local.properties` 指向 SDK 路径（已被 `.gitignore` 忽略，需自行创建）

### 构建与测试

```bash
# 运行全部单元测试（203 项）
./gradlew :app:testDebugUnitTest

# 构建 Debug APK
./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk

# 构建 Release APK（未签名；发布资产已在 GitHub Releases 提供签名版）
./gradlew :app:assembleRelease
```

Windows 下可使用 `gradlew.bat`。若 Gradle 找不到 JDK，请设置 `JAVA_HOME` 指向 JDK 25。

### APK 体积裁剪

- **HTP 原生库按芯片裁剪**：`gradle.properties` 的 `agentpad.htpArch=v79` 只打包骁龙 8 Elite（SM8750）对应的 `libggml-htp-v79.so` 与 `libggml-htp-img-v79.so`。换到其它骁龙芯片请改为对应版本（`v73` / `v75` / `v79` / `v81` / `v85`），或设为 `all` 保留全部 5 套变体。
- **排除 BouncyCastle 查表资源**：`packaging.resources.excludes += "org/bouncycastle/**"` 去掉 pdfbox-android 传递依赖带来的约 8 MB 数据（应用不使用这些算法）。
- **R8**：Release 启用 R8（`optimization.enable = true`），并通过 `keepRules/rules.keep` 显式保留 `com.mobiinfer.demo.LlamaEngine`（JNI 符号名与原生进度回调 `onPrefillProgressFromNative`）。
- **无法裁剪的大体积原生库**：`libggml-vulkan.so`（约 50 MB，压缩后约 15 MB）被 `libmobiinfer.so` / `libllama.so` 以 `DT_NEEDED` 硬依赖，不能删除；`assets/com/tom_roush/**` 用于 PDF 文本提取，按需保留。

### 使用本地模型
1. 打开「模型设置 → 本地模型」，确认 MobiInfer 引擎总开关已打开。
2. 在模型列表选择模型包点击下载（或「导入本地目录」选择已下载解压的模型根目录），等待下载/导入完成。
3. 点模型卡片「加载」，等待权重加载、NPU 会话准备与本机服务就绪；当前会话会自动切到对应本地模型。
4. 新建对话即可提问；VLM 模型支持附加图片，开启工具后可使用文档 Agent 与联网搜索。

> 模型文件体积较大（数 GB 至 25 GB 级），不随仓库分发；请通过应用内下载或自行准备兼容的 MobiInfer 模型目录。下载前请预留充足存储空间。

---

## 下载

- **Releases**：前往 [Releases](../../releases) 页面下载最新 `AgentPad-v0.3.1.apk`（上一版本 `AgentPad-v0.2.0.apk` 仍可在 Releases 中获取）。
- 该 APK 为 Release 构建并使用 Android 调试证书签名，适合侧载体验；如需发布到应用商店请替换为自有签名。
- 支持 Android 8.0（API 27）及以上 `arm64-v8a` 设备。

---

## 测试

仓库包含 33 个测试类、203 项 JVM 单元测试，覆盖：

- MobiInfer 目录与导入路径校验、条目清洗、内存失败判定、重试门控、预填充节流与运行时视觉配置映射（`MobiInferLogicTest`）
- 按设备内存 / 可用存储的模型推荐（`ModelRecommenderTest`）
- OOXML 解析、无损修改、从零创建与段落快照编号（`OfficeEngineTest`、`OoxmlBuilderTest`）
- 常见文件创建：文本/JSON/SVG/位图/PDF 生成、类型与文件名解析（`DocumentFileBuilderTest`）
- 本地采样推荐、工具结果预算与分页、历史压缩规划（`LocalSamplingTest`、`ToolContextBudgetTest`）
- 参数边界、枚举与设置清洗（`LocalParamsTest`）、网络与工具出站安全（`SecurityTest`）
- 工具参数解析与确认/信任策略（`LocalToolsTest`、`LocalToolParserTest`、`ToolConfirmationTest`）
- 对话/模型生命周期锁序（`SessionLifecycleTest`）、本地模型总开关序列化（`LocalModelEnableTest`）
- VLM 媒体缓存（`VlmMediaCacheTest`）、文档文件名校验（`DocumentSanitizeTest`）
- 多引擎搜索解析与检索规划、相关性过滤、深研聚合（`BingParseTest`、`So360ParseTest`、`BaiduQianfanParseTest`、`BaiduWebViewParserTest`、`SearchPlannerTest`、`SearchRelevanceTest`、`SearchEnginesSettingsTest`、`DeepSearchTest`）
- 文件类型识别、JSON 格式化着色、预览标签页管理（`FilePreviewTest`）
- 上下文档位同步与较早对话自动压缩（`ContextCompactionTest`）
- 提示词增强消息构造、模型选择与输出清洗（`PromptEnhanceTest`）
- 内存压力分级、会话正文换出与磁盘仓库轮转（`MemoryGuardTest`）
- 远程流式安全解析与思考耗尽预算截断（`NullSafeParsingTest`）、流式工具标记过滤（`ToolCallMarkupFilterTest`）
- SKILL.md 解析、zip 技能包导入（含路径穿越防护）与多技能挂载（`SkillPackTest`）
- 连接器与自定义 HTTP 工具模板、执行器与 schema（`ConnectorTest`、`CustomToolTest`）

```bash
./gradlew :app:testDebugUnitTest
```

## 持续集成

`.github/workflows/android.yml` 在每次 push / PR 时运行单元测试并产出 debug APK 工件；推送 `v*` 标签时额外构建 release APK 并自动创建 GitHub Release（附带 `app-release.apk`）。

```bash
# 触发自动发布：先确保版本号已更新，再打标签推送
git tag v0.3.1 && git push origin v0.3.1
```

CI 使用 JDK 25、Android SDK Platform 37 与 Build-Tools 36.0.0；release 仍沿用调试证书签名（与本地构建一致），正式分发请替换签名配置。

---

## 已知限制

- 仅打包 `arm64-v8a` 原生库；x86_64 模拟器无法运行本地推理。
- 本地推理要求 Hexagon NPU 可用（`MobiInferHost` 在 init 后校验后端名，非 NPU 后端直接提示不可用）；同一时刻只加载一个本地模型，切换模型需卸载重载。
- 模型文件完整性目前按 ModelScope 返回的文件大小校验；目录条目尚未携带 SHA-256 字段，暂未做哈希校验。
- 直接解析搜索引擎 HTML（必应 / 360）与隐藏 WebView 渲染百度结果属于易碎适配层，站点改版或触发验证码时可能失败，失败时会回退其它已启用引擎；建议至少配置一个 API 搜索源（博查 / Tavily / 百度千帆）。
- 下载通知在 Android 13+ 需要用户授予通知权限，未授权时仅应用内展示进度。
- Release 构建使用 Android 调试证书签名，仅适合个人侧载；R8 优化范围限定在 `androidx.**` / `kotlin.**` / `kotlinx.**`，修改 `packageScope` 时须确认 `rules.keep` 中的 JNI 保留规则仍生效。
- 界面文案目前仅提供简体中文，未接入多语言资源。
- 文档导出到下载目录依赖系统 MediaStore 行为；Android 8/9 写入应用专属外部文档目录。

---

## 第三方组件与许可

- **MobiInfer Android SDK v0.5.12 预编译原生库**（`app/src/main/jniLibs/arm64-v8a/libmobiinfer.so`、`libllama*.so`、`libggml*.so`、`libmtmd.so`、`libomni.so`、`libomp.so` 等）：来自 MobiInfer 上游发行包，内含 `llama.cpp`（MIT）、`ggml`（MIT）等组件；具体许可与再分发条件以上游仓库为准。
- AndroidX / Jetpack Compose / Material 3、Kotlin Coroutines：Apache-2.0
- OkHttp：Apache-2.0
- PDFBox-Android：Apache-2.0

本仓库未附带额外的项目级开源许可证；如需再分发，请同时遵守上述第三方组件许可条款。
