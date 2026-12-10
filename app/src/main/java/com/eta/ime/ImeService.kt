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
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.eta.ime.ai.AiAction
import com.eta.ime.ai.Prompt
import com.eta.ime.ai.PromptStore
import com.eta.ime.ui.panels.ClipboardPanel
import com.eta.ime.ui.panels.PhrasesPanel
import com.eta.ime.ui.panels.ToolPanel
import com.eta.ime.data.Personal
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
import com.eta.ime.pinyin.EngineHolder
import com.eta.ime.pinyin.PinyinEngine
import com.eta.ime.pinyin.Schemes
import com.eta.ime.plugin.Plugin
import com.eta.ime.plugin.PluginAction
import com.eta.ime.plugin.PluginStore
import com.eta.ime.plugin.SkillStore
import com.eta.ime.ui.EtaPanel
import com.eta.ime.ui.Stage
import com.eta.ime.ui.SettingsActivity

/**
 * 输入法主体：顶部一栏在「候选 / AI 动作 / AI 结果」之间切换，下面是自绘键盘。
 */
class ImeService : InputMethodService() {

    private lateinit var prefs: Prefs

    /**
     * 与 [Prefs] 同一份 eta_ime 存储。show_cand_bar / bottom_bar_dp / bottom_bar_mode /
     * hide_cand_placeholder / key_text_sp 这几个键目前只在设置页里直接写 SharedPreferences，
     * Prefs.kt 还没有对应访问器；这里按同一份存储读取，并按实际写入类型兼容
     * （key_text_sp 是 putInt 写进去的，若按 getFloat 读会永远拿到默认值）。
     */
    private val cfgSp by lazy { getSharedPreferences(CFG_FILE, Context.MODE_PRIVATE) }
    private lateinit var pinyin: PinyinEngine
    private var palette: Palette = Themes.COOL

    private var keyboard: KeyboardView? = null
    private var bar: LinearLayout? = null
    private var barScroll: HorizontalScrollView? = null

    /** 根布局，用于运行中开关 show_cand_bar 时把候选条即时挂上/摘下 */
    private var barHost: LinearLayout? = null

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
    private var etaPanel: EtaPanel? = null

    // ---- 1.5.0 独立面板（照抄小布：铺满键盘区，与候选栏彻底分开）----
    private var kbFrame: FrameLayout? = null
    private var panelHost: FrameLayout? = null
    private var clipboardPanel: ClipboardPanel? = null
    private var phrasesPanel: PhrasesPanel? = null
    private var toolPanel: ToolPanel? = null
    /** 当前正在显示的面板 id：null 表示没开面板 */
    private var activePanelId: String? = null
    private var promptStore: PromptStore? = null
    private var personal: Personal? = null
    private var lastSource = ""
    private var replaceSource = false
    private var lastIc: InputConnection? = null
    private var requestSeq = 0

    private val ui = Handler(Looper.getMainLooper())

    /**
     * 插件 / skill 都要碰磁盘，统一丢到这条后台线程算，算完回主线程再动 View。
     * 懒建：只有真正用到插件或 skill 时才起线程。
     */
    private var ioThread: HandlerThread? = null
    private val io: Handler by lazy {
        val t = HandlerThread("eta-plugin-io").apply { start() }
        ioThread = t
        Handler(t.looper)
    }

    /** 上一次后台扫到的可用插件动作；面板 show 之前先塞这份缓存，主线程不读盘。 */
    private var pluginCache: List<Plugin> = emptyList()

