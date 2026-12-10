package com.eta.ime.plugin

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 一个插件动作。
 *
 * @param id      动作稳定标识（插件内唯一，用作开关的键）
 * @param name    展示名
 * @param type    [TYPE_PROMPT] 送进 AI 面板 / [TYPE_TEXT] 直接上屏 / [TYPE_URL] 打开链接
 * @param payload 模板字符串：prompt 里 `{text}` 会被原文替换；text 原样上屏；url 是链接
 */
data class PluginAction(
    val id: String,
    val name: String,
    val type: String,
    val payload: String,
) {
    /** 认识的三类；不认识的类型仍然展示，但调用方不该执行 */
    val known: Boolean get() = type == TYPE_PROMPT || type == TYPE_TEXT || type == TYPE_URL

    /** 类型的中文口径，列表里当副标用 */
    val typeLabel: String
        get() = when (type) {
            TYPE_PROMPT -> "提示词"
            TYPE_TEXT -> "上屏"
            TYPE_URL -> "链接"
            else -> if (type.isBlank()) "未声明类型" else "未知类型：$type"
        }

    /** 一行摘要：换行折平 + 截断，避免卡片被长 payload 撑高 */
    fun summary(max: Int = 60): String {
        val flat = payload.replace("\r", " ").replace("\n", " ").trim()
        return if (flat.length <= max) flat else flat.take(max) + "…"
    }

    companion object {
        const val TYPE_PROMPT = "prompt"
        const val TYPE_TEXT = "text"
        const val TYPE_URL = "url"
    }
}

/**
 * 一个插件。目录口径：`filesDir/plugins/<目录名>/plugin.json`，目录名即插件 id。
 *
 * @param broken 非空表示这个目录读不出来（JSON 坏了 / 缺字段），此时 [actions] 为空，
 *               页面照常展示这一条并提示原因，不做静默丢弃——用户要能看见坏在哪个目录。
 */
data class Plugin(
    val id: String,
    val name: String,
    val version: String,
    val desc: String,
    val actions: List<PluginAction>,
    val dir: File,
    val broken: String? = null,
)

/**
 * 插件仓库：只读写本机文件，不联网、不装任何东西。
 *
 * 存储口径：
 *  - 插件本体：`filesDir/plugins/<id>/plugin.json`，schema 见 [SAMPLE_JSON]；
 *  - 启停：SharedPreferences `eta_ime` 里的 `plugins_enabled`（StringSet，已启用的 id）；
 *    首次见到某个 id 时默认启用并写进集合，所以新导入的插件不用手动开；
 *  - 动作级启停：同一个 SharedPreferences 里的 `plugin_actions_off`（StringSet，键 `插件id/动作id`，只存关掉的）；
 *  - 示例插件只在首次初始化时写一次（`plugin_sample_done`），删掉后不会自己长回来。
 *
 * 线程：所有方法都会碰磁盘，**必须在后台线程调用**；结果回主线程再动 View。
 * 任何异常都吞成返回值（broken 字段 / false / 中文错误串），不抛给输入法主流程。
 */
class PluginStore(ctx: Context) {

    companion object {
        const val DIR = "plugins"
        const val MANIFEST = "plugin.json"

        private const val PREF = "eta_ime"
        private const val KEY_ENABLED = "plugins_enabled"
        private const val KEY_KNOWN = "plugins_known"
        private const val KEY_ACTIONS_OFF = "plugin_actions_off"
        private const val KEY_SAMPLE_DONE = "plugin_sample_done"

        const val SAMPLE_ID = "daily"

        /** 示例插件原文；导入时按这个结构落盘，用户可改可删 */
        val SAMPLE_JSON: String = JSONObject()
            .put("id", SAMPLE_ID)
            .put("name", "日报")
            .put("version", "1.0")
            .put("desc", "把选中的文字整理成日报，或直接跳去 Eta")
            .put(
                "actions", JSONArray()
                    .put(
                        JSONObject()
                            .put("id", "sum")
                            .put("name", "生成日报")
                            .put("type", "prompt")
                            .put("payload", "把下面内容整理成日报：{text}")
                    )
                    .put(
                        JSONObject()
                            .put("id", "open")
                            .put("name", "打开 Eta")
                            .put("type", "url")
                            .put("payload", "eta://chat")
                    )
                    .put(
                        JSONObject()
                            .put("id", "sign")
                            .put("name", "插入署名")
                            .put("type", "text")
                            .put("payload", "—— 来自 Eta 输入法")
                    )
            )
            .toString(2)

        /** payload 里唯一会被替换的占位符 */
        fun fill(template: String, text: String): String = template.replace("{text}", text)
    }

