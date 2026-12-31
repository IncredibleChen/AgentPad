package com.example.agentpad.data

import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/** SKILL.md 解析结果（YAML frontmatter + Markdown 正文）。 */
data class SkillMd(
    val name: String? = null,
    val description: String? = null,
    val category: SkillCategory? = null,
    val triggers: List<String> = emptyList(),
    val toolsRaw: String? = null,
    val body: String = "",
)

/** zip 技能包解析结果：技能元数据 + 包内附带文件（相对路径 → 字节）。 */
data class SkillPackResult(
    val skill: Skill,
    val files: Map<String, ByteArray>,
)

/** SKILL.md / zip 技能包的解析、导入与挂载提示词构造（纯逻辑，便于单测）。 */
object SkillPack {
    const val MAX_SKILL_TEXT_CHARS = 60_000
    const val MAX_ZIP_BYTES = 2_000_000
    const val MAX_ENTRY_BYTES = 200_000
    const val MAX_ENTRIES = 80
    const val MAX_SKILL_BODY_CHARS = 4_000
    const val MAX_MOUNTED_PROMPT_CHARS = 9_000

    /**
     * 解析 SKILL.md：
     * - 若以 `---` 开头，读取直到下一个 `---` 作为 YAML frontmatter（支持 name / description / category / triggers）；
     * - triggers 支持逗号分隔或 `- 词` 列表；
     * - 无 frontmatter 时按旧格式兼容（`# 标题`、`description:`、全文作正文）。
     */
    fun parseSkillMd(raw: String): SkillMd {
        val text = raw.replace("\r\n", "\n")
        val lines = text.lines()
        if (lines.firstOrNull()?.trim() != "---") return SkillMd(body = text.trim())

        var end = -1
        for (i in 1 until lines.size) {
            if (lines[i].trim() == "---") { end = i; break }
        }
        if (end < 0) return SkillMd(body = text.trim())

        var name: String? = null
        var description: String? = null
        var category: SkillCategory? = null
        val triggers = ArrayList<String>()
        var toolsRaw: String? = null
        var blockKey: String? = null
        val block = StringBuilder()
        var key = ""
        for (i in 1 until end) {
            val line = lines[i].trim()
            // 块标量收集（tools: | 之后缩进的若干行）
            if (blockKey != null) {
                val rawLine = lines[i]
                val isIndented = rawLine.startsWith(" ") || rawLine.startsWith("\t")
                if (isIndented || rawLine.isBlank()) {
                    block.append(rawLine.trimStart()).append('\n')
                    continue
                }
                if (blockKey == "tools") toolsRaw = block.toString().trim()
                blockKey = null
                block.setLength(0)
            }
            if (line.isEmpty() || line.startsWith("#")) continue
            val listItem = line.startsWith("- ") && key == "triggers"
            if (listItem) {
                addTriggers(triggers, line.removePrefix("- "))
                continue
            }
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            key = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim().trim('"', '\'')
            when (key) {
                "name" -> name = value.ifBlank { null }
                "description", "desc" -> description = value.ifBlank { null }
                "category" -> category = SkillCategory.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                "triggers" -> addTriggers(triggers, value)
                "tools" -> {
                    if (value == "|" || value == ">" || value == "|-" || value == ">-") blockKey = "tools"
                    else toolsRaw = value
                }
            }
        }
        if (blockKey == "tools") toolsRaw = block.toString().trim()
        return SkillMd(
            name = name,
            description = description,
            category = category,
            triggers = triggers.distinct(),
            toolsRaw = toolsRaw?.takeIf { it.isNotBlank() },
            body = lines.drop(end + 1).joinToString("\n").trim(),
        )
    }

    /** 把 Markdown 文本（SKILL.md 或旧格式提示词）解析为 [Skill]。 */
    fun parseSkillFromText(
        raw: String,
        fallbackName: String,
        id: String = "local-${UUID.randomUUID()}",
    ): Skill {
        val md = parseSkillMd(raw.take(MAX_SKILL_TEXT_CHARS))
        val heading = md.body.lineSequence().map { it.trim() }
            .firstOrNull { it.startsWith("# ") }?.removePrefix("# ")?.trim()
        val legacyDesc = raw.lineSequence().map { it.trim() }
            .firstOrNull { it.startsWith("description:") }?.substringAfter("description:")?.trim()?.trim('"', '\'')
        val bodyLines = md.body.lines().map { it.trim() }
            .filterNot { it.startsWith("# ") || it.startsWith("description:") || it == "---" || it.isBlank() }
        val name = (md.name ?: heading ?: fallbackName).take(28).ifBlank { "本地技能" }
        val desc = (md.description ?: legacyDesc ?: bodyLines.firstOrNull { it.length >= 6 }?.take(72)
            ?: "从本地文件导入的技能").take(72)
        val prompt = md.body.ifBlank { raw.trim() }.take(MAX_SKILL_TEXT_CHARS)
        val tools = CustomToolParser.parseArray(md.toolsRaw.orEmpty())
        return Skill(
            id = id,
            name = name,
            tag = "本地",
            category = md.category ?: SkillCategory.OFFICE,
            desc = desc,
            prompt = prompt,
            local = true,
            triggers = md.triggers,
            tools = tools,
        )
    }

