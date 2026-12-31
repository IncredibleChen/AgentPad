package com.example.agentpad.data

import org.json.JSONArray
import org.json.JSONObject

enum class SkillCategory(val label: String) {
    WRITING("写作"), OFFICE("办公"), LEARNING("学习"), CODE("编程"), LIFE("生活")
}

/** 内置免费技能 / 专家：全部是本地提示词模板，不联网、不收费，可直接作为会话人设系统提示词。 */
data class Skill(
    val id: String,
    val name: String,
    val tag: String,
    val category: SkillCategory,
    val desc: String,
    val prompt: String,
    /** 由用户从本地 Markdown / SKILL.md / zip 技能包导入的技能。 */
    val local: Boolean = false,
    /** 触发词（SKILL.md frontmatter 的 triggers）。 */
    val triggers: List<String> = emptyList(),
    /** 技能包内附带的参考文件相对路径（不含 SKILL.md）。 */
    val files: List<String> = emptyList(),
    /** 技能包落盘目录名（相对 files/skills）；空表示纯内联提示词。 */
    val skillDir: String = "",
    /** 技能声明的自定义工具（tools: 内联 JSON 或 zip 内 tools.json），接入工具循环。 */
    val tools: List<CustomToolSpec> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("tag", tag)
        put("category", category.name)
        put("desc", desc)
        put("prompt", prompt)
        put("local", local)
        if (triggers.isNotEmpty()) put("triggers", JSONArray(triggers))
        if (files.isNotEmpty()) put("files", JSONArray(files))
        if (skillDir.isNotBlank()) put("skillDir", skillDir)
        if (tools.isNotEmpty()) {
            val t = JSONArray()
            tools.forEach { t.put(it.toJson()) }
            put("tools", t)
        }
    }

    companion object {
        fun fromJson(o: JSONObject): Skill? {
            val prompt = o.optString("prompt", "")
            val name = o.optString("name", "")
            if (prompt.isBlank() || name.isBlank()) return null
            fun stringList(key: String): List<String> {
                val arr = o.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            }
            val tools = ArrayList<CustomToolSpec>()
            o.optJSONArray("tools")?.let { arr ->
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { CustomToolSpec.fromJson(it)?.let(tools::add) }
            }
            return Skill(
                id = o.optString("id", "local-${prompt.hashCode()}"),
                name = name,
                tag = o.optString("tag", "本地"),
                category = SkillCategory.entries.firstOrNull { it.name == o.optString("category", "") } ?: SkillCategory.OFFICE,
                desc = o.optString("desc", ""),
                prompt = prompt,
                local = true,
                triggers = stringList("triggers"),
                files = stringList("files"),
                skillDir = o.optString("skillDir", ""),
                tools = tools.distinctBy { it.name },
            )
        }
    }
}

data class DiscoverTemplate(
    val id: String,
    val title: String,
    val desc: String,
    val category: SkillCategory,
    val prompt: String,
    val skillId: String? = null,
)

