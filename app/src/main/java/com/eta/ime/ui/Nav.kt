package com.eta.ime.ui

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * 极简页面栈：根页面 + 若干二级页压在同一个 FrameLayout 上，返回时逐级弹出。
 * 二级页统一由 Ui.subScreen 生成（返回箭头 + 大标题 + 可选右上角动作）。
 */
class NavHost(val ui: Ui, private val frame: FrameLayout) {

    private val stack = ArrayList<View>()
    private var onEmpty: (() -> Unit)? = null

    /** 栈空了（在根页面按返回）时执行 */
    fun setExit(f: () -> Unit) {
        onEmpty = f
    }

    /** 从二级页返回根页面后的回调；根页需要在返回时刷新摘要就注册它 */
    var onRootBack: (() -> Unit)? = null

    val depth: Int get() = stack.size

    fun setRoot(v: View) {
        stack.clear()
        stack.add(v)
        show(v, false)
    }

    fun push(v: View) {
        stack.add(v)
        show(v, true)
    }

    fun pop(): Boolean {
        if (stack.size <= 1) {
            onEmpty?.invoke()
            return false
        }
        stack.removeAt(stack.size - 1)
        show(stack[stack.size - 1], false)
        if (stack.size == 1) onRootBack?.invoke()
        return true
    }

    fun back(): Boolean = pop()

    private fun show(v: View, animate: Boolean) {
        frame.removeAllViews()
        frame.addView(v, FrameLayout.LayoutParams(-1, -1))
        if (!animate) return
        // 只留「8dp 上浮 + 淡入」这一种进入动效，其余交给 Dock 的胶囊位移
        v.alpha = 0f
        v.translationY = ui.dp(8f).toFloat()
        v.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(200)
            .setInterpolator(PathInterpolator(0.22f, 1f, 0.36f, 1f))
            .start()
    }

    /** 打开一个二级页；build 里往 screen.col 里塞卡片 */
    fun open(
        title: String,
        action: Int? = null,
        onAction: (() -> Unit)? = null,
        build: (Screen) -> Unit,
    ) {
        val s = ui.subScreen(title, { pop() }, action, onAction ?: {})
        build(s)
        push(s.root)
    }

    fun toast(s: String) = ui.toast(s)
}

/**
 * 底部悬浮 Dock（1.3.0 那套液态玻璃的简化实现，原生 Canvas 手绘）：
 * 距底 12dp、左右 16dp、高 64dp、圆角 32dp、半透明白 + 轻投影（走 elevation）。
 * 选中项是一块会滑动的胶囊（ValueAnimator 220ms 位移），图标 22dp，
 * 未选中 alpha 0.6，选中 accent 且下方一枚 4dp 小圆点。
 */
class NavBar(
    private val ui: Ui,
    items: List<Pair<Int, String>>,
    selected: Int,
) : FrameLayout(ui.a) {

    private val icons = ArrayList<GlyphView>()
    private val dots = ArrayList<View>()
    private val cells = ArrayList<FrameLayout>()
    private var cur = selected
    var onPick: ((Int) -> Unit)? = null

    /** 胶囊中心的当前位置；动画中每帧刷一次 */
    private var pillCx = 0f
    private var anim: ValueAnimator? = null

    private val pillFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pillStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init {
        background = GradientDrawable().apply {
            cornerRadius = ui.dp(32f).toFloat()
            setColor(Tokens.dock)
            setStroke(ui.dp(1f), Tokens.dockStroke)
        }
        // 轻投影：交给系统的 elevation，比手绘 shadowLayer 稳，也不用开软件层
        elevation = ui.dp(6f).toFloat()
        clipChildren = false
        isClickable = true

        val strip = LinearLayout(ui.a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(6f), 0, ui.dp(6f), 0)
        }
        items.forEachIndexed { i, pair ->
            val cell = FrameLayout(ui.a).apply {
                isClickable = true
                contentDescription = pair.second
                setOnClickListener { pick(i) }
            }
            val stack = LinearLayout(ui.a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            val icon = GlyphView(ui.a, pair.first, Tokens.muted, 22f)
            stack.addView(icon, LinearLayout.LayoutParams(ui.dp(22f), ui.dp(22f)))
            val dot = View(ui.a).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Tokens.accent)
                }
                // 未选中只把透明度压到 0，位置照留，图标不会上下跳
                alpha = 0f
            }
            stack.addView(dot, LinearLayout.LayoutParams(ui.dp(4f), ui.dp(4f)).also {
                it.gravity = Gravity.CENTER_HORIZONTAL
                it.topMargin = ui.dp(6f)
            })
            cell.addView(stack, FrameLayout.LayoutParams(-2, -2).also { it.gravity = Gravity.CENTER })
            ui.pressable(cell, 0.92f)
            strip.addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
            cells.add(cell)
            icons.add(icon)
            dots.add(dot)
        }
        addView(strip, FrameLayout.LayoutParams(-1, -1))
        sync()
    }

    /** 换选中项；animate=false 时直接落位（首帧 / 重建） */
    fun select(i: Int, animate: Boolean = true) {
        if (i !in icons.indices) return
        cur = i
        val target = slotCenter(i)
        anim?.cancel()
        if (!animate || width == 0 || pillCx == 0f) {
            pillCx = target
            sync()
            invalidate()
            return
        }
        anim = ValueAnimator.ofFloat(pillCx, target).apply {
            duration = 220
            interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
            addUpdateListener { a ->
                pillCx = a.animatedValue as Float
                invalidate()
            }
            start()
        }
        sync()
    }

    private fun pick(i: Int) {
        if (i == cur) return
        select(i, true)
        onPick?.invoke(i)
    }

    private fun sync() {
        for (i in icons.indices) {
            val on = i == cur
            icons[i].tint(if (on) Tokens.accent else Tokens.muted)
            // 未选中统一 0.6，选中 1；直接赋值，不加过渡动画
            icons[i].alpha = if (on) 1f else 0.6f
            dots[i].alpha = if (on) 1f else 0f
        }
    }

    private fun hPad(): Float = ui.dp(6f).toFloat()

    private fun slotW(): Float = (width - hPad() * 2f) / icons.size.coerceAtLeast(1)

    private fun slotCenter(i: Int): Float = hPad() + slotW() * (i + 0.5f)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        pillCx = slotCenter(cur)
    }

    /** 胶囊画在图标底下：先画药丸，再交给 super 画四个格子 */
    override fun dispatchDraw(c: Canvas) {
        if (icons.isNotEmpty() && width > 0) {
            val cy = height / 2f
            val halfW = slotW() / 2f - ui.dp(8f)
            val halfH = height / 2f - ui.dp(8f)
            val pill = RectF(pillCx - halfW, cy - halfH, pillCx + halfW, cy + halfH)
            val r = halfH
            pillFill.color = Tokens.dockPill
            c.drawRoundRect(pill, r, r, pillFill)
            pillStroke.color = Tokens.dockPillStroke
            pillStroke.strokeWidth = ui.dp(1f).toFloat()
            c.drawRoundRect(pill, r, r, pillStroke)
        }
        super.dispatchDraw(c)
    }
}
