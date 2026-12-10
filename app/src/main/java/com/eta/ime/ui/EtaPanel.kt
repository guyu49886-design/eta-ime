package com.eta.ime.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.eta.ime.ai.Prompt
import com.eta.ime.ai.PromptStore
import com.eta.ime.plugin.Plugin
import com.eta.ime.plugin.PluginAction

/** 面板形态：快捷动作菜单 / 提示词列表。 */
enum class Stage { MENU, PROMPTS }

/**
 * 面板配色：与设置页 Tokens 的浅色口径逐值一致（#E9F0EE 底 / #FFFFFF 卡 / #2F6F63 主色 /
 * #D8E9E4 主色浅底 / #16221E 正文 / #5F7A72 次要 / #E3EDE9 描边 / #F4F9F7 面板底）。
 * 键盘窗口不跟随系统深色切换，这里固定取值，保证和设置页截图对齐。
 */
private object Skin {
    var bg = 0xFFE9F0EE.toInt()
    var card = 0xFFFFFFFF.toInt()
    var panel = 0xFFF4F9F7.toInt()
    var accent = 0xFF2F6F63.toInt()
    var accentSoft = 0xFFD8E9E4.toInt()
    var ink = 0xFF16221E.toInt()
    var muted = 0xFF5F7A72.toInt()
    var hair = 0xFFE3EDE9.toInt()

    private var appliedDark: Boolean? = null

    /**
     * 跟随键盘当前是浅色还是深色。
     * 旧版这里写死浅色，注释还写着「键盘窗口不跟随系统深色切换」——
     * 结果深色主题下弹出一整块亮白面板，就是用户说的「UI 没适配深色」。
     */
    fun apply(dark: Boolean) {
        if (appliedDark == dark) return
        appliedDark = dark
        if (dark) {
            bg = 0xFF161A19.toInt()
            card = 0xFF23282A.toInt()
            panel = 0xFF1B201F.toInt()
            accent = 0xFF7FD6C2.toInt()
            accentSoft = 0xFF2A3B37.toInt()
            ink = 0xFFE8EFEA.toInt()
            muted = 0xFF94A8A0.toInt()
            hair = 0xFF303836.toInt()
        } else {
            bg = 0xFFE9F0EE.toInt()
            card = 0xFFFFFFFF.toInt()
            panel = 0xFFF4F9F7.toInt()
            accent = 0xFF2F6F63.toInt()
            accentSoft = 0xFFD8E9E4.toInt()
            ink = 0xFF16221E.toInt()
            muted = 0xFF5F7A72.toInt()
            hair = 0xFFE3EDE9.toInt()
        }
    }
}

/** 图标种类，全部在 24 单位坐标系里手绘。 */
private object Ico {
    const val POLISH = 0
    const val SHORTEN = 1
    const val TRANSLATE = 2
    const val CONTINUE = 3
    const val FORMAL = 4
    const val EXPLAIN = 5
    const val CLOSE = 6
    const val BACK = 7
    const val CHEVRON = 8
}

/**
 * 手绘线性图标：24 单位坐标系，1.7dp 线宽、圆角端点。
 * 不引用任何 drawable 资源，也不用 emoji 字符。
 */
