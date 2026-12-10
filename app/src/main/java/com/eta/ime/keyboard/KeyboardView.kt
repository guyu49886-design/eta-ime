package com.eta.ime.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * 自绘键盘。参考 FlorisBoard(Apache-2.0) 的尺寸体系：
 * 键间距 4dp、圆角 9dp、候选 chip 胶囊；不做贴图，全部 Canvas 绘制，包体小、好换肤。
 */
class KeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var palette: Palette = Themes.COOL
        set(v) {
            field = v
            iconCache.clear()
            invalidate()
        }

    var rows: List<List<Key>> = emptyList()
        set(v) {
            field = v
            rebuildRects()
            invalidate()
        }

    var shift: Boolean = false
        set(v) {
            field = v
            invalidate()
        }
    var zh: Boolean = true
        set(v) {
            field = v
            invalidate()
        }

    /** 双拼键位提示：键名 -> 该键在这个方案里代表的韵母（例：小鹤 k -> "ing"）。空表示不显示 */
    var hints: Map<String, String> = emptyMap()
        set(v) {
            field = v
            invalidate()
        }

    /** (被按下的键, 是否长按) */
    var onKey: ((Key, Boolean) -> Unit)? = null
    /** 按下即回调，带上按键本身，方便区分退格/回车的音效与震动 */
    var onFeedback: ((Key?) -> Unit)? = null

    /** 键帽圆角，dp。微信输入法 1080 宽下是 18px（≈6.5dp） */
    var keyRadiusDp: Float = 6.5f
        set(v) {
            field = v
            radius = v * resources.displayMetrics.density
            invalidate()
        }

    /** 键帽投影高度，dp。微信输入法原值 2px（≈0.7dp） */
    var keyShadowDp: Float = 0.7f
        set(v) {
            field = v
            invalidate()
        }

    /** 26 键下滑动作触发回调，参数是 Prefs.gestureDownAction 的值 */
    var onSwipeDown: ((String) -> Unit)? = null

    private val rects = ArrayList<ArrayList<RectF>>()
    private var pressedRow = -1
    private var pressedCol = -1
    private var popupText: String? = null
    private var downY = 0f
    private var swipeFired = false

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val typeNormal = Typeface.create("sans-serif", Typeface.NORMAL)
    private val typeMedium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = typeNormal
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconCache = HashMap<Int, Drawable>()
    private val handler = Handler(Looper.getMainLooper())

    private var gap = 0f
    private var radius = 0f
    private var density = 1f

    private val longPress = Runnable {
        val key = currentKey() ?: return@Runnable
        when (key.type) {
            KeyType.BACKSPACE -> {
                onKey?.invoke(key, true)
                startRepeat()
            }
            KeyType.SYM -> onKey?.invoke(key, true)
            KeyType.CHAR -> {
                if (key.popup != null) {
                    popupText = key.popup
                    onFeedback?.invoke(currentKey())
                    invalidate()
                }
            }
            else -> Unit
        }
    }

    private val repeat = object : Runnable {
        override fun run() {
            val key = currentKey() ?: return
            if (key.type == KeyType.BACKSPACE) {
                onKey?.invoke(key, false)
                handler.postDelayed(this, 55)
            }
        }
    }

    init {
        density = resources.displayMetrics.density
        gap = 5f * density
        radius = keyRadiusDp * density
        isClickable = true
    }

    fun dp(v: Float): Float = v * density

    private fun currentKey(): Key? {
        if (pressedRow < 0 || pressedCol < 0) return null
        return rows.getOrNull(pressedRow)?.getOrNull(pressedCol)
    }

    private fun rebuildRects() {
        rects.clear()
        if (rows.isEmpty()) return
        val h = height.toFloat().takeIf { it > 0 } ?: 0f
        val w = width.toFloat().takeIf { it > 0 } ?: 0f
        if (h <= 0f || w <= 0f) return
        val rowH = h / rows.size
        val maxKeys = rows.maxOf { it.size }
        rows.forEachIndexed { ri, row ->
            val totalWeight = row.sumOf { it.weight.toDouble() }.toFloat()
            val list = ArrayList<RectF>(row.size)
            // 纯字母行（a-l）比满行少一个键时左右各缩进半个键宽，视觉重心对齐 QWERTY
            val allChar = row.all { it.type == KeyType.CHAR }
            val inset = if (allChar && row.size < maxKeys) {
                (w / maxKeys) * (maxKeys - row.size) / 2f
            } else 0f
            val avail = w - inset * 2
            var x = inset + gap
            row.forEach { key ->
                val kw = (avail - gap * (row.size + 1)) * (key.weight / totalWeight)
                list.add(
                    RectF(
                        x,
                        ri * rowH + gap + (if (ri == 0) dp(2f) else 0f),
                        x + kw,
                        (ri + 1) * rowH - gap
                    )
                )
                x += kw + gap
            }
            rects.add(list)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildRects()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (rects.isEmpty()) rebuildRects()
        // 键盘底板做一层极轻的上下渐变，比一整片纯色更有「面」的感觉
        val end = if (palette.dark) shade(palette.bg, 1.10f) else shade(palette.bg, 0.955f)
        bgPaint.shader = android.graphics.LinearGradient(
            0f, 0f, 0f, height.toFloat(), palette.bg, end, android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        if (rects.isEmpty()) return

        for (ri in rects.indices) {
            val row = rows[ri]
            for (ci in row.indices) {
                val key = row[ci]
                val r = rects[ri][ci]
                val isChar = key.type == KeyType.CHAR
                val pressed = ri == pressedRow && ci == pressedCol
                // 键帽底下的一层浅影：微信输入法只有 2px（≈0.7dp），够托起键帽又不显脏
                keyPaint.color = if (palette.dark) 0x3A000000 else 0x14000000
                canvas.drawRoundRect(
                    r.left, r.top + dp(keyShadowDp), r.right, r.bottom + dp(keyShadowDp),
                    radius, radius, keyPaint
                )
                keyPaint.color = when {
                    pressed -> palette.keyPressed
                    isChar || key.type == KeyType.SPACE -> palette.key
                    else -> palette.keyFunc
                }
                canvas.drawRoundRect(r, radius, radius, keyPaint)
                strokePaint.color = palette.keyStroke
                strokePaint.strokeWidth = dp(0.5f)
                canvas.drawRoundRect(r, radius, radius, strokePaint)

                val cy = r.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                when {
                    key.icon != 0 -> {
                        val tint = if (key.type == KeyType.AI) palette.accent else palette.text
                        val d = icon(key.icon, tint)
                        val size = dp(if (key.type == KeyType.SPACE) 18f else 21f).toInt()
                        val half = size / 2
                        d.setBounds(
                            (r.centerX() - half).toInt(), (r.centerY() - half).toInt(),
                            (r.centerX() + half).toInt(), (r.centerY() + half).toInt()
                        )
                        d.draw(canvas)
                    }
                    key.type == KeyType.SPACE -> {
                        // 空格键跟字母键同色，只把品牌字做小，避免看起来像禁用键
                        textPaint.color = palette.text
                        textPaint.textSize = dp(12f)
                        canvas.drawText("Eta", r.centerX(), cy, textPaint)
                    }
                    else -> {
                        textPaint.color = if (key.type == KeyType.AI) palette.accent else palette.text
                        textPaint.typeface = if (key.type == KeyType.CHAR) typeMedium else typeNormal
                        textPaint.textSize = dp(
                            when {
                                key.label.length > 2 -> 12f
                                key.type == KeyType.LANG -> 12f
                                else -> 22f
                            }
                        )
                        var label = key.label
                        if (key.type == KeyType.CHAR && !zh && shift) {
                            label = label.uppercase()
                        }
                        canvas.drawText(label, r.centerX(), cy, textPaint)
                    }
                }
                if (isChar) {
                    val hint = hints[key.label]
                    // 提示与键名相同（如 a→a、e→e）或过长时不再重复标，避免键面变脏
                    if (!hint.isNullOrEmpty() && !hint.equals(key.label, true) && hint.length <= 3) {
                        hintPaint.color = palette.hint
                        var size = dp(9f)
                        hintPaint.textSize = size
                        val maxW = r.width() - dp(13f)
                        var w = hintPaint.measureText(hint)
                        while (w > maxW && size > dp(7f)) {
                            size -= dp(0.4f)
                            hintPaint.textSize = size
                            w = hintPaint.measureText(hint)
                        }
                        canvas.drawText(hint, r.centerX(), r.bottom - dp(5.5f), hintPaint)
                    }
                }
            }
        }

        popupText?.let { t ->
            if (pressedRow < 0 || pressedCol < 0) return@let
            val r = rects[pressedRow][pressedCol]
            val box = RectF(
                r.centerX() - dp(26f), r.top - dp(52f),
                r.centerX() + dp(26f), r.top - dp(8f)
            )
            keyPaint.color = palette.accent
            canvas.drawRoundRect(box, radius * 1.4f, radius * 1.4f, keyPaint)
            textPaint.color = palette.onAccent
            textPaint.textSize = dp(20f)
            canvas.drawText(t, box.centerX(), box.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)
        }
    }

    /** 把颜色按比例调亮/调暗（<1 变暗，>1 变亮），用来做底板渐变 */
    private fun shade(color: Int, factor: Float): Int {
        fun ch(v: Int): Int = ((v * factor).toInt()).coerceIn(0, 255)
        return android.graphics.Color.argb(
            android.graphics.Color.alpha(color),
            ch(android.graphics.Color.red(color)),
            ch(android.graphics.Color.green(color)),
            ch(android.graphics.Color.blue(color)),
        )
    }

    private fun icon(res: Int, tint: Int): Drawable {
        val d = iconCache.getOrPut(res) { context.getDrawable(res)!!.mutate() }
        d.setTint(tint)
        return d
    }

    /** 26 键下滑动作，取值同 Prefs.gestureDownAction：none/copy/paste/select_all/undo/emoji/lang */
    var gestureDownAction: String = "none"

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = hitTest(event.x, event.y) ?: return true
                pressedRow = hit.first
                pressedCol = hit.second
                popupText = null
                downY = event.y
                swipeFired = false
                onFeedback?.invoke(currentKey())
                invalidate()
                handler.postDelayed(longPress, 380)
            }
            MotionEvent.ACTION_MOVE -> {
                // 下滑手势：纵向位移超过 34dp 就吃掉这次按键，改成执行快捷动作
                if (!swipeFired && gestureDownAction != "none" && event.y - downY > dp(34f)) {
                    swipeFired = true
                    handler.removeCallbacks(longPress)
                    handler.removeCallbacks(repeat)
                    pressedRow = -1
                    pressedCol = -1
                    popupText = null
                    invalidate()
                    onSwipeDown?.invoke(gestureDownAction)
                    return true
                }
                val hit = hitTest(event.x, event.y)
                if (hit != null && (hit.first != pressedRow || hit.second != pressedCol)) {
                    pressedRow = hit.first
                    pressedCol = hit.second
                    popupText = null
                    handler.removeCallbacks(longPress)
                    handler.postDelayed(longPress, 380)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress)
                handler.removeCallbacks(repeat)
                if (swipeFired) {
                    swipeFired = false
                    pressedRow = -1
                    pressedCol = -1
                    popupText = null
                    invalidate()
                    return true
                }
                val key = currentKey()
                val popup = popupText
                val wasPressed = pressedRow >= 0
                pressedRow = -1
                pressedCol = -1
                popupText = null
                invalidate()
                if (key != null && wasPressed) {
                    if (popup != null) {
                        onKey?.invoke(key.copy(label = popup, popup = null), true)
                    } else {
                        onKey?.invoke(key, event.actionMasked == MotionEvent.ACTION_UP && longPressed())
                    }
                }
            }
        }
        return true
    }

    private fun longPressed(): Boolean = false

    private fun startRepeat() {
        handler.postDelayed(repeat, 180)
    }

    private fun hitTest(x: Float, y: Float): Pair<Int, Int>? {
        rects.forEachIndexed { ri, row ->
            row.forEachIndexed { ci, r ->
                if (r.contains(x, y)) return ri to ci
            }
        }
        return null
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }
}
