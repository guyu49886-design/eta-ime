package com.eta.ime.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 表情面板：8 列网格 + 顶部「返回键盘」。
 * ImeService 与「键盘外观预览」共用同一份实现，预览出来的就是上屏效果。
 */
class EmojiPanel(
    context: Context,
    private val palette: Palette,
    private val onPick: (String) -> Unit,
    private val onClose: () -> Unit,
) : LinearLayout(context) {

    init {
        orientation = VERTICAL
        setBackgroundColor(palette.bg)
        buildHead()
        buildGrid()
    }

    private fun buildHead() {
        val head = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
        }
        head.addView(
            TextView(context).apply {
                text = "表情"
                setTextColor(palette.textMuted)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        head.addView(
            TextView(context).apply {
                text = "返回键盘"
                setTextColor(palette.accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener { onClose() }
            }
        )
        addView(head, LayoutParams(LayoutParams.MATCH_PARENT, dp(36)))
    }

    private fun buildGrid() {
        val grid = GridLayout(context).apply { columnCount = 8 }
        EMOJIS.forEach { e ->
            val cell = TextView(context).apply {
                text = e
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                gravity = Gravity.CENTER
                isClickable = true
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.TRANSPARENT)
                }
                setOnClickListener {
                    onPick(e)
                    background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
                        setColor(palette.keyPressed)
                    }
                    postDelayed({
                        background = GradientDrawable().apply {
                            cornerRadius = dp(10).toFloat()
                            setColor(Color.TRANSPARENT)
                        }
                    }, 120)
                }
            }
            grid.addView(
                cell,
                GridLayout.LayoutParams().apply {
                    width = 0
                    height = dp(54)
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
            )
        }
        addView(
            ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                addView(grid, ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        )
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        /** 常用表情，够日常聊天；后续可扩成分类页 */
        val EMOJIS = arrayOf(
            "😀", "😄", "😁", "😆", "😅", "😂", "🤣", "😊", "🙂", "🙃", "😉", "😍",
            "🥰", "😘", "😗", "😙", "😚", "🤪", "😜", "😝", "😛", "🤗", "🤭", "🤫",
            "🤔", "🤐", "🤨", "😐", "😑", "😶", "😏", "😒", "🙄", "😬", "🤥", "😌",
            "😔", "😪", "🤤", "😴", "😷", "🤒", "🤕", "🤢", "🤮", "🥵", "🥶", "🥴",
            "😵", "🤯", "🤠", "🥳", "😎", "🤓", "🧐", "😕", "😟", "🙁", "😮", "😯",
            "😲", "😳", "🥺", "😦", "😧", "😨", "😰", "😥", "😢", "😭", "😱", "😖",
            "😣", "😞", "😓", "😩", "😫", "🥱", "😤", "😡", "😠", "🤬", "😈", "👿",
            "💀", "💩", "🤡", "👻", "👽", "🤖", "😺", "😸", "😹", "😻", "😼", "😽",
            "🙈", "🙉", "🙊", "👋", "🤝", "👍", "👎", "👌", "✌️", "🤞", "🤟", "🤘",
            "🙏", "💪", "👏", "🙌", "👀", "❤️", "💔", "💯", "🔥", "✨", "🎉", "🎊",
            "🌹", "🌸", "🍀", "☀️", "🌙", "⭐", "☕", "🍚", "🍜", "🍺", "🚀", "💤",
        )
    }
}