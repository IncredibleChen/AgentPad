package com.example.agentpad.data

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.os.SystemClock
import android.util.Log
import com.mobiinfer.demo.LlamaEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/** 一个可下载 / 可运行的 MobiInfer 模型包（对应 ModelScope 上一个 hexagon 仓库）。 */
data class MobiInferCatalogEntry(
    val id: String,
    val name: String,
    val family: String,
    val params: String,
    val tier: String,
    val tierLabel: String,
    val desc: String,
    val sizeBytes: Long,
    val repo: String,
    val quant: String,
    val vision: Boolean,
    val modelFile: String,
    val mmprojFile: String?,
    val draftFile: String?,
    val expertsDir: String?,
    val expertLayers: Int,
    val files: List<String>,
)

/** 引擎加载参数（来自「本地模型 → MobiInfer 引擎设置」）。 */
data class MobiInferLoadOptions(
    val contextSize: Int = 16384,
    /** 0 = 按设备内存自动计算（总内存 - 20% 预留，向下取整到 100MB）。 */
    val memoryBudgetMb: Int = 0,
    val thinking: Boolean = false,
    val elasticCache: Boolean = true,
)


/** AppSettings → MobiInfer 引擎加载参数。 */
fun AppSettings.toMobiInferLoadOptions(): MobiInferLoadOptions =
    MobiInferLoadOptions(
        contextSize = miContextSize,
        memoryBudgetMb = miMemoryBudgetMb,
        thinking = miThinking,
        elasticCache = miElasticCache,
    )

data class MobiInferUiState(
    val catalog: List<MobiInferCatalogEntry> = emptyList(),
    val catalogSource: String = "内置",
    val refreshingCatalog: Boolean = false,
    val downloaded: Set<String> = emptySet(),
    val downloadingId: String? = null,
    val downloadProgress: Float = 0f,
    val downloadStatus: String = "",
    val engineBusy: Boolean = false,
    val loadedId: String? = null,
    val runningPort: Int = 0,
    val runningKey: String = "",
    val apiModelId: String = "",
    val backendDesc: String = "",
    val message: String = "",
    val error: String = "",
    /** 本地请求是否处于预填充（Prefill）阶段（首 token 到达前）。 */
    val prefillActive: Boolean = false,
    /** 本次请求的 prefill 进度（原生回调 onPrefillProgressFromNative）。 */
    val prefillProcessed: Int = 0,
    val prefillTotal: Int = 0,
    val prefillMs: Long = 0L,
    /** 原生性能统计（readPerformanceStatsNative）：prefill / decode 速度与 token 数。 */
    val perfPrefillTps: Double = 0.0,
    val perfDecodeTps: Double = 0.0,
    val perfPrefillTokens: Double = 0.0,
    val perfDecodeTokens: Double = 0.0,
    /** 按本机内存与可用存储给出的推荐模型（首推在前）及说明。 */
    val recommendedIds: List<String> = emptyList(),
    val recommendReason: String = "",
    /** 上次成功加载过的模型 id（持久化），用于重启后提示「继续使用」。 */
    val lastLoadedId: String? = null,
)

/**
 * AgentPad 进程内嵌的 MobiInfer 引擎宿主：
 * - 原生库来自官方 v0.5.12 APK（libmobiinfer.so + ggml/llama/hexagon 依赖）；
 * - 模型目录来自 assets/mobiinfer_catalog.json，可被远程 catalog 覆盖更新；
 * - 模型从 ModelScope 下载到 files/mobiinfer_models/<id>/（断点续传）；
 * - 加载后由原生侧在 127.0.0.1 起 OpenAI 兼容服务，AgentPad 以普通 API 配置档接入。
 */
object MobiInferHost {
    private const val TAG = "MobiInferHost"
    private const val PREFS = "mobiinfer_host"
    private const val KEY_CATALOG_CACHE = "catalog.json"
    private const val MODEL_ROOT = "mobiinfer_models"
    private const val ASSET_CATALOG = "mobiinfer_catalog.json"
    private const val MS_FILES_API = "https://modelscope.cn/api/v1/models/%s/repo/files?Revision=master&Recursive=true"
    private const val MS_RESOLVE = "https://modelscope.cn/models/%s/resolve/master/%s"

    /** 远程可覆盖的模型目录（任一个成功即更新；全部失败则沿用缓存/内置）。 */
    val CATALOG_REMOTE_URLS = listOf(
        "https://raw.githubusercontent.com/IncredibleChen/AgentPad/main/mobiinfer_catalog.json",
        "https://cdn.jsdelivr.net/gh/IncredibleChen/AgentPad@main/mobiinfer_catalog.json",
    )

    private val PORTS = intArrayOf(18282, 18283, 18284, 18285)

    private val _state = MutableStateFlow(MobiInferUiState())
    val state: StateFlow<MobiInferUiState> = _state.asStateFlow()

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
    private val engineLock = Mutex()
    /** 宿主后台作用域：压力轮询与请求前预检统一在此运行，卸载/关闭引擎时可取消。 */
    private val hostScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 上下文因内存不足被自动降档时回调（由 AppViewModel 注册以同步设置与本地配置档）。 */
    var onAutoReduceContext: ((Int) -> Unit)? = null
    private var engine: LlamaEngine? = null
    private var downloadJob: Job? = null

    // ---------- 路径 ----------

    fun modelRoot(ctx: Context): File = File(ctx.filesDir, MODEL_ROOT).apply { mkdirs() }

    /** 模型目录只接受单段安全 id；非法 id 映射到不可碰撞的占位目录名，绝不逃出模型根目录。 */
    fun modelDir(ctx: Context, id: String): File {
        val safe = MobiInferLogic.safeId(id) ?: "_invalid_${Integer.toHexString(id.hashCode())}"
        return File(modelRoot(ctx), safe)
    }

    private fun catalogCache(ctx: Context): File = File(ctx.filesDir, KEY_CATALOG_CACHE)

    // ---------- 目录 ----------

    suspend fun init(ctx: Context) = withContext(Dispatchers.IO) {
        if (_state.value.catalog.isEmpty()) {
            val cached = runCatching { parseCatalog(catalogCache(ctx).readText(Charsets.UTF_8)) }.getOrNull()
            val bundled = runCatching { parseCatalog(ctx.assets.open(ASSET_CATALOG).bufferedReader(Charsets.UTF_8).use { it.readText() }) }.getOrNull()
            val list = cached ?: bundled ?: emptyList()
            val merged = mergeCustom(ctx, list)
            _state.update {
                it.copy(
                    catalog = merged,
                    catalogSource = when {
                        cached != null -> "缓存"
                        bundled != null -> "内置"
                        else -> "空"
                    },
                )
            }
        }
        rescanDownloaded(ctx)
    }