private class Glyph(
    ctx: Context,
    private val kind: Int,
    color: Int,
    sizeDp: Float = 22f,
) : View(ctx) {

    private val side = (sizeDp * resources.displayMetrics.density).toInt().coerceAtLeast(8)
    // 画布按 side/24 缩放，线宽要同步除回，否则小图标会被描成一坨
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.7f * resources.displayMetrics.density * 24f / side
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = color
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(side, side)
    }

    override fun onDraw(c: Canvas) {
        val k = side / 24f
        c.save()
        c.scale(k, k)
        drawShape(c)
        c.restore()
    }

    private fun drawShape(c: Canvas) {
        when (kind) {
            // 润色：斜握的笔 + 一颗四角星
            Ico.POLISH -> {
                c.drawLine(4.5f, 19.5f, 13.2f, 10.8f, paint)
                c.drawLine(11.2f, 8.8f, 15.2f, 12.8f, paint)
                val star = Path()
                star.moveTo(17.8f, 3.2f)
                star.quadTo(18.7f, 5.7f, 21.2f, 6.6f)
                star.quadTo(18.7f, 7.5f, 17.8f, 10f)
                star.quadTo(16.9f, 7.5f, 14.4f, 6.6f)
                star.quadTo(16.9f, 5.7f, 17.8f, 3.2f)
                c.drawPath(star, paint)
            }
            // 精简：三行依次变短
            Ico.SHORTEN -> {
                c.drawLine(4f, 7f, 20f, 7f, paint)
                c.drawLine(7f, 12f, 17f, 12f, paint)
                c.drawLine(9.5f, 17f, 14.5f, 17f, paint)
            }
            // 翻译：地球（圆 + 经线 + 赤道）
            Ico.TRANSLATE -> {
                c.drawCircle(12f, 12f, 8.5f, paint)
                c.drawOval(RectF(7.6f, 3.5f, 16.4f, 20.5f), paint)
                c.drawLine(3.7f, 12f, 20.3f, 12f, paint)
            }
            // 续写：两行正文 + 右下角的加号
            Ico.CONTINUE -> {
                c.drawLine(4f, 6.5f, 19f, 6.5f, paint)
                c.drawLine(4f, 11.5f, 14f, 11.5f, paint)
                c.drawLine(17f, 14.5f, 17f, 20.5f, paint)
                c.drawLine(14f, 17.5f, 20f, 17.5f, paint)
            }
            // 正式：公文包
            Ico.FORMAL -> {
                c.drawRoundRect(RectF(3.5f, 8f, 20.5f, 20.5f), 2.5f, 2.5f, paint)
                c.drawRoundRect(RectF(9f, 4.5f, 15f, 9f), 1.6f, 1.6f, paint)
                c.drawLine(3.5f, 14f, 20.5f, 14f, paint)
                c.drawLine(10.6f, 12.4f, 13.4f, 12.4f, paint)
            }
            // 解释：灯泡
            Ico.EXPLAIN -> {
                c.drawCircle(12f, 9.5f, 5.5f, paint)
                c.drawLine(12f, 15f, 12f, 16.5f, paint)
                c.drawLine(9.4f, 16.5f, 14.6f, 16.5f, paint)
                c.drawLine(10.2f, 19.5f, 13.8f, 19.5f, paint)
            }
            // 关闭：叉
            Ico.CLOSE -> {
                c.drawLine(7.5f, 7.5f, 16.5f, 16.5f, paint)
                c.drawLine(16.5f, 7.5f, 7.5f, 16.5f, paint)
            }
            // 返回：左箭头
            Ico.BACK -> {
                c.drawLine(14.5f, 5f, 7.5f, 12f, paint)
                c.drawLine(7.5f, 12f, 14.5f, 19f, paint)
            }
            // 右尖角
            Ico.CHEVRON -> {
                c.drawLine(9.5f, 5.5f, 15.5f, 12f, paint)
                c.drawLine(15.5f, 12f, 9.5f, 18.5f, paint)
            }
        }
    }
}

/**
 * 键盘上方浮出的 Eta 快捷面板。
 *
 * 由 ImeService 直接 addView 到键盘容器，默认 GONE，调 [show] 展开、[hide] 收起。
 * 两种形态见 [Stage]：MENU 是 2×3 快捷动作网格 + 两个胶囊按钮，PROMPTS 是提示词列表。
 * 高度自适应内容，最多 46% 屏高，超出部分在内部 ScrollView 里滚动。
 *
 * 视觉：面板底 #F4F9F7、顶部圆角 24dp、外圈 0.5dp #E3EDE9 描边，卡片 20dp 圆角，
 * 分组小标 13sp 加粗 + 0.06 字距，和 Eta 设置页同一套设计语言。
 * 进场动画：上移 24dp + alpha 0→1，220ms，cubic-bezier(0.2,0,0,1)，用 Choreographer 自驱。
 */
class EtaPanel(ctx: Context, palette: com.eta.ime.keyboard.Palette) : FrameLayout(ctx) {

