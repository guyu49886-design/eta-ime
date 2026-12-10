package com.eta.ime.ui

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/**
 * 设置页的视觉底座（回退到 1.3.0 那套）：
 * 中性浅灰底 + 顶部一道极淡渐变 + 纯白大圆角卡片 + 发丝线，
 * 一级入口走「大字号标题 / 副标题 / 右侧 chevron」，底部是悬浮的玻璃 Dock。
 * 全部原生 View + Canvas 手绘，不引 AndroidX / Compose。
 */
object Tokens {
    var dark = false
        private set

    /** 页面底色，也是渐变的终点 */
    var bg = 0xFFF4F5F7.toInt()
        private set
    /** 页面顶部渐变的起点，只比底色亮一线 */
    var bgTop = 0xFFFAFBFB.toInt()
        private set
    var card = 0xFFFFFFFF.toInt()
        private set
    var cardAlt = 0xFFF1F3F6.toInt()
        private set
    var ink = 0xFF11161B.toInt()
        private set
    var muted = 0xFF5F6B78.toInt()
        private set
    /** 强调色：沿用 v1.4 的 #2F6F63，不换语义色 */
    var accent = 0xFF2F6F63.toInt()
        private set
    var accentSoft = 0xFFE7F1ED.toInt()
        private set
    /** 发丝线：浅色下几乎只剩一层雾 */
    var hair = 0xFFEDEFF3.toInt()
        private set
    var danger = 0xFFB3352A.toInt()
        private set
    var sectionInk = 0xFF5F6B78.toInt()
        private set

    /** Dock 玻璃底 / 描边 / 选中胶囊 / chevron */
    var dock = 0xFCFFFFFF.toInt()
        private set
    var dockStroke = 0x14000000
        private set
    var dockPill = 0xFFEAF1EF.toInt()
        private set
    var dockPillStroke = 0x3D2F6F63
        private set
    var chev = 0xFFC3CAD3.toInt()
        private set
    /** 强调色上的前景（主按钮文字、选中 chip 文字） */
    var onAccent = 0xFFFFFFFF.toInt()
        private set

    fun set(darkMode: Boolean) {
        dark = darkMode
        if (darkMode) {
            bg = 0xFF101215.toInt()
            bgTop = 0xFF15181D.toInt()
            card = 0xFF1A1D22.toInt()
            cardAlt = 0xFF23272E.toInt()
            ink = 0xFFE9EDF3.toInt()
            muted = 0xFF98A2B0.toInt()
            accent = 0xFF6FD3BE.toInt()
            accentSoft = 0xFF22322D.toInt()
            hair = 0xFF262A31.toInt()
            danger = 0xFFFF9A8A.toInt()
            sectionInk = 0xFF98A2B0.toInt()
            dock = 0xFC1A1E24.toInt()
            dockStroke = 0x1FFFFFFF
            dockPill = 0xFF324649.toInt()
            dockPillStroke = 0x666FD3BE
            chev = 0xFF59616D.toInt()
            onAccent = 0xFF0F1216.toInt()
        } else {
            bg = 0xFFF4F5F7.toInt()
            bgTop = 0xFFFAFBFB.toInt()
            card = 0xFFFFFFFF.toInt()
            cardAlt = 0xFFF1F3F6.toInt()
            ink = 0xFF11161B.toInt()
            muted = 0xFF5F6B78.toInt()
            accent = 0xFF2F6F63.toInt()
            accentSoft = 0xFFE7F1ED.toInt()
            hair = 0xFFEDEFF3.toInt()
            danger = 0xFFB3352A.toInt()
            sectionInk = 0xFF5F6B78.toInt()
            dock = 0xFCFFFFFF.toInt()
            dockStroke = 0x14000000
            dockPill = 0xFFEAF1EF.toInt()
            dockPillStroke = 0x3D2F6F63
            chev = 0xFFC3CAD3.toInt()
            onAccent = 0xFFFFFFFF.toInt()
        }
    }

    /** 整页背景：顶部极淡渐变落到中性底色。一层 GradientDrawable，不占位图内存 */
    fun backdrop(): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(bgTop, bg),
    )
}

object Icons {
    const val HOME = 0
    const val SLIDERS = 1
    const val PALETTE = 2
    const val GEAR = 3
    const val PENCIL = 4
    const val KEYBOARD = 5
    const val GRID = 6
    const val DOWNLOAD = 7
    const val WAVE = 8
    const val CLIPBOARD = 9
    const val AUTOFILL = 10
    const val TEXTEDIT = 11
    const val VIBRATE = 12
    const val NOTE = 13
    const val BOOK = 14
    const val CLOUD = 15
    const val BOTTOMBAR = 16
    const val DOTS = 17
    const val SPARKLE = 18
    const val SHIELD = 19
    const val LINK = 20
    const val BELL = 21
    const val ROOT = 22
    const val CHECK = 23
    const val BRUSH = 24
    const val LAYERS = 25
    const val BACK = 26
    const val PLUS = 27
    const val CLOSE = 28
    const val REFRESH = 29
    const val SEND = 30
}