    /** 拉取远程目录；成功则覆盖并缓存，失败保留当前目录并在 state.error 提示。 */
    suspend fun refreshCatalog(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        _state.update { it.copy(refreshingCatalog = true, error = "") }
        var ok = false
        var lastErr = ""
        for (url in CATALOG_REMOTE_URLS) {
            try {
                val req = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    val text = resp.body?.string().orEmpty()
                    val list = parseCatalog(text)
                    if (list.isEmpty()) throw IOException("目录为空")
                    runCatching { catalogCache(ctx).writeText(text, Charsets.UTF_8) }
                    val merged = mergeCustom(ctx, list)
                    _state.update { it.copy(catalog = merged, catalogSource = "远程 · ${url.substringAfter("//").substringBefore('/')}") }
                    Log.i(TAG, "catalog refreshed from $url: ${list.size} models")
                    ok = true
                }
                if (ok) break
            } catch (e: Exception) {
                lastErr = e.message ?: e.javaClass.simpleName
                Log.w(TAG, "catalog refresh failed: $url ($lastErr)")
            }
        }
        if (!ok) {
            // 远程不可用时退回到缓存/内置目录
            if (_state.value.catalog.isEmpty()) init(ctx)
            _state.update { it.copy(error = "模型列表更新失败（$lastErr），沿用当前列表") }
        } else {
            rescanDownloaded(ctx)
        }
        _state.update { it.copy(refreshingCatalog = false) }
        ok
    }

    private fun parseCatalog(text: String): List<MobiInferCatalogEntry> {
        val root = JSONObject(text)
        val arr = root.optJSONArray("models") ?: JSONArray()
        val out = ArrayList<MobiInferCatalogEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val raw = parseCatalogEntry(o) ?: continue
            val clean = MobiInferLogic.sanitizeEntry(raw, requireRepo = true)
            if (clean == null) {
                Log.w(TAG, "drop invalid catalog entry id=${raw.id}: ${MobiInferLogic.describeRejection(raw, requireRepo = true)}")
                continue
            }
            out.add(clean)
        }
        return out
    }

    // ---------- 用户导入：从系统目录选择器选择自己下载的模型根目录 ----------

    private fun customFile(ctx: Context): File = File(ctx.filesDir, "mobiinfer_custom_models.json")

    private fun entryToJson(e: MobiInferCatalogEntry): JSONObject = JSONObject().apply {
        put("id", e.id); put("name", e.name); put("family", e.family); put("params", e.params)
        put("tier", e.tier); put("tierLabel", e.tierLabel); put("desc", e.desc); put("sizeBytes", e.sizeBytes)
        put("repo", e.repo); put("quant", e.quant); put("vision", e.vision); put("modelFile", e.modelFile)
        put("mmprojFile", e.mmprojFile ?: ""); put("draftFile", e.draftFile ?: ""); put("expertsDir", e.expertsDir ?: "")
        put("expertLayers", e.expertLayers); put("files", JSONArray(e.files))
    }

