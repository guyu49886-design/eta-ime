package com.eta.ime

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.eta.ime.ai.AiAction
import com.eta.ime.ai.EtaClient
import com.eta.ime.crash.CrashLogger
import com.eta.ime.data.Prefs
import com.eta.ime.keyboard.Key
import com.eta.ime.keyboard.KeyType
import com.eta.ime.keyboard.EmojiPanel
import com.eta.ime.keyboard.KeyboardView
import com.eta.ime.keyboard.Layouts
import com.eta.ime.keyboard.Palette
import com.eta.ime.keyboard.SoundFx
import com.eta.ime.keyboard.Themes
import com.eta.ime.pinyin.PinyinEngine
import com.eta.ime.pinyin.Schemes
import com.eta.ime.ui.SettingsActivity

/**
 * 输入法主体：顶部一栏在「候选 / AI 动作 / AI 结果」之间切换，下面是自绘键盘。
 */
class ImeService : InputMethodService() {

    private lateinit var prefs: Prefs
    private lateinit var pinyin: PinyinEngine
    private var palette: Palette = Themes.COOL

    private var keyboard: KeyboardView? = null
    private var bar: LinearLayout? = null
    private var barScroll: HorizontalScrollView? = null

    private val composing = StringBuilder()
    private val candidates = ArrayList<String>()
    private var zh = true
    private var fx: SoundFx? = null
    private fun sound(): SoundFx = fx ?: SoundFx(this).also { fx = it }
    private var sym = false
    private var shift = false
    /** 当前输入方案：qp 全拼 / flypy / zrm / mspy / sogou / abc / ziguang */
    private var scheme = Schemes.QP