/** 22dp 见方的手绘线性图标，跟随卡片主色 */
class GlyphView(
    private val ctx: android.content.Context,
    private val kind: Int,
    private val color: Int,
    sizeDp: Float = 22f,
) : View(ctx) {
    private val side = (sizeDp * resources.displayMetrics.density).toInt()
    // 画布按 side/24 缩放，所以线宽也要除以这个系数，否则小图标会被描成黑块
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.7f * resources.displayMetrics.density * 24f / side
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = color
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = color
    }

    /** 换色（底部导航 / 选中态用），不动尺寸 */
    fun tint(c: Int) {
        p.color = c
        fill.color = c
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(side, side)

    override fun onDraw(c: Canvas) {
        val s = side.toFloat()
        c.save()
        val k = s / 24f
        c.scale(k, k)
        drawGlyph(c)
        c.restore()
    }

    private fun drawGlyph(c: Canvas) {
        when (kind) {
            Icons.HOME -> {
                p.style = Paint.Style.STROKE
                c.drawPath(Path().apply {
                    moveTo(3.5f, 11f); lineTo(12f, 3.5f); lineTo(20.5f, 11f)
                }, p)
                c.drawRoundRect(RectF(5.5f, 10.5f, 18.5f, 20.5f), 2.5f, 2.5f, p)
            }
            Icons.SLIDERS -> {
                for (i in 0..2) {
                    val y = 6f + i * 6f
                    c.drawLine(3f, y, 21f, y, p)
                    fill.color = p.color
                    c.drawCircle(if (i == 0) 8f else if (i == 1) 15f else 11f, y, 2.2f, fill)
                }
            }
            Icons.PALETTE -> {
                c.drawCircle(12f, 12f, 8.5f, p)
                fill.color = p.color
                c.drawCircle(9f, 9.5f, 1.6f, fill)
                c.drawCircle(15.2f, 9.2f, 1.6f, fill)
                c.drawCircle(8.3f, 14.4f, 1.6f, fill)
            }
            Icons.GEAR -> {
                // 齿轮：外圈 + 8 个齿 + 中心孔。只有放射线会画成太阳，必须有圈和孔
                c.drawCircle(12f, 12f, 6.9f, p)
                for (i in 0 until 8) {
                    val a = Math.PI / 4 * i
                    val r1 = 6.9f
                    val r2 = 9.7f
                    c.drawLine(
                        12f + (Math.cos(a) * r1).toFloat(), 12f + (Math.sin(a) * r1).toFloat(),
                        12f + (Math.cos(a) * r2).toFloat(), 12f + (Math.sin(a) * r2).toFloat(), p
                    )
                }
                c.drawCircle(12f, 12f, 2.3f, p)
            }
            Icons.PENCIL -> {
                c.drawLine(5f, 19f, 17.5f, 6.5f, p)
                c.drawLine(15f, 4.5f, 19.5f, 9f, p)
                c.drawLine(4f, 20f, 8.5f, 19f, p)
            }
            Icons.KEYBOARD -> {
                c.drawRoundRect(RectF(2.5f, 6.5f, 21.5f, 17.5f), 3f, 3f, p)
                fill.color = p.color
                for (i in 0..4) c.drawCircle(6f + i * 3f, 10.2f, 0.9f, fill)
                for (i in 0..4) c.drawCircle(6f + i * 3f, 13.8f, 0.9f, fill)
                p.style = Paint.Style.STROKE
                c.drawLine(8f, 16.6f, 16f, 16.6f, p)
            }
            Icons.GRID -> {
                c.drawRoundRect(RectF(3.5f, 3.5f, 10.5f, 10.5f), 2f, 2f, p)
                c.drawRoundRect(RectF(13.5f, 3.5f, 20.5f, 10.5f), 2f, 2f, p)
                c.drawRoundRect(RectF(3.5f, 13.5f, 10.5f, 20.5f), 2f, 2f, p)
                c.drawRoundRect(RectF(13.5f, 13.5f, 20.5f, 20.5f), 2f, 2f, p)
            }
            Icons.DOWNLOAD -> {
                c.drawLine(12f, 3.5f, 12f, 14.5f, p)
                c.drawLine(7.5f, 10.5f, 12f, 15f, p)
                c.drawLine(16.5f, 10.5f, 12f, 15f, p)
                c.drawLine(4f, 19.5f, 20f, 19.5f, p)
            }
            Icons.WAVE -> {
                val path = Path()
                path.moveTo(2.5f, 14f)
                path.cubicTo(5.5f, 4f, 8.5f, 4f, 11f, 12f)
                path.cubicTo(13.5f, 20f, 17f, 20f, 21.5f, 9f)
                c.drawPath(path, p)
            }
            Icons.CLIPBOARD -> {
                c.drawRoundRect(RectF(4.5f, 4.5f, 19.5f, 20.5f), 3f, 3f, p)
                c.drawRoundRect(RectF(8.5f, 2.5f, 15.5f, 6.5f), 1.5f, 1.5f, p)
            }
            Icons.AUTOFILL -> {
                c.drawRoundRect(RectF(3.5f, 5.5f, 20.5f, 18.5f), 3f, 3f, p)
                c.drawLine(7f, 10f, 14f, 10f, p)
                c.drawLine(7f, 14f, 11.5f, 14f, p)
                fill.color = p.color
                c.drawCircle(17f, 14f, 1.6f, fill)
            }
            Icons.TEXTEDIT -> {
                c.drawLine(3.5f, 6f, 16f, 6f, p)
                c.drawLine(3.5f, 11f, 13f, 11f, p)
                c.drawLine(3.5f, 16f, 11f, 16f, p)
                c.drawLine(15.5f, 19f, 20.5f, 14f, p)
            }
            Icons.VIBRATE -> {
                c.drawRoundRect(RectF(7.5f, 3.5f, 16.5f, 20.5f), 2.5f, 2.5f, p)
                c.drawLine(3f, 9f, 3f, 15f, p)
                c.drawLine(21f, 9f, 21f, 15f, p)
            }
            Icons.NOTE -> {
                c.drawRoundRect(RectF(4.5f, 3.5f, 19.5f, 20.5f), 3f, 3f, p)
                c.drawLine(8f, 9f, 16f, 9f, p)
                c.drawLine(8f, 13f, 16f, 13f, p)
                c.drawLine(8f, 17f, 12.5f, 17f, p)
            }
            Icons.BOOK -> {
                val path = Path()
                path.moveTo(12f, 6f)
                path.cubicTo(9f, 4f, 5.5f, 4.5f, 4f, 5.5f)
                path.lineTo(4f, 19f)
                path.cubicTo(6f, 18f, 9f, 18f, 12f, 19.5f)
                path.cubicTo(15f, 18f, 18f, 18f, 20f, 19f)
                path.lineTo(20f, 5.5f)
                path.cubicTo(18.5f, 4.5f, 15f, 4f, 12f, 6f)
                c.drawPath(path, p)
                c.drawLine(12f, 6f, 12f, 19.5f, p)
            }
            Icons.CLOUD -> {
                c.drawArc(RectF(4f, 8f, 12f, 16f), 150f, 220f, false, p)
                c.drawArc(RectF(9f, 5f, 20f, 15f), 190f, 190f, false, p)
                c.drawLine(6f, 14.5f, 17f, 14.5f, p)
                c.drawLine(12f, 13f, 12f, 20f, p)
                c.drawLine(9.5f, 17.5f, 12f, 20f, p)
                c.drawLine(14.5f, 17.5f, 12f, 20f, p)
            }
            Icons.BOTTOMBAR -> {
                c.drawRoundRect(RectF(2.5f, 4.5f, 21.5f, 19.5f), 3f, 3f, p)
                c.drawLine(2.5f, 14f, 21.5f, 14f, p)
                fill.color = p.color
                for (i in 0..3) c.drawCircle(6.5f + i * 3.7f, 17f, 0.9f, fill)
            }
            Icons.DOTS -> {
                fill.color = p.color
                for (i in 0..2) c.drawCircle(6f + i * 6f, 12f, 1.8f, fill)
            }
            Icons.SPARKLE -> {
                // 描边版四角星：与其它线性图标同风格，实心会显得比整行都重
                val path = Path()
                path.moveTo(12f, 3.2f)
                path.quadTo(13.2f, 10.8f, 20.8f, 12f)
                path.quadTo(13.2f, 13.2f, 12f, 20.8f)
                path.quadTo(10.8f, 13.2f, 3.2f, 12f)
                path.quadTo(10.8f, 10.8f, 12f, 3.2f)
                c.drawPath(path, p)
                fill.color = p.color
                c.drawCircle(19.2f, 4.9f, 1.1f, fill)
            }
            Icons.SHIELD -> {
                val path = Path()
                path.moveTo(12f, 3f)
                path.lineTo(19.5f, 6f)
                path.lineTo(19.5f, 12f)
                path.cubicTo(19.5f, 17f, 16f, 20f, 12f, 21.5f)
                path.cubicTo(8f, 20f, 4.5f, 17f, 4.5f, 12f)
                path.lineTo(4.5f, 6f)
                path.close()
                c.drawPath(path, p)
                c.drawLine(8.6f, 12f, 11f, 14.5f, p)
                c.drawLine(11f, 14.5f, 15.6f, 9.5f, p)
            }
            Icons.LINK -> {
                c.drawCircle(9f, 12f, 5.5f, p)
                c.drawCircle(15f, 12f, 5.5f, p)
            }
            Icons.BELL -> {
                c.drawArc(RectF(5f, 3f, 19f, 17f), 180f, 180f, false, p)
                c.drawLine(5f, 11f, 5f, 17f, p)
                c.drawLine(19f, 11f, 19f, 17f, p)
                c.drawLine(3.5f, 17f, 20.5f, 17f, p)
                c.drawArc(RectF(10f, 17f, 14f, 21f), 0f, 180f, false, p)
            }
            Icons.ROOT -> {
                c.drawRoundRect(RectF(2.5f, 4.5f, 21.5f, 19.5f), 3f, 3f, p)
                c.drawLine(6.5f, 9.5f, 10f, 12f, p)
                c.drawLine(10f, 12f, 6.5f, 14.5f, p)
                c.drawLine(12.5f, 15f, 17f, 15f, p)
            }
            Icons.CHECK -> {
                c.drawLine(4.5f, 12.5f, 9.5f, 17.5f, p)
                c.drawLine(9.5f, 17.5f, 19.5f, 6.5f, p)
            }
            Icons.BRUSH -> {
                c.drawRoundRect(RectF(4.5f, 3.5f, 19.5f, 20.5f), 6f, 6f, p)
                c.drawLine(8f, 9f, 16f, 9f, p)
                c.drawLine(8f, 13f, 13f, 13f, p)
            }
            Icons.LAYERS -> {
                c.drawLine(12f, 3f, 21f, 8f, p)
                c.drawLine(21f, 8f, 12f, 13f, p)
                c.drawLine(12f, 13f, 3f, 8f, p)
                c.drawLine(3f, 8f, 12f, 3f, p)
                c.drawLine(3f, 13f, 12f, 18f, p)
                c.drawLine(12f, 18f, 21f, 13f, p)
            }
            Icons.BACK -> {
                c.drawLine(15f, 5f, 8.5f, 12f, p)
                c.drawLine(8.5f, 12f, 15f, 19f, p)
            }
            Icons.PLUS -> {
                c.drawLine(12f, 5f, 12f, 19f, p)
                c.drawLine(5f, 12f, 19f, 12f, p)
            }
            Icons.CLOSE -> {
                c.drawLine(6.5f, 6.5f, 17.5f, 17.5f, p)
                c.drawLine(17.5f, 6.5f, 6.5f, 17.5f, p)
            }
            Icons.REFRESH -> {
                c.drawArc(RectF(4.5f, 4.5f, 19.5f, 19.5f), 40f, 280f, false, p)
                c.drawLine(19.2f, 4.2f, 19.6f, 9.2f, p)
                c.drawLine(19.6f, 9.2f, 14.8f, 8f, p)
            }
            Icons.SEND -> {
                c.drawLine(4f, 12f, 20f, 4.5f, p)
                c.drawLine(20f, 4.5f, 14.5f, 20f, p)
                c.drawLine(14.5f, 20f, 11.4f, 12.6f, p)
                c.drawLine(11.4f, 12.6f, 4f, 12f, p)
            }
        }
    }
}

