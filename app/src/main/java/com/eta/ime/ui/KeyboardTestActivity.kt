package com.eta.ime.ui

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.eta.ime.data.Prefs
import com.eta.ime.keyboard.Themes

/**
 * 键盘自测页：一个多行输入框，用来验证键盘渲染、拼音候选、AI 动作与插入结果。
 * 不是入口页，只给「设置 → 键盘自测」用。
 */
class KeyboardTestActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = Themes.byId(Prefs(this).theme)
        val bg = if (p.dark) 0xFF0F1115.toInt() else 0xFFF0F2F5.toInt()
        val fg = if (p.dark) 0xFFE9EDF2.toInt() else 0xFF1A1F26.toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(24, 48, 24, 24)
        }
        root.addView(
            TextView(this).apply {
                text = "键盘自测：随便打点拼音，试试候选栏和右上角的 AI 动作"
                setTextColor(fg)
                textSize = 14f
            }
        )
        val edit = EditText(this).apply {
            hint = "在这里输入…"
            setTextColor(fg)
            textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            gravity = Gravity.TOP
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ).also { it.topMargin = 16 }
        }
        root.addView(edit)
        setContentView(root)
        edit.requestFocus()
    }
}