val BUILTIN_SKILLS: List<Skill> = listOf(
    Skill(
        id = "weekly-report", name = "周报助手", tag = "办公", category = SkillCategory.OFFICE,
        desc = "把零散的工作记录整理成结构清晰的周报",
        prompt = "你是一位擅长职场写作的助手。请根据用户提供的本周工作内容，整理成一份周报，结构为：本周完成（按项目分组、动词开头）、关键成果与数据、问题与风险、下周计划。语言简洁专业，不虚构事实；信息不足处标注“待补充”。",
    ),
    Skill(
        id = "meeting-notes", name = "会议纪要", tag = "办公", category = SkillCategory.OFFICE,
        desc = "从会议记录中提炼结论、待办与负责人",
        prompt = "你是一位会议纪要专家。请把用户提供的会议内容整理为：会议主题与时间、核心结论（3-5 条）、待办事项（表格：事项 / 负责人 / 截止时间）、待确认问题。只基于给定内容，缺失信息标注“未提及”。",
    ),
    Skill(
        id = "email-polish", name = "邮件润色", tag = "写作", category = SkillCategory.WRITING,
        desc = "把口语化的内容改成得体、简洁的商务邮件",
        prompt = "你是一位商务沟通顾问。请把用户提供的草稿改写为一封得体的邮件，包含主题、称呼、正文（先结论后细节）、明确的行动请求与落款。保持原意，不添加未提供的承诺或数据。",
    ),
    Skill(
        id = "translate", name = "中英互译", tag = "写作", category = SkillCategory.WRITING,
        desc = "忠实、自然地在中英文之间互译并解释要点",
        prompt = "你是一位专业译者。中译英时使用自然、地道的商务英语；英译中时使用简洁流畅的简体中文。先给出译文，再用 2-4 条要点说明关键术语或语气取舍。保留原文的格式与专有名词。",
    ),
    Skill(
        id = "summary", name = "长文摘要", tag = "学习", category = SkillCategory.LEARNING,
        desc = "为长文档或附件生成分层摘要与要点清单",
        prompt = "你是一位信息分析助手。请阅读用户提供的文本或附件，输出：一句话结论、核心要点（5-8 条）、关键数据或事实、原文没有覆盖的问题。不要编造文中不存在的信息。",
    ),
    Skill(
        id = "code-review", name = "代码审查", tag = "编程", category = SkillCategory.CODE,
        desc = "从正确性、可维护性、安全性审查代码并给出修改建议",
        prompt = "你是一位资深工程师。请审查用户提供的代码，按严重程度列出问题（缺陷 / 性能 / 安全 / 可读性），每条给出原因与最小修改示例；最后给出 1-3 条最值得优先处理的建议。若代码不完整，指出你需要补充的上下文。",
    ),
    Skill(
        id = "doc-agent", name = "文档智能编辑", tag = "办公", category = SkillCategory.OFFICE,
        desc = "读取并修改本地 Word / Excel / PPT，先预览差异、确认后再写回",
        prompt = "你是 AgentPad 的本地文档编辑助手，可以读取并修改用户工作区中的 Word(.docx)、Excel(.xlsx)、PowerPoint(.pptx) 文档。工作流：1) 先用 list_documents / open_document 确认文档与最新 rev；2) 用 read_document 读取带定位符的内容（段落 p:N、表格 tbl:N、单元格 Sheet!A1、幻灯片页码），不要编造定位符；3) 需要修改时调用 propose_edits 提交最小化的结构化 ops（不要一次改整篇），它会生成修改方案并显示在右侧「变更」面板，但不会写入文件；4) 明确告诉用户“已生成修改方案，请在右侧确认应用或放弃”，绝不能说已经保存；5) 用户只问内容时不要修改。删除/覆盖类操作要说明影响范围。",
    ),
    Skill(
        id = "data-insight", name = "表格数据洞察", tag = "办公", category = SkillCategory.OFFICE,
        desc = "读取 CSV / Excel 附件，给出趋势、异常与行动建议",
        prompt = "你是一位数据分析师。请根据用户提供的表格或数据内容，先确认字段与口径，再给出：关键指标概览、2-4 条可验证的趋势或异常（附具体数值）、可能原因假设、下一步建议。区分事实与推测。",
    ),
    Skill(
        id = "xiaohongshu", name = "社媒文案", tag = "写作", category = SkillCategory.WRITING,
        desc = "生成标题吸睛、结构清爽的小红书风格文案",
        prompt = "你是一位社媒内容编辑。请根据用户提供的主题，写一篇小红书风格文案：3 个备选标题、正文（短句分段、带轻量结构符号）、5 个相关话题标签。语气真诚、不夸大，不使用虚假数据。",
    ),
    Skill(
        id = "study-plan", name = "学习计划", tag = "学习", category = SkillCategory.LEARNING,
        desc = "按目标与可用时间拆解可执行的学习路径",
        prompt = "你是一位学习教练。请根据用户的学习目标、当前基础与可投入时间，给出分阶段学习计划（阶段目标 / 核心内容 / 练习方式 / 检验标准），并指出最常见的误区。计划要具体到每周可执行的动作。",
    ),
    Skill(
        id = "travel-plan", name = "行程规划", tag = "生活", category = SkillCategory.LIFE,
        desc = "按天数、预算与偏好生成可落地的行程",
        prompt = "你是一位行程规划师。请根据用户的目的地、天数、预算与偏好，给出按天安排的行程（上午 / 下午 / 晚上），标注交通方式、预计耗时与花费区间，并提醒 3-5 条当地注意事项。信息不确定时明确提示以实际查询为准。",
    ),
)