    private val app: Context = ctx.applicationContext
    private val sp = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** `filesDir/plugins`，没有就建 */
    val root: File = File(app.filesDir, DIR)

    // ------------------------------------------------------------------ 读

    /**
     * 扫描全部插件，按目录名排序（稳定，界面上不会跳）。
     * 目录不存在视为「还没装过插件」，返回空表而不是报错。
     */
    fun scan(): List<Plugin> {
        // 幂等：只有「从没初始化过且目录为空」时才会写示例，键盘直接调也安全
        ensureSample()
        val list = ArrayList<Plugin>()
        val dirs = try {
            root.listFiles()
        } catch (_: Throwable) {
            null
        } ?: return emptyList()

        for (d in dirs) {
            if (d == null || !d.isDirectory) continue
            list.add(readOne(d))
        }
        list.sortWith(compareBy({ it.name }, { it.id }))
        return list
    }

    /** 按 id（= 目录名）取一个 */
    fun byId(id: String): Plugin? = scan().firstOrNull { it.id == id }

    /** 读一个插件目录，永不抛 */
    private fun readOne(d: File): Plugin {
        val id = d.name
        val manifest = File(d, MANIFEST)
        if (!manifest.isFile) {
            return Plugin(id, id, "", "", emptyList(), d, "缺少 $MANIFEST")
        }
        return try {
            val o = JSONObject(manifest.readText())
            val acts = ArrayList<PluginAction>()
            val arr = o.optJSONArray("actions")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    val aid = a.optString("id", "").trim().ifBlank { "action$i" }
                    acts.add(
                        PluginAction(
                            id = aid,
                            name = a.optString("name", "").trim().ifBlank { aid },
                            type = a.optString("type", "").trim().lowercase(),
                            payload = a.optString("payload", ""),
                        )
                    )
                }
            }
            Plugin(
                id = id,
                name = o.optString("name", "").trim().ifBlank { id },
                version = o.optString("version", "").trim(),
                desc = o.optString("desc", "").trim(),
                actions = acts,
                dir = d,
                broken = null,
            )
        } catch (t: Throwable) {
            Plugin(id, id, "", "", emptyList(), d, "插件配置读不出来：${reason(t)}")
        }
    }

    /** 已启用的插件（顺序同 [scan]） */
    fun enabled(): List<Plugin> = scan().filter { isEnabled(it) }

    fun isEnabled(p: Plugin): Boolean = isEnabled(p.id)

    /** 见过但不在集合里的（新导入 / 刚写进来的示例）按启用算，删过的不受影响 */
    fun isEnabled(id: String): Boolean = try {
        id in enabledIds() || id !in knownIds()
    } catch (_: Throwable) {
        true
    }

    /** 动作是否启用（默认启用，只记录关掉的） */
    fun isActionEnabled(pluginId: String, actionId: String): Boolean = try {
        actionKey(pluginId, actionId) !in actionsOff()
    } catch (_: Throwable) {
        true
    }

    /** 插件里实际可执行的动作：插件停用 → 空；否则去掉单独关掉的和类型不认识的 */
    fun runnableActions(p: Plugin): List<PluginAction> {
        if (!isEnabled(p) || p.broken != null) return emptyList()
        return p.actions.filter { it.known && isActionEnabled(p.id, it.id) }
    }

    /** 按 actionId 取动作（不看开关，编辑 / 详情页用） */
    fun actionOf(p: Plugin, actionId: String): PluginAction? =
        p.actions.firstOrNull { it.id == actionId }

    // ------------------------------------------------------------------ 写

    /** 启用 / 停用整个插件；只动 `plugins_enabled` 集合 */
    fun setEnabled(id: String, on: Boolean) {
        try {
            val cur = enabledIds().toMutableSet()
            val known = knownIds().toMutableSet()
            known.add(id)
            if (on) cur.add(id) else cur.remove(id)
            sp.edit()
                .putStringSet(KEY_ENABLED, cur)
                .putStringSet(KEY_KNOWN, known)
                .apply()
        } catch (_: Throwable) {
            // 写 sp 失败只影响这次开关，下次进页面按默认值展示，不崩
        }
    }

    /** 单独开关一个动作 */
    fun setActionEnabled(pluginId: String, actionId: String, on: Boolean) {
        try {
            val cur = actionsOff().toMutableSet()
            val k = actionKey(pluginId, actionId)
            if (on) cur.remove(k) else cur.add(k)
            sp.edit().putStringSet(KEY_ACTIONS_OFF, cur).apply()
        } catch (_: Throwable) {
        }
    }

    /** 删除插件目录（连带动作开关记录） */
    fun delete(id: String): Boolean {
        val ok = try {
            val d = File(root, id)
            if (d.exists()) d.deleteRecursively() else true
        } catch (_: Throwable) {
            false
        }
        if (ok) {
            try {
                val cur = enabledIds().toMutableSet()
                cur.remove(id)
                val known = knownIds().toMutableSet()
                known.remove(id)
                val off = actionsOff().toMutableSet()
                val it = off.iterator()
                while (it.hasNext()) if (it.next().startsWith("$id/")) it.remove()
                sp.edit()
                    .putStringSet(KEY_ENABLED, cur)
                    .putStringSet(KEY_KNOWN, known)
                    .putStringSet(KEY_ACTIONS_OFF, off)
                    .apply()
            } catch (_: Throwable) {
            }
        }
        return ok
    }

    /**
     * 写入内置示例插件。
     * @return true=新写入；false=已经存在（不覆盖用户改过的版本）
     */
    fun importSample(): Boolean {
        val d = File(root, SAMPLE_ID)
        if (File(d, MANIFEST).isFile) return false
        return try {
            if (!d.exists() && !d.mkdirs()) return false
            File(d, MANIFEST).writeText(SAMPLE_JSON)
            markSampleDone()
            setEnabled(SAMPLE_ID, true)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * 首次初始化：目录里没有任何插件时补一份示例。
     * 只在第一次调用时真正写盘（`plugin_sample_done`），用户删掉后不再自动长回来。
     * @return true=这次写了示例
     */
    fun ensureSample(): Boolean {
        val done = try {
            sp.getBoolean(KEY_SAMPLE_DONE, false)
        } catch (_: Throwable) {
            true
        }
        if (done) return false
        val hasAny = try {
            root.listFiles()?.any { it.isDirectory && it.listFiles()?.isNotEmpty() == true } == true
        } catch (_: Throwable) {
            false
        }
        val wrote = if (hasAny) false else importSample()
        markSampleDone()
        return wrote
    }

    private fun markSampleDone() {
        try {
            sp.edit().putBoolean(KEY_SAMPLE_DONE, true).apply()
        } catch (_: Throwable) {
        }
    }

    /** 把「见过但集合里没有」的插件补进启用集合，避免新插件默认是关的 */
    fun reconcile(plugins: List<Plugin>) {
        try {
            val known = knownIds().toMutableSet()
            val cur = enabledIds().toMutableSet()
            var changed = false
            for (p in plugins) {
                if (p.id !in known) {
                    known.add(p.id)
                    cur.add(p.id)
                    changed = true
                }
            }
            if (changed) {
                sp.edit()
                    .putStringSet(KEY_KNOWN, known)
                    .putStringSet(KEY_ENABLED, cur)
                    .apply()
            }
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------------ 执行语义

    /**
     * prompt 类动作的最终文本：把 payload 里的 `{text}` 换成原文。
     * 调用方拿到后交给 EtaPanel（`onAction`），由输入法负责发请求。
     */
    fun buildPrompt(a: PluginAction, text: String): String = fill(a.payload, text)

    /** text 类动作要上屏的固定文本（`{text}` 不替换，语义就是「固定」） */
    fun fixedText(a: PluginAction): String = a.payload

    /**
     * url 类动作：真正走一次 ACTION_VIEW。
     * @return null=已打开；非空=中文错误原因（没有应用能处理、链接非法等），调用方可直接 toast
     */
    fun openUrl(context: Context, url: String): String? {
        val u = url.trim()
        if (u.isEmpty()) return "链接为空，无法打开"
        return try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(u))
            // Activity 里发起就留在本任务栈，只有拿 Application/Service 上下文时才需要 NEW_TASK
            if (context !is android.app.Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            null
        } catch (e: android.content.ActivityNotFoundException) {
            "没有应用能打开这个链接：$u"
        } catch (t: Throwable) {
            "打开链接失败：${reason(t)}"
        }
    }

    /** 动作摘要，页面与日志共用一套口径 */
    fun describe(a: PluginAction): String = "${a.typeLabel} · ${a.summary()}"

    // ------------------------------------------------------------------ 内部

    private fun enabledIds(): Set<String> = sp.getStringSet(KEY_ENABLED, emptySet()) ?: emptySet()

    private fun knownIds(): Set<String> = sp.getStringSet(KEY_KNOWN, emptySet()) ?: emptySet()

    private fun actionsOff(): Set<String> = sp.getStringSet(KEY_ACTIONS_OFF, emptySet()) ?: emptySet()

    private fun actionKey(pluginId: String, actionId: String) = "$pluginId/$actionId"

    /** 异常 → 一句能读的原因，不带堆栈 */
    private fun reason(t: Throwable): String {
        val m = t.message?.trim()
        val n = t.javaClass.simpleName
        return if (m.isNullOrEmpty()) n else "$n: ${m.take(80)}"
    }
}