    /** 待发提示词的序号：后台算 skill 期间又点了别的，旧的直接丢掉 */
    private var promptSeq = 0

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        pinyin = EngineHolder.of(this)
        promptStore = PromptStore(this)
        personal = Personal(this)
        palette = effectivePalette()
        scheme = prefs.scheme
        Schemes.ensureLoaded(this)
        if (!prefs.configured) {
            // 侧载 config.json 只在还没配置过时补一次，避免覆盖用户手填的值
            EtaClient.loadSidecar(this, prefs)
        }
    }

    /**
     * 键盘实际使用的配色。
     *
     * `dark_mode` 是设置页那个深色开关（auto/light/dark），旧版只影响设置页，
     * 键盘侧从头到尾没读过它 —— 所以开着深色、键盘还是白的。
     * 这里把两边对齐：跟随开关；auto 时跟随系统 uiMode。
     */
    private fun effectivePalette(): Palette {
        val base = Themes.byId(prefs.theme)
        val wantDark = when (prefs.darkMode) {
            "dark" -> true
            "light" -> false
            else -> (resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        if (wantDark == base.dark) return base
        return Palette.forStyle(Palette.normalizeStyle(prefs.keyboardStyle), wantDark)
    }

    override fun onCreateInputView(): View {
        // 任何布局异常都不能让键盘变成空白：兜底只显示键盘本体
        return try {
            buildInputView()
        } catch (t: Throwable) {
            CrashLogger.log(this, "onCreateInputView", t)
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(effectivePalette().bg)
                addView(
                    KeyboardView(this@ImeService).apply {
                        this.palette = effectivePalette()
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
        palette = effectivePalette()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        barHost = root

        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // bottom_bar_mode 决定左右内边距：紧凑 3dp / 跟随系统 6dp / 宽松 14dp
            setPadding(dp(barSidePadDp()), 0, dp(barSidePadDp()), 0)
        }
        barScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(bar, ViewGroup.LayoutParams(WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        // 高度走 bottom_bar_dp；show_cand_bar=false 时整条不加入视图，不留一行空白
        if (showCandBar()) {
            root.addView(barScroll, LinearLayout.LayoutParams(MATCH_PARENT, dp(bottomBarDp())))
        }
        // 候选条与键盘之间一条 1dp 的分隔，避免「一片白」看不出层次
        root.addView(View(this).apply { setBackgroundColor(palette.keyStroke) },
            LinearLayout.LayoutParams(MATCH_PARENT, dp(1)))

        keyboard = KeyboardView(this).apply {
            this.palette = this@ImeService.palette
            this.rows = Layouts.letters
            this.zh = this@ImeService.zh
            this.textSpOverride = keyTextSp()
            onFeedback = { fbKey -> feedback(fbKey) }
            onKey = { key, long -> handleKey(key, long) }
        }
        val kbWrap = FrameLayout(this)
        kbWrap.addView(
            keyboard,
            FrameLayout.LayoutParams(MATCH_PARENT, dp(prefs.keyboardHeightDp))
        )
        etaPanel = EtaPanel(this, palette).apply {
            visibility = View.GONE
            onAction = { p -> runPrompt(p) }
            onPluginAction = { plugin, action -> runPluginAction(plugin, action) }
            onOpenEta = {
                openInEta(if (lastSource.isNotBlank()) lastSource else composing.toString())
            }
            onDismiss = { keyboard?.visibility = View.VISIBLE }
            onManage = { openSettings() }
        }
        kbWrap.addView(
            etaPanel,
            FrameLayout.LayoutParams(MATCH_PARENT, dp(prefs.keyboardHeightDp)).also {
                it.gravity = Gravity.BOTTOM
            }
        )
        // 独立面板宿主：剪贴板 / 常用语 / 功能宫格。与小布一致——铺满整块键盘区，
        // 不是候选栏里的一行。三者与 EtaPanel 互斥，谁显示谁盖住键盘。
        kbFrame = kbWrap
        panelHost = FrameLayout(this).apply { visibility = View.GONE }
        kbWrap.addView(
            panelHost,
            FrameLayout.LayoutParams(MATCH_PARENT, dp(prefs.keyboardHeightDp))
        )
        root.addView(kbWrap, LinearLayout.LayoutParams(MATCH_PARENT, dp(prefs.keyboardHeightDp)))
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
        palette = effectivePalette()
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
        applyBarChrome()
        if (pendingResult == null) showActionBar() else pendingResult?.let { showResult(it) }
        cacheClipboard()
    }

    override fun onFinishInput() {
        composing.setLength(0)
        candidates.clear()
        // 换输入框就落盘一次：全靠 5 秒定时器的话，进程被系统杀会丢掉最近的选词记忆
        if (this::pinyin.isInitialized) runCatching { pinyin.flush() }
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
            it.setKeyboardStyle(prefs.keyboardStyle)
            it.setToolbarVisible(prefs.kbToolbar)
            // key_text_sp：0 表示不覆盖，继续用键盘方案自带字号
            it.textSpOverride = keyTextSp()
            it.onToolbarAction = { act -> onToolbar(act) }
            it.onSwipeDown = { act -> handleSwipeDown(act) }
            it.rows = when {
                sym -> Layouts.symbols
                zh && Schemes.usesSemicolon(scheme) -> Layouts.letters27()
                else -> Layouts.lettersFor(it.keyboardStyle)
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
                val act = editorActionOf()
                if (act != 0) ic.performEditorAction(act) else sendKey(ic, KeyEvent.KEYCODE_ENTER)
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

    /**
     * 当前输入框的「回车」到底该干什么。
     *
     * 返回 0 = 换行（发 KEYCODE_ENTER）；
     * 返回 >0 = 输入框声明的 imeOptions 动作（搜索 / 发送 / 完成 / 下一项），走 performEditorAction。
     *
     * 为什么必须这么分：微信、搜索框这类输入框只认 performEditorAction，
     * 只发 KEYCODE_ENTER 会出现「键上写着发送、按下去什么都不发生」。
     * 判定顺序与 KeyboardView.enterActionLabel() 完全一致，避免标签与行为错位。
     */
    private fun editorActionOf(): Int {
        val info = currentInputEditorInfo ?: return 0
        val opts = info.imeOptions
        if (opts and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return 0
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        if (cls == InputType.TYPE_CLASS_TEXT &&
            (info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        ) return 0
        return when (val a = opts and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_NONE, EditorInfo.IME_ACTION_UNSPECIFIED -> 0
            else -> a
        }
    }

    private fun commitCandidate(ic: InputConnection, text: String) {
        ic.commitText(text, 1)
        learnFromCode(text)
        noteCommit(text)
        composing.setLength(0)
        showActionBar()
    }

    private fun commitRaw(ic: InputConnection) {
        if (composing.isEmpty()) return
        val word = candidates.firstOrNull() ?: composing.toString()
        ic.commitText(word, 1)
        learnFromCode(word)
        noteCommit(word)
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
        // 没选词、直接回车把按键串顶上去了（word 就是 code，例如 "gungao"）时不要记：
        // 记下去等于教它「这个码的正确答案是一串拼音」，下次这个码就再也出不来词了。
        if (word.equals(code, ignoreCase = true)) return
        if (word.length == code.length && word.all { it in 'a'..'z' || it in 'A'..'Z' }) return
        pinyin.learnByCode(code, scheme, word)
    }

    /** 记录这次上屏的词；只统计词频与所在应用，不出本机 */
    private fun noteCommit(text: String) {
        try {
            if (!prefs.personalEnabled || !prefs.personalLearning) return
            val pkg = currentInputEditorInfo?.packageName
            personal?.onCommit(text, pkg, prefs.scheme)
        } catch (_: Throwable) {
        }
    }

    // ---------------- 工具栏 / Eta 面板 ----------------

    private fun onToolbar(act: Int) {
        when (act) {
            0 -> showEta(Stage.MENU)
            1 -> showEta(Stage.PROMPTS)
            2 -> { hideEta(); showClipboard() }
            3 -> { hideEta(); toggleEmoji() }
            4 -> { hideEta(); showPhrases() }
            5 -> openSettings()
            6 -> requestHideSelf(0)
            7 -> showPanel(PANEL_TOOL)
        }
    }

    private fun showEta(stage: Stage) {
        val panel = etaPanel ?: return
        if (panel.visibility == View.VISIBLE) {
            hideEta()
            return
        }
        promptStore?.let { panel.update(it) }
        // 先塞上次扫到的缓存（密码框时清空，插件动作整段不显示），再后台刷新一次
        panel.updatePlugins(if (isPasswordField()) emptyList() else pluginCache)
        panel.show(stage)
        loadPlugins()
    }

    /**
     * 后台扫插件再回主线程刷新面板。scan() 会碰磁盘（还可能在首次初始化时写示例），
     * 绝不能在主线程同步跑。
     */
    private fun loadPlugins() {
        // 密码框里不展示插件动作，连扫描都省掉
        if (isPasswordField()) return
        io.post {
            val list = try {
                val store = PluginStore(this)
                store.scan().mapNotNull { p ->
                    // runnableActions 已按「插件启用 + 未被 plugin_actions_off 关掉 + 类型认识」筛过
                    val acts = try {
                        store.runnableActions(p)
                    } catch (_: Throwable) {
                        emptyList<PluginAction>()
                    }
                    if (acts.isEmpty()) null else p.copy(actions = acts)
                }
            } catch (_: Throwable) {
                emptyList()
            }
            ui.post {
                pluginCache = list
                etaPanel?.updatePlugins(if (isPasswordField()) emptyList() else list)
            }
        }
    }

    /** 当前输入框是不是密码框（与 onStartInputView 里「密码框不做任何 AI」同一个判断）。 */
    private fun isPasswordField(): Boolean {
        val type = currentInputEditorInfo?.inputType ?: return false
        return type and InputType.TYPE_TEXT_VARIATION_PASSWORD != 0
    }

    private fun hideEta() {
        val panel = etaPanel ?: return
        if (panel.visibility == View.VISIBLE) panel.hide()
    }

    private fun showPhrases() {
        showPanel(PANEL_PHRASES)
    }

    // ---------------- 独立面板（1.5.0 新）----------------

    /**
     * 打开一块独立面板。
     *
     * 面板铺满整个键盘区（和小布 `lib_input_clip_board_view.xml` 的 match_parent 一致），
     * 不是候选栏里的一行 chip。同一时间只允许一块；点同一个入口＝收起。
     */
    private fun showPanel(id: String) {
        val host = panelHost ?: return
        if (activePanelId == id) {
            hidePanel()
            return
        }
        hideEta()
        emojiPanel?.visibility = View.GONE

        val view: View = when (id) {
            PANEL_CLIP -> {
                val p = clipboardPanel ?: ClipboardPanel(
                    this, palette, prefs,
                    onPaste = { text ->
                        currentInputConnection?.commitText(text, 1)
                        noteCommit(text)
                        hidePanel()
                        showActionBar()
                    },
                    onAddToPhrase = { text ->
                        val cur = prefs.customPhrases
                        prefs.customPhrases =
                            if (cur.isBlank()) text else cur.trimEnd('\n') + "\n" + text
                        toast("已加入常用语")
                    },
                    onClose = { hidePanel() },
                ).also { clipboardPanel = it }
                p.show()
                p.view
            }

            PANEL_PHRASES -> {
                val p = phrasesPanel ?: PhrasesPanel(
                    this, palette, prefs,
                    onPaste = { text ->
                        currentInputConnection?.commitText(text, 1)
                        noteCommit(text)
                        hidePanel()
                        showActionBar()
                    },
                    onClose = { hidePanel() },
                    onEdit = {
                        hidePanel()
                        openSettings()
                    },
                ).also { phrasesPanel = it }
                p.show()
                p.view
            }

            else -> {
                val p = toolPanel ?: ToolPanel(
                    this, palette,
                    onAction = { action -> onToolAction(action) },
                    onClose = { hidePanel() },
                ).also { toolPanel = it }
                p.show()
                p.view
            }
        }

        host.removeAllViews()
        host.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        host.visibility = View.VISIBLE
        activePanelId = id
    }

    private fun hidePanel() {
        panelHost?.visibility = View.GONE
        panelHost?.removeAllViews()
        activePanelId = null
        // 下次打开重建实例：配色可能被设置页改过，数据也必须是新的
        clipboardPanel = null
        phrasesPanel = null
        toolPanel = null
    }

    private fun onToolAction(action: String) {
        hidePanel()
        when (action) {
            "emoji" -> toggleEmoji()
            "clip" -> showClipboard()
            "phrase" -> showPhrases()
            "ai" -> showEta(Stage.MENU)
            // 下面四项都要落在设置页的具体 tab 上：统一丢到首页会让用户自己再找一遍，
            // 点了「外观」直接进美化、点了「Root 工具」直接进设置，才算真的「点得通」。
            "layout" -> openSettings(2)
            "look" -> openSettings(2)
            "root" -> openSettings(3)
            "settings" -> openSettings(0)
            else -> openSettings(0)
        }
    }

    /** 一条提示词（内置动作或自定义模板）走一遍 Eta */
    private fun runPrompt(p: Prompt) {
        val ic = currentInputConnection ?: return
        lastIc = ic
        val sel = ic.getSelectedText(0)?.toString()
        var src = if (!sel.isNullOrEmpty()) sel
        else ic.getTextBeforeCursor(400, 0)?.toString().orEmpty()
        src = src.trim()
        if (src.isEmpty()) {
            toast("先输入或选中一段文字")
            return
        }
        lastSource = src
        replaceSource = !sel.isNullOrEmpty() || p.id != "continue"
        val store = promptStore ?: PromptStore(this).also { promptStore = it }
        hideEta()
        requestAugmented(store.render(p, src), src)
    }

    /**
     * 基础 prompt 先过 SkillStore.augment（命中触发词就把 skill 正文拼到前面）。
     *
     * 线程：SkillStore 所有方法都会碰磁盘，必须后台算；requestText 里要 showBusy 动 View，
     * 必须回主线程。任何异常都退化成原 base —— 坏的 skill 文件不能把提示词卡死。
     */
    private fun requestAugmented(base: String, text: String) {
        val seq = ++promptSeq
        io.post {
            val finalPrompt = try {
                SkillStore(this).augment(base, text)
            } catch (_: Throwable) {
                base
            }
            ui.post { if (seq == promptSeq) requestText(finalPrompt) }
        }
    }

    /**
     * 面板里点了某条插件动作：按 type 分派到 Eta / 直接上屏 / 打开链接。
     * 密码框一律不执行（面板本来也不列，这里是第二道闸）。
     */
    private fun runPluginAction(plugin: Plugin, action: PluginAction) {
        if (isPasswordField()) return
        val ic = currentInputConnection
        when (action.type) {
            PluginAction.TYPE_PROMPT -> {
                if (ic == null) {
                    toast("输入框已失效，点一下输入框再试")
                    return
                }
                lastIc = ic
                val src = sourceOf(ic)
                if (src.isEmpty()) {
                    toast("先输入或选中一段文字")
                    return
                }
                lastSource = src
                // 插件 prompt 的产出是对原文的改写，插入时替换掉原文（与内置动作同口径）
                replaceSource = true
                hideEta()
                val tpl = action.payload
                val seq = ++promptSeq
                io.post {
                    val filled = try {
                        PluginStore.fill(tpl, src)
                    } catch (_: Throwable) {
                        tpl
                    }
                    ui.post { if (seq == promptSeq) requestText(filled) }
                }
            }

            PluginAction.TYPE_TEXT -> {
                if (ic == null) {
                    toast("输入框已失效，点一下输入框再试")
                    return
                }
                val src = sourceOf(ic)
                hideEta()
                val text = try {
                    PluginStore.fill(action.payload, src)
                } catch (_: Throwable) {
                    action.payload
                }
                if (text.isEmpty()) return
                try {
                    ic.commitText(text, 1)
                } catch (t: Throwable) {
                    toast("上屏失败：${t.message ?: t.javaClass.simpleName}")
                    return
                }
                showActionBar()
            }

            PluginAction.TYPE_URL -> {
                val src = ic?.let { sourceOf(it) }.orEmpty()
                hideEta()
                val url = try {
                    PluginStore.fill(action.payload, Uri.encode(src))
                } catch (_: Throwable) {
                    action.payload
                }.trim()
                if (url.isEmpty()) {
                    toast("「${plugin.name}」的链接是空的，无法打开")
                    return
                }
                try {
                    startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(url))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (t: Throwable) {
                    toast("打开链接失败：${t.message ?: t.javaClass.simpleName}")
                }
            }

            else -> toast("「${plugin.name}」的动作类型不认识：${action.type}")
        }
    }

    /** 取源文本：优先选中，否则光标前 400 字（去首尾空白）。 */
    private fun sourceOf(ic: InputConnection): String {
        val sel = ic.getSelectedText(0)?.toString()
        val raw = if (!sel.isNullOrEmpty()) sel
        else ic.getTextBeforeCursor(400, 0)?.toString().orEmpty()
        return raw.trim()
    }

    // ---------------- 顶栏 ----------------

    private fun clearBar() {
        bar?.removeAllViews()
    }

    // ---------------- 设置读取（与 Prefs 同一份 eta_ime，按实际写入类型兼容） ----------------

    private fun cfgValue(key: String): Any? = runCatching { cfgSp.all[key] }.getOrNull()

    private fun cfgBool(key: String, def: Boolean): Boolean = when (val v = cfgValue(key)) {
        is Boolean -> v
        is String -> v.equals("true", true) || v == "1"
        is Int -> v != 0
        is Long -> v != 0L
        else -> def
    }

    private fun cfgInt(key: String, def: Int): Int = when (val v = cfgValue(key)) {
        is Int -> v
        is Long -> v.toInt()
        is Float -> v.toInt()
        is String -> v.toIntOrNull() ?: def
        else -> def
    }

    private fun cfgFloat(key: String, def: Float): Float = when (val v = cfgValue(key)) {
        is Float -> v
        is Int -> v.toFloat()
        is Long -> v.toFloat()
        is String -> v.toFloatOrNull() ?: def
        else -> def
    }

    private fun cfgStr(key: String, def: String): String = when (val v = cfgValue(key)) {
        is String -> v
        else -> def
    }

    /** 候选条总开关（show_cand_bar，默认 true） */
    private fun showCandBar(): Boolean = cfgBool("show_cand_bar", true)

    /** 候选条高度（bottom_bar_dp，默认 50；设置页滑杆 44–64，这里放宽兜底防脏值） */
    private fun bottomBarDp(): Int = cfgInt("bottom_bar_dp", 50).coerceIn(24, 96)

    /** 底栏样式（bottom_bar_mode：follow 跟随系统 / custom 自定义；兼容 compact、full 别名） */
    private fun bottomBarMode(): String = cfgStr("bottom_bar_mode", "follow").lowercase()

    /** 空态是否隐藏占位提示（hide_cand_placeholder，默认 false） */
    private fun hideCandPlaceholder(): Boolean = cfgBool("hide_cand_placeholder", false)

    /** 键名字号（key_text_sp，设置页以 Int 写入；<=0 表示用方案默认） */
    private fun keyTextSp(): Float = cfgFloat("key_text_sp", 0f).takeIf { it > 0f } ?: 0f

    /** bottom_bar_mode 决定候选条左右内边距：紧凑 3dp / 跟随系统 6dp / 宽松 14dp */
    private fun barSidePadDp(): Int = when (bottomBarMode()) {
        "compact", "tight", "narrow" -> 3
        "full", "wide", "loose", "expand", "custom" -> 14
        else -> 6
    }

    /** 统一收口候选条高度与左右内边距：每次改完 bar 内容调用一次 */
    private fun applyBarChrome() {
        val b = bar ?: return
        val side = dp(barSidePadDp())
        if (b.paddingLeft != side) b.setPadding(side, 0, side, 0)
        val scroll = barScroll ?: return
        val host = barHost
        // show_cand_bar 运行中切换也要即时生效：关掉时从根布局摘掉，打开时插回最上面
        if (showCandBar()) {
            if (scroll.parent == null && host != null) {
                host.addView(scroll, 0, LinearLayout.LayoutParams(MATCH_PARENT, dp(bottomBarDp())))
            }
        } else {
            if (scroll.parent != null) host?.removeView(scroll)
            return
        }
        val lp = scroll.layoutParams as? LinearLayout.LayoutParams ?: return
        // 有条目（候选 / 动作 / 提示）按 bottom_bar_dp 撑高；真正的空条收成 0，不留死白
        val h = if (b.childCount > 0) dp(bottomBarDp()) else 0
        if (lp.height != h) {
            lp.height = h
            scroll.layoutParams = lp
        }
    }

    /** 候选条空态：默认给一条轻提示；hide_cand_placeholder=true 时什么都不放，整条随之收起 */
    private fun showEmptyBar() {
        val b = bar ?: return
        clearBar()
        if (!hideCandPlaceholder()) {
            b.addView(barHint("候选 · 动作会显示在这里"))
        }
        applyBarChrome()
    }

    /** 候选条里的轻提示文字，不参与点击 */
    private fun barHint(text: String): TextView {
        return TextView(this).apply {
            setText(text)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(palette.textMuted)
            isSingleLine = true
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT)
        }
    }

    // ---------------- 剪贴板增强 ----------------

    /** 一条剪贴板记录：纯文本，或非文本（图片 / 文件）的占位信息 */
    private data class ClipEntry(
        val image: Boolean,
        val text: String = "",
        val label: String = "",
        val uri: String = "",
        val bytes: Long = -1L,
    )

    private fun encodeClip(e: ClipEntry): String =
        if (e.image) "$CLIP_IMG${e.label}$CLIP_IMG${e.uri}$CLIP_IMG${e.bytes}" else e.text

    private fun decodeClip(raw: String): ClipEntry? {
        if (!raw.startsWith(CLIP_IMG)) {
            return if (raw.isNotBlank()) ClipEntry(false, text = raw) else null
        }
        val parts = raw.removePrefix(CLIP_IMG).split(CLIP_IMG)
        if (parts.size < 3) return null
        return ClipEntry(true, label = parts[0], uri = parts[1], bytes = parts[2].toLongOrNull() ?: -1L)
    }

    /** 读当前剪贴板首条：纯文本返回文本，图片/文件返回占位条目 */
    private fun readPrimaryClip(): ClipEntry? {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        val item = clip.getItemAt(0) ?: return null
        val mime = runCatching { clip.description.getMimeType(0) }.getOrNull().orEmpty()
        val hasText = !item.text.isNullOrEmpty() || !item.htmlText.isNullOrEmpty()
        if (!hasText && (mime.startsWith("image/") || item.uri != null || mime.startsWith("application/"))) {
            val label = if (mime.startsWith("image/")) "图片" else "文件"
            return ClipEntry(
                image = true,
                label = label,
                uri = item.uri?.toString().orEmpty(),
                bytes = clipSize(item.uri),
            )
        }
        val text = runCatching { item.coerceToText(this)?.toString() }.getOrNull()
        if (text.isNullOrBlank()) return null
        return ClipEntry(false, text = text)
    }

    /** 图片/文件条目大小：先问 ContentResolver，问不到再退回 AssetFileDescriptor */
    private fun clipSize(uri: Uri?): Long {
        if (uri == null) return -1L
        val fromProvider = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
            }
        }.getOrNull()
        if (fromProvider != null && fromProvider > 0L) return fromProvider
        return runCatching {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        }.getOrNull()?.takeIf { it > 0L } ?: -1L
    }

    private fun sizeText(bytes: Long): String = when {
        bytes <= 0L -> "大小未知"
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
        else -> "${(bytes / 1024L).coerceAtLeast(1L)} KB"
    }

    /** 历史条数：clipUnlimitedTime=true 20 条，false 8 条 */
    private fun clipHistoryLimit(): Int = if (prefs.clipUnlimitedTime) 20 else 8

    /** 纯文本剪贴条目：上下内边距取 clipPaddingDp */
    private fun clipTextChip(text: String, padV: Int, onClick: () -> Unit): TextView {
        val pad = padV.coerceIn(2, 24)
        return TextView(this).apply {
            setText(text)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
            isSingleLine = true
            setTextColor(palette.text)
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(pad), dp(11), dp(pad))
            background = GradientDrawable().apply {
                setColor(palette.keyFunc)
                cornerRadius = dp(15).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also {
                it.marginStart = dp(4)
                it.marginEnd = dp(4)
            }
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    /**
     * 图片 / 文件条目：没有图片渲染实现，用「【图片】· 大小」文本卡代替。
     * clipImageRows(one/two) 决定卡高与单双行，clipImageAlign 决定卡内文字左右对齐，
     * clipPaddingDp 决定上下内边距。
     */
    private fun clipImageCard(e: ClipEntry, padV: Int, twoRows: Boolean, align: Int, onClick: () -> Unit): TextView {
        val pad = padV.coerceIn(2, 24)
        val label = e.label.ifBlank { "图片" }
        val size = sizeText(e.bytes)
        val cardW = dp(if (twoRows) 132 else 118)
        val cardH = dp(if (twoRows) 40 else 20) + dp(pad) * 2
        val body = if (twoRows) "【$label】\n$size" else "【$label】· $size"
        return TextView(this).apply {
            setText(body)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(palette.textMuted)
            maxLines = if (twoRows) 2 else 1
            isSingleLine = !twoRows
            includeFontPadding = false
            gravity = align or Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(pad), dp(10), dp(pad))
            background = GradientDrawable().apply {
                setColor(palette.keyFunc)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), palette.keyStroke)
            }
            layoutParams = LinearLayout.LayoutParams(cardW, cardH).also {
                it.marginStart = dp(4)
                it.marginEnd = dp(4)
            }
            isClickable = true
            setOnClickListener { onClick() }
        }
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
            // 动作条总开关关掉：不铺任何动作 chip；hide_cand_placeholder=false 时只留一条轻提示，
            // true 时条内放空、高度由 applyBarChrome 收成 0，不残留一条死白
            showEmptyBar()
            return
        }
        pendingResult = null
        clearBar()
        AiAction.values().forEach { action ->
            b.addView(chip(action.label, palette.keyFunc, palette.accent) { runAction(action) })
        }
        b.addView(chip("剪贴板", palette.keyFunc, palette.textMuted) { showClipboard() })
        b.addView(chip("⚙", Color.TRANSPARENT, palette.textMuted) { openSettings() })
        applyBarChrome()
    }

    private fun showBusy(label: String) {
        val b = bar ?: return
        clearBar()
        b.addView(chip(label, palette.keyFunc, palette.text))
        b.addView(chip("取消", palette.keyFunc, palette.error) { requestSeq++; showActionBar() })
        applyBarChrome()
    }

    private fun showError(msg: String?) {
        val b = bar ?: return
        clearBar()
        val text = (msg ?: "未知错误").replace('\n', ' ').let { if (it.length > 70) it.take(70) + "…" else it }
        b.addView(chip("⚠ $text", palette.keyFunc, palette.error))
        b.addView(chip("返回", palette.keyFunc, palette.text) { showActionBar() })
        applyBarChrome()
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
        applyBarChrome()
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
        applyBarChrome()
    }

    private fun showClipboard() {
        cacheClipboard()
        showPanel(PANEL_CLIP)
    }

    private fun cacheClipboard() {
        try {
            val entry = readPrimaryClip() ?: return
            // clipShowImages=false 只保留纯文本：非文本 clip 不进历史，也不在面板出现
            if (entry.image && !prefs.clipShowImages) return
            var raw = encodeClip(entry)
            // clipUnlimitedChars=false 才按 2000 字截断；true 保留全文
            if (!entry.image && !prefs.clipUnlimitedChars && raw.length > CLIP_TEXT_LIMIT) {
                raw = raw.take(CLIP_TEXT_LIMIT)
            }
            if (raw.isBlank()) return
            val list = prefs.clipboardHistory.split(CLIP_SEP).filter { it.isNotBlank() }.toMutableList()
            list.remove(raw)
            list.add(0, raw)
            // clipUnlimitedTime=true 存 20 条，false 存 8 条
            prefs.clipboardHistory = list.take(clipHistoryLimit()).joinToString(CLIP_SEP)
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
        requestText(action.build(src))
    }

    /** 直接把最终 user 消息发给 Eta（自定义提示词走这条） */
    private fun requestText(user: String) {
        if (!prefs.configured) {
            showError("还没配置模型：设置里「从 Eta 导入」或侧载 config.json")
            return
        }
        val seq = ++requestSeq
        showBusy("Eta 正在想…")
        val system = AiAction.systemPrompt(prefs)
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

    private fun openSettings(tab: Int = 0) {
        try {
            startActivity(
                Intent(this, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("tab", tab)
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
        try {
            personal?.onKey()
        } catch (_: Throwable) {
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
        applyBarChrome()
    }

    private fun toggleEmoji() {
        val panel = emojiPanel ?: return
        val showing = panel.visibility == View.VISIBLE
        panel.visibility = if (showing) View.GONE else View.VISIBLE
        keyboard?.visibility = if (showing) View.VISIBLE else View.GONE
        // show_cand_bar=false 时 barScroll 本来就没挂到视图树上，别在这里把它翻出来
        if (showCandBar()) barScroll?.visibility = if (showing) View.VISIBLE else View.GONE
    }

    override fun onDestroy() {
        if (this::pinyin.isInitialized) runCatching { pinyin.flush() }
        runCatching { fx?.release() }
        fx = null
        // 后台线程用完就收；已排队的任务会跑完再退出
        runCatching { ioThread?.quitSafely() }
        ioThread = null
        super.onDestroy()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()


    private companion object {
        const val MATCH_PARENT = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP_CONTENT = ViewGroup.LayoutParams.WRAP_CONTENT

        /** Prefs 用的设置文件名，与 data/Prefs.kt 保持一致 */
        const val CFG_FILE = "eta_ime"

        /** 剪贴板历史的条目分隔符（与旧版本地格式相同） */
        const val CLIP_SEP = "\u0001"

        /** 图片 / 文件条目的编码前缀，纯文本条目不会以它开头 */
        const val CLIP_IMG = "\u0002"

        /** clipUnlimitedChars=false 时的文本长度上限 */
        const val CLIP_TEXT_LIMIT = 2000

        // 独立面板 id（1.5.0）
        const val PANEL_CLIP = "clip"
        const val PANEL_PHRASES = "phrase"
        const val PANEL_TOOL = "tool"
    }
}
