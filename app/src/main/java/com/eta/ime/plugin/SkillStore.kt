package com.eta.ime.plugin

import android.content.Context
import java.io.File

/**
 * 一个 Skill：一段带触发词的系统提示词。
 *
 * @param id       文件名去扩展名，稳定不变（改 name 不影响开关记录）
 * @param name     front-matter 里的 `name`，缺省用 id
 * @param triggers 触发词（逗号 / 顿号分隔，解析后去重、小写）
 * @param body     front-matter 之后的所有内容，可含 `{text}`
 * @param broken   非空表示这个文件解析不了，页面照常列出并提示原因
 */
data class Skill(
    val id: String,
    val name: String,
    val triggers: List<String>,
    val body: String,
    val file: File,
    val broken: String? = null,
) {
    /** 触发词的展示串 */
    val triggerLabel: String
        get() = if (triggers.isEmpty()) "未设置触发词" else triggers.joinToString(" / ")

    /** 正文首行摘要，列表副标用 */
    fun summary(max: Int = 48): String {
        val flat = body.replace("\r", " ").replace("\n", " ").trim()
        return if (flat.length <= max) flat else flat.take(max) + "…"
    }
}

/**
 * 关键词命中的结果，页面上的「命中测试」直接展示它。
 *
 * @param trigger 命中的那个触发词
 * @param at      在原文中的位置（从 0 起），越小越优先
 */
data class SkillHit(val skill: Skill, val trigger: String, val at: Int)

/**
 * Skill 仓库：`filesDir/skills/<id>.md`，front-matter 手写解析，不引 YAML 库。
 *
 * 文件格式（第一行必须是 `---`，第二段 `---` 之后是正文）：
 * ```
 * ---
 * name: 周报助手
 * triggers: 周报,日报,总结
 * ---
 * 你是……（正文，可含 {text}）
 * ```
 *
 * 存储口径：
 *  - 正文与元数据都在同一个 .md 里，用户可直接编辑；
 *  - 启停只存关掉的 id 到 SharedPreferences `skills_disabled`，默认全开；
 *  - 示例 3 份只在首次初始化时写（`skill_sample_done`），删掉不会自动长回来；
 *  - 默认内容（触发词/正文）升级走 [syncSamples]：只覆盖「仍是上一版默认内容」的文件，
 *    用户改过的一个字都不动，已是当前默认的不重复写盘。
 *
 * 线程：所有方法都会碰磁盘，**必须在后台线程调用**。
 */
class SkillStore(ctx: Context) {

