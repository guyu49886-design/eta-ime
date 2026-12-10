package com.eta.ime.ai

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * 一条 AI 提示词。
 *
 * @param id       稳定标识；内置条目的 id 与 [AiAction] 的 id 一致，方便直接派发同一套动作。
 * @param name     展示名（网格卡片、列表标题）。
 * @param template 指令模板，里的 {text} 会被替换成输入框原文。
 * @param enabled  是否启用；内置条目被停用后仍然存在，只是从快捷入口里消失。
 * @param builtin  是否内置；内置 6 条硬编码，不可删、不可编辑，只能停用。
 */
data class Prompt(
    val id: String,
    val name: String,
    val template: String,
    val enabled: Boolean = true,
    val builtin: Boolean = false,
)

/**
 * 提示词仓库：内置 6 条 + 用户自定义若干条。
 *
 * 存储口径：
 *  - 自定义条目整体写成 JSON 数组存进 SharedPreferences 的 `custom_prompts`，
 *    每条字段为 id / name / template / enabled / order（order 即写盘时的下标）。
 *  - 内置条目的模板硬编码在 [builtinTemplates] 里，永不落盘；只把「被停用的内置 id 列表」
 *    另存到 `builtin_disabled`，这样升级版本改文案时不会覆盖用户数据，也不会把停用状态丢掉。
 *
 * 排序口径：内置在前（固定顺序），自定义在后（按 JSON 里的 order）；调序只作用于自定义条目。
 */
class PromptStore(ctx: Context) {

    /** 复用 Prefs 同一个 SharedPreferences 文件，键名单独占，互不干扰。 */
    private val sp: SharedPreferences =
        ctx.applicationContext.getSharedPreferences("eta_ime", Context.MODE_PRIVATE)

    /**
     * 内置 6 条：顺序即展示顺序。
     * id 取 [AiAction] 的 id、名称取 [AiAction.label]，避免动作栏与提示词库出现两套口径；
     * 模板用本文件里更短更明确的这一版（输入法场景不需要动作栏那版的长前缀说明）。
     */
    private val builtinTemplates: List<Pair<String, String>> = listOf(
        "polish" to "把下面的文字润色得更通顺自然，保持原意和语气，只输出结果：\n{text}",
        "shorten" to "把下面的文字压缩到原来一半以内，保留全部关键信息，只输出结果：\n{text}",
        "translate" to "把下面的文字翻译成地道的英文；若原文是英文则译成中文。只输出译文：\n{text}",
        "continue" to "接着下面这段文字自然续写 2 到 3 句，风格保持一致，只输出续写部分：\n{text}",
        "formal" to "把下面的文字改写成正式、得体的书面表达，只输出结果：\n{text}",
        "explain" to "用三句话解释下面内容的意思，通俗易懂，只输出解释：\n{text}",
    )

    /** 内置条目的静态骨架；enabled 在 [all] 里按停用名单实时叠加。 */
    private val builtins: List<Prompt> = builtinTemplates.map { (id, tpl) ->
        val action = AiAction.byId(id)
        Prompt(
            id = id,
            name = action?.label ?: id,
            template = tpl,
            enabled = true,
            builtin = true,
        )
    }

    // ---------------- 读 ----------------

    /** 内置 6 条 + 自定义，按展示顺序返回（含已停用的条目）。 */
    fun all(): List<Prompt> {
        val off = disabledBuiltinIds()
        val head = builtins.map { if (it.id in off) it.copy(enabled = false) else it }
        return head + loadCustom()
    }

    /** 只返回启用的条目，顺序同上。 */
    fun enabled(): List<Prompt> = all().filter { it.enabled }

    /** 按 id 找一条（含内置）。 */
    fun byId(id: String): Prompt? = all().firstOrNull { it.id == id }

    /** 内置条目对应的动作；自定义条目返回 null，调用方按 template 自己拼。 */
    fun actionOf(p: Prompt): AiAction? = if (p.builtin) AiAction.byId(p.id) else null

    // ---------------- 写 ----------------