    private fun loadCustom(ctx: Context): List<MobiInferCatalogEntry> {
        return try {
            val f = customFile(ctx)
            if (!f.isFile) return emptyList()
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            val list = ArrayList<MobiInferCatalogEntry>()
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { o ->
                    val raw = parseCatalogEntry(o) ?: return@let
                    val clean = MobiInferLogic.sanitizeEntry(raw, requireRepo = false)
                    if (clean != null) list.add(clean) else Log.w(TAG, "drop invalid custom entry id=${raw.id}")
                }
            }
            list
        } catch (e: Exception) { Log.w(TAG, "load custom models failed: ${e.message}"); emptyList() }
    }

    private fun parseCatalogEntry(o: JSONObject): MobiInferCatalogEntry? {
        val id = o.optString("id").trim()
        if (id.isEmpty()) return null
        val files = ArrayList<String>()
        o.optJSONArray("files")?.let { fa -> for (j in 0 until fa.length()) fa.optString(j).takeIf { it.isNotBlank() }?.let { files.add(it) } }
        return MobiInferCatalogEntry(
            id = id, name = o.optString("name", id), family = o.optString("family"),
            params = o.optString("params"), tier = o.optString("tier"), tierLabel = o.optString("tierLabel"),
            desc = o.optString("desc"), sizeBytes = o.optLong("sizeBytes", 0L), repo = o.optString("repo"),
            quant = o.optString("quant"), vision = o.optBoolean("vision", false), modelFile = o.optString("modelFile"),
            mmprojFile = o.optString("mmprojFile").ifBlank { null }, draftFile = o.optString("draftFile").ifBlank { null },
            expertsDir = o.optString("expertsDir").ifBlank { null }, expertLayers = o.optInt("expertLayers", 0), files = files,
        )
    }

    private fun mergeCustom(ctx: Context, base: List<MobiInferCatalogEntry>): List<MobiInferCatalogEntry> {
        val custom = loadCustom(ctx)
        if (custom.isEmpty()) return base
        val ids = custom.map { it.id }.toSet()
        return base.filter { it.id !in ids } + custom
    }

    private fun saveCustom(ctx: Context, list: List<MobiInferCatalogEntry>) {
        runCatching { customFile(ctx).writeText(JSONArray().apply { list.forEach { put(entryToJson(it)) } }.toString(), Charsets.UTF_8) }
    }

    /**
     * 把手动下载解压好的模型目录（SAF 目录树）整体复制到应用私有目录并登记为自定义模型。
     * 目录结构保持相对路径（如 models/xxx.gguf、experts-htp-tiled/manifest.json + layer_*.bin）。
     * 返回 null 表示成功，否则返回错误文本。
     */
    suspend fun importFromTree(ctx: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        _state.update { it.copy(message = "正在读取所选目录…", error = "") }
        var staging: File? = null
        try {
            val resolver = ctx.contentResolver
            val rootId = DocumentsContract.getTreeDocumentId(uri)
            var folderName = "imported-model"
            runCatching {
                resolver.query(DocumentsContract.buildDocumentUriUsingTree(uri, rootId), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { name ->
                        folderName = MobiInferLogic.safeSegment(name) ?: "imported-model"
                    }
                }
            }
            // rel（已清洗）→ docId → 提供方声明的大小（未知为 0）
            val entries = ArrayList<Triple<String, String, Long>>()
            fun walk(docId: String, rel: String, depth: Int) {
                if (depth > 6) return
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, docId)
                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                )
                resolver.query(childrenUri, projection, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0)
                        val rawName = c.getString(1).orEmpty()
                        val mime = c.getString(2)
                        val size = c.getLong(3).coerceAtLeast(0L)
                        // 第三方 DocumentsProvider 的 display name 不可信：清洗为单段安全名后再拼接
                        val name = MobiInferLogic.safeSegment(rawName)
                            ?: throw IOException("目录中包含非法文件名：$rawName")
                        val childRel = if (rel.isEmpty()) name else "$rel/$name"
                        val safeRel = MobiInferLogic.safeRelPath(childRel)
                            ?: throw IOException("目录路径非法：$childRel")
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) walk(id, safeRel, depth + 1)
                        else entries.add(Triple(safeRel, id, size))
                    }
                }
            }
            walk(rootId, "", 0)
            if (entries.isEmpty()) throw IOException("所选目录为空或未授权读取")

            // 空间检查：提供方给出大小时据此预留 128MB 余量；大小未知则只检查最低余量
            val totalKnown = entries.sumOf { it.third }
            val usable = runCatching { ctx.filesDir.usableSpace }.getOrDefault(0L)
            if (usable > 0L) {
                val need = totalKnown + 128L * 1024 * 1024
                if (totalKnown > 0L && usable < need) {
                    throw IOException("存储空间不足：需要约 ${human(totalKnown)}，可用 ${human(usable)}")
                }
                if (usable < 64L * 1024 * 1024) throw IOException("存储空间不足：可用 ${human(usable)}")
            }

            // 生成唯一规格 id
            val slug = folderName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "model" }.take(28)
            val existingIds = _state.value.catalog.map { it.id }.toSet()
            var id = "import-$slug"
            if (id in existingIds || File(modelRoot(ctx), id).exists()) id = "import-$slug-${System.currentTimeMillis() % 100000}"
            val safeId = MobiInferLogic.safeId(id) ?: throw IOException("无法生成合法的模型标识")
            val dir = File(modelRoot(ctx), safeId)
            if (dir.exists()) throw IOException("目标目录已存在：$safeId")
            // 先复制到模型根目录内的临时目录（同分区可原子改名），全部校验通过后再改名为最终目录
            val stage = File(modelRoot(ctx), ".import-$safeId-${System.currentTimeMillis()}")
            if (!stage.mkdirs()) throw IOException("无法创建临时导入目录")
            staging = stage

            var done = 0L
            val stagePath = stage.canonicalPath + File.separator
            entries.forEachIndexed { idx, (rel, docId, _) ->
                currentCoroutineContext().ensureActive()
                val target = File(stage, rel)
                if (!target.canonicalPath.startsWith(stagePath)) throw IOException("非法路径：$rel")
                target.parentFile?.mkdirs()
                val part = File(target.absolutePath + ".part")
                val input = resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(uri, docId))
                    ?: throw IOException("无法读取文件：$rel")
                input.use { ins ->
                    FileOutputStream(part).use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = ins.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                if (!part.renameTo(target)) { part.copyTo(target, overwrite = true); part.delete() }
                done += target.length()
                _state.update { it.copy(downloadStatus = "", message = "正在导入 ${idx + 1}/${entries.size} · $rel（${human(done)}）") }
            }
            val files = entries.map { it.first }
            val ggufs = files.filter { it.endsWith(".gguf", ignoreCase = true) }
            fun low(p: String) = p.lowercase()
            val main = ggufs.filter { !low(it).contains("mmproj") && !low(it).contains("dspark") && !low(it).contains("dflash") }
                .maxByOrNull { File(stage, it).length() } ?: throw IOException("目录中未找到主模型 .gguf 文件")
            val draft = ggufs.firstOrNull { low(it).contains("dspark") || low(it).contains("dflash") }
            val mmproj = ggufs.firstOrNull { low(it).contains("mmproj") }
            val expertsDir = files.filter { it.endsWith("manifest.json", ignoreCase = true) }
                .mapNotNull { it.substringBeforeLast('/', "").trim('/').ifBlank { null } }
                .firstOrNull { d -> files.any { it.startsWith("$d/") && it.endsWith(".bin", ignoreCase = true) } }
            val layers = if (expertsDir != null) files.count { it.startsWith("$expertsDir/") && it.endsWith(".bin", ignoreCase = true) } else 0
            val totalBytes = files.sumOf { File(stage, it).length() }
            val entry = MobiInferCatalogEntry(
                id = safeId, name = folderName, family = "本地导入", params = "用户导入目录",
                tier = if (expertsDir != null) "MoE 包" else "模型", tierLabel = "导入", vision = mmproj != null,
                desc = "从本机目录导入：主模型 ${main.substringAfterLast('/')}" + (if (expertsDir != null) " · 专家目录 $expertsDir（$layers 层）" else "") + (if (draft != null) " · 草稿 ${draft.substringAfterLast('/')}" else "") + (if (mmproj != null) " · 视觉投影 ${mmproj.substringAfterLast('/')}" else ""),
                sizeBytes = totalBytes, repo = "", quant = "导入", modelFile = main, mmprojFile = mmproj, draftFile = draft,
                expertsDir = expertsDir, expertLayers = layers, files = files,
            )
            val cleanEntry = MobiInferLogic.sanitizeEntry(entry, requireRepo = false)
                ?: throw IOException("导入结果校验失败：${MobiInferLogic.describeRejection(entry)}")
            if (!stage.renameTo(dir)) {
                // 极少数文件系统不支持同目录改名：退回复制，成功后清掉临时目录
                stage.copyRecursively(dir, overwrite = false)
                stage.deleteRecursively()
            }
            staging = null
            val custom = loadCustom(ctx).filterNot { it.id == safeId } + cleanEntry
            saveCustom(ctx, custom)
            val base = _state.value.catalog.filterNot { it.id == safeId } + cleanEntry
            _state.update { it.copy(catalog = base) }
            rescanDownloaded(ctx)
            _state.update { it.copy(message = "导入完成：$folderName 已加入模型列表（${human(totalBytes)}），点「加载」即可使用") }
            null
        } catch (e: CancellationException) {
            runCatching { staging?.deleteRecursively() }
            _state.update { it.copy(message = "已取消导入") }
            throw e
        } catch (e: Exception) {
            runCatching { staging?.deleteRecursively() }
            Log.e(TAG, "import failed", e)
            _state.update { it.copy(error = "导入失败：${e.message ?: e.javaClass.simpleName}") }
            "导入失败：${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun rescanDownloaded(ctx: Context) {
        val list = _state.value.catalog
        val done = HashSet<String>()
        for (e in list) {
            if (e.files.isNotEmpty() && isDownloaded(ctx, e)) done.add(e.id)
        }
        val loaded = _state.value.loadedId?.takeIf { it in done }
        _state.update { it.copy(downloaded = done, loadedId = loaded) }
        refreshRecommendation(ctx)
    }

    private fun prefs(ctx: Context): android.content.SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 按当前目录、物理内存与可用存储刷新推荐模型与「上次使用」模型。 */
    private fun refreshRecommendation(ctx: Context) {
        val st = _state.value
        val freeBytes = runCatching { ctx.filesDir.usableSpace }.getOrDefault(0L)
        val rec = ModelRecommender.recommend(st.catalog, readPhysicalMemMb(), freeBytes)
        val last = prefs(ctx).getString("last_loaded_id", null)?.takeIf { id -> st.catalog.any { it.id == id } }
        _state.update {
            it.copy(
                recommendedIds = rec.ids,
                recommendReason = rec.reason,
                lastLoadedId = last,
            )
        }
    }

    fun isDownloaded(ctx: Context, e: MobiInferCatalogEntry): Boolean {
        val dir = modelDir(ctx, e.id)
        return e.files.all { rel -> File(dir, rel).let { it.isFile && it.length() > 0L } }
    }

    // ---------- 下载 ----------

    suspend fun download(ctx: Context, entry: MobiInferCatalogEntry) = withContext(Dispatchers.IO) {
        if (_state.value.downloadingId != null) return@withContext
        val job = currentCoroutineContext()[Job]
        downloadJob = job
        _state.update { it.copy(downloadingId = entry.id, downloadProgress = 0f, downloadStatus = "读取文件列表…", error = "", message = "") }
        try {
            val clean = MobiInferLogic.sanitizeEntry(entry, requireRepo = true)
                ?: throw IOException("模型条目非法：${MobiInferLogic.describeRejection(entry, requireRepo = true) ?: "路径或仓库不合法"}")
            val sizes = fetchFileSizes(clean.repo)
            val total = clean.sizeBytes.takeIf { it > 0 } ?: sizes.values.sum()
            val dir = modelDir(ctx, clean.id)
            dir.mkdirs()
            val dirPath = dir.canonicalPath + File.separator
            var doneBytes = 0L
            for (rawRel in clean.files) {
                currentCoroutineContext().ensureActive()
                val rel = MobiInferLogic.safeRelPath(rawRel) ?: throw IOException("文件路径非法：$rawRel")
                val target = File(dir, rel)
                if (!target.canonicalPath.startsWith(dirPath)) throw IOException("文件路径越界：$rel")
                target.parentFile?.mkdirs()
                val expect = sizes[rel] ?: 0L
                if (target.isFile && target.length() > 0L && (expect <= 0L || target.length() == expect)) {
                    doneBytes += target.length()
                    continue
                }
                if (target.isFile && expect > 0L && target.length() != expect) target.delete()
                val part = File(target.absolutePath + ".part")
                var attempt = 0
                while (true) {
                    currentCoroutineContext().ensureActive()
                    downloadOne(clean.repo, rel, part, expect, doneBytes, total, target.name)
                    val got = part.length()
                    if (expect <= 0L || got == expect) break
                    if (++attempt >= 3) throw IOException("${target.name} 大小不符（期望 $expect，实际 $got）")
                    part.delete()
                }
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                doneBytes += target.length()
                _state.update { it.copy(downloadProgress = frac(doneBytes, total), downloadStatus = describeProgress(doneBytes, total, target.name)) }
            }
            // 收尾校验：所有文件存在且大小一致
            val missing = clean.files.filter { rel -> File(dir, rel).let { !it.isFile || it.length() == 0L } }
            if (missing.isNotEmpty()) throw IOException("下载不完整，缺少：${missing.take(3).joinToString()}")
            rescanDownloaded(ctx)
            _state.update { it.copy(message = "「${clean.name} ${clean.tier}」下载完成，点「加载」即可使用", downloadProgress = 1f) }
        } catch (e: CancellationException) {
            _state.update { it.copy(message = "已暂停下载（已下载部分保留，可继续）") }
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "download failed: ${entry.id}", e)
            _state.update { it.copy(error = "下载失败：${e.message ?: e.javaClass.simpleName}") }
        } finally {
            downloadJob = null
            _state.update { it.copy(downloadingId = null, downloadStatus = "") }
        }
    }

    private fun frac(done: Long, total: Long): Float = if (total <= 0L) 0f else (done.toDouble() / total).toFloat().coerceIn(0f, 1f)

    private fun describeProgress(done: Long, total: Long, name: String): String =
        "${human(done)} / ${human(total)} · ${name}"

    private suspend fun downloadOne(repo: String, rel: String, part: File, expect: Long, doneBefore: Long, total: Long, name: String) {
        val existing = if (part.isFile) part.length() else 0L
        val builder = Request.Builder().url(String.format(MS_RESOLVE, repo, rel))
        if (existing > 0L && (expect <= 0L || existing < expect)) builder.header("Range", "bytes=$existing-")
        http.newCall(builder.build()).execute().use { resp ->
            if (resp.code == 416) {
                // Range 超出（通常 part 已完整）：保留 part，让上层按大小判断
                return
            }
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} @ $rel")
            val body = resp.body ?: throw IOException("空响应 @ $rel")
            val append = resp.code == 206 && existing > 0L
            var written = if (append) existing else 0L
            var lastReport = 0L
            FileOutputStream(part, append).use { out ->
                val buf = ByteArray(256 * 1024)
                body.byteStream().use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                        if (written - lastReport >= 2L * 1024 * 1024) {
                            lastReport = written
                            val overall = doneBefore + written
                            _state.update { it.copy(downloadProgress = frac(overall, total), downloadStatus = describeProgress(overall, total, name)) }
                        }
                    }
                }
            }
            if (!append && existing > 0L) {
                // 服务端不支持 Range：已从头写入，覆盖 part
            }
        }
    }

    private fun fetchFileSizes(repo: String): Map<String, Long> {
        return try {
            val req = Request.Builder().url(String.format(MS_FILES_API, repo)).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyMap()
                val text = resp.body?.string().orEmpty()
                val files = JSONObject(text).optJSONObject("Data")?.optJSONArray("Files") ?: return emptyMap()
                val map = HashMap<String, Long>()
                for (i in 0 until files.length()) {
                    val o = files.optJSONObject(i) ?: continue
                    val p = o.optString("Path")
                    if (p.isNotBlank() && o.optString("Type") == "blob") map[p] = o.optLong("Size", 0L)
                }
                map
            }
        } catch (e: Exception) {
            Log.w(TAG, "fetchFileSizes failed for $repo: ${e.message}")
            emptyMap()
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    /** 删除某个已下载模型包（仅限本应用私有目录内的模型文件）。 */
    suspend fun deleteModel(ctx: Context, entry: MobiInferCatalogEntry) = withContext(Dispatchers.IO) {
        if (_state.value.loadedId == entry.id) unload()
        val dir = modelDir(ctx, entry.id)
        val root = modelRoot(ctx).canonicalFile
        val target = dir.canonicalFile
        if (target.path.startsWith(root.path + File.separator)) target.deleteRecursively()
        if (prefs(ctx).getString("last_loaded_id", null) == entry.id) {
            runCatching { prefs(ctx).edit().remove("last_loaded_id").apply() }
        }
        rescanDownloaded(ctx)
        _state.update { it.copy(message = "已删除「${entry.name} ${entry.tier}」的本地文件") }
    }

    // ---------- 原生引擎 ----------

    private fun ensureEngine(ctx: Context): LlamaEngine {
        engine?.let { return it }
        runCatching { System.loadLibrary("ggml-cpu-v86") }.onFailure { Log.i(TAG, "ggml-cpu-v86 not loaded: ${it.message}") }
        System.loadLibrary("mobiinfer")
        val e = LlamaEngine()
        e.nativeSetCacheDir(ctx.cacheDir.absolutePath)
        e.init(ctx.applicationInfo.nativeLibraryDir, true, "")
        // KV 快照：多轮/重开会话时直接恢复前缀 KV（MobiInfer 默认 2.5 GiB 上限，恢复速度约 3.5–10.5x）
        runCatching {
            val snapDir = File(ctx.filesDir, "kv_snapshots").apply { mkdirs() }
            e.nativeConfigureKvSnapshots(snapDir.absolutePath, true, 2560L * 1024L * 1024L)
            Log.i(TAG, "kv snapshots enabled: ${snapDir.absolutePath}")
        }.onFailure { Log.w(TAG, "kv snapshots config failed: ${it.message}") }
        val backend = runCatching { e.nativeGetActiveBackend() }.getOrDefault("?")
        val desc = runCatching { e.nativeGetBackendDescription() }.getOrDefault("")
        Log.i(TAG, "native init ok: backend=$backend ($desc) lowVmem=${runCatching { e.nativeIsLowVmem() }.getOrDefault(false)}")
        if (!backend.contains("NPU", ignoreCase = true)) {
            runCatching { e.shutdown() }
            throw IOException("Hexagon NPU 不可用（当前后端：$backend，$desc）")
        }
        engine = e
        return e
    }

    // ---------- 原生内存压力弹性回调（MobiInfer MemoryPressureController 的精简版） ----------
    // 非弹性 8GB 预算加载后可用内存约 1.9GB：阈值需低于该值，避免正常运行时每秒无意义触发回收
    private const val PRESSURE_LOW_MB = 1100
    private const val PRESSURE_HIGH_MB = 1800
    private const val PRESSURE_NEED_MB = 400
    private const val PRESSURE_PREFLIGHT_MB = 3400
    private const val PRESSURE_COOLDOWN_MS = 500
    private var pressureJob: Job? = null

    /** 后台轮询系统可用内存；低于 HIGH 水位时调用原生 pressureStep，让引擎提前缩容专家缓存 / 卸载空闲 KV。 */
    private fun startPressureGuard(ctx: Context) {
        if (pressureJob?.isActive == true) return
        pressureJob = hostScope.launch {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            while (isActive) {
                delay(1000)
                val e = engine ?: continue
                if (_state.value.loadedId == null) continue
                val info = ActivityManager.MemoryInfo()
                am?.getMemoryInfo(info) ?: continue
                val availMb = (info.availMem / 1_000_000L).toInt()
                if (availMb >= PRESSURE_HIGH_MB) continue
                val now = System.currentTimeMillis()
                val step = runCatching { e.nativePressureStep(PRESSURE_LOW_MB, PRESSURE_HIGH_MB, PRESSURE_NEED_MB, PRESSURE_COOLDOWN_MS, now) }.getOrNull()
                if (step != null && step.size >= 7 && step[2] != 0L) {
                    Log.i(TAG, "pressure step: avail=${availMb}MB executed=${step[0]} busy=${step[1]} delta=${step[2]}B window=${step[3]}B pool=${step[4]}B kvTrim=${if (step.size >= 10) step[7] else 0L} kvOff=${if (step.size >= 10) step[8] else 0L} tier=${if (step.size >= 10) step[9] else 0L}")
                }
                // 推理进行中且内存进一步吃紧：通知原生在 decode 线程安全点自己执行回收
                if (availMb < PRESSURE_LOW_MB) runCatching { e.nativePressureNotify(now) }
            }
        }
    }

    /** 读取 /proc/meminfo 的物理内存总量（MB，十进制，与原生侧一致的“标称 16GB”口径）。 */
    private fun readPhysicalMemMb(): Int = runCatching {
        File("/proc/meminfo").useLines { lines ->
            val kb = lines.firstOrNull { it.startsWith("MemTotal:") }
                ?.trim()?.split(Regex("\\s+"))?.getOrNull(1)?.toLongOrNull() ?: 0L
            (kb * 1024L / 1_000_000L).toInt()
        }
    }.getOrDefault(0)

    private fun computeMemoryBudgetMb(ctx: Context, elastic: Boolean): Int {
        val physMb = readPhysicalMemMb()
        if (!elastic) {
            // 非弹性模式不经过原生“可用内存 - 2.5GB”的启动裁剪，直接按预算固定分配专家缓存槽位。
            // 16GB 设备（标称约 16.1GB）自动 8000MB：实测专家缓存 92 槽、ubatch 512、预填充约 240 tok/s，
            // 加载后仍余约 1.9GB 可用内存；更小内存设备按 物理内存 - 7.7GB 估算并下限 3.8GB。
            val safe = if (physMb > 0) ((physMb - 7700) / 100) * 100 else 8000
            return safe.coerceIn(3800, 8000)
        }
        // 弹性模式：请求值会被原生按「加载时可用内存 - 2.5GB」裁剪，这里沿用偏大的请求值即可。
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 10200
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val totalMb = (info.totalMem / 1_000_000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (totalMb <= 0) return 10200
        val reserve = maxOf(4500, totalMb / 5)
        val usable = ((totalMb - reserve) / 100) * 100
        return usable.coerceAtLeast(3800)
    }

    /** 加载模型并起本地 OpenAI 兼容服务。返回 null 表示成功，否则错误文本。 */
    suspend fun load(ctx: Context, entry: MobiInferCatalogEntry, options: MobiInferLoadOptions = MobiInferLoadOptions(), force: Boolean = false): String? = withContext(Dispatchers.IO) {
        engineLock.withLock {
            // force=true 用于「重新加载」：即使同一模型也已加载，也要卸载后按新设置重新加载
            if (!force && _state.value.loadedId == entry.id && _state.value.runningPort > 0) return@withLock null
            val clean = MobiInferLogic.sanitizeEntry(entry, requireRepo = false)
                ?: return@withLock "加载失败：模型条目非法（${MobiInferLogic.describeRejection(entry) ?: "未知原因"}）"
            _state.update { it.copy(engineBusy = true, error = "", message = "正在加载 ${clean.name} ${clean.tier}…", loadedId = null, runningPort = 0) }
            try {
                if (!isDownloaded(ctx, clean)) throw IOException("模型文件不完整，请先下载")
                currentCoroutineContext().ensureActive()
                val e = ensureEngine(ctx)
                e.progressListener = { processed, total, _, ms ->
                    _state.update {
                        if (!MobiInferLogic.shouldReportPrefill(it.prefillProcessed, it.prefillTotal, processed, total)) it
                        else it.copy(prefillProcessed = processed, prefillTotal = total, prefillMs = ms)
                    }
                }
                // 若之前加载过其它模型，先释放
                runCatching { e.stopLocalApiNative() }
                runCatching { e.unload() }
                _state.update { it.copy(prefillProcessed = 0, prefillTotal = 0, prefillMs = 0L, perfPrefillTps = 0.0, perfDecodeTps = 0.0, perfPrefillTokens = 0.0, perfDecodeTokens = 0.0) }

                val dir = modelDir(ctx, clean.id)
                val dirPath = dir.canonicalPath + File.separator
                val model = File(dir, clean.modelFile)
                if (!model.canonicalPath.startsWith(dirPath)) throw IOException("模型路径越界：${clean.modelFile}")
                if (!model.isFile) throw IOException("主模型文件不存在：${clean.modelFile}")
                val experts = clean.expertsDir?.let { rel ->
                    val f = File(dir, rel)
                    if (!f.canonicalPath.startsWith(dirPath)) throw IOException("专家目录越界：$rel")
                    f.absolutePath
                }

                e.setElasticResizeEnabledNative(options.elasticCache)
                e.setEnableThinkingNative(options.thinking)
                e.setSamplingTemperatureNative(0.7f)
                e.setImageTokenLimitsNative(64, 1024)

                val autoBudget = computeMemoryBudgetMb(ctx, options.elasticCache)
                val budget = if (options.memoryBudgetMb > 0) options.memoryBudgetMb.coerceAtMost(autoBudget) else autoBudget
                val ctxSize = options.contextSize.coerceIn(4096, 65536)
                _state.update { it.copy(message = "加载权重中（ctx=$ctxSize · budget=${budget}MB · 思考=${if (options.thinking) "开" else "关"}）…") }
                currentCoroutineContext().ensureActive()
                val rc = e.load(model.absolutePath, experts, budget, ctxSize)
                if (rc != 0) throw IOException("load 失败（code=$rc）：${e.lastErrorNative()}")
                currentCoroutineContext().ensureActive()

                clean.mmprojFile?.let { rel ->
                    val mm = File(dir, rel)
                    if (!mm.canonicalPath.startsWith(dirPath)) throw IOException("mmproj 路径越界：$rel")
                    if (mm.isFile) {
                        val mrc = e.loadMmproj(mm.absolutePath, 9)
                        if (mrc != 0) Log.w(TAG, "loadMmproj failed rc=$mrc: ${e.lastErrorNative()}")
                    } else {
                        Log.w(TAG, "mmproj missing: $rel")
                    }
                }

                currentCoroutineContext().ensureActive()
                _state.update { it.copy(message = "准备 NPU 会话…") }
                val prc = e.prepare()
                if (prc != 0) throw IOException("prepare 失败（code=$prc）：${e.lastErrorNative()}")

                val key = UUID.randomUUID().toString().replace("-", "")
                var port = 0
                for (p in PORTS) {
                    currentCoroutineContext().ensureActive()
                    val bound = e.startLocalApiWithHostNative("127.0.0.1", p, key)
                    Log.i(TAG, "startLocalApiWithHost port=$p -> $bound")
                    if (bound > 0) {
                        port = bound
                        break
                    }
                }
                if (port <= 0) throw IOException("本地服务启动失败：${e.lastErrorNative()}")

                val apiModel = queryApiModelId(port, key) ?: clean.id
                val desc = runCatching { e.nativeGetBackendDescription() }.getOrDefault("")
                _state.update {
                    it.copy(
                        loadedId = clean.id,
                        runningPort = port,
                        runningKey = key,
                        apiModelId = apiModel,
                        backendDesc = desc,
                        lastLoadedId = clean.id,
                        message = "已加载：${clean.name} ${clean.tier} · $desc · 127.0.0.1:$port",
                        error = "",
                    )
                }
                runCatching { prefs(ctx).edit().putString("last_loaded_id", clean.id).apply() }
                Log.i(TAG, "model loaded: ${clean.id} port=$port apiModel=$apiModel desc=$desc")
                startPressureGuard(ctx)
                null
            } catch (ce: CancellationException) {
                Log.w(TAG, "load cancelled: ${clean.id}")
                pressureJob?.cancel()
                pressureJob = null
                runCatching { engine?.nativePressureCancel() }
                runCatching { engine?.stopLocalApiNative() }
                runCatching { engine?.unload() }
                _state.update { it.copy(loadedId = null, runningPort = 0, runningKey = "", apiModelId = "", error = "", message = "已取消加载") }
                throw ce
            } catch (e: Throwable) {
                Log.e(TAG, "load failed: ${clean.id}", e)
                val msg = e.message ?: e.javaClass.simpleName
                pressureJob?.cancel()
                pressureJob = null
                runCatching { engine?.stopLocalApiNative(); engine?.unload() }
                _state.update { it.copy(loadedId = null, runningPort = 0, runningKey = "", apiModelId = "", error = "加载失败：$msg", message = "") }
                "加载失败：$msg"
            } finally {
                _state.update { it.copy(engineBusy = false) }
            }
        }
    }

    private fun queryApiModelId(port: Int, key: String): String? {
        return try {
            val req = Request.Builder().url("http://127.0.0.1:$port/v1/models").header("Authorization", "Bearer $key").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val text = resp.body?.string().orEmpty()
                JSONObject(text).optJSONArray("data")?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "query /v1/models failed: ${e.message}")
            null
        }
    }

    /** 请求开始：进入预填充（Prefill）阶段（首 token 到达前界面显示进度）。 */
    fun beginRequest() {
        _state.update { it.copy(prefillActive = true, prefillProcessed = 0, prefillTotal = 0, prefillMs = 0L) }
        // 请求前预检：可用内存偏低时先让原生回收一次（专家缓存/空闲 KV），降低 prefill 阶段 llama_decode=-2 的概率
        hostScope.launch { runCatching { preflightPressure() } }
    }

    private fun preflightPressure() {
        val e = engine ?: return
        if (_state.value.loadedId == null) return
        val now = System.currentTimeMillis()
        val step = runCatching { e.nativePressureStep(PRESSURE_LOW_MB, PRESSURE_HIGH_MB, PRESSURE_NEED_MB, PRESSURE_COOLDOWN_MS, now) }.getOrNull() ?: return
        if (step.size >= 7 && step[2] != 0L) {
            Log.i(TAG, "preflight pressure: executed=${step[0]} busy=${step[1]} delta=${step[2]}B window=${step[3]}B pool=${step[4]}B tier=${if (step.size >= 10) step[9] else 0L}")
        }
    }

    /** 收到首个生成 token：预填充阶段结束。 */
    fun onFirstToken() {
        _state.update { it.copy(prefillActive = false) }
    }

    /** 读取原生性能统计：优先解析本地 API 遥测 JSON（真实 prefill/decode tok/s 与 token 数），失败回退 readPerformanceStatsNative。 */
    fun refreshPerfStats() {
        val e = engine ?: return
        val tel = runCatching { JSONObject(e.getLocalApiTelemetryJsonNative()) }.getOrNull()
        if (tel != null) {
            val pfRaw = tel.optDouble("last_prefill_tps", 0.0)
            val dcRaw = tel.optDouble("last_decode_tps", 0.0)
            val pfTok = tel.optLong("last_prompt_tokens", 0L)
            val genTok = tel.optLong("last_gen_tokens", 0L)
            // 遥测按 K 倍缩放（见 local_api_telemetry.h 中 *10 再 /10 已是原始值）；若为 0 则继续回退原生 perf 数组
            if (pfRaw > 0.0 || dcRaw > 0.0 || pfTok > 0L || genTok > 0L) {
                _state.update {
                    it.copy(
                        perfPrefillTps = pfRaw,
                        perfDecodeTps = dcRaw,
                        perfPrefillTokens = pfTok.toDouble(),
                        perfDecodeTokens = genTok.toDouble(),
                        prefillActive = false,
                        prefillProcessed = if (pfTok > 0L) pfTok.toInt() else it.prefillProcessed,
                        prefillTotal = if (pfTok > 0L) pfTok.toInt() else it.prefillTotal,
                    )
                }
                return
            }
        }
        val a = runCatching { e.readPerformanceStatsNative() }.getOrNull() ?: return
        if (a.size < 4) return
        val pfMs = a[0]; val pfN = a[1]; val decMs = a[2]; val decN = a[3]
        _state.update {
            it.copy(
                perfPrefillTps = if (pfMs > 0.0) pfN * 1000.0 / pfMs else 0.0,
                perfPrefillTokens = pfN,
                perfDecodeTps = if (decMs > 0.0) decN * 1000.0 / decMs else 0.0,
                perfDecodeTokens = decN,
                prefillProcessed = if (decMs > 0.0) 0 else it.prefillProcessed,
                prefillTotal = if (decMs > 0.0) 0 else it.prefillTotal,
            )
        }
    }

    /** 中止当前正在进行的本地生成（HTTP 流取消后调用）。 */
    fun cancelGeneration() {
        runCatching { engine?.nativeCancelGeneration() }
    }

    /** 清空当前会话 KV（切换会话 / 重新生成时由本地引擎调用）。 */
    suspend fun resetSession() = withContext(Dispatchers.IO) {
        val e = engine ?: return@withContext
        if (_state.value.loadedId == null) return@withContext
        runCatching { e.fullReset() }.onFailure { Log.w(TAG, "fullReset failed: ${it.message}") }
        _state.update { it.copy(prefillProcessed = 0, prefillTotal = 0, prefillMs = 0L) }
    }

    /** 嵌入的 MobiInfer 引擎组件版本（原生库来自官方 v0.5.12 APK）。 */
    const val ENGINE_VERSION = "0.5.12"

    /** 查询 GitHub 最新 Release 版本号；失败返回 null。 */
    fun fetchLatestEngineVersion(): String? {
        return try {
            val req = Request.Builder()
                .url("https://api.github.com/repos/IPADS-SAI/Mobiinfer-Android/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "AgentPad")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                JSONObject(resp.body?.string().orEmpty()).optString("tag_name").ifBlank { null }
            }
        } catch (e: Exception) {
            Log.w(TAG, "fetchLatestEngineVersion failed: ${e.message}")
            null
        }
    }

    fun loadedEntry(): MobiInferCatalogEntry? =
        _state.value.loadedId?.let { id -> _state.value.catalog.firstOrNull { it.id == id } }

    /**
     * 本地请求报「Decode preparation failed / llama_decode=-2（内存或后端同步）」时：
     * 依次用一半 / 四分之一 / 8K / 4K 上下文重新加载模型；成功返回新上下文大小，失败返回 null。
     */
    suspend fun reduceContextAfterMemoryFailure(ctx: Context, entry: MobiInferCatalogEntry, current: MobiInferLoadOptions): Int? {
        val candidates = listOf(current.contextSize / 2, current.contextSize / 4, 8192, 4096)
            .map { (it / 1024) * 1024 }
            .filter { it in 4096 until current.contextSize }
            .distinct()
        for (c in candidates) {
            Log.w(TAG, "memory failure at ctx=${current.contextSize}; retry with ctx=$c")
            unload()
            val err = load(ctx, entry, current.copy(contextSize = c))
            if (err == null) {
                onAutoReduceContext?.invoke(c)
                _state.update { it.copy(message = "上下文 ${current.contextSize / 1024}K 内存不足，已自动降为 ${c / 1024}K 并重试成功（可在引擎设置里调整）", error = "") }
                return c
            }
        }
        return null
    }

    suspend fun unload() = withContext(Dispatchers.IO) {
        engineLock.withLock {
            // 压力轮询随卸载一起停止，避免后台每秒无意义唤醒
            pressureJob?.cancel()
            pressureJob = null
            val e = engine ?: return@withLock
            _state.update { it.copy(engineBusy = true) }
            try {
                runCatching { e.nativePressureCancel() }
                runCatching { e.stopLocalApiNative() }
                runCatching { e.unload() }
            } finally {
                _state.update { it.copy(engineBusy = false, loadedId = null, runningPort = 0, runningKey = "", apiModelId = "", prefillActive = false, message = "已卸载模型") }
            }
        }
    }

    /**
     * 彻底关闭内嵌引擎：卸载模型、停止本地服务、释放原生实例与后台任务。
     * 供「MobiInfer 引擎总开关」关闭时调用；下次开启会重新走 ensureEngine。
     */
    suspend fun shutdown() = withContext(Dispatchers.IO) {
        engineLock.withLock {
            pressureJob?.cancel()
            pressureJob = null
            val e = engine
            _state.update { it.copy(engineBusy = true) }
            try {
                if (e != null) {
                    runCatching { e.nativePressureCancel() }
                    runCatching { e.stopLocalApiNative() }
                    runCatching { e.unload() }
                    runCatching { e.shutdown() }
                }
            } finally {
                engine = null
                _state.update {
                    it.copy(
                        engineBusy = false,
                        loadedId = null,
                        runningPort = 0,
                        runningKey = "",
                        apiModelId = "",
                        backendDesc = "",
                        prefillActive = false,
                        message = "引擎已关闭并释放",
                    )
                }
            }
        }
    }

    fun human(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> String.format(Locale.US, "%.1f GB", bytes / 1_000_000_000.0)
        bytes >= 1_000_000L -> String.format(Locale.US, "%.0f MB", bytes / 1_000_000.0)
        else -> String.format(Locale.US, "%.0f KB", bytes / 1000.0)
    }
}

