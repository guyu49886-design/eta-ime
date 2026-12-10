package com.eta.ime.ui.tabs

import android.content.Intent
import android.widget.LinearLayout
import android.widget.TextView
import com.eta.ime.data.Prefs
import com.eta.ime.keyboard.KeyboardView
import com.eta.ime.keyboard.Layouts
import com.eta.ime.keyboard.Palette
import com.eta.ime.keyboard.Themes
import com.eta.ime.pinyin.Schemes
import com.eta.ime.ui.Icons
import com.eta.ime.ui.KeyboardLayoutEditorActivity
import com.eta.ime.ui.KeyboardPreviewActivity
import com.eta.ime.ui.NavHost
import com.eta.ime.ui.Tokens
import com.eta.ime.ui.Ui
import kotlin.math.roundToInt

/**
 * 「美化」Tab：一级页 + 五个二级页（主题 / 主题编辑 / 键盘布局 / 布局精简 / 键盘方案）。
 *
 * 只用 Ui 的既有控件搭版，不另画卡片、不写死颜色（一律 Tokens），
 * 图标全部走 Icons。持久化只用 Prefs 的现有字段，外加 eta_ime 里两个新键：
 *   key_text_sp            键名字号，sp，默认 22
 *   hide_cand_placeholder  隐藏候选栏占位，默认 false
 */
object LookTab {

    private const val SP_FILE = "eta_ime"

    /** 键名字号（sp），不在 Prefs 里，直接读写 eta_ime */
    private const val KEY_TEXT_SP = "key_text_sp"

    /** 隐藏候选栏占位：true = 空态整条收起不留高度，false = 显示一条轻提示占住候选条 */
    private const val KEY_HIDE_CAND_PH = "hide_cand_placeholder"

    private val DARK_OPTS = listOf(
        "auto" to "跟随系统",
        "light" to "浅色",
        "dark" to "深色",
    )

    /** 键盘方案三套外观：id / 名称 / 一句描述，id 与 Palette.STYLE_* 对齐 */
    private val STYLES = listOf(
        Triple("wetype", "微信输入法", "白键浅灰底，圆角 6.5dp，绿色强调"),
        Triple("gboard", "谷歌输入法", "大圆角胶囊键，浅蓝按下，蓝色回车"),
        Triple("classic", "经典", "小圆角无投影，深色键帽"),
    )

    /** 输入方案在分段控件里的短标签（Schemes.LIST 里的全名太长，四列放不下） */
    private val SHORT = mapOf(
        "qp" to "全拼",
        "flypy" to "小鹤",
        "zrm" to "自然码",
        "mspy" to "微软",
        "sogou" to "搜狗",
        "abc" to "智能ABC",
        "ziguang" to "紫光",
    )

    // ---------------- 一级页 ----------------

    fun build(nav: NavHost, prefs: Prefs, col: LinearLayout) {
        val ui = nav.ui

        ui.section(col, "键盘美化", top = 8)
        ui.row(col, Icons.PALETTE, "主题", "选择与管理当前主题", onClick = { themePage(nav, prefs) })
        ui.row(col, Icons.PENCIL, "主题编辑", "编辑当前主题的具体内容", onClick = { editPage(nav, prefs) })

        ui.section(col, "布局")
        ui.row(col, Icons.KEYBOARD, "键盘布局", "查看与编辑官方布局文件", onClick = { layoutPage(nav, prefs) })
        ui.row(
            col, Icons.KEYBOARD, "键盘布局编辑",
            "长按选中键位，交换位置 / 调宽度 / 隐藏，改完立即生效",
            onClick = { ui.a.startActivity(Intent(ui.a, KeyboardLayoutEditorActivity::class.java)) },
        )
        ui.row(col, Icons.GRID, "布局精简", "隐藏键盘中的提示与占位", onClick = { trimPage(nav, prefs) })
        ui.row(
            col, Icons.LAYERS, "键盘方案",
            "微信输入法 / 谷歌输入法 / 经典三套外观",
            onClick = { stylePage(nav, prefs) },
        )
    }

    // ---------------- 二级页 1：主题 ----------------