    init {
        // 必须在任何子 View 取色之前执行
        Skin.apply(palette.dark)
    }


    /** 用户点了某个提示词（菜单网格或提示词列表都会走这里）。 */
    var onAction: ((Prompt) -> Unit)? = null

    /** 「去 Eta 对话」。 */
    var onOpenEta: (() -> Unit)? = null

    /** 面板被收起（点了 × 或外部调 [hide]）。 */
    var onDismiss: (() -> Unit)? = null

    /** 「管理」按钮，默认空实现，接上后跳设置页的提示词管理。 */
    var onManage: (() -> Unit)? = null

    /** 用户点了某条插件动作；插件与动作一起回给 ImeService 执行。 */
    var onPluginAction: ((Plugin, PluginAction) -> Unit)? = null

    /**
     * 可执行的插件动作（由 ImeService 在后台筛好塞进来：只含已启用插件的、
     * 未被 plugin_actions_off 关掉的、类型认识的动作；每条 actions 已裁成可用子集）。
     * 空表时「插件动作」整段不出现，不留空行。
     */
    private var plugins: List<Plugin> = emptyList()

    private val density = resources.displayMetrics.density
    private var store: PromptStore? = null
    private var stage = Stage.MENU
    private var frame: Choreographer.FrameCallback? = null

