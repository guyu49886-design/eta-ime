package com.eta.ime.ui.tabs

import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.eta.ime.data.Personal
import com.eta.ime.plugin.Plugin
import com.eta.ime.plugin.PluginAction
import com.eta.ime.plugin.PluginStore
import com.eta.ime.plugin.Skill
import com.eta.ime.plugin.SkillStore
import com.eta.ime.ui.GlyphView
import com.eta.ime.ui.Icons
import com.eta.ime.ui.NavHost
import com.eta.ime.ui.Screen
import com.eta.ime.ui.Switch
import com.eta.ime.ui.Tokens
import com.eta.ime.ui.Ui
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「扩展与记忆」三套体系的界面：插件 / Skill / 记忆。
 *
 * 只做编排，和 SysTab 一个口径：
 *  - 卡片、行、开关、按钮、提示全部走 [Ui] 的组件，颜色只取 [Tokens]，不加新 drawable；
 *  - 文件 IO 一律在后台线程，结果 post 回主线程再动 View；
 *  - 任何异常都翻译成中文提示（toast 或页面里的说明），不往外抛。
 *
 * 这里的三个入口由 SysTab「高级」分组打开：[openPlugins] / [openSkills] / [openMemory]。
 */
object ExtTab {

    private val main = Handler(Looper.getMainLooper())

    /** 记忆页与输入法共用 filesDir/personal.json，但各自一个实例；这里缓存一个，别每次重建线程池 */
    private var mem: Personal? = null

    // ------------------------------------------------------------------ 插件

    fun openPlugins(nav: NavHost) {
        nav.open("插件") { s ->
            watchReattach(s) { renderPlugins(nav, s) }
            renderPlugins(nav, s)
        }
    }

    /** 一次渲染 = 清空 col 重画，刷新就是再调一次自己 */
    private fun renderPlugins(nav: NavHost, s: Screen, tip: String? = null) {
        val ui = nav.ui
        val col = s.col
        col.removeAllViews()
        ui.hint(col, "正在读取插件目录…")

        val store = PluginStore(ui.a)
        load({
            // 首次进来补一份示例；目录里已经有插件就什么都不写
            store.ensureSample()
            val list = store.scan()
            store.reconcile(list)
            list
        }) { o ->
            col.removeAllViews()
            val list = o.value
            if (list == null) {
                ui.hint(col, "插件目录读取失败：${o.error ?: "未知原因"}")
            } else {
                ui.section(col, "已安装 ${list.size} 个", 8)
                if (list.isEmpty()) {
                    ui.row(
                        col, Icons.LAYERS, "还没有插件",
                        "点下面的「导入示例」写一份，或自己放文件", null, false, 5, null
                    )
                    ui.hint(col, "目录：${store.root.absolutePath}/<id>/plugin.json")
                } else {
                    for (p in list) pluginRow(nav, s, store, p)
                }
                ui.hint(
                    col,
                    "插件是纯本机文件：一个目录一份 plugin.json，不联网、不装代码。" +
                        "停用后键盘不再展示它的动作，文件仍保留。"
                )
            }
            if (!tip.isNullOrEmpty()) ui.hint(col, tip)
            ui.secondaryButton(col, "重新扫描", 14) { renderPlugins(nav, s) }
            ui.secondaryButton(col, "导入示例", 8) {
                val st = PluginStore(ui.a)
                load({ st.importSample() }) { r ->
                    if (r.error != null) {
                        ui.toast("导入失败：${r.error}")
                    } else {
                        ui.toast(if (r.value == true) "已写入示例插件「日报」" else "示例插件已存在，没有覆盖")
                    }
                    renderPlugins(nav, s)
                }
            }
        }
    }

