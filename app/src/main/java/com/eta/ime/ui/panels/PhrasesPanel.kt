package com.eta.ime.ui.panels

import android.content.Context
import android.view.View
import android.widget.TextView
import com.eta.ime.data.Prefs
import com.eta.ime.keyboard.Palette

/**
 * 常用语独立面板。
 *
 * 和小布一样，常用语和剪贴板各占一块完整面板，而不是挤在同一条候选栏里。
 * 数据仍是 [Prefs.customPhrases]（一行一条），与设置页「常用语」编辑框共用同一份。
 */
class PhrasesPanel(
    private val ctx: Context,
    private val palette: Palette,
    private val prefs: Prefs,
    private val onPaste: (String) -> Unit,
    private val onClose: () -> Unit,
    private val onEdit: () -> Unit,
) {

    private val ui = PanelScaffold(ctx, palette, "常用语", onClose)
    val view: View get() = ui.root

    fun show() = refresh()

    fun refresh() {
        ui.clearList()
        ui.foot.removeAllViews()
        ui.foot.visibility = View.GONE

        val lines = prefs.customPhrases.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) {
            ui.setStatus("")
            ui.empty("还没有常用语", "去设置里添加") { onEdit() }
            return
        }

        ui.setStatus("共 ${lines.size} 条")
        lines.forEach { phrase -> ui.add(cardFor(phrase)) }

        ui.addFootButton("编辑常用语", palette.accent) { onEdit() }
        ui.footDivider()
        ui.addFootButton("关闭", palette.textMuted) { onClose() }
    }

    private fun cardFor(phrase: String): View {
        val card = ui.card(
            onClick = { onPaste(phrase) },
            onLongClick = {
                removePhrase(phrase)
                refresh()
            }
        )
        card.addView(ui.cardTitle(phrase.replace('\n', ' '), 2))
        card.addView(ui.cardSub("${phrase.length} 字 · 长按删除"))
        return card
    }

    private fun removePhrase(phrase: String) {
        val lines = prefs.customPhrases.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        prefs.customPhrases = lines.filterNot { it == phrase }.joinToString("\n")
    }

    /** 供 ImeService 判断当前是否空态用（空态时顶栏可以给个快捷入口） */
    fun count(): Int = prefs.customPhrases.split('\n').count { it.trim().isNotEmpty() }
}
