package com.eta.ime.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.eta.ime.ai.EtaClient
import com.eta.ime.crash.CrashLogger
import com.eta.ime.data.Prefs
import com.eta.ime.pinyin.Schemes
import com.eta.ime.keyboard.SoundFx
import com.eta.ime.keyboard.Themes
import com.eta.ime.update.Updater

/**
 * 设置页 v2。原生 View 手写，不引 AndroidX / Compose。
 *
 * 结构：底部 Dock（输入 / 外观 / 数据 / 连接）+ 一屏「大字号入口」。
 * 一级页面只有大条目，点进去才是具体控件（选择器 / 开关 / 输入框 / 滑杆）。
 */
class SettingsActivity : Activity() {

    // 颜色令牌，跟随主题
    private var bg = 0xFFF1F3F7.toInt()
    private var surface = 0xFFFFFFFF.toInt()
    private var ink = 0xFF10151C.toInt()
    private var muted = 0xFF5F6B7A.toInt()
    private var hair = 0xFFE4E8EF.toInt()
    private var accent = 0xFF2F6BFF.toInt()
    private var dark = false

    private lateinit var prefs: Prefs
    private lateinit var content: FrameLayout
    private lateinit var dock: GlassDock
    private val backStack = ArrayList<View>()
    private var tab = 0
    private var navBottom = 0

    private var statusText: TextView? = null
    private var baseEdit: EditText? = null
    private var keyEdit: EditText? = null
    private var modelEdit: EditText? = null
    private var updateText: TextView? = null
    private var crashText: TextView? = null
    private val providers = ArrayList<EtaClient.Provider>()

    private val tabs = arrayOf("输入", "外观", "数据", "连接")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        if (!prefs.configured) EtaClient.loadSidecar(this, prefs)
        tokens()
        tab = savedTab