    /** 插件一行：名称 + 版本/描述 + 开关，点左侧进详情 */
    private fun pluginRow(nav: NavHost, s: Screen, store: PluginStore, p: Plugin) {
        val ui = nav.ui
        val card = ui.card(s.col)
        val line = LinearLayout(ui.a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(15f), ui.dp(12f), ui.dp(13f), ui.dp(12f))
        }
        val badge = LinearLayout(ui.a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = ui.dp(13f).toFloat()
                setColor(Tokens.accentSoft)
            }
        }
        badge.addView(GlyphView(ui.a, Icons.LAYERS, Tokens.accent, 22f), LinearLayout.LayoutParams(
            ui.dp(22f), ui.dp(22f)
        ))
        line.addView(badge, LinearLayout.LayoutParams(ui.dp(42f), ui.dp(42f)).also {
            it.marginEnd = ui.dp(13f)
        })

        val txt = LinearLayout(ui.a).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(ui.a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(ui.text(p.name, 16f, Tokens.ink, bold = true))
        val ver = if (p.version.isBlank()) "" else "v${p.version}"
        if (ver.isNotEmpty()) {
            head.addView(ui.text(ver, 11f, Tokens.muted).also {
                it.setPadding(ui.dp(7f), 0, 0, 0)
            })
        }
        txt.addView(head)

        val sub = ui.text(
            when {
                p.broken != null -> p.broken
                p.desc.isNotBlank() -> p.desc
                else -> "没有描述"
            },
            12.5f,
            if (p.broken != null) Tokens.danger else Tokens.muted
        )
        sub.maxLines = 2
        sub.ellipsize = TextUtils.TruncateAt.END
        sub.setPadding(0, ui.dp(3f), 0, 0)
        sub.setLineSpacing(ui.dp(2f).toFloat(), 1f)
        txt.addView(sub)

        val meta = ui.text(
            "${p.actions.size} 个动作 · ${p.id}",
            11.5f, Tokens.muted
        )
        meta.setPadding(0, ui.dp(4f), 0, 0)
        txt.addView(meta)

        line.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(
            Switch(ui.a, store.isEnabled(p), Tokens.accentSoft) { on ->
                store.setEnabled(p.id, on)
                ui.toast(if (on) "已启用「${p.name}」" else "已停用「${p.name}」")
            },
            LinearLayout.LayoutParams(ui.dp(48f), ui.dp(28f))
        )
        line.isClickable = true
        line.setOnClickListener { openPluginDetail(nav, p.id) }
        ui.pressable(line, 0.99f)
        card.addView(line, LinearLayout.LayoutParams(-1, -2))
    }

    private fun openPluginDetail(nav: NavHost, id: String) {
        nav.open("插件详情") { s -> renderPluginDetail(nav, s, id) }
    }

    private fun renderPluginDetail(nav: NavHost, s: Screen, id: String) {
        val ui = nav.ui
        val col = s.col
        col.removeAllViews()
        val store = PluginStore(ui.a)
        load({ store.byId(id) }) { o ->
            col.removeAllViews()
            val p = o.value
            if (p == null) {
                ui.hint(col, "插件「$id」不存在，可能已被删除。")
                ui.secondaryButton(col, "返回列表", 14) { nav.pop() }
                return@load
            }
            ui.section(col, "基本信息", 8)
            infoCard(ui, col, p.name, listOf(
                "标识" to p.id,
                "版本" to p.version.ifBlank { "未声明" },
                "目录" to p.dir.absolutePath,
            ))
            if (p.broken != null) ui.hint(col, p.broken)

            ui.section(col, "动作（${p.actions.size}）", 20)
            if (p.actions.isEmpty()) {
                ui.hint(col, "这个插件没声明任何动作，检查 plugin.json 里的 actions 数组。")
            }
            for (a in p.actions) {
                ui.toggleRow(
                    col,
                    a.name,
                    a.typeLabel + " · " + a.summary(),
                    store.isActionEnabled(p.id, a.id),
                    5
                ) { on ->
                    store.setActionEnabled(p.id, a.id, on)
                    ui.toast(if (on) "已启用「${a.name}」" else "已停用「${a.name}」")
                }
            }
            ui.hint(
                col,
                "提示词：把 {text} 换成原文后交给 Eta 面板；上屏：直接输入固定文本；" +
                    "链接：用系统 ACTION_VIEW 打开（没有应用能处理时只提示，不崩）。"
            )

            // ---------------- 试跑 ----------------
            ui.section(col, "试跑", 20)
            ui.hint(col, "设置页不能直接往别的应用的输入框上屏，所以这里把结果放进「结果」卡片，并复制到剪贴板；在键盘上点同一个动作才是真的上屏。")
            val input = ui.input(col, "输入要处理的文字（留空则用示例文字）", "")

            val resultCard = ui.card(col)
            val rbox = LinearLayout(ui.a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(16f), ui.dp(12f), ui.dp(16f), ui.dp(13f))
            }
            rbox.addView(ui.text("结果", 12.5f, Tokens.muted))
            val resultText = ui.text("（还没运行）", 13f, Tokens.ink, mono = true)
            resultText.setTextIsSelectable(true)
            resultText.setPadding(0, ui.dp(5f), 0, 0)
            resultText.setLineSpacing(ui.dp(3f).toFloat(), 1f)
            rbox.addView(resultText)
            resultCard.addView(rbox, LinearLayout.LayoutParams(-1, -2))

            for (a in p.actions) {
                ui.secondaryButton(col, "运行「${a.name}」", 8) {
                    runAction(ui, store, a, input.text.toString(), resultText)
                }
            }

            // ---------------- 删除（两段确认） ----------------
            ui.section(col, "移除", 20)
            var armed = false
            val del = ui.secondaryButton(col, "删除这个插件", 8) {} as TextView
            del.setOnClickListener {
                if (!armed) {
                    armed = true
                    del.text = "再点一次确认删除「${p.name}」"
                    del.setTextColor(Tokens.danger)
                    main.postDelayed({
                        if (armed) {
                            armed = false
                            del.text = "删除这个插件"
                            del.setTextColor(Tokens.accent)
                        }
                    }, 4000)
                } else {
                    load({ store.delete(p.id) }) { r ->
                        if (r.error != null || r.value != true) {
                            ui.toast("删除失败：${r.error ?: "文件被占用"}")
                        } else {
                            ui.toast("已删除插件「${p.name}」")
                            nav.pop()
                        }
                    }
                }
            }
            ui.hint(col, "删除会连同目录一起删掉，不可恢复；只想临时关掉用上面的开关。")
        }
    }

    /** prompt → 结果卡 + 剪贴板；text → 同；url → 真开一次系统 ACTION_VIEW */
    private fun runAction(
        ui: Ui,
        store: PluginStore,
        a: PluginAction,
        raw: String,
        out: TextView,
    ) {
        val text = raw.ifBlank { "今天修了输入法的插件体系，晚上八点前把改动过一遍。" }
        when (a.type) {
            PluginAction.TYPE_PROMPT -> {
                val prompt = store.buildPrompt(a, text)
                out.text = prompt
                copy(ui, prompt)
                ui.toast("已生成提示词并复制（${prompt.length} 字）")
            }
            PluginAction.TYPE_TEXT -> {
                val t = store.fixedText(a)
                out.text = t
                copy(ui, t)
                ui.toast("已复制上屏文本")
            }
            PluginAction.TYPE_URL -> {
                val err = store.openUrl(ui.a, a.payload)
                if (err == null) {
                    out.text = "已请求系统打开：${a.payload}"
                    ui.toast("已交给系统打开链接")
                } else {
                    out.text = err
                    ui.toast(err)
                }
            }
            else -> {
                out.text = "动作类型「${a.type}」不认识，跳过。支持：prompt / text / url。"
                ui.toast("不支持的动作类型：${a.type}")
            }
        }
    }

    // ------------------------------------------------------------------ Skill

    fun openSkills(nav: NavHost) {
        nav.open("Skill") { s ->
            watchReattach(s) { renderSkills(nav, s) }
            renderSkills(nav, s)
        }
    }

    private fun renderSkills(nav: NavHost, s: Screen, tip: String? = null) {
        val ui = nav.ui
        val col = s.col
        col.removeAllViews()
        ui.hint(col, "正在读取 Skill 目录…")

        val store = SkillStore(ui.a)
        load({
            store.ensureSamples()
            // 已装用户的旧版默认示例在这里升级（用户改过的不动，已是新版的不写盘）
            store.syncSamples()
            store.scan()
        }) { o ->
            col.removeAllViews()
            val list = o.value
            if (list == null) {
                ui.hint(col, "Skill 目录读取失败：${o.error ?: "未知原因"}")
            } else {
                val on = list.count { it.broken == null && store.isEnabled(it.id) }
                ui.section(col, "已装 ${list.size} 个 · 启用 $on 个", 8)
                if (list.isEmpty()) {
                    ui.row(
                        col, Icons.BOOK, "还没有 Skill",
                        "点下面的「导入示例」写 3 份（写作 / 翻译 / 代码解释）", null, false, 5, null
                    )
                    ui.hint(col, "目录：${store.root.absolutePath}/<id>.md")
                } else {
                    for (k in list) skillRow(nav, s, store, k)
                }
                ui.hint(
                    col,
                    "文件头是极简 front-matter：首行 ---，写 name 与 triggers，第二个 --- 之后是正文；" +
                        "正文里可以放 {text}，命中时替换成当前输入。"
                )
            }
            if (!tip.isNullOrEmpty()) ui.hint(col, tip)
            ui.secondaryButton(col, "重新扫描", 14) { renderSkills(nav, s) }
            ui.secondaryButton(col, "导入示例", 8) {
                val st = SkillStore(ui.a)
                load({ st.importSamples() }) { r ->
                    if (r.error != null) {
                        ui.toast("导入失败：${r.error}")
                    } else {
                        ui.toast("已写入 ${r.value ?: 0} 份示例（已存在的不覆盖）")
                    }
                    renderSkills(nav, s)
                }
            }

            // ---------------- 命中测试 ----------------
            ui.section(col, "命中测试", 22)
            ui.hint(col, "键盘上「交给 Eta」时，会先用这段原文跑一次关键词匹配；命中就把该 Skill 的正文拼到提示词前面。")
            val input = ui.input(col, "输入一句话，例如：帮我把这周的周报写一下", "")
            val resultCard = ui.card(col)
            val rbox = LinearLayout(ui.a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(16f), ui.dp(12f), ui.dp(16f), ui.dp(13f))
            }
            rbox.addView(ui.text("命中结果", 12.5f, Tokens.muted))
            val resultText = ui.text("（还没测试）", 13f, Tokens.ink)
            resultText.setPadding(0, ui.dp(5f), 0, 0)
            resultText.setLineSpacing(ui.dp(3f).toFloat(), 1f)
            rbox.addView(resultText)
            resultCard.addView(rbox, LinearLayout.LayoutParams(-1, -2))

            ui.secondaryButton(col, "测试会命中哪个 Skill", 10) {
                val t = input.text.toString().trim()
                if (t.isEmpty()) {
                    ui.toast("先输入一句话再测试")
                } else {
                    val st = SkillStore(ui.a)
                    // 命中与拼装都在后台做完（compose 内部还要再扫一次目录），主线程只贴结果
                    load({
                        val h = st.hit(t)
                        val base = "把下面内容整理成日报：{text}"
                        h to (if (h == null) "" else st.compose(base, t))
                    }) { r ->
                        val h = r.value?.first
                        val merged = r.value?.second ?: ""
                        if (r.error != null) {
                            resultText.text = "测试失败：${r.error}"
                        } else if (h == null) {
                            resultText.text = "没有命中任何 Skill，键盘会直接用原提示词。"
                            resultText.setTextColor(Tokens.muted)
                        } else {
                            resultText.setTextColor(Tokens.ink)
                            resultText.text = buildString {
                                append("命中：")
                                append(h.skill.name)
                                append("（触发词「")
                                append(h.trigger)
                                append("」在第 ")
                                append(h.at + 1)
                                append(" 个字）\n\n拼进提示词后（节选）：\n")
                                append(merged.take(220))
                                if (merged.length > 220) append("…")
                            }
                        }
                    }
                }
            }
            ui.hint(
                col,
                "接口：SkillStore.match(text): Skill? / augment(prompt, text): String；" +
                    "输入法里只需在发请求前调一次 augment，其余逻辑不变。"
            )
        }
    }

    private fun skillRow(nav: NavHost, s: Screen, store: SkillStore, k: Skill) {
        val ui = nav.ui
        val card = ui.card(s.col)
        val line = LinearLayout(ui.a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(15f), ui.dp(12f), ui.dp(13f), ui.dp(12f))
        }
        val txt = LinearLayout(ui.a).apply { orientation = LinearLayout.VERTICAL }
        txt.addView(ui.text(k.name, 15.5f, Tokens.ink, bold = true))
        val sub = ui.text("触发词：${k.triggerLabel}", 12.5f, Tokens.muted)
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        sub.setPadding(0, ui.dp(3f), 0, 0)
        txt.addView(sub)
        val body = ui.text(k.summary(), 11.5f, Tokens.muted)
        body.maxLines = 1
        body.ellipsize = TextUtils.TruncateAt.END
        body.setPadding(0, ui.dp(3f), 0, 0)
        txt.addView(body)
        if (k.broken != null) {
            val b = ui.text(k.broken, 11.5f, Tokens.danger)
            b.setPadding(0, ui.dp(3f), 0, 0)
            txt.addView(b)
        }
        line.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(ui.chevron(), LinearLayout.LayoutParams(ui.dp(16f), ui.dp(16f)).also {
            it.marginEnd = ui.dp(6f)
        })
        line.addView(
            Switch(ui.a, store.isEnabled(k.id), Tokens.accentSoft) { on ->
                store.setEnabled(k.id, on)
                ui.toast(if (on) "已启用「${k.name}」" else "已停用「${k.name}」")
            },
            LinearLayout.LayoutParams(ui.dp(48f), ui.dp(28f))
        )
        line.isClickable = true
        line.setOnClickListener { openSkill(nav, k.id) }
        ui.pressable(line, 0.99f)
        card.addView(line, LinearLayout.LayoutParams(-1, -2))
    }

    private fun openSkill(nav: NavHost, id: String) {
        nav.open("Skill 预览") { s -> renderSkill(nav, s, id) }
    }

    private fun renderSkill(nav: NavHost, s: Screen, id: String) {
        val ui = nav.ui
        val col = s.col
        col.removeAllViews()
        val store = SkillStore(ui.a)
        load({ store.byId(id) }) { o ->
            col.removeAllViews()
            val k = o.value
            if (k == null) {
                ui.hint(col, "Skill「$id」不存在，可能已被删除。")
                ui.secondaryButton(col, "返回列表", 14) { nav.pop() }
                return@load
            }
            ui.section(col, "基本信息", 8)
            infoCard(ui, col, k.name, listOf(
                "标识" to k.id,
                "触发词" to k.triggerLabel,
                "文件" to k.file.absolutePath,
            ))

            ui.section(col, "正文", 20)
            val bodyCard = ui.card(col)
            val box = LinearLayout(ui.a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(16f), ui.dp(14f), ui.dp(16f), ui.dp(14f))
            }
            val t = ui.text(store.preview(k), 13f, Tokens.ink, mono = true)
            t.setTextIsSelectable(true)
            t.setLineSpacing(ui.dp(4f).toFloat(), 1f)
            box.addView(t)
            bodyCard.addView(box, LinearLayout.LayoutParams(-1, -2))
            if (k.broken != null) ui.hint(col, k.broken)
            ui.hint(col, "正文里的 {text} 会在命中时替换成输入框里的原文。")

            ui.toggleRow(col, "启用这个 Skill", "停用后不再参与关键词匹配", store.isEnabled(k.id), 12) { on ->
                store.setEnabled(k.id, on)
                ui.toast(if (on) "已启用「${k.name}」" else "已停用「${k.name}」")
            }

            ui.section(col, "删除", 20)
            var armed = false
            val del = ui.secondaryButton(col, "删除这个 Skill", 8) {} as TextView
            del.setOnClickListener {
                if (!armed) {
                    armed = true
                    del.text = "再点一次确认删除「${k.name}」"
                    del.setTextColor(Tokens.danger)
                    main.postDelayed({
                        if (armed) {
                            armed = false
                            del.text = "删除这个 Skill"
                            del.setTextColor(Tokens.accent)
                        }
                    }, 4000)
                } else {
                    load({ store.delete(k.id) }) { r ->
                        ui.toast(if (r.error != null) "删除失败：${r.error}" else "已删除「${k.name}」")
                        nav.pop()
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ 记忆

    fun openMemory(nav: NavHost) {
        nav.open("记忆") { s -> renderMemory(nav, s) }
    }

    private fun renderMemory(nav: NavHost, s: Screen, tip: String? = null) {
        val ui = nav.ui
        val col = s.col
        col.removeAllViews()
        ui.hint(col, "正在读取本机记忆…")

        val p = memStore(ui)
        load({ p.stats() to p.topWords(30) }) { o ->
            col.removeAllViews()
            val pair = o.value
            if (pair == null) {
                ui.hint(col, "记忆读取失败：${o.error ?: "未知原因"}")
            } else {
                val st = pair.first
                val words = pair.second
                ui.section(col, "总览", 8)
                ui.statsCard(
                    col,
                    listOf(
                        num(st.keys) to "总按键",
                        num(st.chars) to "上屏字数",
                        num(st.words.toLong()) to "词条",
                        (st.lastDay.ifBlank { "—" }) to "最近活跃",
                    )
                )
                ui.hint(col, "统计来自本机 personal.json，只在换句 / 切应用时落盘，所以刚打的字可能还没算进来。")

                ui.section(col, "词条 Top 30", 20)
                if (words.isEmpty()) {
                    ui.row(
                        col, Icons.NOTE, "还没有词条",
                        "连续用一段时间输入法，这里会按上屏次数排出常用词", null, false, 5, null
                    )
                } else {
                    kvRows(ui, col, words.map { it.first to "${it.second} 次" })
                }

                ui.section(col, "导出与清空", 20)
                ui.secondaryButton(col, "导出 TXT", 8) {
                    exportMemory(ui, p)
                }
                ui.hint(
                    col,
                    "导出的文件在应用外部目录（卸载即删），路径会在 toast 与下面的提示里给全。"
                )

                var armed = false
                val clear = ui.secondaryButton(col, "清空记忆", 14) {} as TextView
                clear.setOnClickListener {
                    if (!armed) {
                        armed = true
                        clear.text = "再点一次确认清空"
                        clear.setTextColor(Tokens.danger)
                        main.postDelayed({
                            if (armed) {
                                armed = false
                                clear.text = "清空记忆"
                                clear.setTextColor(Tokens.accent)
                            }
                        }, 4000)
                    } else {
                        armed = false
                        clear.text = "清空记忆"
                        clear.setTextColor(Tokens.accent)
                        load({
                            p.clear()
                            // clear() 删文件；再 flush 会把「空库」按同一 schema 写回去，
                            // 这样输入法进程下次 flush 看到文件在、脏标记为 0 就直接跳过，不会立刻复活旧词频
                            p.flush()
                            true
                        }) { r ->
                            if (r.error != null) ui.toast("清空失败：${r.error}")
                            else {
                                ui.toast("已清空本机记忆")
                                renderMemory(nav, s)
                            }
                        }
                    }
                }
                ui.hint(
                    col,
                    "只存本机、不联网、不记录输入框内容：词频只统计上屏的词，不保存整句，也不带账号 / 设备标识。" +
                        "清空后若输入法进程仍在运行，它内存里的旧词频可能被写回，彻底生效请切一次输入法或重启设备。"
                )
                if (!tip.isNullOrEmpty()) ui.hint(col, tip)
            }
        }
    }

    /** 导出到 getExternalFilesDir；没有外部目录就退到 filesDir，路径一律给全 */
    private fun exportMemory(ui: Ui, p: Personal) {
        load({
            val dir = ui.a.getExternalFilesDir(null) ?: File(ui.a.filesDir, "export")
            if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("目录不可写")
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val f = File(dir, "eta-memory-$stamp.txt")
            val st = p.stats()
            val sb = StringBuilder(4096)
            sb.append("# Eta 输入法 · 本机记忆导出\n")
            sb.append("时间：").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append('\n')
            sb.append("总按键：").append(st.keys).append('\n')
            sb.append("上屏字数：").append(st.chars).append('\n')
            sb.append("词条数：").append(st.words).append('\n')
            sb.append("最近活跃：").append(st.lastDay.ifBlank { "—" }).append('\n')
            sb.append("\n## 词条（词 / 次数，按次数降序）\n")
            sb.append(p.exportTxt())
            f.writeText(sb.toString())
            f.absolutePath
        }) { r ->
            val path = r.value
            if (r.error != null || path == null) {
                ui.toast("导出失败：${r.error ?: "未知原因"}")
            } else {
                ui.toast("已导出：$path")
            }
        }
    }

    // ------------------------------------------------------------------ 小工具

    /**
     * 列表页被详情页盖住时会 detach、返回时再 attach；借这个时机重画一次，
     * 免得在详情里改了开关或删了条目、退回列表还显示旧状态。
     */
    private fun watchReattach(s: Screen, refresh: () -> Unit) {
        var away = false
        s.root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (away) {
                    away = false
                    refresh()
                }
            }

            override fun onViewDetachedFromWindow(v: View) {
                away = true
            }
        })
    }

    /** 一行一个键值，整块放一张卡里，超过 8 行也只是一张卡 */
    private fun infoCard(ui: Ui, parent: LinearLayout, title: String, rows: List<Pair<String, String>>) {
        val card = ui.card(parent)
        val box = LinearLayout(ui.a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(16f), ui.dp(13f), ui.dp(16f), ui.dp(13f))
        }
        box.addView(ui.text(title, 16f, Tokens.ink, bold = true))
        for ((k, v) in rows) {
            val line = LinearLayout(ui.a).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, ui.dp(7f), 0, 0)
            }
            line.addView(ui.text(k, 12.5f, Tokens.muted), LinearLayout.LayoutParams(
                ui.dp(52f), -2
            ))
            val valText = ui.text(v, 12.5f, Tokens.ink, mono = true)
            valText.setLineSpacing(ui.dp(2f).toFloat(), 1f)
            line.addView(valText, LinearLayout.LayoutParams(0, -2, 1f))
            box.addView(line, LinearLayout.LayoutParams(-1, -2))
        }
        card.addView(box, LinearLayout.LayoutParams(-1, -2))
    }

    /** 词条表：左右两列，行间一条 1px 分隔线（颜色取 Tokens.hair，不引 drawable） */
    private fun kvRows(ui: Ui, parent: LinearLayout, rows: List<Pair<String, String>>) {
        val card = ui.card(parent)
        val box = LinearLayout(ui.a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(16f), ui.dp(6f), ui.dp(16f), ui.dp(6f))
        }
        rows.forEachIndexed { i, (k, v) ->
            if (i > 0) {
                box.addView(View(ui.a).apply { setBackgroundColor(Tokens.hair) },
                    LinearLayout.LayoutParams(-1, ui.dp(0.9f).coerceAtLeast(1)))
            }
            val line = LinearLayout(ui.a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, ui.dp(9f), 0, ui.dp(9f))
            }
            val name = ui.text(k, 14.5f, Tokens.ink)
            name.maxLines = 1
            name.ellipsize = TextUtils.TruncateAt.END
            line.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            line.addView(ui.text(v, 13f, Tokens.muted))
            box.addView(line, LinearLayout.LayoutParams(-1, -2))
        }
        card.addView(box, LinearLayout.LayoutParams(-1, -2))
    }

    private fun copy(ui: Ui, s: String) {
        try {
            val cm = ui.a.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as? android.content.ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Eta", s))
        } catch (_: Throwable) {
            ui.toast("复制失败，可长按结果框手动选中")
        }
    }

    private fun num(v: Long): String = if (v >= 10000L) {
        String.format(Locale.US, "%.1f万", v / 10000.0)
    } else {
        v.toString()
    }

    private fun memStore(ui: Ui): Personal {
        val cached = mem
        if (cached != null) return cached
        val p = Personal(ui.a.applicationContext)
        mem = p
        return p
    }

    // ------------------------------------------------------------------ 线程

    /** 后台跑 work，结果（或异常文案）回主线程；callback 本身也包了 try，页面已销毁时不炸 */
    private class Out<T>(val value: T? = null, val error: String? = null)

    private fun <T> load(work: () -> T, done: (Out<T>) -> Unit) {
        Thread {
            val o: Out<T> = try {
                Out(work())
            } catch (t: Throwable) {
                val m = t.message?.trim()
                Out(null, if (m.isNullOrEmpty()) t.javaClass.simpleName else m.take(120))
            }
            main.post {
                try {
                    done(o)
                } catch (_: Throwable) {
                }
            }
        }.apply { isDaemon = true }.start()
    }
}