/** 自驱动动画，别系统动画时长缩放影响 */
class Mover(
    private val durationMs: Float,
    private val step: (Float) -> Unit,
    private val end: () -> Unit = {},
) : Choreographer.FrameCallback {
    private var startNanos = 0L
    private var dead = false

    fun start() {
        dead = false
        startNanos = System.nanoTime()
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun cancel() {
        dead = true
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (dead) return
        val t = ((frameTimeNanos - startNanos) / 1_000_000f / durationMs).coerceIn(0f, 1f)
        step(ease(t))
        if (t < 1f) Choreographer.getInstance().postFrameCallback(this)
        else {
            step(1f)
            end()
        }
    }

    companion object {
        fun ease(t: Float): Float {
            if (t <= 0f) return 0f
            if (t >= 1f) return 1f
            val c = if (t < 0.5f) 4f * t * t * t
            else 1f - Math.pow((-2f * t + 2f).toDouble(), 3.0).toFloat() / 2f
            val settle = if (t > 0.72f)
                0.05f * kotlin.math.sin(Math.PI * ((t - 0.72f) / 0.28f).toDouble()).toFloat()
            else 0f
            return c + settle
        }
    }
}

/** 页面骨架：根容器 + 内容滚动区 + 可选底部导航 */
class Screen(
    val root: FrameLayout,
    val scroll: ScrollView,
    val col: LinearLayout,
    val nav: NavBar?,
)

/** 设置页组件集合：中性底 + 纯白大圆角卡片 + 发丝线 */
class Ui(val a: Activity) {

    val density = a.resources.displayMetrics.density

    fun dp(v: Float): Int = (v * density + 0.5f).toInt()

    fun text(
        s: String, size: Float, color: Int, bold: Boolean = false,
        mono: Boolean = false, spacing: Float = 0f,
    ): TextView = TextView(a).apply {
        text = s
        setTextSize(size)
        setTextColor(color)
        typeface = Typeface.create(
            if (mono) "monospace" else "sans-serif",
            if (bold) Typeface.BOLD else Typeface.NORMAL
        )
        if (spacing > 0f) letterSpacing = spacing
        includeFontPadding = false
    }

    private fun ripple(): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(if (Tokens.dark) 0x26FFFFFF else 0x0F11161B), null, null
    )

    /** 卡片底：纯白 / 深灰，圆角 24dp，1px 极淡发丝边 */
    private fun cardBg(radius: Float = 24f): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(Tokens.card)
        setStroke(dp(1f), Tokens.hair)
    }

    // ---------------- 骨架 ----------------

    /** 带底部悬浮 Dock 的主页面 */
    fun screen(
        title: String,
        selected: Int,
        tabs: List<Pair<Int, String>> = DEFAULT_TABS,
        onPick: (Int) -> Unit = {},
    ): Screen {
        val root = FrameLayout(a).apply {
            background = Tokens.backdrop()
            clipChildren = false
        }

        val scroll = ScrollView(a).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            // 底部给悬浮 Dock 让位：Dock 高 64 + 距底 12 + 一点呼吸
            setPadding(dp(18f), dp(24f), dp(18f), dp(108f))
        }
        scroll.addView(col, ViewGroup.LayoutParams(-1, -2))
        col.addView(text(title, 30f, Tokens.ink, bold = true).apply {
            letterSpacing = -0.02f
            setPadding(dp(4f), dp(2f), 0, dp(16f))
        })
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        val nav = NavBar(this, tabs, selected)
        nav.onPick = onPick
        root.addView(nav, FrameLayout.LayoutParams(-1, dp(64f)).also {
            it.gravity = Gravity.BOTTOM
            // 距底 12dp、左右 16dp，剩下的交给根容器的 inset padding
            it.setMargins(dp(16f), 0, dp(16f), dp(12f))
        })
        return Screen(root, scroll, col, nav)
    }

    /** 二级页：返回箭头 + 大标题 + 可选右上角动作 */
    fun subScreen(
        title: String,
        onBack: () -> Unit,
        action: Int? = null,
        onAction: () -> Unit = {},
    ): Screen {
        val root = FrameLayout(a).apply { background = Tokens.backdrop() }

        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(14f), dp(10f), dp(6f))
        }
        val back = FrameLayout(a).apply {
            isClickable = true
            setOnClickListener { onBack() }
            addView(GlyphView(a, Icons.BACK, Tokens.ink, 24f), FrameLayout.LayoutParams(
                dp(24f), dp(24f)
            ).also { it.gravity = Gravity.CENTER })
        }
        pressable(back, 0.9f)
        head.addView(back, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        head.addView(text(title, 22f, Tokens.ink, bold = true).also {
            it.setPadding(dp(14f), 0, 0, 0)
            it.letterSpacing = -0.01f
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (action != null) {
            val act = FrameLayout(a).apply {
                isClickable = true
                setOnClickListener { onAction() }
                addView(GlyphView(a, action, Tokens.muted, 22f), FrameLayout.LayoutParams(
                    dp(22f), dp(22f)
                ).also { it.gravity = Gravity.CENTER })
            }
            pressable(act, 0.9f)
            head.addView(act, LinearLayout.LayoutParams(dp(44f), dp(44f)))
        }
        root.addView(head, FrameLayout.LayoutParams(-1, -2).also {
            it.gravity = Gravity.TOP
        })

        val scroll = ScrollView(a).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(8f), dp(18f), dp(36f))
        }
        scroll.addView(col, ViewGroup.LayoutParams(-1, -2))
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1).also {
            it.topMargin = dp(64f)
        })
        return Screen(root, scroll, col, null)
    }

    // ---------------- 分组与卡片 ----------------

    /** 分组小标：13sp / medium / muted，字距只开一点点 */
    fun section(col: LinearLayout, label: String, top: Int = 22) {
        col.addView(text(label, 13f, Tokens.muted).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0.02f
            setPadding(dp(6f), dp(top.toFloat()), 0, dp(8f))
        })
    }

    /** 纯白大圆角卡片（一行一张），1px 极淡边 */
    fun card(parent: LinearLayout, gap: Int = 5): LinearLayout {
        val c = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(24f)
        }
        parent.addView(c, LinearLayout.LayoutParams(-1, -2).also {
            it.bottomMargin = dp(gap.toFloat())
        })
        return c
    }

    /**
     * 一级入口行（1.3.0 的版式）：大字号标题 17sp + 副标 13sp + 右侧 chevron，行高 64dp。
     * 图标退回成一枚 20dp 的淡色线标，不再做色块底座——这是 1.3.0 与 v1.4 最直观的差别。
     */
    fun row(
        parent: LinearLayout,
        icon: Int?,
        title: String,
        sub: String? = null,
        value: String? = null,
        chevron: Boolean = true,
        gap: Int = 5,
        onClick: (() -> Unit)? = null,
    ): LinearLayout {
        val card = card(parent, gap)
        val line = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64f)
            setPadding(dp(18f), dp(8f), dp(14f), dp(8f))
            isClickable = onClick != null
        }
        if (icon != null) {
            line.addView(
                GlyphView(a, icon, Tokens.accent, 20f).apply { alpha = 0.85f },
                LinearLayout.LayoutParams(dp(20f), dp(20f)).also { it.marginEnd = dp(16f) }
            )
        }
        val txt = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        txt.addView(text(title, 17f, Tokens.ink, bold = true))
        if (!sub.isNullOrEmpty()) {
            txt.addView(text(sub, 13f, Tokens.muted).also {
                it.setPadding(0, dp(3f), 0, 0)
                it.setLineSpacing(dp(2f).toFloat(), 1f)
            })
        }
        line.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
        if (!value.isNullOrEmpty()) {
            line.addView(text(value, 13f, Tokens.muted).also {
                it.setPadding(dp(8f), 0, dp(2f), 0)
            })
        }
        if (chevron) {
            line.addView(chevron(), LinearLayout.LayoutParams(dp(16f), dp(16f)).also {
                it.marginStart = dp(6f)
            })
        }
        card.addView(line, LinearLayout.LayoutParams(-1, -2))
        if (onClick != null) {
            line.foreground = ripple()
            line.setOnClickListener { onClick() }
        }
        return card
    }

    /** 返回按钮那种右向箭头，自绘比字符更贴齐 */
    fun chevron(): View = ChevronView(a)

    class ChevronView(ctx: android.content.Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Tokens.chev
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            c.drawLine(w * 0.36f, h * 0.26f, w * 0.64f, h * 0.5f, p)
            c.drawLine(w * 0.64f, h * 0.5f, w * 0.36f, h * 0.74f, p)
        }
    }

    /** 开关行：左标题副标，右自绘 Toggle */
    fun toggleRow(
        parent: LinearLayout,
        title: String,
        sub: String?,
        checked: Boolean,
        gap: Int = 5,
        onChange: (Boolean) -> Unit,
    ): LinearLayout {
        val card = card(parent, gap)
        val line = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64f)
            setPadding(dp(18f), dp(8f), dp(16f), dp(8f))
        }
        val txt = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        txt.addView(text(title, 16f, Tokens.ink, bold = true))
        if (!sub.isNullOrEmpty()) {
            txt.addView(text(sub, 13f, Tokens.muted).also {
                it.setPadding(0, dp(3f), 0, 0)
                it.setLineSpacing(dp(2f).toFloat(), 1f)
            })
        }
        line.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(
            Switch(a, checked, Tokens.accentSoft) { onChange(it) },
            LinearLayout.LayoutParams(dp(48f), dp(28f))
        )
        card.addView(line, LinearLayout.LayoutParams(-1, -2))
        return card
    }

    /** 分段选择行：左侧标签 + 右侧浅底胶囊 */
    fun segmentRow(
        parent: LinearLayout,
        label: String,
        options: List<Pair<String, String>>,
        current: String,
        gap: Int = 5,
        onPick: (String) -> Unit,
    ): LinearLayout {
        val card = card(parent, gap)
        val line = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(9f), dp(10f), dp(9f))
        }
        if (label.isNotEmpty()) {
            line.addView(text(label, 15f, Tokens.ink, bold = true), LinearLayout.LayoutParams(
                dp(70f), -2
            ))
        }
        line.addView(segment(options, current, onPick), LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(line, LinearLayout.LayoutParams(-1, -2))
        return card
    }

    /** 纯分段控件（可单独放） */
    fun segment(
        options: List<Pair<String, String>>,
        current: String,
        onPick: (String) -> Unit,
    ): LinearLayout {
        val wrap = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(Tokens.cardAlt)
            }
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
        }
        val chips = ArrayList<TextView>()
        for ((id, label) in options) {
            val t = text(label, 13f, Tokens.ink, bold = id == current).apply {
                gravity = Gravity.CENTER
                setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
                background = pillBg(id == current)
                if (id == current) setTextColor(Tokens.onAccent)
                isClickable = true
                tag = id
                setOnClickListener {
                    onPick(id)
                    chips.forEach { c ->
                        val on = c.tag == id
                        c.background = pillBg(on)
                        c.setTextColor(if (on) Tokens.onAccent else Tokens.ink)
                        c.typeface = Typeface.create(
                            "sans-serif", if (on) Typeface.BOLD else Typeface.NORMAL
                        )
                    }
                }
            }
            chips.add(t)
            wrap.addView(t, LinearLayout.LayoutParams(0, -2, 1f).also {
                it.marginStart = dp(2f)
                it.marginEnd = dp(2f)
            })
        }
        return wrap
    }

    private fun pillBg(on: Boolean): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(11f).toFloat()
        setColor(if (on) Tokens.accent else Color.TRANSPARENT)
    }

    /** 滑杆行：标签 + 数值 + SeekBar */
    fun sliderRow(
        parent: LinearLayout,
        label: String,
        min: Int,
        max: Int,
        cur: Int,
        gap: Int = 5,
        format: (Int) -> String,
        onChange: (Int) -> Unit,
    ): LinearLayout {
        val card = card(parent, gap)
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(8f))
        }
        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(text(label, 15.5f, Tokens.ink, bold = true), LinearLayout.LayoutParams(
            0, -2, 1f
        ))
        val valText = text(format(cur), 13.5f, Tokens.accent, bold = true)
        head.addView(valText)
        box.addView(head)
        box.addView(SeekBar(a).apply {
            this.max = (max - min).coerceAtLeast(1)
            progress = (cur - min).coerceIn(0, this.max)
            progressTintList = ColorStateList.valueOf(Tokens.accent)
            thumbTintList = ColorStateList.valueOf(Tokens.accent)
            setPadding(0, dp(10f), 0, dp(4f))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = min + p
                    valText.text = format(v)
                    if (fromUser) onChange(v)
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        card.addView(box, LinearLayout.LayoutParams(-1, -2))
        return card
    }

    /** 主按钮（撑满一行） */
    fun primaryButton(parent: LinearLayout, label: String, gap: Int = 10, onClick: () -> Unit): View {
        val b = text(label, 16f, Tokens.onAccent, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(18f), dp(15f), dp(18f), dp(15f))
            background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(Tokens.accent)
            }
            isClickable = true
            setOnClickListener { onClick() }
            foreground = ripple()
        }
        pressable(b, 0.985f)
        parent.addView(b, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(gap.toFloat()) })
        return b
    }

    /** 次按钮（浅底强调） */
    fun secondaryButton(parent: LinearLayout, label: String, gap: Int = 8, onClick: () -> Unit): View {
        val b = text(label, 15f, Tokens.accent, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
            background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(Tokens.accentSoft)
            }
            isClickable = true
            setOnClickListener { onClick() }
        }
        pressable(b, 0.985f)
        parent.addView(b, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(gap.toFloat()) })
        return b
    }

    /** 一行两个胶囊按钮 */
    fun buttonPair(
        parent: LinearLayout,
        left: String,
        right: String,
        onLeft: () -> Unit,
        onRight: () -> Unit,
        gap: Int = 10,
    ) {
        val line = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val l = text(left, 14.5f, Tokens.accent, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10f), dp(13f), dp(10f), dp(13f))
            background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(Tokens.accentSoft)
            }
            isClickable = true
            setOnClickListener { onLeft() }
        }
        val r = text(right, 14.5f, Tokens.onAccent, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10f), dp(13f), dp(10f), dp(13f))
            background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(Tokens.accent)
            }
            isClickable = true
            setOnClickListener { onRight() }
        }
        line.addView(l, LinearLayout.LayoutParams(0, -2, 1f).also { it.marginEnd = dp(5f) })
        line.addView(r, LinearLayout.LayoutParams(0, -2, 1f).also { it.marginStart = dp(5f) })
        parent.addView(line, LinearLayout.LayoutParams(-1, -2).also {
            it.topMargin = dp(gap.toFloat())
        })
    }

    /** 小字说明 */
    fun hint(parent: LinearLayout, s: String): TextView {
        val t = text(s, 12.5f, Tokens.muted)
        t.setLineSpacing(dp(4f).toFloat(), 1f)
        parent.addView(t, LinearLayout.LayoutParams(-1, -2).also {
            it.topMargin = dp(10f)
            it.leftMargin = dp(10f)
            it.rightMargin = dp(10f)
            it.bottomMargin = dp(4f)
        })
        return t
    }

    /** 数据统计卡：几个数字并排 */
    fun statsCard(parent: LinearLayout, items: List<Pair<String, String>>, gap: Int = 5): LinearLayout {
        val card = card(parent, gap)
        val line = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10f), dp(18f), dp(10f), dp(16f))
        }
        for ((value, label) in items) {
            val cell = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            cell.addView(text(value, 20f, Tokens.ink, bold = true).also { it.gravity = Gravity.CENTER })
            cell.addView(text(label, 11.5f, Tokens.muted).also {
                it.gravity = Gravity.CENTER
                it.setPadding(0, dp(4f), 0, 0)
            })
            line.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
        }
        card.addView(line, LinearLayout.LayoutParams(-1, -2))
        return card
    }

    /** 两张键值卡（标签小字 + 等宽数值），给诊断/关于页用 */
    fun kvCard(
        parent: LinearLayout,
        label: String,
        value: String,
        mono: Boolean = false,
        gap: Int = 5,
    ): LinearLayout {
        val card = card(parent, gap)
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
        }
        box.addView(text(label, 11.5f, Tokens.muted).apply { letterSpacing = 0.08f })
        box.addView(text(value, if (mono) 13f else 14f, Tokens.ink, mono = mono).also {
            it.setPadding(0, dp(5f), 0, 0)
        })
        card.addView(box, LinearLayout.LayoutParams(-1, -2))
        return card
    }

    /** 应用内输入框（自绘白底） */
    fun input(parent: LinearLayout, hintText: String, value: String, gap: Int = 5): android.widget.EditText {
        val box = card(parent, gap)
        val et = android.widget.EditText(a).apply {
            setText(value)
            hint = hintText
            setTextSize(15f)
            setTextColor(Tokens.ink)
            setHintTextColor(Tokens.muted)
            background = null
            setPadding(dp(18f), dp(15f), dp(18f), dp(15f))
            if (value.isEmpty()) setSelection(0)
        }
        box.addView(et, LinearLayout.LayoutParams(-1, -2))
        return et
    }

    fun pressable(v: View, scale: Float = 0.985f, onClick: (() -> Unit)? = null) {
        v.setOnTouchListener { view, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().scaleX(scale).scaleY(scale).setDuration(90).start()
                    false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                    false
                }
                else -> false
            }
        }
        if (onClick != null) v.setOnClickListener { onClick() }
    }

    fun toast(s: String) {
        android.widget.Toast.makeText(a, s, android.widget.Toast.LENGTH_SHORT).show()
    }

    companion object {
        val DEFAULT_TABS: List<Pair<Int, String>> = listOf(
            Icons.HOME to "主页",
            Icons.SLIDERS to "功能",
            Icons.PALETTE to "美化",
            Icons.GEAR to "设置",
        )
    }
}