    /**
     * 解析 zip 技能包：根目录或单层子目录内须含 SKILL.md；其余文件作为附带参考文件。
     * 限制体积、条目数并拒绝路径穿越，防止恶意 zip。
     */
    fun parseSkillZip(zipBytes: ByteArray, fallbackName: String, id: String): SkillPackResult? {
        if (zipBytes.isEmpty() || zipBytes.size > MAX_ZIP_BYTES) return null
        val entries = LinkedHashMap<String, ByteArray>()
        runCatching {
            ZipInputStream(zipBytes.inputStream()).use { zis ->
                var count = 0
                while (true) {
                    val entry = zis.nextEntry ?: break
                    count++
                    if (entry.isDirectory) { zis.closeEntry(); continue }
                    val name = entry.name.replace('\\', '/').removePrefix("/")
                    if (count > MAX_ENTRIES || name.isBlank() || name.contains("..") || name.contains(":")) {
                        zis.closeEntry()
                        continue
                    }
                    val data = readLimited(zis, MAX_ENTRY_BYTES)
                    zis.closeEntry()
                    if (data != null) entries[name] = data
                }
            }
        }.getOrElse { return null }

        val skillEntry = entries.entries.firstOrNull { (path, _) ->
            val depth = path.count { it == '/' }
            path.equals("SKILL.md", ignoreCase = true) ||
                (depth == 1 && path.substringAfter('/').equals("SKILL.md", ignoreCase = true))
        } ?: return null
        val raw = String(skillEntry.value, Charsets.UTF_8)
        val prefix = skillEntry.key.substringBeforeLast('/', "")
        val rel = { path: String ->
            if (prefix.isNotEmpty() && path.startsWith("$prefix/")) path.removePrefix("$prefix/") else path
        }
        val extractedFiles = entries.map { (path, bytes) -> rel(path) to bytes }.toMap()
        // zip 内可额外提供 tools.json（工具数组），与 SKILL.md frontmatter 的 tools 合并去重
        val toolsFile = extractedFiles.entries.firstOrNull { (path, _) ->
            path.substringAfterLast('/').equals("tools.json", ignoreCase = true)
        }
        val fileTools = toolsFile?.let { (_, bytes) ->
            CustomToolParser.parseArray(String(bytes, Charsets.UTF_8))
        }.orEmpty()
        val skill = parseSkillFromText(raw, fallbackName, id).copy(
            files = extractedFiles.keys.filter { it != rel(skillEntry.key) && !it.equals(toolsFile?.key.orEmpty()) }.sorted(),
            skillDir = id,
            tools = (parseSkillFromText(raw, fallbackName, id).tools + fileTools).distinctBy { it.name },
        )
        return SkillPackResult(skill, extractedFiles)
    }

    /**
     * 构造挂载技能的系统提示词块：多个技能同时生效，逐个给出名称、简介、触发词、附带文件清单与正文。
     * 受总长度与单技能长度上限保护，避免撑爆上下文。
     */
    fun buildMountedSkillsPrompt(
        allSkills: List<Skill>,
        mountedIds: List<String>,
    ): String {
        if (mountedIds.isEmpty()) return ""
        val byId = allSkills.associateBy { it.id }
        val picked = mountedIds.mapNotNull { byId[it] }
        if (picked.isEmpty()) return ""
        val sb = StringBuilder("【已挂载技能】\n")
        sb.append("以下技能已挂载到本次会话，请严格遵循其说明；技能包附带的参考文件仅列出名称，正文未随系统提示词加载，需要时请让用户提供。\n")
        var remaining = MAX_MOUNTED_PROMPT_CHARS - sb.length
        for (skill in picked) {
            if (remaining <= 80) {
                sb.append("\n（技能数量较多，其余已挂载技能略）")
                break
            }
            sb.append("\n### 技能：").append(skill.name).append('\n')
            if (skill.desc.isNotBlank()) sb.append(skill.desc).append('\n')
            if (skill.triggers.isNotEmpty()) sb.append("触发词：").append(skill.triggers.joinToString("、")).append('\n')
            if (skill.files.isNotEmpty()) sb.append("附带参考文件：").append(skill.files.joinToString("、")).append('\n')
            val budget = minOf(MAX_SKILL_BODY_CHARS, remaining - 120).coerceAtLeast(0)
            if (budget > 0) {
                val body = skill.prompt.take(budget)
                sb.append(body)
                if (skill.prompt.length > budget) sb.append("…（技能正文已截断）")
                sb.append('\n')
            }
            remaining = MAX_MOUNTED_PROMPT_CHARS - sb.length
        }
        return sb.toString().trim()
    }

    private fun addTriggers(out: MutableList<String>, raw: String) {
        raw.split(',', '，', '|').map { it.trim().trim('"', '\'') }.filter { it.isNotBlank() }
            .forEach { out.add(it) }
    }

    private fun readLimited(zis: ZipInputStream, limit: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = zis.read(buf)
            if (n < 0) break
            if (out.size() + n > limit) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