    /** 面板主体，宽高由 [onMeasure] 统一控制。 */
    private val column = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(8), dp(14), dp(12))
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Skin.panel
    }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.5f * density
        color = Skin.hair
    }
    private val fillPath = Path()
    private val edgePath = Path()
    private val rect = RectF()

    init {
        // View 新建默认就是 VISIBLE，这里必须显式收起，否则键盘一出来面板就盖在上面
        visibility = GONE
        // 背景完全自绘，需要关掉 ViewGroup 的「无背景不绘制」优化
        setWillNotDraw(false)
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        rebuild()
    }

    // ---------------- 对外 ----------------

    /** 当前形态，ImeService 可用它判断返回键该收面板还是切形态。 */
    val currentStage: Stage get() = stage

    /** 展开面板到指定形态。 */
    fun show(stage: Stage) {
        this.stage = stage
        if (store == null) store = PromptStore(context)
        rebuild()
        // 先摆到起始位再显示，避免第一帧闪一下
        alpha = 0f
        translationY = dpf(24f)
        visibility = VISIBLE
        animateIn()
    }

    /** 收起面板；会回调 [onDismiss]（重复调用是安全的）。 */
    fun hide() {
        if (visibility != VISIBLE) return
        cancelAnim()
        visibility = GONE
        translationY = 0f
        alpha = 1f
        onDismiss?.invoke()
    }

    /** 数据变了（增删改、启停）后重建内容；面板收起时也会重建，下次 show 直接是新的。 */
    fun update(store: PromptStore) {
        this.store = store
        rebuild()
    }

    /**
     * 换一份插件动作列表并重建。ImeService 在后台 scan() 完再调这里（主线程），
     * 面板自己不碰磁盘。
     */
    fun updatePlugins(list: List<Plugin>) {
        plugins = list
        rebuild()
    }

    // ---------------- 结构 ----------------

    private fun rebuild() {
        val s = store ?: PromptStore(context).also { store = it }
        column.removeAllViews()
        column.addView(header())
        column.addView(body(s))
    }

    /** 顶部一行：可选返回箭头 + 标题 + 「管理」（仅 PROMPTS）+ 关闭。 */
    private fun header(): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (stage == Stage.PROMPTS) {
            row.addView(iconButton(Ico.BACK, 18f, Skin.ink) { goStage(Stage.MENU) })
        }
        val title = label(if (stage == Stage.MENU) "交给 Eta" else "提示词", 17f, Skin.ink, true)
        if (stage == Stage.PROMPTS) title.setPadding(dp(2), 0, 0, 0)
        row.addView(title, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (stage == Stage.PROMPTS) {
            row.addView(
                label("管理", 13f, Skin.accent, true).apply {
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    isClickable = true
                    setOnClickListener { onManage?.invoke() }
                }
            )
        }
        row.addView(iconButton(Ico.CLOSE, 16f, Skin.muted) { hide() })
        return row.also { it.layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(40)) }
    }

    /** 可滚动主体。 */
    private fun body(s: PromptStore): View {
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(0, dp(2), 0, 0)
        }
        val content = if (stage == Stage.MENU) menuBody(s) else promptsBody(s)
        scroll.addView(content, ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return scroll.also {
            it.layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
    }

    // ---------------- MENU ----------------

    private fun menuBody(s: PromptStore): View {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        // 分组小标：13sp 加粗、0.06 字距，和设置页一致
        box.addView(
            label("快捷动作", 13f, Skin.muted, true).apply {
                letterSpacing = 0.06f
                setPadding(dp(6), dp(6), 0, dp(8))
            }
        )

        val items = s.all().filter { it.builtin && it.enabled }
        if (items.isEmpty()) {
            box.addView(
                label("所有快捷动作都已停用", 13f, Skin.muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(16), 0, dp(18))
                },
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
        } else {
            val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            val rows = (items.size + 1) / 2
            for (r in 0 until rows) {
                val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0..1) {
                    val idx = r * 2 + c
                    val lp = LinearLayout.LayoutParams(0, dp(64), 1f)
                    if (c == 0) lp.marginEnd = dp(8)
                    if (idx < items.size) {
                        line.addView(menuCell(items[idx]), lp)
                    } else {
                        // 补一个空位，保证最后一格不会被拉伸成整行
                        line.addView(View(context), lp)
                    }
                }
                val rowLp = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                if (r > 0) rowLp.topMargin = dp(8)
                grid.addView(line, rowLp)
            }
            box.addView(grid, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        val pills = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        pills.addView(
            pill("提示词库", Skin.accentSoft, Skin.accent, true) { goStage(Stage.PROMPTS) },
            LinearLayout.LayoutParams(0, dp(42), 1f).also { it.marginEnd = dp(8) }
        )
        pills.addView(
            pill("去 Eta 对话", Skin.accent, 0xFFFFFFFF.toInt(), false) { onOpenEta?.invoke() },
            LinearLayout.LayoutParams(0, dp(42), 1f)
        )
        box.addView(
            pills,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).also {
                it.topMargin = dp(10)
            }
        )
        return box
    }

    /** 网格卡片：44dp 图标块 + 名称 + 一句说明。 */
    private fun menuCell(p: Prompt): View {
        val cell = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(8), dp(9), dp(8))
            background = rippleBg(20f, Skin.card)
            isClickable = true
            setOnClickListener { onAction?.invoke(p) }
        }
        val iconBox = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dpf(14f)
                setColor(Skin.accentSoft)
            }
        }
        iconBox.addView(
            Glyph(context, glyphOf(p.id), Skin.accent, 22f),
            LayoutParams(dp(22), dp(22)).also { it.gravity = Gravity.CENTER }
        )
        cell.addView(iconBox, LinearLayout.LayoutParams(dp(44), dp(44)))

        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(p.name, 14f, Skin.ink, true))
        texts.addView(
            label(descOf(p.id), 11f, Skin.muted).apply {
                setPadding(0, dp(3), 0, 0)
            }
        )
        cell.addView(
            texts,
            LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).also { it.marginStart = dp(9) }
        )
        return cell
    }

    // ---------------- PROMPTS ----------------

    private fun promptsBody(s: PromptStore): View {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        val list = s.enabled()
        if (list.isEmpty()) {
            box.addView(
                label("还没有启用的提示词，去设置里加一条", 13f, Skin.muted).apply {
                    gravity = Gravity.CENTER
                    maxLines = 2
                    setPadding(dp(6), dp(26), dp(6), dp(30))
                },
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
        } else {
            box.addView(
                card {
                    list.forEachIndexed { i, p ->
                        if (i > 0) addView(hairLine(), hairLp())
                        addView(promptRow(p))
                    }
                },
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
        }

        // 插件动作：没有可用动作时整段（小标 + 卡片）都不加，不留空行
        val rows = plugins.flatMap { pl -> pl.actions.map { pl to it } }
        if (rows.isNotEmpty()) {
            box.addView(
                label("插件动作", 13f, Skin.muted, true).apply {
                    letterSpacing = 0.06f
                    setPadding(dp(6), dp(14), 0, dp(8))
                },
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
            box.addView(
                card {
                    rows.forEachIndexed { i, (pl, a) ->
                        if (i > 0) addView(hairLine(), hairLp())
                        addView(pluginRow(pl, a))
                    }
                },
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
        }
        return box
    }

    /** 白底 20dp 圆角卡片；行间分隔线由调用方自己塞。 */
    private fun card(content: LinearLayout.() -> Unit): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dpf(20f)
                setColor(Skin.card)
            }
            clipToOutline = true
            content()
        }

    private fun hairLine(): View = View(context).apply { setBackgroundColor(Skin.hair) }

    private fun hairLp(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, hairPx()).also {
            it.marginStart = dp(14)
        }

    /** 列表行：名称 16sp 粗 + 副标 12.5sp 次要色、单行省略（提示词与插件动作同一套）。 */
    private fun listRow(title: String, sub: String, onClick: () -> Unit): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = RippleDrawable(
                ColorStateList.valueOf(0x142F6F63),
                null,
                GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()) }
            )
            isClickable = true
            setOnClickListener { onClick() }
        }
        row.addView(label(title, 16f, Skin.ink, true))
        row.addView(
            label(sub, 12.5f, Skin.muted).apply {
                setPadding(0, dp(3), 0, 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        )
        return row
    }

    private fun promptRow(p: Prompt): View =
        listRow(p.name, summaryOf(p.template)) { onAction?.invoke(p) }

    /** 插件动作行：标题「插件 · 动作」，副标「类型 · payload 摘要」。 */
    private fun pluginRow(pl: Plugin, a: PluginAction): View =
        listRow("${pl.name} · ${a.name}", "${a.typeLabel} · ${a.summary()}") {
            onPluginAction?.invoke(pl, a)
        }

    private fun summaryOf(template: String): String =
        template.replace("{text}", "…")
            .replace('\n', ' ')
            .replace("  ", " ")
            .trim()

    // ---------------- 交互 ----------------

    private fun goStage(next: Stage) {
        if (stage == next) return
        stage = next
        rebuild()
        // 切形态时内容高度可能变，请求重新测量；不用位移动画，避免和进场动画打架
        requestLayout()
    }

    // ---------------- 动画 ----------------

    /**
     * 进场：translationY 24dp → 0、alpha 0 → 1，220ms，cubic-bezier(0.2,0,0,1)。
     * 直接吃 Choreographer 的帧回调，不走 ValueAnimator，免得被系统动画时长缩放带偏。
     */
    private fun animateIn() {
        cancelAnim()
        val duration = 220f
        val start = System.nanoTime()
        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                val t = ((frameTimeNanos - start) / 1_000_000f / duration).coerceIn(0f, 1f)
                val e = curve(t)
                translationY = dpf(24f) * (1f - e)
                alpha = e
                if (t < 1f) {
                    Choreographer.getInstance().postFrameCallback(this)
                } else {
                    translationY = 0f
                    alpha = 1f
                    frame = null
                }
            }
        }
        frame = cb
        Choreographer.getInstance().postFrameCallback(cb)
    }

    private fun cancelAnim() {
        frame?.let { Choreographer.getInstance().removeFrameCallback(it) }
        frame = null
    }

    /**
     * cubic-bezier(0.2, 0, 0, 1) 的 y(u)：先对 x 分量二分反解参数 s，再取 y。
     * x(s) = 3(1-s)²s·0.2 + s³，y(s) = 3(1-s)s² + s³。
     */
    private fun curve(u: Float): Float {
        if (u <= 0f) return 0f
        if (u >= 1f) return 1f
        var lo = 0f
        var hi = 1f
        var s = u
        repeat(16) {
            val x = 0.6f * (1f - s) * (1f - s) * s + s * s * s
            if (x < u) lo = s else hi = s
            s = (lo + hi) * 0.5f
        }
        return 3f * (1f - s) * s * s + s * s * s
    }

    // ---------------- 测量与绘制 ----------------

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = View.MeasureSpec.getSize(widthMeasureSpec)
        val mode = View.MeasureSpec.getMode(heightMeasureSpec)
        // 最多 46% 屏高，超出交给内部 ScrollView
        val cap = (resources.displayMetrics.heightPixels * 0.46f).toInt().coerceAtLeast(dp(160))
        column.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST)
        )
        val h = if (mode == View.MeasureSpec.EXACTLY)
            View.MeasureSpec.getSize(heightMeasureSpec)
        else
            column.measuredHeight.coerceAtMost(cap)
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = (b - t).coerceAtMost(column.measuredHeight)
        column.layout(0, 0, w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val r = dpf(24f)
        val radii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)

        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        fillPath.reset()
        fillPath.addRoundRect(rect, radii, Path.Direction.CW)
        canvas.drawPath(fillPath, bgPaint)

        // 0.5dp 外描边：路径内缩半个线宽，避免被裁掉一半
        val inset = 0.25f * density
        rect.set(inset, inset, width - inset, height - inset)
        edgePath.reset()
        edgePath.addRoundRect(rect, radii, Path.Direction.CW)
        canvas.drawPath(edgePath, edgePaint)
    }

    override fun onDetachedFromWindow() {
        cancelAnim()
        super.onDetachedFromWindow()
    }

    // ---------------- 小工具 ----------------

    private fun iconButton(kind: Int, glyphDp: Float, color: Int, onClick: () -> Unit): View {
        val box = FrameLayout(context).apply {
            background = RippleDrawable(
                ColorStateList.valueOf(0x1A2F6F63),
                null,
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFFFFFFFF.toInt())
                }
            )
            isClickable = true
            setOnClickListener { onClick() }
        }
        box.addView(
            Glyph(context, kind, color, glyphDp),
            LayoutParams(dp(glyphDp.toInt()), dp(glyphDp.toInt())).also { it.gravity = Gravity.CENTER }
        )
        return box.also { it.layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)) }
    }

    private fun pill(text: String, bgColor: Int, fgColor: Int, chevron: Boolean, onClick: () -> Unit): View {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            background = rippleBg(21f, bgColor)
            isClickable = true
            setOnClickListener { onClick() }
        }
        box.addView(label(text, 13.5f, fgColor, true))
        if (chevron) {
            box.addView(
                Glyph(context, Ico.CHEVRON, fgColor, 13f),
                LinearLayout.LayoutParams(dp(13), dp(13)).also { it.marginStart = dp(2) }
            )
        }
        return box
    }

    /** 卡片底 + 按压水波纹。 */
    private fun rippleBg(radiusDp: Float, color: Int): RippleDrawable {
        val r = dpf(radiusDp)
        val content = GradientDrawable().apply {
            cornerRadius = r
            setColor(color)
        }
        val mask = GradientDrawable().apply {
            cornerRadius = r
            setColor(0xFFFFFFFF.toInt())
        }
        return RippleDrawable(ColorStateList.valueOf(0x1A2F6F63), content, mask)
    }

    private fun label(text: String, sp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(color)
            typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

    /** 内置动作 id → 图标。 */
    private fun glyphOf(id: String): Int = when (id) {
        "polish" -> Ico.POLISH
        "shorten" -> Ico.SHORTEN
        "translate" -> Ico.TRANSLATE
        "continue" -> Ico.CONTINUE
        "formal" -> Ico.FORMAL
        "explain" -> Ico.EXPLAIN
        else -> Ico.POLISH
    }

    /** 内置动作 id → 一句说明（网格卡片第二行）。 */
    private fun descOf(id: String): String = when (id) {
        "polish" -> "更通顺自然"
        "shorten" -> "压到一半长度"
        "translate" -> "中英互译"
        "continue" -> "接着写两三句"
        "formal" -> "书面表达"
        "explain" -> "三句话讲清"
        else -> "改写文本"
    }

    private fun hairPx(): Int = (0.5f * density).toInt().coerceAtLeast(1)

    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    private fun dpf(v: Float): Float = v * density
}
