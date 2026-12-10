package com.eta.ime.keyboard

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import com.eta.ime.data.Prefs
import kotlin.math.abs

/**
 * 自绘键盘。几何量全部由 [Palette] 携带，支持三套外观方案：
 *
 * - wetype  小米/微信输入法风（默认）：14dp 圆角键帽、8dp 间距、半透明白键、极淡投影、回车填绿
 * - gboard  谷歌风：20dp 胶囊键帽、4dp 间距、零投影、回车填蓝
 * - classic 1.3.0 经典：4dp 直角风、无投影、深色键帽
 *
 * 顶部是小米风动作栏：8 个 44dp 的半透明白圆角方（squircle）按钮，等距排开，
 * 图标全部是 Canvas 路径手绘（本仓库没有对应图标资源），见 [drawBarIcon]。
 *
 * 布局顺序/宽度/隐藏可以叠加一层「自定义位置」覆盖，存于 `eta_ime` /
 * `layout_custom_v1`（见 [LayoutCustom]），编辑器是 [com.eta.ime.ui.KeyboardLayoutEditorActivity]。
 * 覆盖只改「怎么画、怎么排」，不改 [Key] 的类型与标签，所以上屏逻辑完全不感知它。
 */
class KeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var palette: Palette = Themes.COOL
        set(v) {
            field = v
            active = resolveActive(v)
            iconCache.clear()
            rebuildRects()
            invalidate()
        }

    /** 基础布局（[Layouts.letters] / [Layouts.symbols] ...）。赋值后会立刻套上自定义覆盖 */
    var rows: List<List<Key>> = emptyList()
        set(v) {
            field = v
            baseRows = v
            applyCustom()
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

    /** 键帽圆角，dp。用户在设置页调过就按用户的；还是旧的 6.5dp 默认值时按新默认 14dp 画 */
    var keyRadiusDp: Float = DEFAULT_RADIUS_DP
        set(v) {
            field = v
            invalidate()
        }

    /** 键帽投影高度，dp */
    var keyShadowDp: Float = 0.5f
        set(v) {
            field = v
            invalidate()
        }

    /**
     * 键名字号覆盖，单位 sp。<= 0 表示不覆盖，继续用当前外观方案的 Palette.textSizeSp。
     * 由 ImeService.syncKeyboard() 从 key_text_sp 注入；只影响键帽文字绘制，不碰键位几何。
     */
    var textSpOverride: Float = 0f
        set(v) {
            field = v
            invalidate()
        }

    /** 26 键下滑动作触发回调，参数是 Prefs.gestureDownAction 的值 */
    var onSwipeDown: ((String) -> Unit)? = null

    /**
     * 顶部动作栏点击回调。取值沿用旧的 7 个动作号，ImeService 不用改：
     * 0=ETA 1=AI 2=剪贴板 3=表情 4=常用语 5=设置 6=收起。
     * 8 个按钮里「中/英切换」与「发送」直接合成一次按键（走 [onKey]），其余映射到这里。
     */
    var onToolbarAction: ((Int) -> Unit)? = null

    // ---------------- 内部状态 ----------------

    /** 当前外观方案的真正调色板（wetype 跟随主题，gboard/classic 按方案固定） */
    private var active: Palette = Themes.COOL

    /** 当前方案 id：wetype / gboard / classic */
    private var styleName: String = Palette.STYLE_WETYPE

    /** 「动态取色」开关的镜像：真接系统强调色时才为 true，见 [Palette.withDynamicAccent] */
    private var dynamicOn: Boolean = false

    private var toolbarShow: Boolean = true

    /** 外部给的基础布局 */
    private var baseRows: List<List<Key>> = emptyList()

    /** 真正绘制的行：基础布局套上自定义覆盖之后的结果 */
    private var drawRows: List<List<Key>> = emptyList()

    /** 哪几行被自定义改过（改过的行不再做「字母行左右缩进半键」的处理） */
    private var rowCustom = BooleanArray(0)

    /** 解析好的自定义覆盖，null = 用默认布局 */
    private var custom: List<List<CustomKey>>? = null

    private val rects = ArrayList<ArrayList<RectF>>()
    private var pressedRow = -1
    private var pressedCol = -1
    private var popupText: String? = null
    private var downY = 0f
    private var swipeFired = false

    /** 本次按下的时刻（uptimeMillis），松手时用来算按下时长 */
    private var downAt = 0L

    /** 长按已由 longPress Handler 派发过（退格连删 / 符号键剪贴板 / 字符弹窗），松手时不再重复算长按 */
    private var longFired = false

    // 顶部动作栏的按压状态
    private var barPressed = -1
    private var barDownAt = 0L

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

    // 顶部动作栏图标画笔（24 单位坐标系，绘制时整体缩放）
    private val barIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val barFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val iconPath = Path()

    private var density = 1f

    /** 自定义布局变了就重读（编辑器保存后立刻生效，不必等键盘重开） */
    private var spRef: SharedPreferences? = null
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == LayoutCustom.KEY) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                reloadCustom()
            } else {
                post { reloadCustom() }
            }
        }
    }

    private val longPress = Runnable {
        val key = currentKey() ?: return@Runnable
        when (key.type) {
            KeyType.BACKSPACE -> {
                // 连删在这一层已经派发，松手时不再重复判成一次长按
                longFired = true
                onKey?.invoke(key, true)
                startRepeat()
            }
            KeyType.SYM -> {
                longFired = true
                onKey?.invoke(key, true)
            }
            KeyType.CHAR -> {
                if (key.popup != null) {
                    longFired = true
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
        isClickable = true
        // 外观方案与工具栏开关都落在 Prefs 里；这里自读一次，ImeService 不接线也能生效。
        // 读失败不影响键盘可用性，静默回落到默认值。
        runCatching {
            val p = Prefs(context.applicationContext)
            styleName = Palette.normalizeStyle(p.keyboardStyle)
            toolbarShow = p.kbToolbar
            dynamicOn = p.dynamicColor
            active = resolveActive(palette)
        }
        // 出文档图用：预览页可以带 --es kb_style gboard / --ez kb_toolbar false 临时覆盖外观，
        // 正常上屏路径不传 extra，仍然完全走 Prefs。
        runCatching {
            val it = (context as? android.app.Activity)?.intent ?: return@runCatching
            if (it.hasExtra("kb_style")) styleName = Palette.normalizeStyle(it.getStringExtra("kb_style"))
            if (it.hasExtra("kb_toolbar")) toolbarShow = it.getBooleanExtra("kb_toolbar", toolbarShow)
            active = resolveActive(palette)
        }
        // 自定义位置：任何解析失败都只是保持默认布局
        runCatching {
            spRef = LayoutCustom.prefs(context)
            custom = LayoutCustom.load(context)
            spRef?.registerOnSharedPreferenceChangeListener(prefsListener)
        }
    }

    fun dp(v: Float): Float = v * density

    // ---------------- 对外新增 API ----------------

    /** 立即按新方案重绘（数值全部来自 [Palette.forStyle]） */
    fun setKeyboardStyle(style: String) {
        val s = Palette.normalizeStyle(style)
        if (s != styleName) {
            styleName = s
            active = resolveActive(palette)
            iconCache.clear()
            rebuildRects()
        }
        invalidate()
    }

    /** 当前方案 id，便于设置页回显 */
    val keyboardStyle: String get() = styleName

    /** 顶部工具栏显示开关；切换会改变键区可用高度，所以重建键位矩形 */
    fun setToolbarVisible(v: Boolean) {
        if (toolbarShow == v) return
        toolbarShow = v
        if (!v) barPressed = -1
        rebuildRects()
        invalidate()
    }

    val toolbarVisible: Boolean get() = toolbarShow

    /** 重新读一次自定义布局（编辑器保存后由 SharedPreferences 监听触发，也可外部显式调用） */
    fun reloadCustomLayout() = reloadCustom()

    private fun reloadCustom() {
        custom = runCatching { LayoutCustom.load(context) }.getOrNull()
        applyCustom()
    }

    /** 把自定义覆盖套到基础布局上，然后重建矩形 */
    private fun applyCustom() {
        val applied = runCatching { LayoutCustom.applyTo(baseRows, custom) }.getOrNull()
        if (applied == null) {
            drawRows = baseRows
            rowCustom = BooleanArray(baseRows.size)
        } else {
            drawRows = applied.rows
            rowCustom = applied.customized
        }
        rebuildRects()
        invalidate()
    }

    /** 方案解析：wetype 保留用户选的主题色，其余两套颜色由方案自己定 */
    private fun resolveActive(base: Palette): Palette {
        val p = when (styleName) {
            Palette.STYLE_OPLUS, Palette.STYLE_GBOARD, Palette.STYLE_CLASSIC ->
                Palette.forStyle(styleName, base.dark)
            else -> if (base.dark) Palette.forStyle(Palette.STYLE_WETYPE, true) else base
        }
        // 「动态取色」原本只把值写进 Prefs 没人读，等于摆设；接上系统强调色之后才真的会变色
        return if (dynamicOn) Palette.withDynamicAccent(context, p) else p
    }

    /** 键帽圆角：wetype 跟随设置页里的 keyRadiusDp，另两套用方案固定值 */
    private fun effRadiusPx(): Float {
        val dpValue = if (styleName == Palette.STYLE_WETYPE) {
            // 6.5dp 是 1.5.0 的 wetype 旧默认值：没手动调过的一律升到新的 14dp，
            // 让默认外观和参考图一致；用户真选过别的值就尊重用户。
            if (abs(keyRadiusDp - LEGACY_RADIUS_DP) < 0.05f) DEFAULT_RADIUS_DP else keyRadiusDp
        } else {
            active.keyRadiusDp
        }
        return dp(dpValue)
    }

    /** 投影：wetype 跟随设置页，另两套用方案固定值 */
    private fun effShadowPx(): Float {
        val dpValue = if (styleName == Palette.STYLE_WETYPE) keyShadowDp else active.shadowDp
        return dp(dpValue)
    }

    /** 键帽文字字号：设置页的 key_text_sp 优先，否则用方案自带的 textSizeSp */
    private fun effTextSp(p: Palette): Float =
        if (textSpOverride > 0f) textSpOverride else p.textSizeSp

    private fun toolbarHeight(): Float = if (toolbarShow) dp(TOOLBAR_HEIGHT_DP) else 0f

    private fun currentKey(): Key? {
        if (pressedRow < 0 || pressedCol < 0) return null
        return drawRows.getOrNull(pressedRow)?.getOrNull(pressedCol)
    }

    private fun recomputeRects(result: ArrayList<ArrayList<RectF>>) {
        result.clear()
        if (drawRows.isEmpty()) return
        val h = height.toFloat().takeIf { it > 0 } ?: 0f
        val w = width.toFloat().takeIf { it > 0 } ?: 0f
        if (h <= 0f || w <= 0f) return
        val top = toolbarHeight()
        val body = (h - top).coerceAtLeast(dp(40f))
        val rowCount = drawRows.size
        val rowH = body / rowCount
        val gap = dp(active.keyGapDp)
        // 纵向间距取横向的一半：8dp 横向间距对应行间 8dp（上下各 4dp），
        // 旧实现上下各留一个 gap，四行下来吃掉 64dp，键帽被压得很扁。
        val vGap = gap * 0.5f
        val maxKeys = drawRows.maxOf { it.size }
        drawRows.forEachIndexed { ri, row ->
            val list = ArrayList<RectF>(row.size)
            result.add(list)
            if (row.isEmpty()) return@forEachIndexed
            val totalWeight = row.sumOf { it.weight.toDouble() }.toFloat()
            if (totalWeight <= 0f) return@forEachIndexed
            // 纯字母行（a-l）比满行少一个键时左右各缩进半个键宽，视觉重心对齐 QWERTY；
            // 自定义改过的行不再缩进，让剩下的键铺满整行
            val allChar = row.all { it.type == KeyType.CHAR }
            val customized = rowCustom.getOrNull(ri) == true
            val inset = if (allChar && !customized && row.size < maxKeys) {
                (w / maxKeys) * (maxKeys - row.size) / 2f
            } else 0f
            val avail = (w - inset * 2f).coerceAtLeast(dp(20f))
            val edge = gap * 0.5f
            val inner = gap * (row.size - 1).coerceAtLeast(0)
            val content = (avail - edge * 2f - inner).coerceAtLeast(dp(10f))
            var x = inset + edge
            row.forEach { key ->
                val kw = content * (key.weight / totalWeight)
                list.add(
                    RectF(
                        x,
                        top + ri * rowH + vGap,
                        x + kw,
                        top + (ri + 1) * rowH - vGap
                    )
                )
                x += kw + gap
            }
        }
    }

    private fun rebuildRects() {
        recomputeRects(rects)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildRects()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (rects.isEmpty()) rebuildRects()
        val p = active
        // 键盘底板做一层极轻的上下渐变，比一整片纯色更有「面」的感觉
        val end = if (p.dark) shade(p.bg, 1.10f) else shade(p.bg, 0.955f)
        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, height.toFloat(), p.bg, end, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        bgPaint.shader = null

        if (toolbarShow) drawToolbar(canvas, p)
        if (rects.isEmpty()) return

        val baseRadius = effRadiusPx()
        val shadowPx = effShadowPx()
        val strokeW = dp(0.5f)
        // 回车标签随 imeOptions 变，一次绘制只算一遍
        val enterLabel = enterActionLabel()

        for (ri in rects.indices) {
            val row = drawRows.getOrNull(ri) ?: continue
            val rowRects = rects[ri]
            for (ci in row.indices) {
                val key = row[ci]
                val r = rowRects.getOrNull(ci) ?: continue
                val isChar = key.type == KeyType.CHAR
                val pressed = ri == pressedRow && ci == pressedCol
                // 空格键允许单独一套圆角（gboard 是 26dp 的大胶囊）
                val krDp = if (key.type == KeyType.SPACE) p.spaceRadiusDp else 0f
                val kr = clampRadius(r, if (krDp > 0f) dp(krDp) else baseRadius)
                // 键帽底下的一层浅影：新版只有 0.5dp，够托起键帽又不显脏
                if (shadowPx > 0f) {
                    keyPaint.color = if (p.dark) 0x32000000 else 0x0D000000
                    canvas.drawRoundRect(
                        r.left, r.top + shadowPx, r.right, r.bottom + shadowPx,
                        kr, kr, keyPaint
                    )
                }
                val shiftOn = key.type == KeyType.SHIFT && shift
                val filled = key.type == KeyType.ENTER && p.enterFilled
                keyPaint.color = keyFill(p, key, pressed)
                canvas.drawRoundRect(r, kr, kr, keyPaint)
                if (Color.alpha(p.keyStroke) > 0) {
                    strokePaint.color = p.keyStroke
                    strokePaint.strokeWidth = strokeW
                    canvas.drawRoundRect(r, kr, kr, strokePaint)
                }

                val onFilled = filled || shiftOn
                when {
                    key.type == KeyType.ENTER -> drawKeyLabel(canvas, r, key, p, onFilled, enterLabel)
                    key.icon != 0 -> {
                        val tint = when {
                            onFilled -> p.onAccent
                            key.type == KeyType.AI -> p.accent
                            else -> p.text
                        }
                        val d = icon(key.icon, tint)
                        val size = dp(if (key.type == KeyType.SPACE) 18f else 21f).toInt()
                        val half = size / 2
                        d.setBounds(
                            (r.centerX() - half).toInt(), (r.centerY() - half).toInt(),
                            (r.centerX() + half).toInt(), (r.centerY() + half).toInt()
                        )
                        d.draw(canvas)
                    }
                    key.type == KeyType.SPACE -> drawMic(canvas, r, if (p.dark) p.textMuted else p.text)
                    key.type == KeyType.LANG -> drawLangStack(canvas, r, key, p, onFilled)
                    else -> drawKeyLabel(canvas, r, key, p, onFilled, enterLabel)
                }
                if (isChar) {
                    val hint = hints[key.label]
                    // 提示与键名相同（如 a→a、e→e）或过长时不再重复标，避免键面变脏
                    if (!hint.isNullOrEmpty() && !hint.equals(key.label, true) && hint.length <= 3) {
                        hintPaint.color = p.hint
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
            // 气泡按当前按下位置定位；rects / rows 在布局切换或尺寸变化时会重算，
            // 这里先做边界检查，越界就只是不画气泡，不能让 onDraw 抛 IndexOutOfBounds。
            if (pressedRow !in rects.indices) return@let
            val pressedRowRects = rects[pressedRow]
            if (pressedCol !in pressedRowRects.indices) return@let
            val r = pressedRowRects[pressedCol]
            val box = RectF(
                r.centerX() - dp(26f), r.top - dp(52f),
                r.centerX() + dp(26f), r.top - dp(8f)
            )
            keyPaint.color = p.accent
            val pr = clampRadius(box, baseRadius * 1.4f)
            canvas.drawRoundRect(box, pr, pr, keyPaint)
            textPaint.color = p.onAccent
            textPaint.textSize = dp(20f)
            textPaint.typeface = typeNormal
            canvas.drawText(t, box.centerX(), box.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)
        }
    }

    /** 键帽底色：wetype 浅色是「半透明白」，深色与另两套方案用方案自身的键帽色 */
    private fun keyFill(p: Palette, key: Key, pressed: Boolean): Int {
        val shiftOn = key.type == KeyType.SHIFT && shift
        val filled = key.type == KeyType.ENTER && p.enterFilled
        if (pressed) return p.keyPressed
        if (filled || shiftOn) return p.accent
        val translucentWhite = styleName == Palette.STYLE_WETYPE && !p.dark
        return when {
            key.type == KeyType.CHAR || key.type == KeyType.SPACE ->
                if (translucentWhite) 0xE9FFFFFF.toInt() else p.key
            else ->
                if (translucentWhite) 0xD9FFFFFF.toInt() else p.keyFunc
        }
    }

    /**
     * 普通键帽文字。字母统一大写显示（中文态静止也是大写），实际输入仍走小写；
     * 功能键（123 / 中英 / 发送…）字号小一档，长标签再缩，保证放得下。
     */
    private fun drawKeyLabel(canvas: Canvas, r: RectF, key: Key, p: Palette, onFilled: Boolean, enterLabel: String) {
        val isFn = key.type != KeyType.CHAR
        val label = when {
            key.type == KeyType.ENTER -> enterLabel
            key.type == KeyType.CHAR -> key.label.uppercase()
            else -> key.label
        }
        if (label.isEmpty()) return
        textPaint.color = when {
            onFilled -> p.onAccent
            key.type == KeyType.AI -> p.accent
            else -> p.text
        }
        textPaint.typeface = if (key.type == KeyType.CHAR) typeMedium else typeNormal
        var sp = effTextSp(p) * (if (isFn) FN_TEXT_SCALE else 1f)
        if (label.length > 2) sp *= 0.72f
        textPaint.textSize = dp(sp)
        val maxW = r.width() - dp(8f)
        while (textPaint.measureText(label) > maxW && sp > 9f) {
            sp -= 0.5f
            textPaint.textSize = dp(sp)
        }
        val by = r.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(label, r.centerX(), by, textPaint)
    }

    /** 中/英：上下两字叠排，比横排的「中/英」在窄键上更好认 */
    private fun drawLangStack(canvas: Canvas, r: RectF, key: Key, p: Palette, onFilled: Boolean) {
        val parts = key.label.split("/").map { it.trim() }.filter { it.isNotEmpty() }.take(2)
        if (parts.isEmpty()) return
        textPaint.color = if (onFilled) p.onAccent else p.text
        textPaint.typeface = typeNormal
        var sp = effTextSp(p) * 0.5f
        textPaint.textSize = dp(sp)
        val maxW = r.width() - dp(6f)
        while (parts.any { textPaint.measureText(it) > maxW } && sp > 7f) {
            sp -= 0.5f
            textPaint.textSize = dp(sp)
        }
        val lineH = textPaint.descent() - textPaint.ascent()
        val gap = dp(1f)
        val total = lineH * parts.size + gap * (parts.size - 1)
        var top = r.centerY() - total / 2f
        for (t in parts) {
            canvas.drawText(t, r.centerX(), top - textPaint.ascent(), textPaint)
            top += lineH + gap
        }
    }

    /** 空格中央的麦克风图标（本仓库没有语音引擎，这里只做参考图上的样子，行为仍是原来的空格） */
    private fun drawMic(canvas: Canvas, r: RectF, color: Int) {
        val box = minOf(dp(20f), r.height() * 0.62f, r.width() * 0.5f)
        if (box <= 0f) return
        val s = box / 24f
        canvas.save()
        canvas.translate(r.centerX() - box / 2f, r.centerY() - box / 2f)
        canvas.scale(s, s)
        barIconPaint.color = color
        barIconPaint.strokeWidth = dp(1.7f) / s
        iconPath.reset()
        iconPath.addRoundRect(RectF(8.8f, 2.6f, 15.2f, 14.0f), 3.2f, 3.2f, Path.Direction.CW)
        canvas.drawPath(iconPath, barIconPaint)
        iconPath.reset()
        iconPath.moveTo(5.4f, 11.2f)
        iconPath.quadTo(5.4f, 17.4f, 12f, 17.4f)
        iconPath.quadTo(18.6f, 17.4f, 18.6f, 11.2f)
        iconPath.moveTo(12f, 17.4f)
        iconPath.lineTo(12f, 21.2f)
        iconPath.moveTo(8.6f, 21.4f)
        iconPath.lineTo(15.4f, 21.4f)
        canvas.drawPath(iconPath, barIconPaint)
        canvas.restore()
    }

    /**
     * 回车文字标签：由 InputConnection 的 imeOptions 决定。
     * ImeService 就是 InputMethodService 本身，直接取 currentInputEditorInfo；
     * 预览页（普通 Activity）取不到时回落到「发送」。
     */
    private fun enterActionLabel(): String {
        val info = runCatching {
            (context as? android.inputmethodservice.InputMethodService)?.currentInputEditorInfo
        }.getOrNull() ?: return ENTER_FALLBACK
        val opts = info.imeOptions
        if (opts and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return "换行"
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        if (cls == InputType.TYPE_CLASS_TEXT &&
            (info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        ) return "换行"
        return when (opts and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_GO -> "搜索"
            EditorInfo.IME_ACTION_SEND -> "发送"
            EditorInfo.IME_ACTION_DONE -> "完成"
            EditorInfo.IME_ACTION_NEXT -> "下一项"
            EditorInfo.IME_ACTION_NONE -> "换行"
            else -> ENTER_FALLBACK
        }
    }

    // ---------------- 顶部动作栏 ----------------

    /** 8 个按钮等距排开；窄屏放不下 44dp 时按可用槽宽等比缩小 */
    private fun barButtonRect(i: Int): RectF {
        val w = width.toFloat()
        val pad = dp(BAR_PAD_DP)
        val slot = ((w - pad * 2f) / BAR_COUNT).coerceAtLeast(dp(18f))
        val btn = minOf(dp(BAR_BTN_DP), slot - dp(BAR_GAP_DP)).coerceAtLeast(dp(18f))
        val bh = minOf(dp(BAR_BTN_DP), dp(TOOLBAR_HEIGHT_DP) - dp(8f)).coerceAtLeast(dp(18f))
        val left = pad + i * slot + (slot - btn) / 2f
        val top = (dp(TOOLBAR_HEIGHT_DP) - bh) / 2f
        return RectF(left, top, left + btn, top + bh)
    }

    private fun drawToolbar(canvas: Canvas, p: Palette) {
        val h = dp(TOOLBAR_HEIGHT_DP)
        keyPaint.color = p.toolbarBg ?: p.bg
        canvas.drawRect(0f, 0f, width.toFloat(), h, keyPaint)
        // 与键区之间一条 0.5dp 发丝线，避免工具栏和键帽糊成一片
        if (Color.alpha(p.keyStroke) > 0) {
            strokePaint.color = p.keyStroke
            strokePaint.strokeWidth = dp(0.5f)
            canvas.drawLine(0f, h - dp(0.25f), width.toFloat(), h - dp(0.25f), strokePaint)
        }
        for (i in 0 until BAR_COUNT) {
            val r = barButtonRect(i)
            if (r.right < 0f || r.left > width.toFloat()) continue
            val rr = clampRadius(r, dp(BAR_RADIUS_DP))
            keyPaint.color = when {
                barPressed == i -> p.keyPressed
                p.dark -> 0x1FFFFFFF
                else -> 0xE8FFFFFF.toInt()
            }
            canvas.drawRoundRect(r, rr, rr, keyPaint)
            val size = minOf(dp(22f), r.width() * 0.56f)
            drawBarIcon(canvas, i, r.centerX(), r.centerY(), size, if (i == 0) p.accent else p.text)
        }
    }

    /**
     * 手绘动作栏图标。除 0 号（品牌字）走 drawText 外，其余都画在 24×24 单位坐标系里，
     * 再整体缩放到 sizePx，线宽按缩放反算，保证屏幕上一律 1.7dp。
     */
    private fun drawBarIcon(canvas: Canvas, index: Int, cx: Float, cy: Float, sizePx: Float, color: Int) {
        if (sizePx <= 0f) return
        if (index == 0) {
            // 品牌徽标：圆角方底 + 四角星（和面板里「✦ Eta」同一套记号），不再画 "MI" 字样
            val s = sizePx * 1.05f
            val rr = s * 0.26f
            barFillPaint.color = color
            canvas.drawRoundRect(RectF(cx - s / 2f, cy - s / 2f, cx + s / 2f, cy + s / 2f), rr, rr, barFillPaint)
            val q = sizePx * 0.35f
            val t = q * 0.30f
            iconPath.reset()
            iconPath.moveTo(cx, cy - q)
            iconPath.lineTo(cx + t, cy - t)
            iconPath.lineTo(cx + q, cy)
            iconPath.lineTo(cx + t, cy + t)
            iconPath.lineTo(cx, cy + q)
            iconPath.lineTo(cx - t, cy + t)
            iconPath.lineTo(cx - q, cy)
            iconPath.lineTo(cx - t, cy - t)
            iconPath.close()
            barFillPaint.color = 0xFFFFFFFF.toInt()
            canvas.drawPath(iconPath, barFillPaint)
            return
        }
        val s = sizePx / 24f
        canvas.save()
        canvas.translate(cx - sizePx / 2f, cy - sizePx / 2f)
        canvas.scale(s, s)
        barIconPaint.color = color
        barIconPaint.strokeWidth = dp(1.7f) / s
        barFillPaint.color = color
        iconPath.reset()
        when (index) {
            1 -> {
                // 九宫格：圆角外框 + 9 个点
                iconPath.addRoundRect(RectF(2.8f, 2.8f, 21.2f, 21.2f), 4.6f, 4.6f, Path.Direction.CW)
                canvas.drawPath(iconPath, barIconPaint)
                for (r in 0 until 3) for (c in 0 until 3) {
                    canvas.drawCircle(7.4f + c * 4.6f, 7.4f + r * 4.6f, 1.05f, barFillPaint)
                }
            }
            2 -> {
                // 表情：圆脸 + 两点 + 弧线
                iconPath.addCircle(12f, 12f, 9.2f, Path.Direction.CW)
                canvas.drawPath(iconPath, barIconPaint)
                canvas.drawCircle(8.9f, 9.9f, 1.05f, barFillPaint)
                canvas.drawCircle(15.1f, 9.9f, 1.05f, barFillPaint)
                iconPath.reset()
                iconPath.moveTo(7.9f, 14.0f)
                iconPath.quadTo(12f, 18.6f, 16.1f, 14.0f)
                canvas.drawPath(iconPath, barIconPaint)
            }
            3 -> {
                // 提示词（原「手写」笔形已废弃：本机没有手写引擎，图标画成笔却弹提示词面板，
                // 用户点下去只会觉得"点了笔怎么出来一堆文字"。改成文档 + 三条文本行，
                // 和它实际打开的「提示词库」对得上。
                iconPath.addRoundRect(RectF(4.0f, 2.8f, 20.0f, 21.2f), 3.0f, 3.0f, Path.Direction.CW)
                canvas.drawPath(iconPath, barIconPaint)
                iconPath.reset()
                iconPath.moveTo(7.6f, 8.4f)
                iconPath.lineTo(16.4f, 8.4f)
                iconPath.moveTo(7.6f, 12.4f)
                iconPath.lineTo(16.4f, 12.4f)
                iconPath.moveTo(7.6f, 16.4f)
                iconPath.lineTo(13.0f, 16.4f)
                canvas.drawPath(iconPath, barIconPaint)
            }
            4 -> {
                // 立方体：六边形 + 三条棱
                iconPath.moveTo(12f, 2.6f)
                iconPath.lineTo(20.2f, 7.3f)
                iconPath.lineTo(20.2f, 16.7f)
                iconPath.lineTo(12f, 21.4f)
                iconPath.lineTo(3.8f, 16.7f)
                iconPath.lineTo(3.8f, 7.3f)
                iconPath.close()
                canvas.drawPath(iconPath, barIconPaint)
                iconPath.reset()
                iconPath.moveTo(12f, 12f)
                iconPath.lineTo(12f, 2.6f)
                iconPath.moveTo(12f, 12f)
                iconPath.lineTo(3.8f, 16.7f)
                iconPath.moveTo(12f, 12f)
                iconPath.lineTo(20.2f, 16.7f)
                canvas.drawPath(iconPath, barIconPaint)
            }
            5 -> {
                // 叠层：两张错开的圆角卡（剪贴板 / 常用语）
                iconPath.addRoundRect(RectF(3.0f, 3.4f, 15.4f, 16.2f), 3.2f, 3.2f, Path.Direction.CW)
                canvas.drawPath(iconPath, barIconPaint)
                iconPath.reset()
                iconPath.addRoundRect(RectF(8.6f, 7.8f, 21.0f, 20.6f), 3.2f, 3.2f, Path.Direction.CW)
                canvas.drawPath(iconPath, barIconPaint)
            }
            6 -> {
                // 纸飞机（发送）
                iconPath.moveTo(2.8f, 10.8f)
                iconPath.lineTo(21.2f, 2.8f)
                iconPath.lineTo(14.6f, 21.2f)
                iconPath.lineTo(11.2f, 13.4f)
                iconPath.close()
                canvas.drawPath(iconPath, barIconPaint)
                iconPath.reset()
                iconPath.moveTo(11.2f, 13.4f)
                iconPath.lineTo(21.2f, 2.8f)
                canvas.drawPath(iconPath, barIconPaint)
            }
            7 -> {
                // 收起键盘：向下箭头
                iconPath.moveTo(12f, 4.0f)
                iconPath.lineTo(12f, 15.2f)
                iconPath.moveTo(6.6f, 10.0f)
                iconPath.lineTo(12f, 15.6f)
                iconPath.lineTo(17.4f, 10.0f)
                canvas.drawPath(iconPath, barIconPaint)
            }
        }
        canvas.restore()
    }

    private fun barHit(x: Float, y: Float): Int {
        if (!toolbarShow || y < 0f || y > toolbarHeight()) return -1
        val slop = dp(2f)
        for (i in 0 until BAR_COUNT) {
            val r = barButtonRect(i)
            if (x >= r.left - slop && x <= r.right + slop &&
                y >= r.top - slop && y <= r.bottom + slop
            ) return i
        }
        return -1
    }

    /**
     * 8 个按钮的去向：
     * 0 Eta 徽标 → AI 面板；1 九宫格 → 中/英切换；2 表情 → 表情面板；3 文档 → 提示词库；
     * 4 立方体 → 设置；5 叠层 → 剪贴板（长按常用语）；6 纸飞机 → 发送；7 向下 → 收起键盘。
     */
    private fun fireBar(index: Int, long: Boolean) {
        when (index) {
            0 -> onToolbarAction?.invoke(0)
            1 -> onKey?.invoke(Key(type = KeyType.LANG, label = "中/英"), false)
            2 -> onToolbarAction?.invoke(3)
            3 -> onToolbarAction?.invoke(1)
            4 -> onToolbarAction?.invoke(7)
            5 -> onToolbarAction?.invoke(if (long) 4 else 2)
            6 -> onKey?.invoke(Key(type = KeyType.ENTER, label = enterActionLabel()), false)
            7 -> onToolbarAction?.invoke(6)
        }
    }

    // ---------------- 其它绘制辅助 ----------------

    /** 圆角不能超过键帽短边的一半，否则 Skia 会画成半圆，胶囊方案会失真 */
    private fun clampRadius(r: RectF, wanted: Float): Float {
        val half = minOf(r.width(), r.height()) / 2f
        if (half <= 0f) return 0f
        return wanted.coerceIn(0f, half)
    }

    /** 把颜色按比例调亮/调暗（<1 变暗，>1 变亮），用来做底板渐变 */
    private fun shade(color: Int, factor: Float): Int {
        fun ch(v: Int): Int = ((v * factor).toInt()).coerceIn(0, 255)
        return Color.argb(
            Color.alpha(color),
            ch(Color.red(color)),
            ch(Color.green(color)),
            ch(Color.blue(color)),
        )
    }

    private fun icon(res: Int, tint: Int): Drawable {
        val cached = iconCache[res]
        if (cached != null) {
            cached.setTint(tint)
            return cached
        }
        // 资源缺失（被裁掉 / 换主题后 id 失效）不能让 onDraw 直接 NPE：
        // 拿不到就给一个透明空 Drawable，调用方照常 setBounds + draw，画面只是少一个图标。
        val d = try {
            context.getDrawable(res)?.mutate()
        } catch (_: Exception) {
            null
        }
        if (d == null) {
            return ColorDrawable(Color.TRANSPARENT)
        }
        iconCache[res] = d
        d.setTint(tint)
        return d
    }

    /** 26 键下滑动作，取值同 Prefs.gestureDownAction：none/copy/paste/select_all/undo/emoji/lang */
    var gestureDownAction: String = "none"

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // 动作栏优先接管触控
        if (toolbarShow && event.y <= toolbarHeight() + dp(1f)) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    barDownAt = SystemClock.uptimeMillis()
                    barPressed = barHit(event.x, event.y)
                    if (barPressed >= 0) onFeedback?.invoke(null)
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    val hit = barHit(event.x, event.y)
                    if (hit != barPressed) {
                        barPressed = hit
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val hit = barPressed
                    barPressed = -1
                    invalidate()
                    if (hit >= 0) {
                        fireBar(hit, SystemClock.uptimeMillis() - barDownAt >= LONG_PRESS_MS)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    barPressed = -1
                    invalidate()
                }
            }
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = hitTest(event.x, event.y) ?: return true
                pressedRow = hit.first
                pressedCol = hit.second
                popupText = null
                downY = event.y
                swipeFired = false
                downAt = SystemClock.uptimeMillis()
                longFired = false
                onFeedback?.invoke(currentKey())
                invalidate()
                handler.postDelayed(longPress, LONG_PRESS_MS)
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
                    handler.postDelayed(longPress, LONG_PRESS_MS)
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

    /**
     * 松手时判定这一次按下算不算长按：按下超过 LONG_PRESS_MS 就算。
     * 已经被 longPress Handler 派发过的键（退格连删 / 符号键 / 带弹窗字符）返回 false，
     * 免得同一次长按在松手时再触发一遍。
     */
    private fun longPressed(): Boolean =
        !longFired && SystemClock.uptimeMillis() - downAt >= LONG_PRESS_MS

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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        runCatching {
            spRef?.registerOnSharedPreferenceChangeListener(prefsListener)
        }
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null)
        runCatching {
            spRef?.unregisterOnSharedPreferenceChangeListener(prefsListener)
        }
        super.onDetachedFromWindow()
    }

    companion object {
        /** 动作栏：高度、按钮边长、按钮间距、左右内边距、圆角、按钮数量 */
        private const val TOOLBAR_HEIGHT_DP = 46f
        private const val BAR_BTN_DP = 36f
        private const val BAR_GAP_DP = 4f
        private const val BAR_PAD_DP = 6f
        private const val BAR_RADIUS_DP = 9f
        private const val BAR_COUNT = 8

        /** 长按判定阈值（毫秒），与 longPress Handler 的派发延迟共用同一个值 */
        private const val LONG_PRESS_MS = 380L

        /** 功能键（123 / 中英 / 发送）字号相对字母键的比例 */
        private const val FN_TEXT_SCALE = 0.78f

        /** 新的默认键帽圆角，和 1.5.0 的旧默认值（6.5dp）区分开；4dp 对齐参考图的小圆角 */
        private const val DEFAULT_RADIUS_DP = 4f
        private const val LEGACY_RADIUS_DP = 6.5f

        /** 取不到 imeOptions 时的回车文字 */
        private const val ENTER_FALLBACK = "发送"
    }
}