    private fun themePage(nav: NavHost, prefs: Prefs) {
        val ui = nav.ui

        nav.open("主题", null, null) { s ->
            ui.hint(s.col, themeHint(prefs))
            val listBox = LinearLayout(ui.a).apply { orientation = LinearLayout.VERTICAL }
            s.col.addView(listBox, LinearLayout.LayoutParams(-1, -2))

            fun render() {
                listBox.removeAllViews()
                val cur = prefs.theme
                Themes.all.forEach { th ->
                    val on = th.id == cur
                    ui.row(
                        listBox, null, th.label, colorDesc(th),
                        value = if (on) "✓" else null,
                        chevron = true,
                        onClick = {
                            if (prefs.theme != th.id) {
                                prefs.theme = th.id
                                ui.toast("已切换，键盘下次弹出生效")
                            }
                            render()
                        },
                    )
                }
            }
            render()

            ui.hint(s.col, "共 ${Themes.all.size} 套主题，配色同时作用于键盘与设置页本身。选中项右侧打勾。")
            ui.primaryButton(s.col, "预览键盘", gap = 14) {
                ui.a.startActivity(
                    Intent(ui.a, KeyboardPreviewActivity::class.java)
                        .putExtra("theme", prefs.theme)
                )
            }
        }
    }

    /**
     * 主题页顶部提示：KeyboardView.resolveActive 对谷歌 / 经典方案直接返回该方案自带配色，
     * 会丢掉这里选的主题，所以要在点之前就说清楚，免得以为主题坏了。
     */
    private fun themeHint(prefs: Prefs): String {
        val cur = Palette.normalizeStyle(prefs.keyboardStyle)
        val name = STYLES.firstOrNull { it.first == cur }?.second ?: "微信输入法"
        return if (cur == Palette.STYLE_WETYPE) {
            "主题配色只在「微信输入法」方案下生效，当前方案就是它，选中后下次弹出键盘即生效。"
        } else {
            "主题配色只在「微信输入法」方案下生效，当前方案是「$name」，配色由该方案固定，" +
                "这里的主题不会改到键帽颜色。想用主题请先到「键盘方案」切回微信输入法。"
        }
    }

    /** 一行主题的副标题：把三个主色值摆出来，方便按色号挑 */
    private fun colorDesc(p: Palette): String =
        "底色 ${hex(p.bg)} · 键帽 ${hex(p.key)} · 强调 ${hex(p.accent)}" +
            if (p.dark) " · 深色" else " · 浅色"

    private fun hex(c: Int): String {
        val v = Integer.toHexString(c and 0xFFFFFF).uppercase().padStart(6, '0')
        return "#$v"
    }

    // ---------------- 二级页 2：主题编辑 ----------------

    private fun editPage(nav: NavHost, prefs: Prefs) {
        val ui = nav.ui

        nav.open("主题编辑", null, null) { s ->
            val sp = ui.a.getSharedPreferences(SP_FILE, 0)

            fun render() {
                s.col.removeAllViews()

                ui.section(s.col, "键帽", top = 8)
                ui.hint(
                    s.col,
                    "「键帽圆角」与「键帽投影」只在「微信输入法」方案下生效；" +
                        "谷歌输入法与经典用各自方案里的固定值，调这两个滑杆不会改到它们。"
                )
                ui.sliderRow(
                    s.col, "键帽圆角", 0, 160,
                    (prefs.keyRadiusDp * 10f).roundToInt().coerceIn(0, 160),
                    format = { "${it / 10}.${it % 10} dp" },
                ) { v -> prefs.keyRadiusDp = v / 10f }

                ui.sliderRow(
                    s.col, "键帽投影", 0, 400,
                    (prefs.keyShadowDp * 10f).roundToInt().coerceIn(0, 400),
                    format = { "${it / 10}.${it % 10} dp" },
                ) { v -> prefs.keyShadowDp = v / 10f }

                ui.sliderRow(
                    s.col, "键盘高度", 180, 300,
                    prefs.keyboardHeightDp.coerceIn(180, 300),
                    format = { "$it dp" },
                ) { v -> prefs.keyboardHeightDp = v }

                ui.sliderRow(
                    s.col, "键名字号", 18, 26,
                    sp.getInt(KEY_TEXT_SP, 22).coerceIn(18, 26),
                    format = { "$it sp" },
                ) { v -> sp.edit().putInt(KEY_TEXT_SP, v).apply() }
                ui.hint(s.col, "键名字号改完重开键盘生效。")

                ui.section(s.col, "配色")
                ui.segmentRow(
                    s.col, "深浅色", DARK_OPTS, prefs.darkMode,
                    onPick = { id ->
                        prefs.darkMode = id
                        ui.toast("已切换深浅色")
                    },
                )
                ui.toggleRow(
                    s.col, "动态取色",
                    "从系统壁纸取主色，强调色随之偏移",
                    prefs.dynamicColor,
                    onChange = { prefs.dynamicColor = it },
                )

                ui.hint(s.col, "圆角与投影按 0.1dp 精度保存（内部量程 0–160 / 0–400）。")

                ui.primaryButton(s.col, "恢复默认外观", gap = 16) {
                    prefs.keyRadiusDp = 6.5f
                    prefs.keyShadowDp = 0.7f
                    prefs.keyboardHeightDp = 224
                    sp.edit().putInt(KEY_TEXT_SP, 22).apply()
                    ui.toast("已恢复默认外观")
                    s.col.post { render() }
                }
            }
            render()
        }
    }