    private var pendingResult: String? = null
    private var emojiPanel: LinearLayout? = null
    private var lastSource = ""
    private var replaceSource = false
    private var lastIc: InputConnection? = null
    private var requestSeq = 0

    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        pinyin = PinyinEngine(this)
        palette = Themes.byId(prefs.theme)
        scheme = prefs.scheme
        Schemes.ensureLoaded(this)
        if (!prefs.configured) {
            EtaClient.loadSidecar(this, prefs)
            prefs.firstRun = false
        }
    }

    override fun onCreateInputView(): View {
        // 任何布局异常都不能让键盘变成空白：兜底只显示键盘本体
        return try {
            buildInputView()
        } catch (t: Throwable) {
            CrashLogger.log(this, "onCreateInputView", t)
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Themes.byId(prefs.theme).bg)
                addView(
                    KeyboardView(this@ImeService).apply {
                        this.palette = Themes.byId(prefs.theme)
                        this.rows = Layouts.letters
                        onFeedback = { fbKey -> feedback(fbKey) }
                        onKey = { key, long -> handleKey(key, long) }
                    },
                    LinearLayout.LayoutParams(MATCH_PARENT, dp(prefs.keyboardHeightDp))
                )
            }
        }
    }

    private fun buildInputView(): View {
        palette = Themes.byId(prefs.theme)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }

        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        barScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(bar, ViewGroup.LayoutParams(WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        root.addView(barScroll, LinearLayout.LayoutParams(MATCH_PARENT, dp(50)))
        // 候选条与键盘之间一条 1dp 的分隔，避免「一片白」看不出层次
        root.addView(View(this).apply { setBackgroundColor(palette.keyStroke) },
            LinearLayout.LayoutParams(MATCH_PARENT, dp(1)))

        keyboard = KeyboardView(this).apply {
            this.palette = this@ImeService.palette
            this.rows = Layouts.letters
            this.zh = this@ImeService.zh
            onFeedback = { fbKey -> feedback(fbKey) }
            onKey = { key, long -> handleKey(key, long) }
        }
        root.addView(
            keyboard,
            LinearLayout.LayoutParams(MATCH_PARENT, dp(prefs.keyboardHeightDp))
        )
        emojiPanel = EmojiPanel(
            this, palette,
            onPick = { e -> feedback(); currentInputConnection?.commitText(e, 1) },
            onClose = { toggleEmoji() },
        ).apply { visibility = View.GONE }
        root.addView(
            emojiPanel,
            LinearLayout.LayoutParams(MATCH_PARENT, dp(prefs.keyboardHeightDp))
        )

        showActionBar()
        return root
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        palette = Themes.byId(prefs.theme)
        scheme = prefs.scheme
        composing.setLength(0)
        candidates.clear()
        sym = false
        shift = false
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        val st = imm?.currentInputMethodSubtype
        val tag = if (Build.VERSION.SDK_INT >= 24) st?.languageTag else st?.locale
        if (!tag.isNullOrBlank()) zh = tag.lowercase().startsWith("zh")
        // 密码框不做任何 AI
        if (info.inputType and InputType.TYPE_TEXT_VARIATION_PASSWORD != 0) {
            pendingResult = null
        }
        syncKeyboard()
        if (pendingResult == null) showActionBar() else pendingResult?.let { showResult(it) }
        cacheClipboard()
    }

    override fun onFinishInput() {
        composing.setLength(0)
        candidates.clear()
        super.onFinishInput()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    // ---------------- 键盘状态 ----------------

    private fun syncKeyboard() {
        keyboard?.let {
            it.palette = palette
            it.keyRadiusDp = prefs.keyRadiusDp
            it.keyShadowDp = prefs.keyShadowDp
            it.gestureDownAction = prefs.gestureDownAction
            it.onSwipeDown = { act -> handleSwipeDown(act) }
            it.rows = when {
                sym -> Layouts.symbols
                zh && Schemes.usesSemicolon(scheme) -> Layouts.letters27()
                else -> Layouts.letters
            }
            it.zh = zh
            it.shift = shift
            it.hints = if (zh && prefs.showRimeHints && Schemes.isShuangpin(scheme)) {
                Schemes.ensureLoaded(this)
                Schemes.rimeHints(scheme)
            } else emptyMap()
        }
    }

    private fun refreshBar() {
        if (composing.isNotEmpty() && zh) renderCandidates() else showActionBar()
    }

    private fun handleKey(key: Key, long: Boolean) {
        val ic = currentInputConnection ?: return
        lastIc = ic
        when (key.type) {
            KeyType.AI -> {
                commitRaw(ic)
                if (long) showActionBar() else runAction(AiAction.POLISH)
            }
            KeyType.SHIFT -> {
                shift = !shift
                syncKeyboard()
            }
            KeyType.LANG -> {
                if (long) {
                    // 长按中/英：直接切输入方案（全拼 / 六种双拼）
                    commitRaw(ic)
                    showSchemePicker()
                    return
                }
                commitRaw(ic)
                zh = !zh
                sym = false
                shift = false
                syncKeyboard()
                showActionBar()
            }
            KeyType.SYM -> {
                if (long) {
                    showClipboard()
                } else {
                    sym = true
                    syncKeyboard()
                }
            }
            KeyType.ABC -> {
                sym = false
                syncKeyboard()
            }
            KeyType.BACKSPACE -> doBackspace(ic)
            KeyType.ENTER -> {
                commitRaw(ic)
                sendKey(ic, KeyEvent.KEYCODE_ENTER)
            }
            KeyType.SPACE -> {
                if (long) {
                    (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
                        ?.showInputMethodPicker()
                } else if (zh && composing.isNotEmpty()) {
                    commitCandidate(ic, candidates.firstOrNull() ?: composing.toString())
                } else {
                    ic.commitText(" ", 1)
                }
            }
            KeyType.CLIP -> showClipboard()
            KeyType.EMOJI -> toggleEmoji()
            KeyType.SETTINGS -> openSettings()
            KeyType.CHAR -> typeChar(ic, key.label)
        }
    }

    private fun typeChar(ic: InputConnection, raw: String) {
        val ch = raw.firstOrNull() ?: return
        if (zh && !sym) {
            // 微软/搜狗/紫光双拼把 ing 放在 `;` 上，中文态要让分号进编码流
            if (ch in 'a'..'z' || (ch == ';' && Schemes.usesSemicolon(scheme))) {
                // 中文模式下的 Shift = 临时打一个大写英文（打完自动复位），和 iOS/主流输入法一致
                if (shift && ch in 'a'..'z') {
                    commitRaw(ic)
                    shift = false
                    syncKeyboard()
                    ic.commitText(raw.uppercase(), 1)
                    return
                }
                composing.append(ch)
                ic.setComposingText(composing, 1)
                renderCandidates()
                return
            }
            if (composing.isNotEmpty() && ch in '1'..'9') {
                val idx = ch - '1'
                candidates.getOrNull(idx)?.let { commitCandidate(ic, it) }
                return
            }
            commitRaw(ic)
            ic.commitText(fullWidth(raw), 1)
            return
        }
        var out = raw
        if (!zh && shift && ch.isLetter()) {
            out = raw.uppercase()
            shift = false
            syncKeyboard()
        }
        ic.commitText(out, 1)
    }

    /** 中文模式下半角标点自动转全角，不管当前在哪一页点标点，上屏都是中文标点 */
    private fun fullWidth(raw: String): String {
        val ch = raw.firstOrNull() ?: return raw
        val mapped = when (ch) {
            ',' -> "，"; '.' -> "。"; '?' -> "？"; '!' -> "！"
            ':' -> "："; ';' -> "；"; '(' -> "（"; ')' -> "）"
            '[' -> "【"; ']' -> "】"; '"' -> "“"; '\'' -> "‘"
            '\\' -> "、"; '<' -> "《"; '>' -> "》"; '~' -> "～"
            else -> null
        }
        return mapped ?: raw
    }

    private fun doBackspace(ic: InputConnection) {
        if (zh && composing.isNotEmpty()) {
            composing.deleteCharAt(composing.length - 1)
            if (composing.isEmpty()) ic.finishComposingText()
            else ic.setComposingText(composing, 1)
            refreshBar()
            return
        }
        val sel = ic.getSelectedText(0)
        if (!sel.isNullOrEmpty()) {
            ic.commitText("", 1)
            return
        }
        val before = ic.getTextBeforeCursor(1, 0)
        if (!before.isNullOrEmpty()) ic.deleteSurroundingText(1, 0)
        else sendKey(ic, KeyEvent.KEYCODE_DEL)
    }

    private fun sendKey(ic: InputConnection, code: Int) {
        val t = System.currentTimeMillis()
        ic.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        ic.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    private fun commitCandidate(ic: InputConnection, text: String) {
        ic.commitText(text, 1)
        learnFromCode(text)
        composing.setLength(0)
        showActionBar()
    }

    private fun commitRaw(ic: InputConnection) {
        if (composing.isEmpty()) return
        val word = candidates.firstOrNull() ?: composing.toString()
        ic.commitText(word, 1)
        learnFromCode(word)
        composing.setLength(0)
    }

    /**
     * 记住这次上屏的词。
     * 双拼必须先把按键码还原成全拼再存：之前直接拿 composing（按键码）当拼音存，
     * 下次同样的码在词库里永远查不到，等于白记——这就是「打字不会记住」的根因。
     */
    private fun learnFromCode(word: String) {
        val code = composing.toString()
        if (code.isEmpty() || word.isEmpty()) return
        pinyin.learnByCode(code, scheme, word)
    }

    // ---------------- 顶栏 ----------------

    private fun clearBar() {
        bar?.removeAllViews()
    }

    private fun chip(text: String, bg: Int, fg: Int, onClick: (() -> Unit)? = null): TextView {
        return TextView(this).apply {
            setText(text)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
            isSingleLine = true
            setTextColor(fg)
            gravity = Gravity.CENTER
            val pad = dp(11)
            setPadding(pad, dp(6), pad, dp(6))
            background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = dp(15).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also {
                it.marginStart = dp(4)
                it.marginEnd = dp(4)
            }
            onClick?.let { setOnClickListener { it() } }
        }
    }

    /** 候选胶囊：首候选实心强调色，其余白底描边，比原来「纯文字 + 序号」好认也好点 */
    private fun candChip(text: String, primary: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            setText(text)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (primary) 16f else 15f)
            isSingleLine = true
            setTextColor(if (primary) palette.onAccent else palette.text)
            if (primary) setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            gravity = Gravity.CENTER
            setPadding(dp(15), dp(7), dp(15), dp(7))
            background = GradientDrawable().apply {
                cornerRadius = dp(17).toFloat()
                setColor(if (primary) palette.accent else palette.keyFunc)
                if (!primary) setStroke(dp(1), palette.keyStroke)
            }
            isClickable = true
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also {
                it.marginStart = dp(3)
                it.marginEnd = dp(3)
                it.bottomMargin = dp(1)
            }
        }
    }

    private fun showActionBar() {
        val b = bar ?: return
        if (!prefs.showActionBar) {
            b.removeAllViews()
            return
        }
        pendingResult = null
        clearBar()
        AiAction.values().forEach { action ->
            b.addView(chip(action.label, palette.keyFunc, palette.accent) { runAction(action) })
        }
        b.addView(chip("剪贴板", palette.keyFunc, palette.textMuted) { showClipboard() })
        b.addView(chip("⚙", Color.TRANSPARENT, palette.textMuted) { openSettings() })
    }

    private fun showBusy(label: String) {
        val b = bar ?: return
        clearBar()
        b.addView(chip(label, palette.keyFunc, palette.text))
        b.addView(chip("取消", palette.keyFunc, palette.error) { requestSeq++; showActionBar() })
    }

    private fun showError(msg: String?) {
        val b = bar ?: return
        clearBar()
        val text = (msg ?: "未知错误").replace('\n', ' ').let { if (it.length > 70) it.take(70) + "…" else it }
        b.addView(chip("⚠ $text", palette.keyFunc, palette.error))
        b.addView(chip("返回", palette.keyFunc, palette.text) { showActionBar() })
    }

    private fun showResult(text: String) {
        val b = bar ?: return
        pendingResult = text
        clearBar()
        b.addView(chip("插入", palette.accent, palette.onAccent) { insertResult(text) })
        b.addView(chip("去 Eta", palette.keyFunc, palette.accent) { openInEta(text) })
        b.addView(chip("✕", palette.keyFunc, palette.textMuted) { showActionBar() })
        val preview = TextView(this).apply {
            setText(text.replace('\n', ' '))
            textSize = 13f
            setTextColor(palette.text)
            isSingleLine = true
            setPadding(dp(6), 0, dp(6), 0)
        }
        b.addView(preview)
    }

    private fun renderCandidates() {
        val b = bar ?: return
        clearBar()
        candidates.clear()
        candidates.addAll(pinyin.candidates(composing.toString(), 24, scheme))
        if (candidates.isEmpty()) {
            showActionBar()
            return
        }
        candidates.take(24).forEachIndexed { i, word ->
            b.addView(candChip(word, i == 0) {
                currentInputConnection?.let { commitCandidate(it, word) }
            })
        }
    }

    private fun showClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val current = cm?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        cacheClipboard()
        val history = prefs.clipboardHistory.split("\u0001").filter { it.isNotBlank() }
        val items = LinkedHashSet<String>()
        if (current.isNotBlank()) items.add(current)
        items.addAll(history)
        if (items.isEmpty()) {
            showError("剪贴板是空的")
            return
        }
        val b = bar ?: return
        clearBar()
        b.addView(chip("粘贴：", Color.TRANSPARENT, palette.textMuted, null))
        items.take(8).forEach { text ->
            val preview = text.replace('\n', ' ').let { if (it.length > 12) it.take(12) + "…" else it }
            b.addView(chip(preview, palette.keyFunc, palette.text) {
                currentInputConnection?.commitText(text, 1)
                showActionBar()
            })
        }
        b.addView(chip("✕", Color.TRANSPARENT, palette.textMuted) { showActionBar() })
    }

    private fun cacheClipboard() {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            val text = cm.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(this)?.toString() ?: return
            if (text.isBlank() || text.length > 2000) return
            val list = prefs.clipboardHistory.split("\u0001").filter { it.isNotBlank() }.toMutableList()
            list.remove(text)
            list.add(0, text)
            prefs.clipboardHistory = list.take(20).joinToString("\u0001")
        } catch (_: Exception) {
        }
    }

    // ---------------- AI ----------------

    private fun runAction(action: AiAction) {
        val ic = currentInputConnection ?: return
        lastIc = ic
        var src: String
        val sel = ic.getSelectedText(0)
        if (!sel.isNullOrEmpty()) {
            src = sel.toString()
            replaceSource = true
        } else {
            src = ic.getTextBeforeCursor(400, 0)?.toString().orEmpty()
            replaceSource = src.isNotEmpty() && action != AiAction.CONTINUE
            if (src.length > 400) src = src.takeLast(400)
        }
        src = src.trim()
        if (src.isEmpty() && action != AiAction.CONTINUE) {
            toast("先输入或选中一段文字")
            return
        }
        lastSource = src
        request(action, src)
    }

    private fun request(action: AiAction, src: String) {
        if (!prefs.configured) {
            showError("还没配置模型：设置里「从 Eta 导入」或侧载 config.json")
            return
        }
        val seq = ++requestSeq
        showBusy("Eta 正在想…")
        val system = AiAction.systemPrompt(prefs)
        val user = action.build(src)
        Thread {
            var out: String? = null
            var err: String? = null
            try {
                out = EtaClient.chat(prefs, system, user)
            } catch (e: Exception) {
                err = e.message
            }
            val seqNow = seq
            ui.post {
                if (seqNow != requestSeq) return@post
                if (out != null) showResult(out) else showError(err)
            }
        }.start()
    }

    private fun insertResult(text: String) {
        val ic = currentInputConnection ?: lastIc
        if (ic == null) {
            toast("输入框已失效，点一下输入框再试")
            return
        }
        try {
            ic.beginBatchEdit()
            if (replaceSource && lastSource.isNotEmpty()) {
                val before = ic.getTextBeforeCursor(lastSource.length, 0)?.toString()
                if (before == lastSource) {
                    if (Build.VERSION.SDK_INT >= 24) {
                        ic.deleteSurroundingTextInCodePoints(lastSource.length, 0)
                    } else {
                        ic.deleteSurroundingText(lastSource.length, 0)
                    }
                }
            }
            ic.commitText(text, 1)
            ic.endBatchEdit()
        } catch (e: Exception) {
            toast("插入失败：${e.message}")
        }
        replaceSource = false
        lastSource = ""
        composing.setLength(0)
        showActionBar()
    }

    private fun openInEta(text: String) {
        try {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                setPackage(EtaClient.ETA_PKG)
                putExtra(Intent.EXTRA_TEXT, text)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(i)
        } catch (e: Exception) {
            toast("没能唤起 Eta：${e.message}")
        }
    }

    private fun openSettings() {
        try {
            startActivity(
                Intent(this, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }

    // ---------------- 反馈 ----------------

    private fun feedback(key: Key? = null) {
        val kind = when (key?.type) {
            KeyType.BACKSPACE -> SoundFx.DELETE
            KeyType.ENTER -> SoundFx.ACTION
            else -> SoundFx.CLICK
        }
        if (prefs.vibrate) vibrate(prefs.vibrateMs, prefs.vibrateAmplitude)
        if (prefs.sound) sound().play(prefs, kind)
        if (prefs.vibrate && prefs.vibrateOnRelease) {
            // 抬起补一记更短更轻的震动，模拟「松手回弹」
            ui.postDelayed({
                vibrate(6, (prefs.vibrateAmplitude * 0.45f).toInt().coerceAtLeast(1))
            }, 55)
        }
    }

    private fun vibrate(ms: Int, amp: Int) {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (!v.hasVibrator()) return
        val dur = ms.toLong().coerceIn(1L, 60L)
        if (Build.VERSION.SDK_INT >= 26) {
            v.vibrate(VibrationEffect.createOneShot(dur, amp.coerceIn(1, 255)))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(dur)
        }
    }

    /** 26 键下滑快捷动作：复制 / 粘贴 / 全选 / 撤销 / 表情 / 切中英 */
    private fun handleSwipeDown(act: String) {
        val ic = currentInputConnection ?: return
        when (act) {
            "copy" -> {
                val t = runCatching { ic.getSelectedText(0)?.toString() }.getOrNull()
                if (t.isNullOrEmpty()) {
                    toast("先选中一段文字再下滑")
                } else {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Eta", t))
                    toast("已复制")
                }
            }
            "paste" -> {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val t = cm?.primaryClip?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)?.coerceToText(this)?.toString()
                if (t.isNullOrEmpty()) toast("剪贴板是空的") else ic.commitText(t, 1)
            }
            "select_all" -> ic.performContextMenuAction(android.R.id.selectAll)
            "undo" -> ic.performContextMenuAction(android.R.id.undo)
            "emoji" -> toggleEmoji()
            "lang" -> {
                commitRaw(ic)
                zh = !zh
                sym = false
                shift = false
                syncKeyboard()
                showActionBar()
            }
        }
        feedback()
    }

    /** 长按中/英弹出的输入方案选择条 */
    private fun showSchemePicker() {
        val b = bar ?: return
        clearBar()
        b.addView(chip("输入方案", Color.TRANSPARENT, palette.textMuted, null))
        Schemes.LIST.forEach { (id, name) ->
            val on = id == scheme
            b.addView(
                chip(
                    name,
                    if (on) palette.accent else Color.TRANSPARENT,
                    if (on) palette.onAccent else palette.text
                ) {
                    scheme = id
                    prefs.scheme = id
                    syncKeyboard()
                    showActionBar()
                }
            )
        }
        b.addView(chip("✕", Color.TRANSPARENT, palette.textMuted) { showActionBar() })
    }

    private fun toggleEmoji() {
        val panel = emojiPanel ?: return
        val showing = panel.visibility == View.VISIBLE
        panel.visibility = if (showing) View.GONE else View.VISIBLE
        keyboard?.visibility = if (showing) View.VISIBLE else View.GONE
        barScroll?.visibility = if (showing) View.VISIBLE else View.GONE
    }

    override fun onDestroy() {
        runCatching { fx?.release() }
        fx = null
        super.onDestroy()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()


    private companion object {
        const val MATCH_PARENT = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP_CONTENT = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