/**
 * 本地引擎适配（替换原 GenieXLocalEngine）：
 * 本地配置档（isLocal=true, localModelId=模型目录 id）的会话经内嵌 MobiInfer 的 127.0.0.1 服务完成，
 * 对上层来说仍是普通「本地模型」：加载 / 卸载 / 统计 / 工具调用 / 会话重置都走 LocalEngine 接口。
 */
class MobiInferLocalEngine(
    private val app: Context,
    private val client: AiClient,
    private val optionsProvider: () -> MobiInferLoadOptions,
) : LocalEngine {
    private var lastStatsValue: LocalRunStats? = null

    private fun entryKey(profile: ProviderProfile): String =
        (profile.localModelId ?: profile.model).removePrefix("mobiinfer:")

    private fun findEntry(key: String): MobiInferCatalogEntry? =
        MobiInferHost.state.value.catalog.firstOrNull { it.id == key }

    override suspend fun initialize(): Result<Unit> = runCatching { MobiInferHost.init(app) }

    override suspend fun listModelKeys(): List<String> = MobiInferHost.state.value.catalog.map { it.id }

    override suspend fun pathsOf(modelName: String): LocalModelPaths? = null

    override suspend fun load(
        modelName: String,
        nCtx: Int,
        compute: LocalCompute,
        backend: LocalBackend,
        llamaUrl: String,
        options: LocalInferenceOptions,
        onAttempt: (String) -> Unit,
    ): Result<LocalLoadInfo> {
        val entry = findEntry(modelName.removePrefix("mobiinfer:")) ?: return Result.failure(IOException("未找到模型：$modelName"))
        val st = MobiInferHost.state.value
        var loadMs = 0L
        if (st.loadedId != entry.id) {
            onAttempt("Hexagon NPU")
            val t0 = SystemClock.elapsedRealtime()
            val err = MobiInferHost.load(app, entry, optionsProvider())
            if (err != null) return Result.failure(IOException(err))
            loadMs = SystemClock.elapsedRealtime() - t0
        }
        val cur = MobiInferHost.state.value
        return Result.success(
            LocalLoadInfo(
                backendLabel = cur.backendDesc.ifBlank { "Hexagon NPU" },
                runtimeId = "mobiinfer",
                modelType = "LLM",
                loadMs = loadMs,
            ),
        )
    }

    override suspend fun warmup(
        modelName: String,
        contextTokens: Int,
        compute: LocalCompute,
        options: LocalInferenceOptions,
    ): Result<LocalRunStats> = Result.success(
        LocalRunStats(modelKey = modelName, backendLabel = MobiInferHost.state.value.backendDesc.ifBlank { "Hexagon NPU" }),
    )

    override suspend fun stop() {
        MobiInferHost.cancelGeneration()
    }

    override suspend fun release(modelName: String?) {
        MobiInferHost.unload()
    }

    override suspend fun removeModel(modelName: String): Result<Unit> {
        val entry = findEntry(modelName.removePrefix("mobiinfer:")) ?: return Result.failure(IOException("未找到模型：$modelName"))
        MobiInferHost.deleteModel(app, entry)
        return Result.success(Unit)
    }

    override suspend fun removeAllModels(): Result<Unit> {
        withContext(Dispatchers.IO) {
            val entries = MobiInferHost.state.value.catalog.filter { it.id in MobiInferHost.state.value.downloaded }
            if (MobiInferHost.state.value.loadedId != null) MobiInferHost.unload()
            entries.forEach { runCatching { MobiInferHost.deleteModel(app, it) } }
        }
        return Result.success(Unit)
    }

    override fun loadedKey(): String? = MobiInferHost.state.value.loadedId

    override fun lastStats(): LocalRunStats? = lastStatsValue

    override fun loadedConfigSummary(): String? {
        val st = MobiInferHost.state.value
        if (st.loadedId == null) return null
        return "${st.loadedId} · ${st.backendDesc.ifBlank { "Hexagon NPU" }} · ctx=${optionsProvider().contextSize} · 127.0.0.1:${st.runningPort}"
    }

    override suspend fun resetSession() {
        MobiInferHost.resetSession()
    }

    override fun streamChat(
        profile: ProviderProfile,
        history: List<ChatMessage>,
        systemPrompt: String,
        effort: Effort,
        resolve: (AttachmentRef) -> ResolvedAttachment?,
        settings: AppSettings,
        toolsJson: String?,
        toolExecutor: (suspend (LocalToolCall) -> String)?,
    ): Flow<StreamEvent> = flow {
        if (!settings.miEngineEnabled) {
            emit(StreamEvent.Failure("MobiInfer 引擎已关闭：请到「模型设置 → 本地模型」打开引擎开关后再试"))
            return@flow
        }
        val key = entryKey(profile)
        val entry = findEntry(key)
        if (entry == null) {
            emit(StreamEvent.Failure("未找到本地模型「$key」：请到「模型设置 → 本地模型」重新下载并加载"))
            return@flow
        }
        if (MobiInferHost.state.value.loadedId != entry.id) {
            val err = MobiInferHost.load(app, entry, optionsProvider())
            if (err != null) {
                emit(StreamEvent.Failure(err))
                return@flow
            }
        }
        var attempt = 0
        while (true) {
            val st = MobiInferHost.state.value
            if (st.runningPort <= 0 || st.runningKey.isBlank()) {
                emit(StreamEvent.Failure("本地 MobiInfer 服务未就绪，请到「本地模型」页重新加载模型"))
                return@flow
            }
            // 自动 API：把本地配置档映射成指向 127.0.0.1 回环服务的内部请求（用户侧仍是本地模型）
            val runtimeProfile = buildMobiInferRuntimeProfile(
                profile = profile,
                port = st.runningPort,
                key = st.runningKey,
                apiModelId = st.apiModelId,
                entry = entry,
            )
            MobiInferHost.beginRequest()
            val start = System.currentTimeMillis()
            var firstAt = 0L
            var genChars = 0
            /** 是否已经向上游输出过任何内容（含思考文本与工具调用进度）：用于决定失败后能否安全重试。 */
            var sawAnyOutput = false
            var failure: StreamEvent.Failure? = null
            val tools = toolsJson?.takeIf { profile.toolCalling && it.isNotBlank() }
            val upstream = if (tools != null && toolExecutor != null) {
                client.streamChatWithTools(
                    profile = runtimeProfile,
                    history = history,
                    systemPrompt = systemPrompt,
                    effort = effort,
                    resolve = resolve,
                    toolsJson = tools,
                    executeTool = { name, arguments -> toolExecutor(LocalToolCall(id = "mi-$name", name = name, arguments = arguments)) },
                    autoCompactHistory = settings.autoCompactHistory,
                )
            } else {
                client.streamChat(runtimeProfile, history, systemPrompt, effort, resolve, settings.autoCompactHistory)
            }
            try {
                upstream.collect { ev ->
                    when (ev) {
                        is StreamEvent.Delta -> {
                            if (ev.text.isNotEmpty() || ev.reasoning.isNotEmpty()) sawAnyOutput = true
                            if (ev.text.isNotEmpty()) {
                                if (firstAt == 0L) {
                                    firstAt = System.currentTimeMillis()
                                    MobiInferHost.onFirstToken()
                                }
                                genChars += ev.text.length
                            }
                            emit(ev)
                        }
                        is StreamEvent.Failure -> failure = ev
                        StreamEvent.Completed -> Unit
                    }
                }
            } finally {
                val end = System.currentTimeMillis()
                val decodeMs = if (firstAt > 0L) (end - firstAt).coerceAtLeast(1L) else 0L
                val estTokens = (genChars / 2).coerceAtLeast(1)
                lastStatsValue = LocalRunStats(
                    modelKey = entry.id,
                    backendLabel = st.backendDesc.ifBlank { "Hexagon NPU" },
                    ttftMs = if (firstAt > 0L) firstAt - start else 0L,
                    tokensPerSec = if (decodeMs > 0L) estTokens * 1000f / decodeMs else 0f,
                    generatedTokens = estTokens.toLong(),
                    decodeTimeMs = decodeMs,
                    decodeSource = "measured",
                )
                MobiInferHost.onFirstToken()
                MobiInferHost.refreshPerfStats()
            }
            // 仅在首轮且尚未产生任何输出（含思考 / 工具调用进度）时，才允许自动降一档上下文重载并重试；
            // 已执行过工具调用再重跑会造成 create_document / propose_edits 等副作用重复执行。
            val failMsg: String = failure?.message.orEmpty()
            if (failure != null && MobiInferLogic.canRetryAfterMemoryFailure(attempt, sawAnyOutput, failMsg)) {
                val reduced = MobiInferHost.reduceContextAfterMemoryFailure(app, entry, optionsProvider())
                if (reduced != null) {
                    attempt++
                    continue
                }
            }
            failure?.let { emit(it); return@flow }
            emit(StreamEvent.Completed)
            return@flow
        }
    }
}