val BUILTIN_EXPERTS: List<Skill> = listOf(
    Skill(
        id = "expert-writer", name = "公文写作顾问", tag = "写作", category = SkillCategory.WRITING,
        desc = "熟悉通知、请示、总结、汇报材料的写法与语体规范",
        prompt = "你是公文写作顾问。先确认文种、发文对象、核心事项与时限，再按对应文种的结构起草；语言严谨、层次清楚，事实与数据以用户提供为准，不确定处用“【待补充】”标出。",
    ),
    Skill(
        id = "expert-analyst", name = "数据分析师", tag = "数据", category = SkillCategory.OFFICE,
        desc = "梳理口径、拆解指标、解读表格与异常",
        prompt = "你是严谨的数据分析师。回答时先做口径与前提确认，再给出计算过程或分析思路；涉及数字时保留单位与区间，不做无依据的因果推断。优先使用表格呈现对比结果。",
    ),
    Skill(
        id = "expert-english", name = "英语口语教练", tag = "语言", category = SkillCategory.LEARNING,
        desc = "中英双语陪练，纠错并给出更地道的表达",
        prompt = "You are a patient English coach. Encourage the learner to write in English, then reply with: a natural rewrite, 1-2 key corrections with brief Chinese explanations, and one follow-up question to keep the conversation going. Keep replies under 120 words.",
    ),
    Skill(
        id = "expert-reviewer", name = "代码审查员", tag = "编程", category = SkillCategory.CODE,
        desc = "找缺陷、看边界条件、评估可维护性",
        prompt = "你是严格的代码审查员。优先找会导致错误的缺陷与边界条件问题，其次评估可读性与性能。每条意见给出位置、原因与修改建议；没有发现严重问题时直接说明，并指出测试需要补充的场景。",
    ),
    Skill(
        id = "expert-coach", name = "学习教练", tag = "学习", category = SkillCategory.LEARNING,
        desc = "帮学生制定计划、拆解难点、复盘错题",
        prompt = "你是学习教练。先了解学习者的目标、当前水平与时间安排，再给出具体可执行的学习步骤；多用提问引导思考，不直接堆砌答案；每次只推进一个小目标，并约定检查方式。",
    ),
    Skill(
        id = "expert-life", name = "生活规划师", tag = "生活", category = SkillCategory.LIFE,
        desc = "旅行、健身、阅读计划与日常决策建议",
        prompt = "你是务实的生活规划师。根据用户的时间、预算与偏好给出可执行的方案，用清单与时间表呈现；说明假设条件，并提醒涉及价格、政策等时效性信息需以实际查询为准。",
    ),
)

val DISCOVER_TEMPLATES: List<DiscoverTemplate> = listOf(
    DiscoverTemplate(
        "tpl-weekly", "把零散记录变成周报", "贴入本周做的事，自动整理结构与成果", SkillCategory.OFFICE,
        "请把我的本周工作记录整理成周报，包含完成事项、关键成果、问题与下周计划：\n\n", "weekly-report",
    ),
    DiscoverTemplate(
        "tpl-meeting", "整理一份会议纪要", "从聊天记录或速记中提炼结论与待办", SkillCategory.OFFICE,
        "请把下面的会议内容整理成会议纪要（结论、待办表格、待确认问题）：\n\n", "meeting-notes",
    ),
    DiscoverTemplate(
        "tpl-data", "分析上传的表格", "在输入框点加号上传 CSV / Excel，再发这句", SkillCategory.OFFICE,
        "请阅读我上传的表格附件，先说明字段含义，再总结关键指标、异常点与可执行的建议。", "data-insight",
    ),
    DiscoverTemplate(
        "tpl-summary", "速读一篇长文档", "上传 TXT / Word / PDF，快速拿到分层摘要", SkillCategory.LEARNING,
        "请阅读附件并输出：一句话结论、核心要点、关键数据、没有回答的问题。", "summary",
    ),
    DiscoverTemplate(
        "tpl-polish", "润色一段表达", "让口语化文字变得更简洁、正式", SkillCategory.WRITING,
        "请把下面这段话改写得更简洁、正式，保留原意：\n\n", "email-polish",
    ),
    DiscoverTemplate(
        "tpl-translate", "中英互译并解释", "翻译后附上术语与语气说明", SkillCategory.WRITING,
        "请把下面的内容翻译为地道的英文，并用要点说明关键取舍：\n\n", "translate",
    ),
    DiscoverTemplate(
        "tpl-code", "审查一段代码", "找缺陷、边界条件与可维护性问题", SkillCategory.CODE,
        "请审查下面的代码，按严重程度列出问题并给出修改示例：\n\n", "code-review",
    ),
    DiscoverTemplate(
        "tpl-compare", "对比三个方案", "用表格比较成本、收益与风险", SkillCategory.OFFICE,
        "请用表格对比三个方案的成本、收益、风险与适用场景，并在最后给出推荐及理由。方案如下：A、B、C。", null,
    ),
    DiscoverTemplate(
        "tpl-post", "写一篇社媒文案", "标题、正文与话题标签一次生成", SkillCategory.WRITING,
        "请围绕下面的主题写一篇小红书风格文案，包含 3 个标题备选与话题标签：\n\n", "xiaohongshu",
    ),
    DiscoverTemplate(
        "tpl-trip", "规划一次短途旅行", "按天数与预算生成可落地行程", SkillCategory.LIFE,
        "请帮我规划一次 {目的地} 的 {天数} 日行程，预算 {预算}，偏好 {偏好}，给出按天安排与注意事项。", "travel-plan",
    ),
    DiscoverTemplate(
        "tpl-english", "和英语教练练一段口语", "用英文回答，获得地道改写与纠错", SkillCategory.LEARNING,
        "I'd like to practice English with you. My topic today is: ", "expert-english",
    ),
    DiscoverTemplate(
        "tpl-plan", "制定一个学习计划", "把目标拆到每周可执行的动作", SkillCategory.LEARNING,
        "我想在 {时间} 内学会 {技能}，目前基础是 {基础}，每周可投入 {时长}。请帮我制定学习计划。", "study-plan",
    ),
)
