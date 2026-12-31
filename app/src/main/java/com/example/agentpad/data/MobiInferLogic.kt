package com.example.agentpad.data

/**
 * MobiInfer 模型目录 / 导入 / 重试判定的纯逻辑：
 * 不依赖 Android framework 与 OkHttp，可在 JVM 单测中直接覆盖安全边界。
 */
internal object MobiInferLogic {
    /** 模型 id 同时用作私有目录名，只允许单段安全字符。 */
    private val ID_REGEX = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    /** ModelScope 仓库名 owner/name。 */
    private val REPO_REGEX = Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")

    private val MEMORY_FAILURE_MARKERS = listOf(
        "decode preparation failed",
        "memory or backend",
        "out of memory",
        "outofmemory",
        "failed to allocate",
        "alloc failed",
        "cannot allocate",
        "insufficient memory",
    )

    /**
     * 规范化相对路径并拒绝绝对路径、盘符、`..` / `.` 段、空段与控制字符；非法返回 null。
     * 目录条目（远程 catalog / SAF 导入）落盘前必须经过此校验，防止写出模型目录。
     */
    fun safeRelPath(raw: String): String? {
        val p = raw.trim().replace('\\', '/')
        if (p.isEmpty() || p.startsWith('/') || p.contains(':')) return null
        if (p.any { it.code < 0x20 || it.code == 0x7f }) return null
        val parts = p.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        return parts.joinToString("/")
    }

