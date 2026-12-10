package com.eta.ime.ui.panels

import android.content.ClipboardManager
import android.content.Context
import android.view.View
import com.eta.ime.data.Prefs
import com.eta.ime.keyboard.Palette

/**
 * 剪贴板独立面板。
 *
 * 对应小布输入法的 `lib_input_clip_board_view.xml`：铺满键盘区、竖向列表、
 * 12dp 圆角卡片、顶部 56dp 头、底部 40dp 操作条。
 *
 * 与旧实现的关键差别：条目不再塞进 50dp 高的 HorizontalScrollView。
 * 旧写法里那条横向 ScrollView 会在手指带一点横向位移时抢走手势并发 ACTION_CANCEL，
 * 所以点击永远不触发 —— 这才是「剪贴板点不了」的真正原因。
 */
class ClipboardPanel(
    private val ctx: Context,
    private val palette: Palette,
    private val prefs: Prefs,
    private val onPaste: (String) -> Unit,
    private val onAddToPhrase: (String) -> Unit,
    private val onClose: () -> Unit,
) {

    private val ui = PanelScaffold(ctx, palette, "剪贴板", onClose)
    val view: View get() = ui.root

    private val items = ArrayList<ClipItem>()

    /** 系统剪贴板是否读得到。Android 10+ 在非默认输入法 / 窗口失焦时返回 null，与「真空」不是一回事 */
    private var systemReadable = true

    fun show() {
        refresh()
    }

    fun refresh() {
        systemReadable = true
        items.clear()
        items.addAll(load())
        ui.clearList()
        ui.foot.removeAllViews()
        ui.foot.visibility = View.GONE

        if (items.isEmpty()) {
            ui.setStatus("")
            if (!systemReadable) {
                ui.empty("系统暂时不允许读剪贴板\n（切到本输入法、或让输入框获得焦点后重开）")
            } else {
                ui.empty("剪贴板是空的\n复制一段文字后回到这里")
            }
            return
        }

        ui.setStatus("共 ${items.size} 条")
        items.forEach { item -> ui.add(cardFor(item)) }

        ui.addFootButton("清空", palette.error) {
            prefs.clipboardHistory = ""
            refresh()
        }
        ui.footDivider()
        ui.addFootButton("关闭", palette.textMuted) { onClose() }
    }

    private fun cardFor(item: ClipItem): View {
        val card = ui.card(
            onClick = {
                if (item.image) {
                    // 图片 / 文件条目不能直接 commitText，长按可删
                    refresh()
                } else {
                    onPaste(item.text)
                }
            },
            onLongClick = {
                removeFromHistory(item.raw)
                refresh()
            }
        )
        if (item.image) {
            card.addView(ui.cardTitle("图片 · " + humanSize(item.bytes), 1))
            card.addView(ui.cardSub("长按删除（图片不能直接上屏）"))
        } else {
            card.addView(ui.cardTitle(oneLine(item.text), 2))
            val meta = StringBuilder()
            meta.append(item.text.length).append(" 字")
            if (item.text.contains('\n')) meta.append(" · 多行")
            meta.append(" · 长按删除")
            card.addView(ui.cardSub(meta.toString()))
        }
        return card
    }

    private fun removeFromHistory(raw: String) {
        val list = prefs.clipboardHistory.split(CLIP_SEP).filter { it.isNotBlank() }.toMutableList()
        list.removeAll { it == raw }
        prefs.clipboardHistory = list.joinToString(CLIP_SEP)
    }

    private fun load(): List<ClipItem> {
        val out = ArrayList<ClipItem>()
        val seen = HashSet<String>()

        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = cm?.primaryClip
        if (clip == null) {
            systemReadable = false
        } else if (clip.itemCount > 0) {
            val it0 = clip.getItemAt(0)
            val uri = it0.uri?.toString()
            val text = it0.text?.toString()
            if (uri != null && text == null) {
                if (prefs.clipShowImages) {
                    val raw = "$CLIP_IMG\u56FE\u7247$CLIP_IMG$uri$CLIP_IMG-1"
                    if (seen.add(raw)) out.add(ClipItem(raw, true, "", "图片", -1L))
                }
            } else if (!text.isNullOrBlank()) {
                val raw = clipText(text)
                if (seen.add(raw)) out.add(ClipItem(raw, false, raw, "", -1L))
            }
        }

        prefs.clipboardHistory.split(CLIP_SEP).filter { it.isNotBlank() }.forEach { raw ->
            val item = decode(raw) ?: return@forEach
            if (!item.image || prefs.clipShowImages) {
                if (seen.add(raw)) out.add(item)
            }
        }
        return out
    }

    private fun clipText(text: String): String =
        if (prefs.clipUnlimitedChars || text.length <= CLIP_TEXT_LIMIT) text else text.take(CLIP_TEXT_LIMIT)

    private fun decode(raw: String): ClipItem? {
        if (!raw.startsWith(CLIP_IMG)) return ClipItem(raw, false, raw, "", -1L)
        val parts = raw.removePrefix(CLIP_IMG).split(CLIP_IMG)
        if (parts.size < 3) return null
        return ClipItem(raw, true, "", parts[0], parts[2].toLongOrNull() ?: -1L)
    }

    private fun oneLine(s: String): String {
        val flat = s.replace('\n', ' ').replace('\r', ' ').trim()
        return if (flat.length > 140) flat.take(140) + "…" else flat
    }

    private fun humanSize(bytes: Long): String = when {
        bytes < 0 -> "未知大小"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
    }

    private data class ClipItem(
        val raw: String,
        val image: Boolean,
        val text: String,
        val label: String,
        val bytes: Long,
    )

    companion object {
        const val CLIP_SEP = "\u0001"
        const val CLIP_IMG = "\u0002"
        const val CLIP_TEXT_LIMIT = 2000
    }
}