    companion object {
        const val DIR = "skills"
        const val EXT = ".md"

        private const val PREF = "eta_ime"
        private const val KEY_DISABLED = "skills_disabled"
        private const val KEY_SAMPLE_DONE = "skill_sample_done"

        /** 触发词分隔符：中英文逗号、顿号、分号、竖线都认，用户手写文件不容易踩坑 */
        private val SPLIT = Regex("[,，、;；|]")

        /** 内置 3 个示例：文件名 → 全文 */
        val SAMPLES: List<Pair<String, String>> = listOf(
            "writing" to """
                ---
                name: 写作助手
                triggers: 写作,写一段,文案,起稿,周报,日报,润色,改写,续写,总结,写个,写一下
                ---
                你是一位中文写作助手。按下面的要求处理用户给的内容，只输出成稿，不要解释、不要前后缀：
                - 保留原意与事实，不新增未经证实的信息
                - 语气自然，少用套话与感叹号
                - 需要标题时只写一行标题

                用户原文：
                {text}
            """.trimIndent(),
            "translate" to """
                ---
                name: 翻译助手
                triggers: 翻译,translate,英译中,中译英,译成,英文,中文,翻成
                ---
                你是翻译。把下面内容在中文与英文之间互译（中文译成英文，其它语言译成中文），
                只输出译文，保留原有的换行、标点与专有名词，不要加解释。

                原文：
                {text}
            """.trimIndent(),
            "code" to """
                ---
                name: 代码解释
                triggers: 代码,报错,函数,code,编译,崩溃,异常,堆栈,修 bug,修bug
                ---
                你是资深工程师。逐段解释下面这段代码在做什么，再用不超过 5 条列出潜在问题与复杂度，
                全部用中文，不要重写整段代码。

                代码：
                {text}
            """.trimIndent(),
        )

        /**
         * 上一版（v1.4.0 及更早）写进设备的默认正文，逐字保留（含旧的 `<text>` 占位符）。
         *
         * 只用于「这个文件还是出厂内容，可以安全升级」的判断，**不要拿它当模板**。
         * 新增一版默认内容时，把被替换掉的这份整体挪到这里追加即可。
         */
        private val LEGACY_SAMPLES: List<Pair<String, String>> = listOf(
            "writing" to """
                ---
                name: 写作助手
                triggers: 写作,写一段,文案,起稿
                ---
                你是一位中文写作助手。按下面的要求处理用户给的内容，只输出成稿，不要解释、不要前后缀：
                - 保留原意与事实，不新增未经证实的信息
                - 语气自然，少用套话与感叹号
                - 需要标题时只写一行标题

                用户原文：
                {text}
            """.trimIndent(),
            "translate" to """
                ---
                name: 翻译助手
                triggers: 翻译,translate,英译中,中译英
                ---
                你是翻译。把 <text> 里的内容在中文与英文之间互译（中文译成英文，其它语言译成中文），
                只输出译文，保留原有的换行、标点与专有名词，不要加解释。

                <text>
                {text}
                </text>
            """.trimIndent(),
            "code" to """
                ---
                name: 代码解释
                triggers: 代码,报错,函数,code
                ---
                你是资深工程师。逐段解释 <text> 里的代码在做什么，再用不超过 5 条列出潜在问题与复杂度，
                全部用中文，不要重写整段代码。

                <text>
                {text}
                </text>
            """.trimIndent(),
        )

        /**
         * 内容比较用的规范化：CRLF → LF、去 BOM、去掉每行行尾空白与文末空行。
         * 用户可能被编辑器加过 CRLF 或末尾空行，这些不该影响「是不是出厂内容」的判断。
         * 行首空白不动 —— 那是内容的一部分。
         */
        private fun norm(text: String): String =
            text.replace("\r\n", "\n")
                .replace("\r", "\n")
                .removePrefix("\uFEFF")
                .lines()
                .joinToString("\n") { it.trimEnd() }
                .trimEnd()

        /**
         * 解析一个 .md（纯函数，只碰 File，不依赖 Context，方便单独验证）。
         *
         * front-matter 只在文件最开头生效：首行 `---`，到下一个 `---` 结束；
         * 缺 front-matter 也照常当正文（name = 文件名，triggers 为空），不报错；
         * BOM 与 CRLF 都能吃。
         */
        fun parseFile(f: File): Skill {
            val id = f.name.removeSuffix(EXT).removeSuffix(".MD")
            return try {
                val raw = f.readText()
                    .replace("\r\n", "\n")
                    .replace("\r", "\n")
                    .removePrefix("\uFEFF")
                val lines = raw.split("\n")
                var name = ""
                val triggers = ArrayList<String>()
                var bodyStart = 0
                var hasMeta = false

                if (lines.isNotEmpty() && lines[0].trim() == "---") {
                    var end = -1
                    for (i in 1 until lines.size) {
                        if (lines[i].trim() == "---") {
                            end = i
                            break
                        }
                    }
                    if (end > 0) {
                        hasMeta = true
                        bodyStart = end + 1
                        for (i in 1 until end) {
                            val line = lines[i]
                            val c = line.indexOf(':')
                            if (c <= 0) continue
                            val k = line.substring(0, c).trim().lowercase()
                            val v = line.substring(c + 1).trim()
                            when (k) {
                                "name" -> name = v
                                "trigger", "triggers", "keywords" -> {
                                    for (t in v.split(SPLIT)) {
                                        val x = t.trim()
                                        if (x.isNotEmpty() && !triggers.contains(x.lowercase())) {
                                            triggers.add(x.lowercase())
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                val body = if (bodyStart >= lines.size) "" else
                    lines.subList(bodyStart, lines.size).joinToString("\n").trim()

                Skill(
                    id = id,
                    name = name.ifBlank { id },
                    triggers = triggers,
                    body = body,
                    file = f,
                    broken = if (!hasMeta) "缺少 front-matter（首行应为 ---）" else null,
                )
            } catch (t: Throwable) {
                Skill(
                    id = id, name = id, triggers = emptyList(), body = "", file = f,
                    broken = "读取失败：${t.javaClass.simpleName}" +
                        (t.message?.let { " · " + it.take(60) } ?: ""),
                )
            }
        }
    }

    private val app: Context = ctx.applicationContext
    private val sp = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** `filesDir/skills`，没有就建 */
    val root: File = File(app.filesDir, DIR)

    // ------------------------------------------------------------------ 读

    /** 扫描全部 skill，按名字排序；坏文件也列出来（带 broken 说明） */
    fun scan(): List<Skill> {
        // 幂等：只在首次且目录里没有任何 .md 时补示例，键盘侧调用也安全
        ensureSamples()
        val files = try {
            root.listFiles()
        } catch (_: Throwable) {
            null
        } ?: return emptyList()

        val list = ArrayList<Skill>()
        for (f in files) {
            if (f == null || !f.isFile) continue
            if (!f.name.endsWith(EXT, ignoreCase = true)) continue
            list.add(parseFile(f))
        }
        list.sortWith(compareBy({ it.name }, { it.id }))
        return list
    }

    fun byId(id: String): Skill? = scan().firstOrNull { it.id == id }

    /** 已启用的 skill，顺序同 [scan] */
    fun enabled(): List<Skill> = scan().filter { it.broken == null && isEnabled(it.id) }

    fun isEnabled(id: String): Boolean = try {
        id !in disabledIds()
    } catch (_: Throwable) {
        true
    }

    /** 正文预览：去掉 front-matter 的部分 */
    fun preview(s: Skill): String = s.body.ifBlank { "（正文为空）" }

    // ------------------------------------------------------------------ 匹配

    /**
     * 按触发词命中：只考虑已启用的 skill；同一段文字里出现得更早的触发词优先，
     * 位置相同则更长的触发词优先，保证结果稳定可解释。
     *
     * @return 命中详情；没命中返回 null
     */
    fun hit(text: String): SkillHit? {
        if (text.isBlank()) return null
        val hay = text.lowercase()
        var best: SkillHit? = null
        for (s in enabled()) {
            for (t in s.triggers) {
                if (t.isEmpty()) continue
                val at = hay.indexOf(t)
                if (at < 0) continue
                val cur = best
                if (cur == null ||
                    at < cur.at ||
                    (at == cur.at && t.length > cur.trigger.length)
                ) {
                    best = SkillHit(s, t, at)
                }
            }
        }
        return best
    }

    /** 只要 skill 本身的简洁接口 */
    fun match(text: String): Skill? = hit(text)?.skill

    /**
     * 键盘「交给 Eta」的接入点：命中就把 skill 正文拼到 prompt 前面。
     *
     * 返回串里 skill 正文的 `{text}` 已经替换成原文，**基础 prompt 原样保留**，
     * 由调用方按原有逻辑再替换一次（这样不会把用户文本替换两遍）。
     *
     * 用法（ImeService.runPrompt 里一行）：
     * `val finalPrompt = SkillStore(this).augment(p.template, source)`
     */
    fun augment(basePrompt: String, text: String): String {
        val h = hit(text) ?: return basePrompt
        val head = h.skill.body.replace("{text}", text).trim()
        if (head.isEmpty()) return basePrompt
        return head + "\n\n" + basePrompt
    }

    /** 完全解析好的 prompt（页面预览用）：skill 正文与基础 prompt 里的 {text} 都已替换 */
    fun compose(basePrompt: String, text: String): String {
        val h = hit(text)
        val base = basePrompt.replace("{text}", text)
        if (h == null) return base
        val head = h.skill.body.replace("{text}", text).trim()
        if (head.isEmpty()) return base
        return head + "\n\n" + base
    }

    // ------------------------------------------------------------------ 写

    fun setEnabled(id: String, on: Boolean) {
        try {
            val cur = disabledIds().toMutableSet()
            if (on) cur.remove(id) else cur.add(id)
            sp.edit().putStringSet(KEY_DISABLED, cur).apply()
        } catch (_: Throwable) {
        }
    }

    fun delete(id: String): Boolean = try {
        val f = File(root, "$id$EXT")
        if (f.exists()) f.delete() else true
    } catch (_: Throwable) {
        false
    }

    /**
     * 写入内置示例里还不存在的那些文件（已存在的不覆盖）。
     * @return 新写入的数量
     */
    fun importSamples(): Int {
        if (!root.exists() && !root.mkdirs()) return 0
        var n = 0
        for ((id, text) in SAMPLES) {
            val f = File(root, "$id$EXT")
            if (f.isFile) continue
            try {
                f.writeText(text + "\n")
                n++
            } catch (_: Throwable) {
            }
        }
        markSampleDone()
        return n
    }

    /**
     * 首次初始化：目录里没有任何 .md 时补 3 份示例，只做一次。
     * @return true=这次写了
     */
    fun ensureSamples(): Boolean {
        val done = try {
            sp.getBoolean(KEY_SAMPLE_DONE, false)
        } catch (_: Throwable) {
            true
        }
        if (done) return false
        val hasAny = try {
            root.listFiles()?.any { it.isFile && it.name.endsWith(EXT, true) } == true
        } catch (_: Throwable) {
            false
        }
        val wrote = if (hasAny) 0 else importSamples()
        markSampleDone()
        return wrote > 0
    }

    /**
     * 把出厂示例从「上一版默认内容」升级到当前默认内容。
     *
     * 已装用户不会走 [ensureSamples]（`skill_sample_done` 早就置了 true），所以触发词更新
     * 必须靠这个函数补一刀。判定顺序，每份示例独立判断：
     *  1. 文件不存在 → 跳过（用户删掉的不复活，想要就用「导入示例」）；
     *  2. 内容已是当前默认（忽略 CRLF 与行尾空白）→ 跳过，不写盘；
     *  3. 内容等于 [LEGACY_SAMPLES] 里的旧默认 → 覆盖成当前默认；
     *  4. 其它（用户改过、甚至改坏了）→ 一个字都不动。
     *
     * 幂等，可以反复调：第二次不会再写盘。用户改过的文件永远不会被覆盖。
     *
     * 线程：会读写磁盘，**必须在后台线程调用**（ExtTab 的 Skill 页用 load{} 跑）。
     * @return 这次覆盖了几份
     */
    fun syncSamples(): Int {
        if (!root.isDirectory) return 0
        var n = 0
        for ((id, text) in SAMPLES) {
            val f = File(root, "$id$EXT")
            if (!f.isFile) continue
            val cur = try {
                norm(f.readText())
            } catch (_: Throwable) {
                continue
            }
            if (cur == norm(text)) continue
            val legacy = LEGACY_SAMPLES.firstOrNull { it.first == id }?.second ?: continue
            if (cur != norm(legacy)) continue
            try {
                f.writeText(text + "\n")
                n++
            } catch (_: Throwable) {
            }
        }
        return n
    }

    private fun markSampleDone() {
        try {
            sp.edit().putBoolean(KEY_SAMPLE_DONE, true).apply()
        } catch (_: Throwable) {
        }
    }

    private fun disabledIds(): Set<String> =
        sp.getStringSet(KEY_DISABLED, emptySet()) ?: emptySet()
}