    // ---------------- 二级页 3：键盘布局 ----------------

    private fun layoutPage(nav: NavHost, prefs: Prefs) {
        val ui = nav.ui

        nav.open("键盘布局", null, null) { s ->
            fun render() {
                s.col.removeAllViews()

                ui.section(s.col, "键盘类型", top = 8)
                val typeSeg = ui.segmentRow(
                    s.col, "布局",
                    listOf("qwerty" to "26 键", "grid9" to "九宫格（后续）"),
                    "qwerty",
                    onPick = { },
                )
                // 九宫格还没有实现，靠 muteChip 把它做成灰字不可点，不再弹「尚未实现」
                muteChip(typeSeg, 1)

                ui.section(s.col, "当前配置")
                ui.statsCard(
                    s.col,
                    listOf(
                        "26 键" to "当前布局",
                        Schemes.label(prefs.scheme) to "方案",
                    ),
                )
                ui.hint(s.col, "布局文件由 assets 提供，这里只读展示；26 键按当前输入方案自动决定是否补分号键。")

                ui.section(s.col, "输入方案")
                ui.segmentRow(
                    s.col, "切换",
                    Schemes.LIST.take(4).map { p -> p.first to SHORT.getOrDefault(p.first, p.first) },
                    prefs.scheme,
                    onPick = { id -> pickScheme(ui, prefs, id) { s.col.post { render() } } },
                )
                ui.segmentRow(
                    s.col, "更多",
                    Schemes.LIST.drop(4).map { p -> p.first to SHORT.getOrDefault(p.first, p.first) },
                    prefs.scheme,
                    onPick = { id -> pickScheme(ui, prefs, id) { s.col.post { render() } } },
                )
                ui.hint(
                    s.col,
                    "全拼无键位提示；小鹤 / 自然码 / 微软 / 搜狗 / 紫光为双拼，" +
                        "微软、搜狗、紫光用分号打 ing，键盘会自动补一个分号键。"
                )
            }
            render()
        }
    }

    /**
     * 把分段里的某一项做成「灰字 + 不可点」，用来给还没实现的选项占位。
     * Ui.segmentRow 的结构是固定的：卡片 → 行 → 最后一个孩子是分段条，分段条里按顺序放 chip。
     * 这里只改那一颗 chip 的属性，不动 Ui 组件本身。
     */
    private fun muteChip(card: LinearLayout, index: Int) {
        val line = card.getChildAt(0) as? LinearLayout ?: return
        val wrap = line.getChildAt(line.childCount - 1) as? LinearLayout ?: return
        val chip = wrap.getChildAt(index) as? TextView ?: return
        chip.isClickable = false
        chip.isFocusable = false
        chip.setTextColor(Tokens.muted)
    }