        val rootFrame = FrameLayout(this).apply { setBackgroundColor(bg) }
        content = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
        }
        rootFrame.addView(content)
        dock = buildDock()
        rootFrame.addView(dock, FrameLayout.LayoutParams(MATCH, dp(66)).also {
            it.gravity = Gravity.BOTTOM
            it.setMargins(dp(16), 0, dp(16), dp(14))
        })
        setContentView(rootFrame)
        rootFrame.setOnApplyWindowInsetsListener { _, insets ->
            val nb = insets.getInsets(android.view.WindowInsets.Type.systemBars()).bottom
            if (nb != navBottom) {
                val first = navBottom == 0
                navBottom = nb
                val lp = dock.layoutParams as FrameLayout.LayoutParams
                lp.bottomMargin = dp(14) + nb
                dock.layoutParams = lp
                if (!first) showTab(tab, false)
            }
            insets
        }
        showTab(tab, false)
        rootFrame.requestApplyInsets()

        // targetSdk 35+ 默认走预测式返回，onBackPressed 不再被调用；
        // 显式注册回调，二级页返回 / 回 Tab0 / 退出这套分层才生效。
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) { handleBack() }
        }

        if (intent.hasExtra("shot")) {
            rootFrame.postDelayed({
                saveShot(rootFrame, intent.getStringExtra("shot") ?: "settings")
            }, 700)
        }
    }

    override fun onResume() {
        super.onResume()
        if (content.childCount == 0) showTab(tab, false)
    }

    override fun onDestroy() {
        runCatching { settingsFx?.release() }
        settingsFx = null
        super.onDestroy()
    }

    private fun handleBack() {
        if (backStack.isNotEmpty()) {
            popPage()
            return
        }
        if (tab != 0) {
            showTab(0, true)
            return
        }
        finish()
    }

    @Deprecated("targetSdk 33+ 由 OnBackInvokedDispatcher 接管，这里给旧系统兜底")
    override fun onBackPressed() = handleBack()

    // ---------------- 主题令牌 ----------------

    private fun tokens() {
        val p = Themes.byId(prefs.theme)
        dark = p.dark
        accent = p.accent
        currentAccent = p.accent
        if (dark) {
            bg = 0xFF0D0F12.toInt()
            surface = 0xFF16191E.toInt()
            ink = 0xFFEDF1F6.toInt()
            muted = 0xFF949EAC.toInt()
            hair = 0xFF24282F.toInt()
        } else {
            bg = 0xFFF1F3F7.toInt()
            surface = 0xFFFFFFFF.toInt()
            ink = 0xFF10151C.toInt()
            muted = 0xFF5F6B7A.toInt()
            hair = 0xFFE4E8EF.toInt()
        }
    }

    // ---------------- Dock ----------------

    private fun buildDock(): GlassDock {
        val d = GlassDock(this)
        d.setSelected(tab, false)
        return d
    }

    private fun paintDock() {
        dock.setSelected(tab, true)
    }

    /**
     * 液态玻璃 Dock：一条半透明胶囊，选中项长出一枚亮色药丸（图标 + 文字），
     * 药丸位置在两项之间平滑滑动；未选中只有图标。参考相册里那段设计视频的做法。
     */
    /**
     * 自驱动画：不用 ValueAnimator，避免受「动画时长缩放=0」影响，
     * 也避免页面构建把首帧吃掉导致看起来是瞬移。
     * 曲线是带一点回弹的衰减振荡（spring 手感），视频里那种"弹到位"的感觉。
     */
    private class Ticker(
        private val durationMs: Float,
        private val step: (Float) -> Unit,
        private val end: () -> Unit = {}
    ) : android.view.Choreographer.FrameCallback {
        private var startNanos = 0L
        private var dead = false

        fun start() {
            dead = false
            startNanos = System.nanoTime()
            android.view.Choreographer.getInstance().postFrameCallback(this)
        }

        fun cancel() {
            dead = true
            android.view.Choreographer.getInstance().removeFrameCallback(this)
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (dead) return
            val t = ((frameTimeNanos - startNanos) / 1_000_000f / durationMs).coerceIn(0f, 1f)
            step(spring(t))
            if (t < 1f) {
                android.view.Choreographer.getInstance().postFrameCallback(this)
            } else {
                step(1f)
                end()
            }
        }

        companion object {
            /**
             * 0..1 的位移曲线：主体是 easeInOutCubic（慢起、中段快、慢收），
             * 最后 28% 叠一记 5% 的回弹再落定——眼睛能跟住整段位移，
             * 又保留视频里那种「弹到位」。之前那版阻尼弹簧前 150ms 就走完了，看起来像瞬移。
             */
            fun spring(t: Float): Float {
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

    private inner class GlassDock(ctx: android.content.Context) : View(ctx) {

        private var sel = 0
        private var pillCx = 0f
        private var pillHalfW = 0f
        private var pressed = -1
        private var ticker: Ticker? = null
        private var fromCx = 0f
        private var fromHalfW = 0f
        private var toCx = 0f
        private var toHalfW = 0f

        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = dpf(1.55f)
        }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.LEFT
            textSize = dpf(13f)
        }
        private val fm = Paint.FontMetrics()

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
        }

        private val iconS: Float get() = dpf(15.5f)
        private val glyphGap: Float get() = dpf(7f)
        private val padL: Float get() = dpf(16f)
        private val padR: Float get() = dpf(18f)
        private val pillIn: Float get() = dpf(9f)

        private var pillStretch = 0f

        fun setSelected(i: Int, animate: Boolean) {
            val target = slotCx(i)
            // 同一目标的重复调用（insets / onResume）不要打断正在跑的动画
            if (animate && i == sel && ticker != null &&
                kotlin.math.abs(target - toCx) < 0.5f
            ) return
            sel = i
            toCx = target
            toHalfW = pillHalfWidth(i)
            if (!animate || width == 0) {
                ticker?.cancel()
                ticker = null
                pillCx = toCx
                pillHalfW = toHalfW
                pillStretch = 0f
                invalidate()
                return
            }
            if (pillHalfW == 0f) {
                pillCx = toCx
                pillHalfW = toHalfW
            }
            fromCx = pillCx
            fromHalfW = pillHalfW
            val travel = kotlin.math.abs(toCx - fromCx)
            ticker?.cancel()
            // 400ms + 回弹曲线：慢到眼睛能跟住，落位那一下有一点「弹住」
            ticker = Ticker(420f, { p ->
                pillCx = fromCx + (toCx - fromCx) * p
                pillHalfW = fromHalfW + (toHalfW - fromHalfW) * p
                // 途中把药丸抻长一截，像被手指带着走，落位再收回去
                pillStretch = travel * 0.12f * kotlin.math.sin(Math.PI * p).toFloat()
                invalidate()
            }, { ticker = null }).also { it.start() }
        }

        private val hPad: Float get() = dpf(13f)

        private fun slotW(): Float = (width - hPad * 2f) / tabs.size.toFloat()
        private fun slotCx(i: Int): Float = hPad + slotW() * (i + 0.5f)
        private fun slotOf(x: Float): Int =
            ((x - hPad) / slotW()).toInt().coerceIn(0, tabs.size - 1)

        private fun pillHalfWidth(i: Int): Float {
            txt.textSize = dpf(13f)
            val tw = txt.measureText(tabs[i])
            return (padL + iconS + glyphGap + tw + padR) / 2f
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            pillCx = slotCx(sel)
            pillHalfW = pillHalfWidth(sel)
        }

        override fun onDraw(canvas: Canvas) {
            val h = height.toFloat()
            val w = width.toFloat()
            val r = h / 2f
            val body = RectF(0f, 0f, w, h)

            // 玻璃底：半透明面 + 外投影 + 内描边 + 顶部一道高光
            fill.color = if (dark) 0xE81A1E24.toInt() else 0xFFFFFFFF.toInt()
            fill.setShadowLayer(dpf(8f), 0f, dpf(3f), if (dark) 0x66000000 else 0x220A1B33)
            canvas.drawRoundRect(body, r, r, fill)
            fill.clearShadowLayer()
            stroke.color = if (dark) 0x26FFFFFF else 0x1F000000
            stroke.strokeWidth = dpf(1f)
            canvas.drawRoundRect(RectF(dpf(0.5f), dpf(0.5f), w - dpf(0.5f), h - dpf(0.5f)), r, r, stroke)
            fill.color = if (dark) 0x12FFFFFF else 0x66FFFFFF
            canvas.drawRoundRect(
                RectF(dpf(14f), dpf(1.2f), w - dpf(14f), dpf(3.2f)),
                dpf(1.4f), dpf(1.4f), fill
            )

            // 选中药丸：三层淡影 + 本体 + 1dp 描边
            val cy = h / 2f
            val top = pillIn
            val bottom = h - pillIn
            val pill = RectF(
                pillCx - pillHalfW - pillStretch, top,
                pillCx + pillHalfW + pillStretch, bottom
            )
            val pr = (bottom - top) / 2f
            fill.color = if (dark) mix(0xFF2E343D.toInt(), accent, 0.18f)
                         else mix(0xFFFFFFFF.toInt(), accent, 0.13f)
            fill.setShadowLayer(dpf(3.6f), 0f, dpf(1.2f), if (dark) 0x4D000000 else 0x330A1B33)
            canvas.drawRoundRect(pill, pr, pr, fill)
            fill.clearShadowLayer()
            stroke.color = if (dark) 0x33FFFFFF else (0x2E shl 24) or (accent and 0xFFFFFF)
            stroke.strokeWidth = dpf(1f)
            canvas.drawRoundRect(pill, pr, pr, stroke)

            txt.getFontMetrics(fm)
            val baseline = cy - (fm.ascent + fm.descent) / 2f

            // 各项：选中 = 药丸内 图标 + 标签；未选中 = 只有图标
            for (i in tabs.indices) {
                val cx = slotCx(i)
                val active = i == sel
                val color = when {
                    active -> ink
                    i == pressed -> if (dark) 0xCCFFFFFF.toInt() else 0xCC10151C.toInt()
                    else -> if (dark) 0x8AFFFFFF.toInt() else 0x8A10151C.toInt()
                }
                if (active) {
                    val iconLeft = pill.left + padL
                    drawGlyph(canvas, i, iconLeft, cy, iconS, color)
                    txt.color = ink
                    txt.textSize = dpf(13f)
                    canvas.drawText(tabs[i], iconLeft + iconS + glyphGap, baseline, txt)
                } else {
                    drawGlyph(canvas, i, cx - iconS / 2f, cy, iconS, color)
                }
            }
        }

        /** i：0 输入(键盘) 1 外观(半圆对比) 2 手感(三根竖条) 3 连接(两个相交圆) */
        private fun drawGlyph(canvas: Canvas, i: Int, left: Float, cy: Float, s: Float, color: Int) {
            val top = cy - s / 2f
            glyph.style = Paint.Style.STROKE
            glyph.color = color
            glyph.strokeWidth = dpf(1.55f)
            when (i) {
                0 -> {
                    val rr = RectF(left, top + s * 0.14f, left + s, top + s * 0.84f)
                    canvas.drawRoundRect(rr, s * 0.22f, s * 0.22f, glyph)
                    dot.color = color
                    val dy = rr.bottom - s * 0.22f
                    for (k in 0..2) {
                        canvas.drawCircle(left + s * (0.28f + k * 0.22f), dy, s * 0.055f + dpf(0.15f), dot)
                    }
                }
                1 -> {
                    val rad = s * 0.42f
                    val ccx = left + s / 2f
                    val ir = rad * 0.60f
                    fill.color = color
                    canvas.drawArc(RectF(ccx - ir, cy - ir, ccx + ir, cy + ir), 90f, 180f, true, fill)
                    glyph.color = color
                    canvas.drawCircle(ccx, cy, rad, glyph)
                }
                2 -> {
                    glyph.style = Paint.Style.FILL
                    val bw = s * 0.15f
                    val hs = floatArrayOf(0.44f, 0.86f, 0.64f)
                    for (k in 0..2) {
                        val bh = s * hs[k]
                        val x = left + s * 0.10f + k * s * 0.40f
                        canvas.drawRoundRect(
                            RectF(x, cy - bh / 2f, x + bw, cy + bh / 2f),
                            bw / 2f, bw / 2f, glyph
                        )
                    }
                    glyph.style = Paint.Style.STROKE
                }
                else -> {
                    val rad = s * 0.29f
                    canvas.drawCircle(left + s * 0.31f, cy, rad, glyph)
                    canvas.drawCircle(left + s * 0.69f, cy, rad, glyph)
                }
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    pressed = slotOf(e.x)
                    invalidate()
                    animate().scaleX(0.985f).scaleY(0.985f).setDuration(90).start()
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val idx = slotOf(e.x)
                    pressed = -1
                    invalidate()
                    animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                    if (idx != sel) showTab(idx, true)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    pressed = -1
                    invalidate()
                    animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                    return true
                }
            }
            return super.onTouchEvent(e)
        }
    }

    // ---------------- 页面切换 ----------------

    private fun showTab(index: Int, animate: Boolean) {
        tab = index
        savedTab = index
        backStack.clear()
        val page = when (index) {
            0 -> pageInput()
            1 -> pageLook()
            2 -> pageData()
            else -> pageLink()
        }
        // 旧页留在原位做淡出，新页压在它上面淡入 + 上浮；切 Tab 才有「翻过去」的感觉
        val old = if (content.childCount > 0) content.getChildAt(content.childCount - 1) else null
        for (k in content.childCount - 1 downTo 0) {
            val ch = content.getChildAt(k)
            if (ch !== old) content.removeViewAt(k)
        }
        content.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
        // 先建页面、再动 Dock：构建耗时不再吃掉动画首帧
        if (animate) {
            val dy = dp(30).toFloat()
            page.alpha = 0f
            page.translationY = dy
            page.scaleX = 0.985f
            page.scaleY = 0.985f
            Ticker(380f, { p ->
                page.alpha = p.coerceIn(0f, 1f)
                page.translationY = dy * (1f - p)
                val sc = 0.985f + 0.015f * p
                page.scaleX = sc
                page.scaleY = sc
            }, {
                page.alpha = 1f
                page.translationY = 0f
                page.scaleX = 1f
                page.scaleY = 1f
            }).start()
            old?.animate()?.alpha(0f)?.translationY(-dp(10).toFloat())?.setDuration(190)
                ?.withEndAction { content.removeView(old) }?.start()
            dock.post { paintDock() }
        } else {
            if (old != null && old !== page) content.removeView(old)
            paintDock()
        }
    }

    private fun pushPage(page: View) {
        backStack.add(page)
        content.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
        page.alpha = 0f
        page.translationX = dp(46).toFloat()
        page.animate().alpha(1f).translationX(0f).setDuration(200).start()
    }

    private fun popPage() {
        val top = backStack.removeLastOrNull() ?: return
        top.animate().alpha(0f).translationX(dp(46).toFloat()).setDuration(160)
            .withEndAction { content.removeView(top) }.start()
    }

    // ---------------- 页面骨架 ----------------

    private fun page(title: String, eyebrow: String, sub: String? = null): LinearLayout {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
            clipToPadding = false
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(30), dp(22), dp(112) + navBottom)
        }
        scroll.addView(col, ViewGroup.LayoutParams(MATCH, WRAP))

        col.addView(tv(eyebrow.uppercase(), 11f, muted, mono = true, spacing = 0.22f))
        col.addView(tv(title, 34f, ink, bold = true).also {
            it.setPadding(0, dp(2), 0, 0)
        })
        // 标题下的一道强调短线：自绘，不用分割线
        col.addView(View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(2).toFloat()
                setColor(accent)
            }
        }, LinearLayout.LayoutParams(dp(34), dp(4)).also { it.topMargin = dp(10) })
        if (sub != null) {
            col.addView(tv(sub, 13f, muted).also {
                it.setPadding(0, dp(12), 0, 0)
                it.setLineSpacing(dp(4).toFloat(), 1f)
            })
        }
        return col
    }

    /** 包一层 ScrollView 并返回它，供 content 使用 */
    private fun wrap(col: LinearLayout): View =
        (col.parent as? ScrollView)?.apply { setBackgroundColor(bg) } ?: col

    /** 一级：大字号入口行 */
    private fun entryRow(label: String, value: String, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(20), dp(2), dp(20))
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(tv(label, 21f, ink, bold = true))
        if (value.isNotEmpty()) {
            left.addView(tv(value, 13f, muted).also { it.setPadding(0, dp(3), 0, 0) })
        }
        row.addView(left, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(tv("›", 26f, if (dark) 0xFF4A5260.toInt() else 0xFFB9C2D0.toInt()))
        row.isClickable = true
        pressable(row, 0.985f, onClick)
        return hairlineRow(row)
    }

    /** 一级：动作行（点了就做事） */
    private fun actionRow(label: String, note: String, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(18), dp(2), dp(18))
        }
        row.addView(tv(label, 17f, ink), LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(tv(note, 13f, accent))
        row.isClickable = true
        pressable(row, 0.985f, onClick)
        return hairlineRow(row)
    }

    /** 一级：开关行 */
    private fun toggleRow(label: String, note: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(16), dp(2), dp(16))
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(label, 17f, ink))
        if (note.isNotEmpty()) {
            col.addView(tv(note, 12f, muted).also { it.setPadding(0, dp(3), 0, 0) })
        }
        row.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
        val t = Toggle(this, checked, if (dark) 0xFF3C434E.toInt() else 0xFFD3D9E3.toInt()) { onChange(it) }
        row.addView(t, LinearLayout.LayoutParams(dp(52), dp(30)))
        return hairlineRow(row)
    }

    private fun hairlineRow(row: View): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        box.addView(View(this).apply { setBackgroundColor(hair) },
            LinearLayout.LayoutParams(MATCH, dp(1)))
        return box
    }

    private fun sectionLabel(text: String): View = tv(text, 11f, muted, mono = true, spacing = 0.18f).also {
        it.setPadding(dp(2), dp(26), 0, dp(6))
    }

    /** 滑杆行：标题 + 当前值 + SeekBar，拖动即写回；format 决定显示文案 */
    private fun sliderRow(
        label: String,
        min: Int,
        max: Int,
        cur: Int,
        format: (Int) -> String,
        onChange: (Int) -> Unit
    ): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(14), dp(2), dp(6))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(tv(label, 17f, ink), LinearLayout.LayoutParams(0, WRAP, 1f))
        val value = tv(format(cur), 15f, accent, bold = true)
        head.addView(value)
        box.addView(head)
        box.addView(SeekBar(this).apply {
            this.max = (max - min).coerceAtLeast(1)
            progress = (cur - min).coerceIn(0, this.max)
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(accent)
            setPadding(dp(2), dp(12), dp(2), dp(8))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = min + p
                    value.text = format(v)
                    onChange(v)
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        return hairlineRow(box)
    }

    // ---------------- 输入 ----------------

    private fun pageInput(): View {
        val col = page("输入", "Eta IME / Input", "先把方案定下来，键盘才顺手。")
        col.addView(sectionLabel("方案"))
        col.addView(entryRow("输入方案", schemeLabel(prefs.scheme)) {
            picker("输入方案", Schemes.LIST.map { it.first to it.second }, prefs.scheme) { id ->
                prefs.scheme = id
                toast("已切到 ${schemeLabel(id)}")
                showTab(0, false)
            }
        })
        col.addView(toggleRow(
            "双拼键位提示", "键帽底部标出这个键的韵母", prefs.showRimeHints
        ) { prefs.showRimeHints = it })
        col.addView(toggleRow(
            "顶部 AI 动作栏", "润色 / 翻译 / 续写等按钮", prefs.showActionBar
        ) { prefs.showActionBar = it })

        col.addView(sectionLabel("反馈与手势"))
        col.addView(entryRow("触感与音效", hapticsSummary()) { pageHaptics() })
        col.addView(entryRow("按键下滑动作", gestureLabel(prefs.gestureDownAction)) { pageGesture() })

        col.addView(sectionLabel("试一试"))
        col.addView(actionRow("键盘外观预览", "打开") {
            startActivity(Intent(this, KeyboardPreviewActivity::class.java))
        })
        col.addView(actionRow("键盘自测", "打开") {
            startActivity(Intent(this, KeyboardTestActivity::class.java))
        })

        col.addView(sectionLabel("系统"))
        col.addView(actionRow("打开输入法设置", "系统页") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        col.addView(actionRow("切换输入法", "弹选择器") {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        })
        return wrap(col)
    }

    private fun schemeLabel(id: String): String =
        Schemes.LIST.firstOrNull { it.first == id }?.second ?: id

    // ---------------- 外观 ----------------

    private fun pageLook(): View {
        val col = page("外观", "Eta IME / Look", "配色、键高，改完立刻生效。")
        col.addView(sectionLabel("配色"))
        col.addView(entryRow("主题", Themes.byId(prefs.theme).label) { themePicker() })
        col.addView(entryRow(
            "按键与候选",
            "圆角 ${prefs.keyRadiusDp} dp · 投影 ${prefs.keyShadowDp} dp · 高 ${prefs.keyboardHeightDp} dp"
        ) { pageKeys() })
        col.addView(sectionLabel("预览"))
        col.addView(actionRow("全屏预览键盘", "打开") {
            startActivity(Intent(this, KeyboardPreviewActivity::class.java))
        })
        col.addView(tv(
            "五套配色：微信白、清透白、暖沙、深灰、纯黑。主题同时作用于键盘与设置页本身。",
            12f, muted
        ).also {
            it.setPadding(dp(2), dp(22), 0, 0)
            it.setLineSpacing(dp(4).toFloat(), 1f)
        })
        return wrap(col)
    }

    private fun themePicker() {
        val col = page("主题", "Eta IME / Theme", "选一个，整机主色跟着变。")
        Themes.all.forEach { th ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(16), dp(2), dp(16))
            }
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(th.accent)
                }
                elevation = dp(2).toFloat()
            }
            row.addView(dot, LinearLayout.LayoutParams(dp(26), dp(26)).also { it.marginEnd = dp(16) })
            val name = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            name.addView(tv(th.label, 19f, ink, bold = prefs.theme == th.id))
            name.addView(tv(if (th.dark) "深色" else "浅色", 12f, muted))
            row.addView(name, LinearLayout.LayoutParams(0, WRAP, 1f))
            if (prefs.theme == th.id) row.addView(tv("✓", 20f, accent, bold = true))
            row.isClickable = true
            pressable(row, 0.98f) {
                prefs.theme = th.id
                tokens()
                toast("已切到${th.label}")
                recreate()
            }
            col.addView(hairlineRow(row))
        }
        pushPage(wrap(col))
    }

    private fun heightPage() {
        val col = page("键盘高度", "Eta IME / Height", "太高挡屏，太矮误触。默认 224dp。")
        val num = tv("${prefs.keyboardHeightDp}", 64f, ink, bold = true)
        val unit = tv("dp", 18f, muted)
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(dp(2), dp(10), 0, dp(4))
        }
        line.addView(num)
        line.addView(unit, LinearLayout.LayoutParams(WRAP, WRAP).also { it.marginStart = dp(8) })
        col.addView(line)

        val seek = SeekBar(this).apply {
            max = 120
            progress = prefs.keyboardHeightDp - 220
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(accent)
            setPadding(dp(2), dp(18), dp(2), dp(18))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = 220 + p
                    num.text = "$v"
                    prefs.keyboardHeightDp = v
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        col.addView(seek)
        col.addView(tv("220 – 340 dp 之间，键盘越高键越大，屏幕可见区域越小。", 12f, muted).also {
            it.setPadding(dp(2), dp(6), 0, 0)
        })
        col.addView(actionRow("完成", "返回") { popPage() })
        pushPage(wrap(col))
    }

    // ---------------- 触感与音效 ----------------

    private fun hapticsSummary(): String {
        val v = if (prefs.vibrate) "震动 ${prefs.vibrateMs}ms" else "震动关"
        val s = if (prefs.sound) "音效 ${prefs.soundVolume}%" else "音效关"
        return "$v · $s"
    }

    private fun timbreLabel(id: String): String = when (id) {
        "crisp" -> "清脆"
        "soft" -> "沉闷"
        else -> "温和"
    }

    private fun gestureLabel(id: String): String = when (id) {
        "copy" -> "复制"
        "paste" -> "粘贴"
        "select_all" -> "全选"
        "undo" -> "撤销"
        "emoji" -> "表情"
        "lang" -> "切中英"
        else -> "未设置"
    }

    private fun pageHaptics() {
        val col = page(
            "触感与音效", "Eta IME / Feel",
            "按下与抬起分开调，参数按微信输入法的实测手感来。"
        )
        col.addView(sectionLabel("震动"))
        col.addView(toggleRow("按键震动", "按下时震一下", prefs.vibrate) { prefs.vibrate = it })
        col.addView(sliderRow("震动时长", 5, 40, prefs.vibrateMs, { "$it ms" }) {
            prefs.vibrateMs = it
        })
        col.addView(sliderRow("震动强度", 10, 255, prefs.vibrateAmplitude, { "$it" }) {
            prefs.vibrateAmplitude = it
        })
        col.addView(toggleRow("抬起反馈", "松手再补一记短震", prefs.vibrateOnRelease) {
            prefs.vibrateOnRelease = it
        })

        col.addView(sectionLabel("按键音"))
        col.addView(toggleRow("按键音", "走提示音通道，和媒体音量分开", prefs.sound) { prefs.sound = it })
        col.addView(sliderRow("音量", 0, 100, prefs.soundVolume, { "$it %" }) { prefs.soundVolume = it })
        col.addView(entryRow("音色", timbreLabel(prefs.soundTimbre)) {
            picker(
                "音色",
                listOf("warm" to "温和（微信默认）", "crisp" to "清脆", "soft" to "沉闷"),
                prefs.soundTimbre
            ) { id ->
                prefs.soundTimbre = id
                previewSound()
                col.postDelayed({ reopen { pageHaptics() } }, 220)
            }
        })
        col.addView(actionRow("试听", "按当前设置来一记") {
            previewSound()
            previewHaptic()
        })
        pushPage(wrap(col))
    }

    private var settingsFx: SoundFx? = null

    private fun previewSound() {
        val fx = settingsFx ?: SoundFx(this).also { settingsFx = it }
        fx.preview(SoundFx.CLICK, prefs.soundVolume / 100f, prefs.soundTimbre)
    }

    private fun previewHaptic() {
        if (!prefs.vibrate) return
        val v = getSystemService(VIBRATOR_SERVICE) as? android.os.Vibrator ?: return
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            v.vibrate(
                android.os.VibrationEffect.createOneShot(
                    prefs.vibrateMs.toLong().coerceIn(1, 60),
                    prefs.vibrateAmplitude.coerceIn(1, 255)
                )
            )
        }
    }

    // ---------------- 按键手势 ----------------

    private fun pageGesture() {
        val col = page(
            "按键手势", "Eta IME / Gesture",
            "按住 26 键的任意字母键往下滑，直接执行一个动作。"
        )
        col.addView(sectionLabel("下滑"))
        col.addView(entryRow("下滑动作", gestureLabel(prefs.gestureDownAction)) {
            picker(
                "下滑动作",
                listOf(
                    "none" to "不设置",
                    "copy" to "复制选中文字",
                    "paste" to "粘贴",
                    "select_all" to "全选",
                    "undo" to "撤销",
                    "emoji" to "表情面板",
                    "lang" to "切中 / 英"
                ),
                prefs.gestureDownAction
            ) { id ->
                prefs.gestureDownAction = id
                toast(if (id == "none") "已关闭下滑动作" else "下滑 = ${gestureLabel(id)}")
                col.postDelayed({ reopen { pageGesture() } }, 220)
            }
        })
        col.addView(tv(
            "按住不放、纵向滑出 34dp 触发；横滑仍走原来的选词逻辑，不会误触。",
            12f, muted
        ).also {
            it.setPadding(dp(2), dp(12), 0, 0)
            it.setLineSpacing(dp(4).toFloat(), 1f)
        })
        pushPage(wrap(col))
    }

    /** 丢掉当前栈顶页面并重建，用于选完就刷新标签 */
    private fun reopen(build: () -> Unit) {
        backStack.removeLastOrNull()?.let { content.removeView(it) }
        build()
    }

    // ---------------- 按键与候选 ----------------

    private fun pageKeys() {
        val col = page(
            "按键与候选", "Eta IME / Keys",
            "圆角、投影、高度都按微信输入法的原值起算，改完立刻可见。"
        )
        col.addView(sliderRow(
            "键帽圆角", 20, 140, (prefs.keyRadiusDp * 10).toInt(),
            { "%.1f dp".format(it / 10f) }
        ) { prefs.keyRadiusDp = it / 10f })
        col.addView(sliderRow(
            "键帽投影", 0, 30, (prefs.keyShadowDp * 10).toInt(),
            { "%.1f dp".format(it / 10f) }
        ) { prefs.keyShadowDp = it / 10f })
        col.addView(entryRow("键盘高度", "${prefs.keyboardHeightDp} dp") { heightPage() })
        col.addView(actionRow("全屏预览键帽", "看实际效果") {
            startActivity(Intent(this, KeyboardPreviewActivity::class.java))
        })
        pushPage(wrap(col))
    }

    // ---------------- 数据 ----------------

    private fun pageData(): View {
        val col = page("数据", "Eta IME / Data", "词库、常用语、备份都在本机，不上传。")
        col.addView(sectionLabel("词库"))
        col.addView(entryRow("内置词库", "查看统计") { pageDict() })
        col.addView(entryRow("常用语", phraseSummary()) { pagePhrases() })
        col.addView(sectionLabel("备份"))
        col.addView(entryRow("备份与恢复", backupStatus()) { pageBackup() })
        return wrap(col)
    }

    private fun phraseSummary(): String {
        val n = prefs.customPhrases.lines().count { it.isNotBlank() }
        return if (n == 0) "还没添加" else "$n 条"
    }

    private fun pageDict() {
        val col = page("内置词库", "Eta IME / Lexicon", "主词库随包内置，选词记忆只存本机。")
        val stat = tv("正在统计…", 13f, muted).also { it.setPadding(dp(2), dp(10), 0, dp(10)) }
        col.addView(stat)
        col.addView(actionRow("重新统计", "读一遍词库") { countWords(stat) })
        pushPage(wrap(col))
        countWords(stat)
    }

    private fun countWords(target: TextView) {
        Thread {
            var words = 0
            var kb = 0L
            runCatching {
                assets.open("pinyin.txt").use { input ->
                    kb = input.available().toLong() / 1024
                    input.bufferedReader().useLines { lines ->
                        words = lines.count { it.isNotBlank() }
                    }
                }
            }
            runOnUiThread {
                if (!isFinishing) {
                    target.text = "词条 $words 条 · 约 $kb KB\n常用语 ${phraseSummary()}，全部在本机。"
                }
            }
        }.start()
    }

    private var phraseBox: LinearLayout? = null

    private fun pagePhrases() {
        val col = page("常用语", "Eta IME / Phrases", "一行一条，存在本机；点条目即删除。")
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        phraseBox = box
        col.addView(box)
        refillPhrases(box)
        col.addView(actionRow("添加一条", "输入") { addPhraseDialog() })
        pushPage(wrap(col))
    }

    private fun refillPhrases(box: LinearLayout) {
        box.removeAllViews()
        val list = prefs.customPhrases.lines().filter { it.isNotBlank() }
        if (list.isEmpty()) {
            box.addView(tv("还没有常用语，点下面添加。", 13f, muted).also {
                it.setPadding(dp(2), dp(10), 0, dp(10))
            })
            return
        }
        list.forEach { phrase ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(16), dp(2), dp(16))
            }
            row.addView(tv(phrase, 17f, ink), LinearLayout.LayoutParams(0, WRAP, 1f))
            row.addView(tv("删除", 13f, muted))
            row.isClickable = true
            pressable(row, 0.98f) {
                prefs.customPhrases = list.filter { it != phrase }.joinToString("\n")
                refillPhrases(box)
                toast("已删除")
            }
            box.addView(hairlineRow(row))
        }
    }

    private fun addPhraseDialog() {
        val edit = EditText(this).apply {
            hint = "比如：在开会，稍后回复"
            setSingleLine()
            setTextColor(ink)
            setHintTextColor(muted)
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("新增常用语")
            .setView(edit)
            .setNegativeButton("取消", null)
            .setPositiveButton("添加") { _, _ ->
                val t = edit.text.toString().trim()
                if (t.isNotEmpty()) {
                    val old = prefs.customPhrases.lines().filter { it.isNotBlank() }
                    prefs.customPhrases = (old + t).joinToString("\n")
                    phraseBox?.let { refillPhrases(it) }
                    toast("已添加")
                }
            }
            .show()
    }

    private fun backupFile(): java.io.File =
        java.io.File(getExternalFilesDir(null), "eta-ime-backup.json")

    private fun backupStatus(): String {
        val f = backupFile()
        if (!f.exists()) return "还没有备份"
        val t = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
            .format(java.util.Date(f.lastModified()))
        return "上次：$t"
    }

    private fun pageBackup() {
        val col = page("备份与恢复", "Eta IME / Backup", "整份配置写成本机一个 JSON，重装后能捞回来。")
        val stat = tv("", 13f, muted).also { it.setPadding(dp(2), dp(10), 0, dp(10)) }
        stat.text = "${backupStatus()}\n${backupFile().absolutePath}"
        col.addView(stat)
        col.addView(actionRow("导出配置", "JSON") { exportBackup(stat) })
        col.addView(actionRow("从备份恢复", "最近一份") { restoreBackup(stat) })
        pushPage(wrap(col))
    }

    private fun backupPairs(): List<Pair<String, Any>> = listOf(
        "theme" to prefs.theme,
        "scheme" to prefs.scheme,
        "keyboard_height_dp" to prefs.keyboardHeightDp,
        "show_rime_hints" to prefs.showRimeHints,
        "show_action_bar" to prefs.showActionBar,
        "vibrate" to prefs.vibrate,
        "vibrate_ms" to prefs.vibrateMs,
        "vibrate_amplitude" to prefs.vibrateAmplitude,
        "vibrate_on_release" to prefs.vibrateOnRelease,
        "sound" to prefs.sound,
        "sound_volume" to prefs.soundVolume,
        "sound_timbre" to prefs.soundTimbre,
        "key_radius_dp" to prefs.keyRadiusDp,
        "key_shadow_dp" to prefs.keyShadowDp,
        "gesture_down_action" to prefs.gestureDownAction,
        "custom_phrases" to prefs.customPhrases,
    )

    private fun exportBackup(stat: TextView) {
        runCatching {
            val o = org.json.JSONObject()
            backupPairs().forEach { (k, v) ->
                when (v) {
                    is Boolean -> o.put(k, v)
                    is Int -> o.put(k, v)
                    is Float -> o.put(k, Math.round(v * 10) / 10.0)
                    else -> o.put(k, v.toString())
                }
            }
            o.put("_version", CrashLogger.versionName(this))
            o.put("_time", System.currentTimeMillis())
            backupFile().writeText(o.toString(2))
            stat.text = "${backupStatus()}\n${backupFile().absolutePath}"
            toast("已导出：${backupFile().absolutePath}")
        }.onFailure { toast("导出失败：${it.message}") }
    }

    private fun restoreBackup(stat: TextView) {
        val f = backupFile()
        if (!f.exists()) {
            toast("还没有备份")
            return
        }
        runCatching {
            val o = org.json.JSONObject(f.readText())
            prefs.theme = o.optString("theme", prefs.theme)
            prefs.scheme = o.optString("scheme", prefs.scheme)
            prefs.keyboardHeightDp = o.optInt("keyboard_height_dp", prefs.keyboardHeightDp)
            prefs.showRimeHints = o.optBoolean("show_rime_hints", prefs.showRimeHints)
            prefs.showActionBar = o.optBoolean("show_action_bar", prefs.showActionBar)
            prefs.vibrate = o.optBoolean("vibrate", prefs.vibrate)
            prefs.vibrateMs = o.optInt("vibrate_ms", prefs.vibrateMs)
            prefs.vibrateAmplitude = o.optInt("vibrate_amplitude", prefs.vibrateAmplitude)
            prefs.vibrateOnRelease = o.optBoolean("vibrate_on_release", prefs.vibrateOnRelease)
            prefs.sound = o.optBoolean("sound", prefs.sound)
            prefs.soundVolume = o.optInt("sound_volume", prefs.soundVolume)
            prefs.soundTimbre = o.optString("sound_timbre", prefs.soundTimbre)
            prefs.keyRadiusDp = o.optDouble("key_radius_dp", prefs.keyRadiusDp.toDouble()).toFloat()
            prefs.keyShadowDp = o.optDouble("key_shadow_dp", prefs.keyShadowDp.toDouble()).toFloat()
            prefs.gestureDownAction = o.optString("gesture_down_action", prefs.gestureDownAction)
            prefs.customPhrases = o.optString("custom_phrases", prefs.customPhrases)
            tokens()
            toast("已恢复，主题与手感立即生效")
            recreate()
        }.onFailure { toast("恢复失败：${it.message}") }
    }

    // ---------------- 连接 ----------------

    private fun pageLink(): View {
        val col = page("连接", "Eta IME / Link", "对话模型、更新、日志都在这里。")
        col.addView(sectionLabel("模型"))
        col.addView(entryRow(
            "Eta 模型", "${prefs.providerName.ifBlank { "未导入" }} · ${prefs.model.ifBlank { "—" }}"
        ) { modelPage() })
        col.addView(sectionLabel("维护"))
        col.addView(entryRow("更新", if (prefs.autoCheckUpdate) "自动检查已开" else "自动检查已关") { updatePage() })
        col.addView(entryRow("诊断", "崩溃日志") { diagPage() })
        col.addView(entryRow("关于", "版本 ${CrashLogger.versionName(this)}") { aboutPage() })
        return wrap(col)
    }

    private fun modelPage() {
        val col = page("Eta 模型", "Eta IME / Model", "复用 Eta 里那套 provider / key / 模型；也能手填。")
        statusText = tv("", 13f, muted).also { it.setPadding(dp(2), dp(12), 0, dp(4)) }
        col.addView(statusText)
        col.addView(actionRow("从 Eta 导入配置", "需要 root") { doImport() })

        baseEdit = field("Base URL", prefs.baseUrl)
        keyEdit = field("API Key", prefs.apiKey).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        modelEdit = field("模型 ID", prefs.model)
        col.addView(fieldLabel("Base URL"))
        col.addView(baseEdit)
        col.addView(fieldLabel("API Key"))
        col.addView(keyEdit)
        col.addView(fieldLabel("模型"))
        col.addView(modelEdit)
        col.addView(actionRow("保存并测试", "发一次请求") { saveAndTest() })
        statusText?.text = statusLine()
        pushPage(wrap(col))
    }

    private fun updatePage() {
        val col = page("更新", "Eta IME / Update", "只在后台静默检查，绝不替你装。")
        updateText = tv("", 13f, muted).also { it.setPadding(dp(2), dp(10), 0, dp(6)) }
        col.addView(updateText)
        col.addView(toggleRow("允许自动检查更新", "", prefs.autoCheckUpdate) {
            prefs.autoCheckUpdate = it
        })
        col.addView(actionRow("立即检查更新", "现在查") { checkUpdate() })
        pushPage(wrap(col))
    }

    private fun diagPage() {
        val col = page("诊断", "Eta IME / Logs", "崩溃只在本地落盘，不自动上传。")
        crashText = tv("", 13f, muted).also { it.setPadding(dp(2), dp(12), 0, dp(6)) }
        col.addView(crashText)
        col.addView(actionRow("导出崩溃日志", "文本") { exportCrashes() })
        col.addView(actionRow("清空日志", "全部删") {
            CrashLogger.list(this).forEach { it.delete() }
            refreshCrashText()
        })
        refreshCrashText()
        pushPage(wrap(col))
    }

    private fun aboutPage() {
        val col = page("关于", "Eta IME / About", "版本 ${CrashLogger.versionName(this)} · Apache-2.0")
        col.addView(tv(
            "界面与键盘全部原生 View 手绘（Canvas），不引 AndroidX、不打包第三方 SDK。\n\n" +
                    "图标：google/material-design-icons（Apache-2.0）。\n" +
                    "键宽与间距体系参考 FlorisBoard（Apache-2.0，仅取数值）。\n" +
                    "词频：jieba dict.txt（MIT）；读音：pinyin-data（MIT）。",
            13f, muted
        ).also { it.setLineSpacing(dp(5).toFloat(), 1f) })
        col.addView(actionRow("在 GitHub 上查看", "浏览器") {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${Updater.REPO}")))
            }
        })
        pushPage(wrap(col))
    }

    // ---------------- 选择器 ----------------

    private fun picker(title: String, items: List<Pair<String, String>>, current: String,
                       onPick: (String) -> Unit) {
        val col = page(title, "Eta IME / Choose", "点一下即刻生效。")
        items.forEach { (id, name) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(18), dp(2), dp(18))
            }
            val on = id == current
            row.addView(tv(name, if (on) 21f else 19f, if (on) ink else ink, bold = on),
                LinearLayout.LayoutParams(0, WRAP, 1f))
            row.addView(tv(if (on) "✓" else "", 20f, accent, bold = true))
            row.isClickable = true
            pressable(row, 0.97f) {
                onPick(id)
                popPage()
            }
            col.addView(hairlineRow(row))
        }
        pushPage(wrap(col))
    }

    // ---------------- 组件 ----------------

    private fun field(hintText: String, value: String): EditText {
        return EditText(this).apply {
            hint = hintText
            setText(value)
            setSingleLine()
            setTextSize(15f)
            setTextColor(ink)
            setHintTextColor(muted)
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(surface)
                setStroke(dp(1), hair)
            }
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).also { it.topMargin = dp(6) }
        }
    }

    private fun fieldLabel(s: String): View = tv(s, 12f, muted, mono = true, spacing = 0.12f).also {
        it.setPadding(dp(2), dp(18), 0, 0)
    }

    private fun tv(
        s: String, size: Float, color: Int,
        bold: Boolean = false, mono: Boolean = false, spacing: Float = 0f
    ): TextView {
        return TextView(this).apply {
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
    }

    /** 按压特效：轻微缩小 + 压暗 + 一点水波纹 */
    private fun pressable(v: View, scale: Float = 0.98f, onClick: () -> Unit) {
        val ripple = RippleDrawable(
            ColorStateList.valueOf(if (dark) 0x33FFFFFF else 0x1F000000),
            null, null
        )
        v.background = ripple
        v.setOnTouchListener { view, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(scale).scaleY(scale)
                    .setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
            }
            false
        }
        v.setOnClickListener {
            it.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            onClick()
        }
    }

    /** 自绘开关：一条轨道 + 一个会滑的圆钮，不用系统 Switch */
    private class Toggle(
        ctx: android.content.Context,
        checked0: Boolean,
        private val offTrack: Int,
        private val onChange: (Boolean) -> Unit
    ) : View(ctx) {
        private var on = checked0
        private var f = if (checked0) 1f else 0f
        private val track = Paint(Paint.ANTI_ALIAS_FLAG)
        private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
        private val knobOn = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dens: Float get() = resources.displayMetrics.density
        private val offColor get() = offTrack
        private val whiteColor = Color.WHITE
        private val rect = RectF()

        init {
            isClickable = true
        }

        override fun onDraw(canvas: Canvas) {
            val h = height.toFloat()
            val w = width.toFloat()
            val th = h * 0.62f
            val top = (h - th) / 2f
            rect.set(0f, top, w, top + th)
            // 轨道：关态灰 → 开态绿，颜色跟手指数值一起过渡
            track.color = blend(offColor, currentAccent, f.coerceIn(0f, 1f))
            canvas.drawRoundRect(rect, th / 2f, th / 2f, track)
            // 打开时从左往右「灌」一段绿，视觉上像被推过去，而不是瞬间变色
            if (f > 0.001f) {
                val edge = (h * 0.5f + (w - h) * f).coerceIn(h / 2f, w - h / 2f)
                fillPaint.color = currentAccent
                canvas.drawRoundRect(
                    RectF(0f, top, edge, top + th), th / 2f, th / 2f, fillPaint
                )
            }
            val r = th / 2f - h * 0.06f
            val cx = (h * 0.5f + (w - h) * f).coerceIn(h / 2f, w - h / 2f)
            val cy = h / 2f
            // 滑动中把圆钮拉成一段胶囊、同时压扁一点，松手回圆——比单纯平移更像"掰过去"
            val m = 4f * f * (1f - f)
            val kw = 2f * r * (1f + 0.34f * m)
            val kh = 2f * r * (1f - 0.06f * m)
            knob.color = 0x33000000
            canvas.drawRoundRect(
                RectF(cx - kw / 2f, cy - kh / 2f + 1.2f * dens,
                    cx + kw / 2f, cy + kh / 2f + 1.2f * dens), r, r, knob
            )
            knob.color = whiteColor
            canvas.drawRoundRect(
                RectF(cx - kw / 2f, cy - kh / 2f, cx + kw / 2f, cy + kh / 2f), r, r, knob
            )
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> return true
                MotionEvent.ACTION_UP -> {
                    if (isEnabled) toggle()
                }
            }
            return super.onTouchEvent(e)
        }

        private var ticker: Ticker? = null

        private fun toggle() {
            on = !on
            val from = f
            val to = if (on) 1f else 0f
            ticker?.cancel()
            // 300ms：圆钮滑过去比 240ms 更容易被看见，指甲盖大小的控件也不糊
            ticker = Ticker(300f, { p ->
                f = (from + (to - from) * p).coerceIn(0f, 1f)
                invalidate()
            }).also { it.start() }
            onChange(on)
        }

        private fun blend(a: Int, b: Int, t: Float): Int {
            val ar = Color.red(a); val ag = Color.green(a); val ab = Color.blue(a)
            val br = Color.red(b); val bgc = Color.green(b); val bb = Color.blue(b)
            return Color.argb(
                255,
                (ar + (br - ar) * t).toInt(),
                (ag + (bgc - ag) * t).toInt(),
                (ab + (bb - ab) * t).toInt()
            )
        }

    }

    // ---------------- 行为 ----------------

    private fun doImport() {
        statusText?.text = "正在读取 Eta 数据库…"
        Thread {
            var list: List<EtaClient.Provider>? = null
            var err: String? = null
            try {
                list = EtaClient.importFromEta(this)
            } catch (e: Exception) {
                err = e.message
            }
            runOnUiThread {
                if (err != null) {
                    statusText?.text = "导入失败：$err"
                    return@runOnUiThread
                }
                if (list.isNullOrEmpty()) {
                    statusText?.text = "Eta 里没有已启用且填了 Key 的 provider"
                    return@runOnUiThread
                }
                providers.clear()
                providers.addAll(list)
                val p = providers.firstOrNull { it.id == prefs.providerName }
                    ?: providers.firstOrNull { it.id.contains("deepseek") }
                    ?: providers.first()
                baseEdit?.setText(p.baseUrl)
                keyEdit?.setText(p.apiKey)
                val m = p.models.firstOrNull { it == prefs.model } ?: p.models.firstOrNull() ?: ""
                modelEdit?.setText(m)
                prefs.providerName = p.id
                statusText?.text = "导入成功：${p.name} / $m（点「保存并测试」写入）"
            }
        }.start()
    }

    private fun saveAndTest() {
        prefs.baseUrl = baseEdit?.text?.toString()?.trim() ?: ""
        prefs.apiKey = keyEdit?.text?.toString()?.trim() ?: ""
        prefs.model = modelEdit?.text?.toString()?.trim() ?: ""
        if (!prefs.configured) {
            toast("Base URL / Key / 模型 都要填")
            return
        }
        statusText?.text = "已保存，正在测试…"
        Thread {
            val msg = try {
                "连接正常，模型回了：${EtaClient.ping(prefs)}"
            } catch (e: Exception) {
                "连接失败：${e.message}"
            }
            runOnUiThread { statusText?.text = "$msg（${prefs.providerName}）" }
        }.start()
    }

    private fun checkUpdate() {
        updateText?.text = "检查中…"
        Thread {
            val r = runCatching { Updater.check(prefs.updateRepo) }.getOrNull()
            runOnUiThread {
                when {
                    r == null -> updateText?.text = "检查失败：网络或仓库未发布"
                    !Updater.isNewer(CrashLogger.versionName(this), r.tag) ->
                        updateText?.text = "已是最新（${CrashLogger.versionName(this)}）"
                    else -> updateText?.text = "发现 ${r.tag}：${r.notes.take(60).replace('\n', ' ')}"
                }
            }
        }.start()
    }

    private fun exportCrashes() {
        val files = CrashLogger.list(this)
        if (files.isEmpty()) {
            toast("没有崩溃记录")
            return
        }
        val sb = StringBuilder()
        files.forEach { f ->
            sb.append("=== ").append(f.name).append(" ===\n")
            runCatching { sb.append(f.readText()).append("\n\n") }
        }
        val out = java.io.File(getExternalFilesDir(null), "crash-export.txt")
        runCatching {
            out.writeText(sb.toString())
            toast("已导出：${out.absolutePath}")
        }.onFailure { toast("导出失败：${it.message}") }
    }

    private fun refreshCrashText() {
        val files = CrashLogger.list(this)
        crashText?.text = if (files.isEmpty()) "没有崩溃记录"
        else "共 ${files.size} 个崩溃文件，最近：\n" + files.take(3).joinToString("\n") {
            "${it.name} · ${it.length() / 1024}KB"
        }
    }

    private fun statusLine(): String = when {
        prefs.configured -> "已连接：${prefs.providerName} · ${prefs.model}"
        else -> "还没配置模型，AI 动作条会提示你先配。"
    }

    private fun saveShot(v: View, name: String) {
        runCatching {
            val bmp = android.graphics.Bitmap.createBitmap(
                v.width.coerceAtLeast(1), v.height.coerceAtLeast(1),
                android.graphics.Bitmap.Config.ARGB_8888
            )
            v.draw(android.graphics.Canvas(bmp))
            val f = java.io.File(getExternalFilesDir(null), "$name.png")
            java.io.FileOutputStream(f).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            android.util.Log.i("EtaIME", "shot saved: ${f.absolutePath} ${f.length()}B")
        }.onFailure { android.util.Log.w("EtaIME", "shot failed", it) }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** 两色按 t 混合，用来从 accent 调出药丸底色 */
    private fun mix(base: Int, tone: Int, t: Float): Int {
        val br = (base shr 16) and 0xFF; val bg = (base shr 8) and 0xFF; val bb = base and 0xFF
        val tr = (tone shr 16) and 0xFF; val tg = (tone shr 8) and 0xFF; val tb = tone and 0xFF
        val r = (br + (tr - br) * t).toInt().coerceIn(0, 255)
        val g = (bg + (tg - bg) * t).toInt().coerceIn(0, 255)
        val b = (bb + (tb - bb) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        /** 主题色静态寄存器，供自绘 Toggle 取用 */
        var currentAccent: Int = 0xFF2F6BFF.toInt()
        private var savedTab = 0
    }
}
