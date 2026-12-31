package com.example.agentpad.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** SKILL.md 解析、zip 技能包导入、多技能挂载提示词与持久化测试。 */
class SkillPackTest {

    private fun zipOf(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            entries.forEach { (name, content) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun skill(
        id: String, name: String, prompt: String,
        desc: String = "", triggers: List<String> = emptyList(), files: List<String> = emptyList(),
    ) = Skill(
        id = id, name = name, tag = "本地", category = SkillCategory.OFFICE,
        desc = desc, prompt = prompt, local = true, triggers = triggers, files = files, skillDir = id,
    )

    @Test
    fun parseSkillMdReadsFrontmatterAndBody() {
        val raw = """
            ---
            name: 合同审查
            description: 审查合同条款与风险点
            category: OFFICE
            triggers: 合同, 审查, 风险
            ---
            # 合同审查

            你是合同审查助手。逐条核对付款、违约与争议解决条款。
        """.trimIndent()
        val md = SkillPack.parseSkillMd(raw)
        assertEquals("合同审查", md.name)
        assertEquals("审查合同条款与风险点", md.description)
        assertEquals(SkillCategory.OFFICE, md.category)
        assertEquals(listOf("合同", "审查", "风险"), md.triggers)
        assertTrue(md.body.startsWith("# 合同审查"))
        assertTrue(md.body.contains("逐条核对"))
        assertFalse(md.body.contains("---"))
    }

    @Test
    fun parseSkillMdSupportsYamlTriggerList() {
        val raw = """
            ---
            name: 周报
            description: "整理周报"
            triggers:
              - 周报
              - 汇报
            ---
            正文内容
        """.trimIndent()
        val md = SkillPack.parseSkillMd(raw)
        assertEquals("周报", md.name)
        assertEquals("整理周报", md.description)
        assertEquals(listOf("周报", "汇报"), md.triggers)
        assertEquals("正文内容", md.body)
    }

    @Test
    fun parseSkillFromTextFallsBackToLegacyFormat() {
        val raw = """
            # 旧版技能
            description: 旧格式说明
            请按此提示词回答。
        """.trimIndent()
        val s = SkillPack.parseSkillFromText(raw, "fallback", "local-1")
        assertEquals("旧版技能", s.name)
        assertEquals("旧格式说明", s.desc)
        assertEquals(raw.trim(), s.prompt)
        assertTrue(s.local)
        assertTrue(s.triggers.isEmpty())
    }

    @Test
    fun parseSkillZipLoadsSkillAndReferenceFiles() {
        val bytes = zipOf(
            mapOf(
                "SKILL.md" to "---\nname: 合同助手\ndescription: 审查合同\ntriggers: 合同\n---\n你是合同助手。",
                "references/条款清单.md" to "付款条款、违约条款",
                "templates/模板.txt" to "模板正文",
            ),
        )
        val pack = SkillPack.parseSkillZip(bytes, "fallback", "local-zip")
        assertNotNull(pack)
        assertEquals("合同助手", pack!!.skill.name)
        assertEquals("审查合同", pack.skill.desc)
        assertEquals(listOf("合同"), pack.skill.triggers)
        assertEquals("local-zip", pack.skill.skillDir)
        assertEquals(listOf("references/条款清单.md", "templates/模板.txt"), pack.skill.files)
        assertEquals("付款条款、违约条款", String(pack.files["references/条款清单.md"]!!, Charsets.UTF_8))
    }

    @Test
    fun parseSkillZipSupportsSingleNestedFolderAndRejectsTraversal() {
        val bytes = zipOf(
            mapOf(
                "my-skill/SKILL.md" to "---\nname: 嵌套技能\n---\n正文",
                "my-skill/guide.md" to "指南",
                "../evil.txt" to "恶意文件",
            ),
        )
        val pack = SkillPack.parseSkillZip(bytes, "fallback", "local-nested")
        assertNotNull(pack)
        assertEquals("嵌套技能", pack!!.skill.name)
        assertEquals(listOf("guide.md"), pack.skill.files)
        assertFalse(pack.files.keys.any { it.contains("..") })

        assertNull(SkillPack.parseSkillZip(zipOf(mapOf("readme.txt" to "没有 SKILL.md")), "x", "id"))
        assertNull(SkillPack.parseSkillZip(ByteArray(0), "x", "id"))
    }

    @Test
    fun mountedSkillsPromptIncludesAllMountedSkillsAndFiles() {
        val list = listOf(
            skill("s1", "合同审查", "逐条核对付款与违约条款。", "审查合同", listOf("合同"), listOf("references/条款.md")),
            skill("s2", "周报助手", "按完成/风险/计划整理周报。", "整理周报"),
        )
        val prompt = SkillPack.buildMountedSkillsPrompt(list, listOf("s1", "s2"))
        assertTrue(prompt.contains("【已挂载技能】"))
        assertTrue(prompt.contains("### 技能：合同审查") && prompt.contains("### 技能：周报助手"))
        assertTrue(prompt.contains("触发词：合同") && prompt.contains("附带参考文件：references/条款.md"))
        assertTrue(prompt.contains("逐条核对付款与违约条款。") && prompt.contains("按完成/风险/计划整理周报。"))
        assertEquals("", SkillPack.buildMountedSkillsPrompt(list, emptyList()))
        // 不同顺序按挂载顺序输出
        assertTrue(SkillPack.buildMountedSkillsPrompt(list, listOf("s2", "s1")).indexOf("周报助手") <
            SkillPack.buildMountedSkillsPrompt(list, listOf("s2", "s1")).indexOf("合同审查"))
    }

    @Test
    fun mountedSkillsPromptTruncatesLongContent() {
        val long = skill("s-long", "长技能", "甲".repeat(SkillPack.MAX_SKILL_BODY_CHARS * 3))
        val prompt = SkillPack.buildMountedSkillsPrompt(listOf(long), listOf("s-long"))
        assertTrue(prompt.contains("技能正文已截断"))
        assertTrue(prompt.length <= SkillPack.MAX_MOUNTED_PROMPT_CHARS + 60)
    }

    @Test
    fun skillAndConversationJsonRoundTripKeepNewFields() {
        val s = skill("s-1", "测试技能", "提示词正文", "简介", listOf("a", "b"), listOf("ref/x.md"))
        val s2 = Skill.fromJson(s.toJson())!!
        assertEquals(s.id, s2.id)
        assertEquals(s.name, s2.name)
        assertEquals(s.triggers, s2.triggers)
        assertEquals(s.files, s2.files)
        assertEquals(s.skillDir, s2.skillDir)
        assertTrue(s2.local)
        // 旧格式 JSON 兼容
        val legacy = Skill.fromJson(JSONObject("""{"id":"old","name":"旧技能","prompt":"内容","local":true}"""))!!
        assertTrue(legacy.triggers.isEmpty() && legacy.files.isEmpty() && legacy.skillDir.isEmpty())

        val conv = Conversation(title = "挂载测试", skillIds = listOf("s-1", "s-2"))
        val conv2 = Conversation.fromJson(conv.toJson())
        assertEquals(listOf("s-1", "s-2"), conv2.skillIds)
        assertEquals(emptyList<String>(), Conversation.fromJson(JSONObject("""{"title":"旧会话"}""")).skillIds)
    }
}
