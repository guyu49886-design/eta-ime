package com.eta.ime.ui.panels

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.eta.ime.keyboard.Palette

/**
 * 功能面板（独立空间）。
 *
 * 对应小布输入法顶栏那颗「键盘选择 / 工具箱」按钮点开的整块面板，
 * 也是微信输入法图里那种「点图标 → 弹一整块独立宫格」的交互：
 * 表情、剪贴板、常用语、AI、布局、外观、Root、设置各占一格，
 * 每格 84dp 高、4 列、水波纹反馈，不再散落在候选栏上。
 */
class ToolPanel(
    private val ctx: Context,
    private val palette: Palette,
    private val onAction: (String) -> Unit,
    private val onClose: () -> Unit,
) {

    private val ui = PanelScaffold(ctx, palette, "功能", onClose)
    val view: View get() = ui.root

    private val entries = listOf(
        Entry("emoji", "\uD83D\uDE0A", "表情"),
        Entry("clip", "\uD83D\uDCCB", "剪贴板"),
        Entry("phrase", "\uD83D\uDCAC", "常用语"),
        Entry("ai", "\u2728", "交给 Eta"),
        Entry("layout", "\u25A6", "键盘布局"),
        Entry("look", "\uD83C\uDFA8", "外观"),
        Entry("root", "\uD83D\uDD27", "Root 工具"),
        Entry("settings", "\u2699", "设置"),
    )

    init {
        build()
    }

    fun show() = Unit

    private fun build() {
        ui.clearList()
        ui.setStatus("")
        val grid = GridLayout(ctx).apply {
            columnCount = 4
            rowCount = (entries.size + 3) / 4
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        entries.forEach { e -> grid.addView(cell(e)) }
        ui.add(grid)

        ui.addFootButton("关闭", palette.textMuted) { onClose() }
    }

    private fun cell(e: Entry): View {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = clickable(
                if (palette.dark) 0xFF333436.toInt() else 0xFFFFFFFF.toInt(),
                ctx.px(14f).toFloat(),
                ui.rippleColor()
            )
            isClickable = true
            setOnClickListener { onAction(e.id) }
        }
        val lp = GridLayout.LayoutParams()
        lp.width = 0
        lp.height = ctx.px(84f)
        lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
        lp.setMargins(ctx.px(3f), ctx.px(3f), ctx.px(3f), ctx.px(3f))
        box.layoutParams = lp

        box.addView(TextView(ctx).apply {
            text = e.icon
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 24f)
            gravity = Gravity.CENTER
        })
        box.addView(TextView(ctx).apply {
            text = e.label
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(palette.text)
            gravity = Gravity.CENTER
            setPadding(0, ctx.px(4f), 0, 0)
        })
        return box
    }

    private data class Entry(val id: String, val icon: String, val label: String)
}
