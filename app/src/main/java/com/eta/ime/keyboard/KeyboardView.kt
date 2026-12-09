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

    /** (被按下的键, 是否长按) */
    var onKey: ((Key, Boolean) -> Unit)? = null
    var onFeedback: (() -> Unit)? = null

    private val rects = ArrayList<ArrayList<RectF>>()
    private var pressedRow = -1
    private var pressedCol = -1
    private var popupText: String? = null

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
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
                    onFeedback?.invoke()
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
        gap = 4f * density
        radius = 9f * density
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
                        ri * rowH + gap,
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
        if (rects.isEmpty()) return

        for (ri in rects.indices) {
            val row = rows[ri]
            for (ci in row.indices) {
                val key = row[ci]
                val r = rects[ri][ci]
                val isChar = key.type == KeyType.CHAR
                keyPaint.color = when {
                    ri == pressedRow && ci == pressedCol -> palette.keyPressed
                    isChar || key.type == KeyType.SPACE -> palette.key
                    else -> palette.keyFunc
                }
                canvas.drawRoundRect(r, radius, radius, keyPaint)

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
                        textPaint.textSize = dp(
                            when {
                                key.label.length > 2 -> 12f
                                key.type == KeyType.LANG -> 12f
                                else -> 20f
                            }
                        )
                        var label = key.label
                        if (key.type == KeyType.CHAR && !zh && shift) {
                            label = label.uppercase()
                        }
                        canvas.drawText(label, r.centerX(), cy, textPaint)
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

    private fun icon(res: Int, tint: Int): Drawable {
        val d = iconCache.getOrPut(res) { context.getDrawable(res)!!.mutate() }
        d.setTint(tint)
        return d
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = hitTest(event.x, event.y) ?: return true
                pressedRow = hit.first
                pressedCol = hit.second
                popupText = null
                onFeedback?.invoke()
                invalidate()
                handler.postDelayed(longPress, 380)
            }
            MotionEvent.ACTION_MOVE -> {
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