class Switch(
    ctx: android.content.Context,
    checked: Boolean,
    private val offColor: Int,
    private val onChange: (Boolean) -> Unit,
) : View(ctx) {
    private var on = checked
    private var f = if (checked) 1f else 0f
    private var mover: Mover? = null
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isClickable = true
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val th = h * 0.86f
        val top = (h - th) / 2f
        track.color = blend(offColor, Tokens.accent, f.coerceIn(0f, 1f))
        c.drawRoundRect(RectF(0f, top, w, top + th), th / 2f, th / 2f, track)
        if (f > 0.01f) {
            val edge = (h * 0.5f + (w - h) * f).coerceIn(h / 2f, w - h / 2f)
            knobPaint.color = Tokens.accent
            c.drawRoundRect(RectF(0f, top, edge + th * 0.4f, top + th), th / 2f, th / 2f, knobPaint)
        }
        val r = th / 2f - h * 0.13f
        val cx = (h * 0.5f + (w - h) * f).coerceIn(h / 2f, w - h / 2f)
        val m = 4f * f * (1f - f)
        val kw = 2f * r * (1f + 0.22f * m)
        knobPaint.color = 0x2A000000
        c.drawRoundRect(
            RectF(cx - kw / 2f, h / 2f - r + 1f, cx + kw / 2f, h / 2f + r + 1f), r, r, knobPaint
        )
        knobPaint.color = 0xFFFFFFFF.toInt()
        c.drawRoundRect(RectF(cx - kw / 2f, h / 2f - r, cx + kw / 2f, h / 2f + r), r, r, knobPaint)
    }

    /** 无障碍点击／键盘导航／自动化点击都走这里；缺了它开关在 TalkBack 与无障碍服务下完全无效 */
    override fun performClick(): Boolean {
        super.performClick()
        toggle()
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Switch"
        info.isCheckable = true
        info.isChecked = on
    }

    private fun toggle() {
        on = !on
        val from = f
        val to = if (on) 1f else 0f
        mover?.cancel()
        mover = Mover(260f, { p ->
            f = (from + (to - from) * p).coerceIn(0f, 1f)
            invalidate()
        }).also { it.start() }
        onChange(on)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            // 只在手指抬起于控件范围内才切换，避免拖动滑出误触
            if (isEnabled && e.x >= 0f && e.x <= width.toFloat() &&
                e.y >= 0f && e.y <= height.toFloat()
            ) {
                toggle()
            }
        }
        return true
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val ar = Color.red(a); val ag = Color.green(a); val ab = Color.blue(a)
        val br = Color.red(b); val bg = Color.green(b); val bb = Color.blue(b)
        return Color.argb(
            255,
            (ar + (br - ar) * t).toInt().coerceIn(0, 255),
            (ag + (bg - ag) * t).toInt().coerceIn(0, 255),
            (ab + (bb - ab) * t).toInt().coerceIn(0, 255)
        )
    }
}
