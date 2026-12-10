package com.eta.ime.ui

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.eta.ime.data.Prefs
import com.eta.ime.keyboard.CustomKey
import com.eta.ime.keyboard.LayoutCustom
import com.eta.ime.keyboard.Layouts
import com.eta.ime.keyboard.Palette
import com.eta.ime.keyboard.Themes
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 键盘布局编辑器（自定义位置）。
 *
 * 交互：
 * - 长按一个键块 → 选中（高亮）；再长按同一个键 → 取消选中
 * - 选中后点另一个键 → 两者交换位置（可跨行）
 * - 每行右侧「＋ / －」→ 把本行选中的键加宽 / 变窄（0.6×–2.0×）
 * - 底部「隐藏选中键 / 显示选中键」「恢复默认」
 *
 * 所有改动都立刻写进 `eta_ime` / `layout_custom_v1` 并 `apply()`，
 * 上屏的 [com.eta.ime.keyboard.KeyboardView] 监听了同一个 SharedPreferences，
 * 键盘正在显示时会跟着重排，不用重开键盘。
 *
 * 纯原生 View：键块是自绘的 [KeyChip]，行用普通 LinearLayout + weight 排，
 * 不用 RecyclerView。
 */
class KeyboardLayoutEditorActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var pal: Palette
    private var density = 1f

    /** 当前编辑中的布局：4 行，每行若干 [CustomKey]，顺序就是上屏顺序 */
    private val model = ArrayList<MutableList<CustomKey>>()

    /** 基础布局里每个键的权重，用来让编辑器里的键块宽窄和键盘上一致（空格看着就宽） */
    private var baseWeight: Map<String, Float> = emptyMap()

    private var selRow = -1
    private var selCol = -1

    private lateinit var rowsHost: LinearLayout
    private lateinit var hintView: TextView
    private lateinit var hideBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        density = resources.displayMetrics.density
        val dark = when (prefs.darkMode) {
            "dark" -> true
            "light" -> false
            else -> (resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        Tokens.set(dark)
        pal = Themes.byId(prefs.theme)
        baseWeight = Layouts.letters.flatten().associate { LayoutCustom.idOf(it) to it.weight }
        loadModel()
        setContentView(buildRoot())
        render()
    }

    // ---------------- 模型 ----------------

    /** 默认布局转成可编辑模型：一行一行、一个键一个键，宽度系数统一 1.0 */
    private fun defaultModel(): ArrayList<MutableList<CustomKey>> {
        val out = ArrayList<MutableList<CustomKey>>(Layouts.letters.size)
        for (row in Layouts.letters) {
            val r = ArrayList<CustomKey>(row.size)
            for (k in row) r.add(CustomKey(LayoutCustom.idOf(k), 1f, false))
            out.add(r)
        }
        return out
    }

    private fun loadModel() {
        model.clear()
        val def = defaultModel()
        val saved = runCatching { LayoutCustom.load(this) }.getOrNull()
        // 存档必须和默认布局「同一套键」才认：多一个少一个都当脏数据丢掉，回落默认
        val usable = saved != null && saved.size == def.size &&
            saved.flatten().map { it.k }.sorted() == def.flatten().map { it.k }.sorted()
        if (usable) {
            for (row in saved!!) model.add(ArrayList(row))
        } else {
            model.addAll(def)
        }
    }

    // ---------------- 界面 ----------------

    private fun dp(v: Float): Int = (v * density).roundToInt()

    private fun buildRoot(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Tokens.bg)
        }
        window.statusBarColor = Tokens.bg
        window.navigationBarColor = Tokens.bg

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(14f), dp(14f), dp(4f))
        }
        header.addView(TextView(this).apply {
            text = "‹"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            setTextColor(Tokens.ink)
            setPadding(dp(8f), 0, dp(12f), 0)
            setOnClickListener { finish() }
        })
        header.addView(TextView(this).apply {
            text = "键盘布局编辑"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setTextColor(Tokens.ink)
            setTypeface(Typeface.DEFAULT_BOLD)
        })
        root.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        hintView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Tokens.muted)
            setLineSpacing(dp(3f).toFloat(), 1f)
            setPadding(dp(16f), dp(2f), dp(16f), dp(8f))
        }
        root.addView(hintView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        rowsHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), dp(4f), dp(10f), dp(10f))
        }
        val scroll = ScrollView(this).apply { isFillViewport = true }
        scroll.addView(rowsHost, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(6f), dp(12f), dp(16f))
        }
        hideBtn = actionButton("隐藏选中键") { toggleHidden() }
        bottom.addView(hideBtn, LinearLayout.LayoutParams(0, dp(46f), 1f).also { it.marginEnd = dp(8f) })
        bottom.addView(actionButton("恢复默认") { resetAll() }, LinearLayout.LayoutParams(0, dp(46f), 1f))
        root.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return root
    }

    private fun actionButton(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        setText(text)
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(Tokens.ink)
        background = GradientDrawable().apply {
            cornerRadius = dp(12f).toFloat()
            setColor(Tokens.card)
            setStroke(dp(1f), Tokens.hair)
        }
        isClickable = true
        setOnClickListener { onClick() }
    }

    /** 每行右侧的竖排「＋ / －」小按钮，作用对象是本行选中的键 */
    private fun widthCluster(row: Int): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        box.addView(widthButton("＋ 宽", row, 0.1f), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(21f)).also {
            it.bottomMargin = dp(3f)
        })
        box.addView(widthButton("－ 宽", row, -0.1f), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(21f)))
        return box
    }

    private fun widthButton(text: String, row: Int, delta: Float): TextView = TextView(this).apply {
        setText(text)
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
        setTextColor(Tokens.accent)
        background = GradientDrawable().apply {
            cornerRadius = dp(6f).toFloat()
            setColor(Tokens.accentSoft)
        }
        isClickable = true
        setOnClickListener { adjustWidth(row, delta) }
    }

    // ---------------- 渲染 ----------------

    private fun render() {
        rowsHost.removeAllViews()
        for (ri in model.indices) {
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5f), 0, dp(5f))
            }
            val keysBox = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            model[ri].forEachIndexed { ci, ck ->
                val chip = KeyChip(this, pal, density).apply {
                    label = chipLabel(ck.k)
                    compact = ck.k.length == 1
                    picked = selRow == ri && selCol == ci
                    hiddenKey = ck.hidden
                    onTap = { onChipTap(ri, ci) }
                    onHold = { onChipHold(ri, ci) }
                }
                val lp = LinearLayout.LayoutParams(0, dp(46f))
                lp.weight = ((baseWeight[ck.k] ?: 1f) * ck.w).coerceAtLeast(0.1f)
                lp.marginEnd = dp(3f)
                keysBox.addView(chip, lp)
            }
            wrap.addView(keysBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            wrap.addView(widthCluster(ri), LinearLayout.LayoutParams(dp(34f), ViewGroup.LayoutParams.WRAP_CONTENT))
            rowsHost.addView(wrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        updateChrome()
    }

    private fun updateChrome() {
        val sel = selectedKey()
        hintView.text = if (sel == null) {
            "长按一个键块选中，再点另一个键交换位置；选中后用右侧「＋ 宽 / － 宽」调宽度（0.6×–2.0×），" +
                "键盘上会立刻按新宽度铺满整行。"
        } else {
            "已选中「${chipLabel(sel.k)}」（第 ${selRow + 1} 行）｜宽度 " +
                String.format(Locale.US, "%.2f", sel.w) + "×" + if (sel.hidden) "｜已隐藏" else ""
        }
        hideBtn.text = if (sel != null && sel.hidden) "显示选中键" else "隐藏选中键"
        hideBtn.alpha = if (sel == null) 0.45f else 1f
    }

    // ---------------- 交互 ----------------

    private fun onChipHold(row: Int, col: Int) {
        if (selRow == row && selCol == col) {
            selRow = -1
            selCol = -1
        } else {
            selRow = row
            selCol = col
        }
        render()
    }

    private fun onChipTap(row: Int, col: Int) {
        if (selRow < 0) {
            flash("先长按一个键选中，再点另一个键交换")
            return
        }
        if (selRow == row && selCol == col) {
            selRow = -1
            selCol = -1
            render()
            return
        }
        swap(selRow, selCol, row, col)
        selRow = row
        selCol = col
        persist()
    }

    private fun swap(r1: Int, c1: Int, r2: Int, c2: Int) {
        val rowA = model.getOrNull(r1) ?: return
        val rowB = model.getOrNull(r2) ?: return
        val a = rowA.getOrNull(c1) ?: return
        val b = rowB.getOrNull(c2) ?: return
        rowA[c1] = b
        rowB[c2] = a
    }

    private fun adjustWidth(row: Int, delta: Float) {
        if (selRow < 0) {
            flash("先长按一个键选中")
            return
        }
        if (selRow != row) {
            flash("宽度按钮只作用于本行选中的键")
            return
        }
        val ck = model[row].getOrNull(selCol) ?: return
        val w = (((ck.w + delta) * 100f).roundToInt() / 100f)
            .coerceIn(LayoutCustom.MIN_W, LayoutCustom.MAX_W)
        if (w == ck.w) {
            flash(if (delta > 0) "已经到 2.0× 上限" else "已经到 0.6× 下限")
            return
        }
        model[row][selCol] = ck.copy(w = w)
        persist()
    }

    private fun toggleHidden() {
        val sel = selectedKey()
        if (sel == null) {
            flash("先长按一个键选中")
            return
        }
        if (!sel.hidden) {
            // 一行不能被隐藏光，否则上屏会出现一条空白行
            val visible = model[selRow].count { !it.hidden }
            if (visible <= 1) {
                flash("这一行至少要留一个键")
                return
            }
        }
        model[selRow][selCol] = sel.copy(hidden = !sel.hidden)
        persist()
    }

    private fun resetAll() {
        LayoutCustom.clear(this)
        model.clear()
        model.addAll(defaultModel())
        selRow = -1
        selCol = -1
        render()
        flash("已恢复默认布局")
    }

    /** 任何改动都立刻落盘；KeyboardView 监听同一个 SharedPreferences，键盘会跟着重排 */
    private fun persist() {
        runCatching { LayoutCustom.save(this, model) }
        render()
    }

    private fun selectedKey(): CustomKey? =
        if (selRow < 0 || selCol < 0) null else model.getOrNull(selRow)?.getOrNull(selCol)

    private fun flash(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    /** 键块上的短标签：字母显示大写本身，功能键用中文/符号，和键盘上看到的一致 */
    private fun chipLabel(id: String): String = when (id) {
        "SHIFT" -> "⇧"
        "BACKSPACE" -> "⌫"
        "SPACE" -> "空格"
        "LANG" -> "中/英"
        "ENTER" -> "发送"
        "SYM" -> "123"
        "ABC" -> "ABC"
        "EMOJI" -> "表情"
        "AI" -> "AI"
        "CLIP" -> "剪贴板"
        "SETTINGS" -> "设置"
        else -> id
    }
}

/**
 * 自绘小键块。画一个 12dp 圆角的方块 + 居中标签：
 * 选中时描主色边、底色泛主色；被隐藏的键压暗并划一道斜线。
 * 长按/点击都只回调，业务逻辑留在 Activity 里。
 */
private class KeyChip(
    ctx: Context,
    private val pal: Palette,
    private val density: Float,
) : View(ctx) {

    var label: String = ""
        set(v) {
            field = v
            invalidate()
        }

    /** 单字符（字母/数字）用大一号的字，功能键用小字 */
    var compact: Boolean = false

    /** 选中态（不用 View 自带的 selected，避免和 isSelected 的 setter 撞签名） */
    var picked: Boolean = false
        set(v) {
            field = v
            invalidate()
        }

    var hiddenKey: Boolean = false
        set(v) {
            field = v
            invalidate()
        }

    var onTap: (() -> Unit)? = null
    var onHold: (() -> Unit)? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val rect = RectF()

    private fun dp(v: Float): Float = v * density

    init {
        isClickable = true
        isLongClickable = true
        setOnClickListener { onTap?.invoke() }
        setOnLongClickListener {
            onHold?.invoke()
            true
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val pad = dp(0.6f)
        rect.set(pad, pad, width - pad, height - pad)
        val r = minOf(dp(12f), rect.height() / 2f)

        fill.color = when {
            picked -> blend(pal.accent, if (pal.dark) 0.34f else 0.18f)
            hiddenKey -> if (pal.dark) 0xFF1B1E24.toInt() else 0xFFE7EAEE.toInt()
            else -> if (pal.dark) pal.key else 0xFFFFFFFF.toInt()
        }
        canvas.drawRoundRect(rect, r, r, fill)

        when {
            picked -> {
                stroke.color = pal.accent
                stroke.strokeWidth = dp(1.6f)
                canvas.drawRoundRect(rect, r, r, stroke)
            }
            hiddenKey -> {
                stroke.color = if (pal.dark) 0x33FF8A80 else 0x33D93025
                stroke.strokeWidth = dp(1.2f)
                canvas.drawRoundRect(rect, r, r, stroke)
            }
        }

        txt.color = when {
            picked -> pal.accent
            hiddenKey -> pal.textMuted
            else -> pal.text
        }
        var sp = if (compact) 11f else 8.5f
        txt.textSize = dp(sp)
        val maxW = width - dp(6f)
        while (txt.measureText(label) > maxW && sp > 6f) {
            sp -= 0.5f
            txt.textSize = dp(sp)
        }
        val by = height / 2f - (txt.descent() + txt.ascent()) / 2f
        canvas.drawText(label, width / 2f, by, txt)

        if (hiddenKey) {
            // 隐藏键划一道斜线，和「可用但偏窄」区分开
            stroke.color = if (pal.dark) 0x66FF8A80 else 0x66D93025
            stroke.strokeWidth = dp(1.4f)
            canvas.drawLine(rect.left + dp(3f), rect.bottom - dp(3f), rect.right - dp(3f), rect.top + dp(3f), stroke)
        }
    }

    private fun blend(color: Int, alpha: Float): Int = Color.argb(
        (255 * alpha).roundToInt().coerceIn(0, 255),
        Color.red(color), Color.green(color), Color.blue(color)
    )
}