    /** 新增一条自定义提示词，排在自定义区末尾并立即落盘。 */
    fun add(name: String, template: String): Prompt {
        val list = loadCustom().toMutableList()
        val p = Prompt(
            id = newId(list),
            name = name.trim().ifBlank { "未命名" },
            template = template,
            enabled = true,
            builtin = false,
        )
        list.add(p)
        saveCustom(list)
        return p
    }

    /** 改名 / 改模板；内置条目硬编码，这里静默忽略。 */
    fun update(id: String, name: String, template: String) {
        val list = loadCustom().toMutableList()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        val old = list[i]
        list[i] = old.copy(
            name = name.trim().ifBlank { old.name },
            template = template,
        )
        saveCustom(list)
    }

    /** 删除自定义条目；内置不可删，这里静默忽略。 */
    fun remove(id: String) {
        val list = loadCustom().toMutableList()
        if (!list.removeAll { it.id == id }) return
        saveCustom(list)
    }

    /** 启用 / 停用；内置走停用名单，自定义改 JSON 里的 enabled。 */
    fun toggle(id: String, on: Boolean) {
        if (builtins.any { it.id == id }) {
            val off = disabledBuiltinIds().toMutableSet()
            if (on) off.remove(id) else off.add(id)
            sp.edit().putString(KEY_BUILTIN_OFF, off.joinToString(",")).apply()
            return
        }
        val list = loadCustom().toMutableList()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        list[i] = list[i].copy(enabled = on)
        saveCustom(list)
    }

    /** 调序：只对自定义条目生效，delta 为 ±1 表示与相邻条目换位；内置顺序固定。 */
    fun move(id: String, delta: Int) {
        if (delta == 0) return
        val list = loadCustom().toMutableList()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        val j = (i + delta).coerceIn(0, list.size - 1)
        if (i == j) return
        val p = list.removeAt(i)
        list.add(j, p)
        saveCustom(list)
    }

    /** 恢复出厂：清空自定义条目 + 取消全部内置停用，等于只剩内置 6 条且都启用。 */
    fun reset() {
        sp.edit().remove(KEY_CUSTOM).remove(KEY_BUILTIN_OFF).apply()
    }

    // ---------------- 渲染 ----------------

    /** 把模板里的 {text} 换成输入内容；模板里没有占位符时原样返回模板。 */
    fun render(p: Prompt, input: String): String = p.template.replace("{text}", input)

    // ---------------- 内部 ----------------

    /** 读自定义条目；脏数据（非法 JSON、缺 id）直接跳过，不让整库不可用。 */
    private fun loadCustom(): List<Prompt> {
        val raw = sp.getString(KEY_CUSTOM, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val rows = ArrayList<Pair<Int, Prompt>>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                if (id.isBlank()) continue
                rows.add(
                    o.optInt("order", i) to Prompt(
                        id = id,
                        name = o.optString("name", "未命名"),
                        template = o.optString("template", ""),
                        enabled = o.optBoolean("enabled", true),
                        builtin = false,
                    )
                )
            }
            rows.sortedBy { it.first }.map { it.second }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** 写自定义条目，order 按当前下标重排，保证顺序稳定。 */
    private fun saveCustom(list: List<Prompt>) {
        val arr = JSONArray()
        list.forEachIndexed { i, p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("template", p.template)
                    put("enabled", p.enabled)
                    put("order", i)
                }
            )
        }
        sp.edit().putString(KEY_CUSTOM, arr.toString()).apply()
    }

    /** 内置停用名单，逗号分隔的 id。 */
    private fun disabledBuiltinIds(): Set<String> =
        (sp.getString(KEY_BUILTIN_OFF, "") ?: "")
            .split(',')
            .filter { it.isNotBlank() }
            .toSet()

    /** 生成不与现有条目冲突的 id：p + 36 进制时间戳，极端情况下加序号。 */
    private fun newId(existing: List<Prompt>): String {
        val base = "p" + System.currentTimeMillis().toString(36)
        var id = base
        var n = 1
        while (existing.any { it.id == id }) {
            id = base + "_" + n
            n++
        }
        return id
    }

    private companion object {
        const val KEY_CUSTOM = "custom_prompts"
        const val KEY_BUILTIN_OFF = "builtin_disabled"
    }
}