    private fun pickScheme(ui: Ui, prefs: Prefs, id: String, after: () -> Unit) {
        prefs.scheme = id
        ui.toast("已切到${Schemes.label(id)}")
        after()
    }

    // ---------------- 二级页 4：布局精简 ----------------

    private fun trimPage(nav: NavHost, prefs: Prefs) {
        val ui = nav.ui

        nav.open("布局精简", null, null) { s ->
            val sp = ui.a.getSharedPreferences(SP_FILE, 0)

            ui.section(s.col, "键盘显示", top = 8)
            ui.toggleRow(
                s.col, "显示双拼键位提示",
                "键帽底部标出该键对应的韵母，只有双拼方案有效",
                prefs.showRimeHints,
                onChange = { prefs.showRimeHints = it },
            )
            ui.toggleRow(
                s.col, "隐藏候选栏占位",
                "开：没有候选时整条收起、不留高度；关：留一条轻提示占住候选条",
                sp.getBoolean(KEY_HIDE_CAND_PH, false),
                onChange = { v -> sp.edit().putBoolean(KEY_HIDE_CAND_PH, v).apply() },
            )
            ui.toggleRow(
                s.col, "显示候选动作条",
                "关掉后键盘上方不再显示润色/剪贴板等快捷动作",
                prefs.showActionBar,
                onChange = { v -> prefs.showActionBar = v },
            )
            ui.toggleRow(
                s.col, "隐藏工具栏",
                "关掉键盘顶部那条工具栏，只留候选与键位",
                !prefs.kbToolbar,
                onChange = { v -> prefs.kbToolbar = !v },
            )

            ui.hint(s.col, "四个开关都在候选条 / 键盘下次刷新时生效，重新弹出键盘最稳妥。")
        }
    }

    // ---------------- 二级页 5：键盘方案 ----------------

    private fun stylePage(nav: NavHost, prefs: Prefs) {
        val ui = nav.ui

        nav.open("键盘方案", null, null) { s ->
            val listBox = LinearLayout(ui.a).apply { orientation = LinearLayout.VERTICAL }
            s.col.addView(listBox, LinearLayout.LayoutParams(-1, -2))

            // 选中即所见：下面这台是真 KeyboardView（同一套 Layouts / Palette），
            // 换方案它立刻重画；挂一个吃掉触摸的 listener，避免在设置页里误打字。
            val previewKv = KeyboardView(ui.a).apply {
                palette = Themes.byId(prefs.theme)
                rows = Layouts.letters
                keyRadiusDp = prefs.keyRadiusDp
                keyShadowDp = prefs.keyShadowDp
                onFeedback = {}
                onKey = { _, _ -> }
                setOnTouchListener { _, _ -> true }
            }

            fun render() {
                listBox.removeAllViews()
                val cur = Palette.normalizeStyle(prefs.keyboardStyle)
                STYLES.forEach { (id, name, desc) ->
                    val on = id == cur
                    ui.row(
                        listBox, null, name, desc,
                        value = if (on) "✓" else null,
                        chevron = true,
                        onClick = {
                            if (Palette.normalizeStyle(prefs.keyboardStyle) != id) {
                                prefs.keyboardStyle = id
                                previewKv.setKeyboardStyle(id)
                                ui.toast("已切换，键盘下次弹出生效")
                            }
                            render()
                        },
                    )
                }
            }
            render()

            ui.section(s.col, "实时预览", 20)
            s.col.addView(
                previewKv,
                LinearLayout.LayoutParams(-1, ui.dp(minOf(prefs.keyboardHeightDp, 210).toFloat()))
            )
            ui.hint(s.col, "上面这台就是上屏用的键盘本体，点方案它立刻换皮；这里只做展示，按键不会真的输入。")

            ui.hint(s.col, "方案同时改配色与几何：圆角、投影、键间距、空格圆角、回车是否填充。")
            ui.primaryButton(s.col, "打开键盘预览", gap = 14) {
                ui.a.startActivity(
                    Intent(ui.a, KeyboardPreviewActivity::class.java)
                        .putExtra("theme", prefs.theme)
                )
            }
        }
    }
}