package com.eta.ime.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.eta.ime.R
import com.eta.ime.ai.AiAction
import com.eta.ime.data.Prefs
import com.eta.ime.keyboard.EmojiPanel
import com.eta.ime.keyboard.KeyboardView
import com.eta.ime.keyboard.KeyType
import com.eta.ime.keyboard.Layouts
import com.eta.ime.keyboard.Palette
import com.eta.ime.keyboard.Themes
import com.eta.ime.pinyin.EngineHolder
import com.eta.ime.pinyin.PinyinEngine
import com.eta.ime.pinyin.Schemes

/**
 * 键盘外观预览：铺出真正上屏用的 KeyboardView（同一套 Layouts / Palette / 词库），
 * 没有输入框上下文时也能核对配色、间距、图标和候选。点字母会真的走拼音候选。
 */
class KeyboardPreviewActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var pal: Palette
    private lateinit var kv: KeyboardView
    private lateinit var echo: TextView
    private lateinit var candRow: LinearLayout
    private lateinit var engine: PinyinEngine
    private lateinit var rootView: LinearLayout
    private var emojiPanel: EmojiPanel? = null
    private var scheme = "qp"
    private var shotTop: android.view.View? = null

    private var shift = false
    private var sym = false
    private val typed = StringBuilder()
    private val pinyin = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        pal = Themes.byId(intent.getStringExtra("theme") ?: prefs.theme)
        scheme = intent.getStringExtra("scheme") ?: prefs.scheme
        Schemes.ensureLoaded(this)
        engine = EngineHolder.of(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
            setPadding(dp(10), dp(14), dp(10), dp(8))
        }
        rootView = root

        echo = TextView(this).apply {
            text = "点下面的键试试：打字会走真实词库，配色与上屏键盘完全一致"
            setTextColor(pal.textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        root.addView(
            echo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        // AI 动作条（与 ImeService 顶部一致，这里只做样式预览）
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), 0)
        }
        val aiIcon = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(pal.accent)
            text = "✦ Eta"
            setPadding(dp(6), 0, dp(8), 0)
        }
        actions.addView(aiIcon)
        AiAction.values().forEach { a ->
            actions.addView(chip(a.label, pal.accent, pal.onAccent, dp(4)))
        }
        val barWrap = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(actions)
        }
        shotTop = barWrap
        root.addView(barWrap)

        // 候选条
        candRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        root.addView(
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(candRow)
            }
        )

        kv = KeyboardView(this).apply {
            palette = pal
            keyRadiusDp = prefs.keyRadiusDp
            keyShadowDp = prefs.keyShadowDp
            rows = if (Schemes.usesSemicolon(scheme)) Layouts.letters27() else Layouts.letters
            if (Schemes.isShuangpin(scheme) && prefs.showRimeHints) {
                Schemes.ensureLoaded(this@KeyboardPreviewActivity)
                hints = Schemes.rimeHints(scheme)
            }
            this.shift = false
            onFeedback = { }
            onKey = { key, _ -> onKey(key.type, key.label) }
        }
        root.addView(
            kv, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(prefs.keyboardHeightDp)
            )
        )
        setContentView(root)
        renderCandidates()

        // 调试用：--es shot keyboard 会把当前预览整屏存成 PNG（README 截图就是这么来的）
        // shot=emoji 先展开表情面板、shot=sym 先切符号页，方便一键出文档图
        if (intent.hasExtra("shot")) {
            val name = intent.getStringExtra("shot") ?: "shot"
            when (name) {
                "emoji" -> root.postDelayed({ toggleEmoji() }, 250)
                "sym" -> root.postDelayed({ onKey(KeyType.SYM, "") }, 250)
            }
            root.postDelayed({ saveShot(root, name) }, 900)
        }
    }

    private fun chip(label: String, textColor: Int, bgColor: Int, margin: Int): TextView =
        TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(textColor)
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(6), dp(11), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(bgColor)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).also { it.marginEnd = dp(margin) }
        }

    private fun onKey(type: KeyType, label: String) {
        when (type) {
            KeyType.CHAR -> {
                if (sym) {
                    typed.append(label); pinyin.setLength(0)
                } else {
                    pinyin.append(label.lowercase())
                }
            }
            KeyType.SHIFT -> { shift = !shift; kv.shift = shift }
            KeyType.BACKSPACE -> {
                if (pinyin.isNotEmpty()) pinyin.setLength(pinyin.length - 1)
                else if (typed.isNotEmpty()) typed.setLength(typed.length - 1)
            }
            KeyType.SPACE -> {
                if (pinyin.isNotEmpty()) {
                    commit(engine.candidates(pinyin.toString(), 1).firstOrNull() ?: pinyin.toString())
                } else typed.append(' ')
            }
            KeyType.ENTER -> typed.append('\n')
            KeyType.SYM -> { sym = true; kv.rows = Layouts.symbols }
            KeyType.ABC -> {
                sym = false
                kv.rows = if (Schemes.usesSemicolon(scheme)) Layouts.letters27() else Layouts.letters
            }
            KeyType.LANG -> typed.append("［中/英］")
            KeyType.AI -> typed.append("［AI］")
            KeyType.EMOJI -> toggleEmoji()
            else -> Unit
        }
        echo.text = if (typed.isEmpty() && pinyin.isEmpty()) {
            "点下面的键试试：打字会走真实词库，配色与上屏键盘完全一致"
        } else typed.toString() + pinyin.toString()
        echo.setTextColor(if (typed.isEmpty() && pinyin.isEmpty()) pal.textMuted else pal.text)
        renderCandidates()
    }

    private fun toggleEmoji() {
        val panel = emojiPanel ?: EmojiPanel(
            this, pal,
            onPick = { e ->
                typed.append(e)
                echo.text = typed.toString()
                echo.setTextColor(pal.text)
            },
            onClose = { toggleEmoji() },
        ).also {
            // 新建 View 默认就是 VISIBLE，必须先压成 GONE，否则第一次点表情键只会「建好又立刻藏起来」，要连点两次才出得来
            it.visibility = android.view.View.GONE
            emojiPanel = it
            rootView.addView(
                it,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(prefs.keyboardHeightDp)
                )
            )
        }
        val showing = panel.visibility == android.view.View.VISIBLE
        panel.visibility = if (showing) android.view.View.GONE else android.view.View.VISIBLE
        kv.visibility = if (showing) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun commit(word: String) {
        typed.append(word)
        engine.learnByCode(pinyin.toString(), scheme, word)
        pinyin.setLength(0)
    }

    private fun renderCandidates() {
        candRow.removeAllViews()
        val py = pinyin.toString()
        if (py.isEmpty()) return
        val list = engine.candidates(py, 12, scheme)
        if (list.isEmpty()) {
            candRow.addView(chip("${py}（无候选）", pal.textMuted, Color.TRANSPARENT, 4))
            return
        }
        list.forEachIndexed { i, s ->
            val t = TextView(this).apply {
                text = s
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTextColor(if (i == 0) pal.onAccent else pal.text)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(32).toFloat()
                    setColor(if (i == 0) pal.accent else Color.TRANSPARENT)
                }
                setOnClickListener { commit(s); echo.text = typed.toString(); renderCandidates() }
            }
            candRow.addView(t, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).also { it.marginEnd = dp(6) })
        }
    }

    private fun saveShot(v: android.view.View, name: String) {
        runCatching {
            // 只截「动作条 + 候选条 + 键盘」这一段，别把上方 echo 的留白也塞进文档图
            val top = shotTop?.let { if (it.top > 0) it.top else 0 } ?: 0
            val h = (v.height - top).coerceAtLeast(1)
            val bmp = android.graphics.Bitmap.createBitmap(
                v.width.coerceAtLeast(1), h,
                android.graphics.Bitmap.Config.ARGB_8888
            )
            val c = android.graphics.Canvas(bmp)
            c.translate(0f, -top.toFloat())
            v.draw(c)
            val f = java.io.File(getExternalFilesDir(null), "$name.png")
            java.io.FileOutputStream(f).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            android.util.Log.i("EtaIME", "shot saved: ${f.absolutePath} ${f.length()}B ${bmp.width}x${bmp.height}")
        }.onFailure { android.util.Log.w("EtaIME", "shot failed", it) }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}