    /** 单段文件名 / 目录名清洗（用于 SAF 导入的 display name）：替换分隔符与控制字符，`.`/`..` 视为非法。 */
    fun safeSegment(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty() || s == "." || s == "..") return null
        val cleaned = buildString {
            for (ch in s) {
                when {
                    ch == '/' || ch == '\\' || ch == ':' || ch.code < 0x20 || ch.code == 0x7f -> append('_')
                    else -> append(ch)
                }
            }
        }.trim().trimEnd('.')
        return cleaned.ifEmpty { null }
    }

    fun safeId(raw: String): String? = raw.trim().takeIf { ID_REGEX.matches(it) }

    fun safeRepo(raw: String): String? = raw.trim().takeIf { REPO_REGEX.matches(it) }

    /**
     * 校验目录条目：id、repo（可空表示本地导入）、全部文件相对路径、modelFile 必须在 files 中。
     * 任意字段非法则整条拒绝（返回 null），不进入内存目录、下载与加载流程。
     */
    fun sanitizeEntry(entry: MobiInferCatalogEntry, requireRepo: Boolean = false): MobiInferCatalogEntry? {
        val id = safeId(entry.id) ?: return null
        val repo = entry.repo.trim()
        if (requireRepo && repo.isEmpty()) return null
        if (repo.isNotEmpty() && safeRepo(repo) == null) return null
        val files = ArrayList<String>(entry.files.size)
        for (f in entry.files) files.add(safeRelPath(f) ?: return null)
        val distinct = files.distinct()
        if (distinct.isEmpty()) return null
        val modelFile = safeRelPath(entry.modelFile) ?: return null
        if (modelFile !in distinct) return null
        val mmproj = entry.mmprojFile?.let { safeRelPath(it) ?: return null }
        val draft = entry.draftFile?.let { safeRelPath(it) ?: return null }
        val experts = entry.expertsDir?.let { safeRelPath(it) ?: return null }
        return entry.copy(
            id = id,
            repo = repo,
            modelFile = modelFile,
            mmprojFile = mmproj,
            draftFile = draft,
            expertsDir = experts,
            files = distinct,
        )
    }

    /**
     * 是否属于「上下文/内存不足」类失败：只匹配原生 llama_decode / 内存分配相关报错，
     * 不再把任意 HTTP 500 当作内存问题（否则普通服务端错误会触发分钟级的卸载重载）。
     */
    fun looksLikeMemoryFailure(message: String): Boolean {
        val m = message.lowercase()
        if (MEMORY_FAILURE_MARKERS.any { m.contains(it) }) return true
        // llama_decode=-2 等错误码形式：仅在同时出现内存/解码失败语义时命中
        return m.contains("llama_decode") && (m.contains("-2") || m.contains("memory") || m.contains("oom"))
    }

    /**
     * 是否允许在失败后自动降上下文重试：
     * 只允许首轮且尚未输出任何内容（含思考文本 / 工具调用进度）时重试，
     * 避免工具已执行后重跑造成重复副作用。
     */
    fun canRetryAfterMemoryFailure(attempt: Int, sawAnyOutput: Boolean, message: String): Boolean =
        attempt == 0 && !sawAnyOutput && looksLikeMemoryFailure(message)

    /** 预填充进度上报节流：开始、总量变化、完成或步进达到总量 1/50 时才更新全局状态。 */
    fun shouldReportPrefill(prevProcessed: Int, prevTotal: Int, processed: Int, total: Int): Boolean {
        if (processed == prevProcessed && total == prevTotal) return false
        if (prevTotal != total) return true
        if (processed >= total) return true
        val step = maxOf(1, total / 50)
        return processed - prevProcessed >= step
    }

    /** 校验目录条目时使用的错误说明（便于 UI / 日志定位拒绝原因）。 */
    fun describeRejection(entry: MobiInferCatalogEntry, requireRepo: Boolean = false): String? {
        if (safeId(entry.id) == null) return "模型 id 非法：${entry.id}"
        val repo = entry.repo.trim()
        if (repo.isNotEmpty() && safeRepo(repo) == null) return "仓库名非法：$repo"
        if (requireRepo && repo.isEmpty()) return "缺少下载仓库"
        for (f in entry.files + listOfNotNull(entry.modelFile, entry.mmprojFile, entry.draftFile, entry.expertsDir)) {
            if (safeRelPath(f) == null) return "文件路径非法：$f"
        }
        if (entry.files.isEmpty()) return "文件列表为空"
        if (safeRelPath(entry.modelFile) !in entry.files.mapNotNull { safeRelPath(it) }) return "主模型不在文件列表中"
        return null
    }

    /**
     * 把本地配置档映射为指向本机 MobiInfer OpenAI 兼容服务的运行时配置：
     * - 视觉输入仅在「配置档开启图片输入 && 该模型具备视觉投影(mmproj)」时生效；
     * - 工具调用、思考开关、上下文/最大输出、温度等沿用用户配置；
     * - 流式超时至少 300s，覆盖本地长上下文解码耗时。
     */
    fun buildRuntimeProfile(
        profile: ProviderProfile,
        port: Int,
        key: String,
        apiModelId: String,
        entry: MobiInferCatalogEntry,
    ): ProviderProfile = ProviderProfile(
        id = profile.id,
        name = profile.name,
        baseUrl = "http://127.0.0.1:$port/v1",
        apiKey = key,
        model = apiModelId.ifBlank { entry.id },
        toolCalling = profile.toolCalling,
        vision = profile.vision && entry.vision,
        reasoning = profile.reasoning,
        reasoningOnly = false,
        allowDisableReasoning = true,
        streaming = true,
        systemPrompt = profile.systemPrompt,
        defaultEffort = profile.defaultEffort,
        supportedEfforts = profile.supportedEfforts,
        contextInput = profile.contextInput,
        contextOutput = profile.contextOutput,
        temperature = profile.temperature,
        maxTokens = profile.maxTokens,
        timeoutSec = maxOf(profile.timeoutSec, 300),
        lastTestOk = true,
    )
}

/** 顶层别名，供 MobiInferHost 以无接收者形式调用 [MobiInferLogic.buildRuntimeProfile]。 */
internal fun buildMobiInferRuntimeProfile(
    profile: ProviderProfile,
    port: Int,
    key: String,
    apiModelId: String,
    entry: MobiInferCatalogEntry,
): ProviderProfile = MobiInferLogic.buildRuntimeProfile(profile, port, key, apiModelId, entry)
