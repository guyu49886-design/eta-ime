package com.eta.ime.ui.tabs

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.eta.ime.ai.EtaClient
import com.eta.ime.ai.Prompt
import com.eta.ime.ai.PromptStore
import com.eta.ime.crash.CrashLogger
import com.eta.ime.data.Prefs
import com.eta.ime.root.RootTools
import com.eta.ime.ui.Icons
import com.eta.ime.ui.ImeState
import com.eta.ime.ui.NavHost
import com.eta.ime.ui.Switch
import com.eta.ime.ui.Tokens
import com.eta.ime.ui.Ui
import com.eta.ime.update.Updater
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「设置」Tab：一级入口 + 8 个二级页。
 *
 * 只做编排：卡片、行、开关、分段、滑杆、按钮全部走 [Ui] 的那套组件，
 * 颜色只取 [Tokens]，图标只取 [Icons]。这里不新建 drawable、不改主题、不写死色值。
 *
 * 约定：
 *  - 所有文件 / 网络 / su 调用都在后台线程，结果 [Handler] 回主线程再动 View；
 *  - 二级页的「刷新」= 清空 col 重新渲染，避免页面栈里堆出多份同名牌；
 *  - 失败不抛异常，统一翻译成可读中文文案落在卡片或 toast 上。
 */
object SysTab {

    private val main = Handler(Looper.getMainLooper())

    /** 日志等级 → 中文口径，键与 Prefs.logLevel 的取值一致 */
    private val LOG_TEXT = mapOf(
        "DEBUG" to "详细",
        "INFO" to "常规",
        "WARN" to "仅警告",
        "ERROR" to "仅错误",
    )

    // ------------------------------------------------------------------ 一级页

    fun build(nav: NavHost, prefs: Prefs, col: LinearLayout) {
        val ui = nav.ui

        ui.section(col, "模块设置", 6)
        ui.row(col, Icons.PALETTE, "外观设置", "深浅色与动态配色", null, true, 5) {
            pageLook(nav, prefs)
        }
        ui.row(
            col, Icons.GEAR, "日志等级",
            "当前：${logLabel(prefs.logLevel)}", null, true, 5
        ) {
            pageLog(nav, prefs)
        }
        ui.row(col, Icons.DOWNLOAD, "导出诊断包", "采集输入法日志与设备信息", null, true, 5) {
            pageDiag(nav, prefs)
        }

        ui.section(col, "高级", 22)
        ui.row(col, Icons.ROOT, "Root 工具", "默认输入法、备份与设备诊断", null, true, 5) {
            pageRoot(nav, prefs)
        }
        ui.row(col, Icons.SPARKLE, "AI 提示词", "管理键盘上「交给 Eta」的动作", null, true, 5) {
            openPrompts(nav, prefs)
        }
        ui.row(col, Icons.LINK, "Eta 连接", "后端地址、密钥与模型", null, true, 5) {
            openEta(nav, prefs)
        }
        // 三套扩展体系：插件动作 / 关键词 Skill / 本机记忆，页面都在 ExtTab，这里只放入口
        ui.row(col, Icons.LAYERS, "插件", "自定义动作：提示词、上屏或打开链接", null, true, 5) {
            ExtTab.openPlugins(nav)
        }
        ui.row(col, Icons.BOOK, "Skill", "关键词触发的指令模板，带命中测试", null, true, 5) {
            ExtTab.openSkills(nav)
        }
        ui.row(col, Icons.NOTE, "记忆", "本机词频统计、导出与清空", null, true, 5) {
            ExtTab.openMemory(nav)
        }

        ui.section(col, "关于", 22)
        ui.row(col, Icons.SHIELD, "协议与隐私", "用户协议、隐私政策与开源声明", null, true, 5) {
            pageTerms(nav, prefs)
        }
        ui.row(col, Icons.BELL, "关于 Eta 输入法", "版本与构建信息", null, true, 5) {
            pageAbout(nav, prefs)
        }
    }

    /** 供「主页」Tab 直接跳到 Eta 连接设置 */
    fun openEta(nav: NavHost, prefs: Prefs) = pageEta(nav, prefs)

    /** 供「主页」Tab 直接跳到 AI 提示词管理 */
    fun openPrompts(nav: NavHost, prefs: Prefs) = pagePrompts(nav, prefs)

    // ------------------------------------------------------------------ 1 外观

    private fun pageLook(nav: NavHost, prefs: Prefs) {
        val ui = nav.ui

        nav.open("外观设置", null, null) { s ->
            val col = s.col
            ui.section(col, "主题", 8)
            ui.segmentRow(
                col, "深浅色",
                listOf("auto" to "跟随系统", "light" to "浅色", "dark" to "深色"),
                prefs.darkMode, 5
            ) { v ->
                prefs.darkMode = v
                ui.toast("下次进入设置页生效")
            }
            ui.toggleRow(
                col, "动态取色", "键盘主色跟随系统强调色，重开键盘生效",
                prefs.dynamicColor, 5
            ) { on ->
                prefs.dynamicColor = on
                ui.toast("下次键盘弹出时生效")
            }
            ui.hint(col, "深浅色要等设置页重建后才生效，这里不立刻重启界面，免得编辑到一半被弹回；动态取色只改键盘的强调色，不动键帽与正文色。")
        }
    }

    // ------------------------------------------------------------------ 2 日志等级

    private fun pageLog(nav: NavHost, prefs: Prefs) {
        val ui = nav.ui
        val levels = listOf(
            Triple("DEBUG", "详细", "记录每次按键、候选刷新与引擎耗时，只在排障时开，日志量最大"),
            Triple("INFO", "常规", "记录启动、切换输入法、Root 操作等关键事件，日常够用"),
            Triple("WARN", "仅警告", "只记录异常但不影响使用的问题，日志很短"),
            Triple("ERROR", "仅错误", "只记录导致功能失败的严重错误，几乎不产出日志"),
        )

        nav.open("日志等级", null, null) { s ->
            var render: (() -> Unit)? = null
            val rebuild: () -> Unit = { render?.invoke() }

            render = {
                s.col.removeAllViews()
                val col = s.col
                ui.section(col, "日志等级", 8)
                val cur = prefs.logLevel.uppercase(Locale.US)
                for ((id, name, desc) in levels) {
                    ui.row(
                        col, Icons.GEAR, "$id $name", desc,
                        if (cur == id) "✓" else null, false, 5
                    ) {
                        prefs.logLevel = id
                        rebuild()
                        ui.toast("日志等级：$id $name")
                    }
                }
                ui.hint(col, "日志只写本机（/data/data/com.eta.ime/files 与 logcat），不联网、不上传。导出诊断包时会带上最近 200 行。")
                ui.hint(col, "等级越高越安静：选 ERROR 时排障信息会很少，需要复现问题时先切到 DEBUG。")
                ui.hint(col, "DEBUG 会写更多内容，排查完建议调回 INFO。")
            }
            rebuild()
        }
    }

    // ------------------------------------------------------------------ 3 导出诊断包

    private fun pageDiag(nav: NavHost, prefs: Prefs) {
        val ui = nav.ui
        val app = ui.a
        val tools = RootTools(app)

        var busy = false
        var rootOk: Boolean? = null
        var askedRoot = false
        var report: String? = null
        var reportOk = false
        var render: (() -> Unit)? = null
        val rebuild: () -> Unit = { render?.invoke() }

        fun probeRoot() {
            if (askedRoot) return
            askedRoot = true
            Thread {
                val ok = try {
                    tools.available()
                } catch (t: Throwable) {
                    CrashLogger.log(app, "SysTab.diag.root", t)
                    false
                }
                main.post {
                    rootOk = ok
                    rebuild()
                }
            }.start()
        }

        fun start() {
            if (busy) return
            busy = true
            report = null
            rebuild()
            Thread {
                var ok = false
                var text = ""
                try {
                    val r = tools.exportDiagnostics()
                    ok = r.ok
                    text = if (r.ok) r.out else r.out.take(200)
                    rootOk = tools.available()
                    askedRoot = true
                } catch (t: Throwable) {
                    CrashLogger.log(app, "SysTab.diag.export", t)
                    text = "调用失败：${t.message ?: t.javaClass.simpleName}".take(200)
                }
                main.post {
                    busy = false
                    reportOk = ok
                    report = text
                    rebuild()
                    ui.toast(if (ok) "已导出：${text.take(64)}" else "导出失败：${text.take(48)}")
                }
            }.start()
        }

        nav.open("导出诊断包", Icons.DOWNLOAD, { start() }) { s ->
            render = {
                s.col.removeAllViews()
                val col = s.col
                ui.section(col, "采集内容", 8)
                noteCard(
                    ui, col, "里面有什么",
                    "版本号、ROM 与 ABI、当前默认输入法与已启用输入法、dumpsys input_method 里与本输入法相关的 40 行，" +
                        "以及带 EtaIME / EtaBack 标签的最近 200 行 logcat。不包含输入内容、剪贴板、账号或密钥。"
                )
                ui.primaryButton(col, if (busy) "采集中…" else "开始采集", 12) { start() }
                if (report != null) {
                    ui.section(col, if (reportOk) "结果" else "错误", 18)
                    noteCard(
                        ui, col,
                        if (reportOk) "已生成本地文件" else "导出没有成功",
                        report ?: ""
                    )
                }
                ui.section(col, "状态", 18)
                ui.row(
                    col, null, "Root 状态", null,
                    when (rootOk) {
                        true -> "已获取"
                        false -> "不可用"
                        else -> "检测中…"
                    },
                    false, 5, null
                )
                ui.hint(col, "文件写到 /data/local/tmp/eta/diag/diag-<时间戳>.txt，权限 644，直接用文件管理器或 adb 取走即可。")
                ui.hint(col, "右上角同一个按钮也是「开始采集」，只是省得往下滑。")
                probeRoot()
            }
            rebuild()
        }
    }

    // ------------------------------------------------------------------ 4 Root 工具

    private fun pageRoot(nav: NavHost, prefs: Prefs) {
        val ui = nav.ui
        val app = ui.a
        val tools = RootTools(app)

        var busy = false
        var loaded = false
        var rootOk: Boolean? = null
        var defIme = ""
        var fg = ""
        var imes: List<String> = emptyList()
        var render: (() -> Unit)? = null
        val rebuild: () -> Unit = { render?.invoke() }

        fun load() {
            Thread {
                var ok = false
                var def = ""
                var front = ""
                var list: List<String> = emptyList()
                try {
                    ok = tools.available()
                    if (ok) {
                        def = tools.getDefaultIme()
                        front = tools.foregroundPackage()
                        list = tools.listEnabledImes()
                    } else {
                        // 没有 Root 时用输入法框架的公开接口兜底，至少让这两行不是空的「—」
                        def = ImeState.rememberedDefault()
                        list = ImeState.allEnabled(app)
                    }
                } catch (t: Throwable) {
                    CrashLogger.log(app, "SysTab.root.load", t)
                }
                main.post {
                    rootOk = ok
                    defIme = def
                    fg = front
                    imes = list
                    loaded = true
                    rebuild()
                }
            }.start()
        }

        fun act(label: String, call: () -> RootTools.Result) {
            if (busy) return
            busy = true
            rebuild()
            Thread {
                var ok = false
                var out = ""
                try {
                    val r = call()
                    ok = r.ok
                    out = r.out
                } catch (t: Throwable) {
                    CrashLogger.log(app, "SysTab.root.$label", t)
                    out = "调用失败：${t.message ?: t.javaClass.simpleName}"
                }
                main.post {
                    busy = false
                    ui.toast(if (ok) "$label：${out.take(56)}" else "$label 失败：${out.take(80)}")
                    rebuild()
                    load()
                }
            }.start()
        }

        fun backup() {
            if (busy) return
            val dir = app.getExternalFilesDir(null) ?: File(app.filesDir, "backup")
            runCatching { dir.mkdirs() }
            val f = File(dir, "eta_ime-${stamp()}.xml")
            act("备份配置") { tools.backupPrefs(f) }
        }

        /** 跳到 KernelSU / Magisk / APatch 管理器，让用户在超级用户列表里给本应用授权 */
        fun openKsu() {
            val cands = listOf(
                "me.weishu.kernelsu",
                "com.topjohnwu.magisk",
                "me.bmax.apatch",
                "com.dergoogler.mmrl",
            )
            // 设置页可能跑在虚拟屏上：必须把「启动到哪块屏」显式钉回当前屏。
            // 否则 NEW_TASK 按默认显示器解析，等于把用户界面切走（表现为「点了没反应」）。
            val disp = runCatching { app.display?.displayId ?: 0 }.getOrDefault(0)
            for (p in cands) {
                val i = app.packageManager.getLaunchIntentForPackage(p) ?: continue
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val ok = runCatching {
                    val opts = android.app.ActivityOptions.makeBasic()
                    opts.setLaunchDisplayId(disp)
                    app.startActivity(i, opts.toBundle())
                    true
                }.getOrElse {
                    // 个别 ROM 不接受 launchDisplayId，退回普通启动，至少让用户看到管理器
                    runCatching { app.startActivity(i); true }.getOrDefault(false)
                }
                if (ok) return
            }
            ui.toast("没找到 KernelSU / Magisk 管理器")
        }

        nav.open("Root 工具", Icons.ROOT, null) { s ->
            render = {
                s.col.removeAllViews()
                val col = s.col
                when (rootOk) {
                    true -> stateCard(
                        ui, col, "Root 已就绪",
                        "su -c id -u 返回 0，下面每个按钮都会真实执行系统命令", Tokens.accent
                    )
                    false -> {
                        stateCard(
                            ui, col, "未获取 Root",
                            "本应用还没拿到 su 授权。到 KernelSU / Magisk 的「超级用户」列表里给「Eta 输入法」打开开关，" +
                                "回来点重新检测即可。没授权的按钮仍可点，失败时会说明原因。",
                            Tokens.danger
                        )
                        ui.secondaryButton(col, "打开 KernelSU 管理器", 8) { openKsu() }
                        ui.secondaryButton(col, "立即请求 Root 授权", 8) {
                            // su 一跑，KernelSU 自己的授权弹窗就出来了 —— 这比让用户去管理器里翻列表快。
                            // 注意弹窗由系统决定落在哪块屏，虚拟屏里看不到，要在主屏确认。
                            Thread {
                                val ok = runCatching { tools.available() }.getOrDefault(false)
                                main.post {
                                    ui.toast(
                                        if (ok) "已获得 Root 权限"
                                        else "仍未授权：KernelSU 的弹窗只在主屏出现，请先点亮主屏再点一次"
                                    )
                                    rootOk = ok
                                    loaded = false
                                    rebuild()
                                    load()
                                }
                            }.start()
                        }
                        ui.secondaryButton(col, "打开系统输入法设置", 8) {
                            // 没有 Root 时「设为默认」做不了，系统设置页是唯一能自己动手的地方
                            runCatching {
                                val i = Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS)
                                val opts = android.app.ActivityOptions.makeBasic()
                                opts.setLaunchDisplayId(
                                    runCatching { app.display?.displayId ?: 0 }.getOrDefault(0)
                                )
                                app.startActivity(i, opts.toBundle())
                            }.onFailure { ui.toast("打不开系统输入法设置：${it.message}") }
                        }
                        ui.secondaryButton(col, "重新检测", 8) {
                            rootOk = null
                            rebuild()
                            load()
                        }
                    }
                    else -> stateCard(ui, col, "正在检测 Root…", "读一次 su -c id -u，最多等 6 秒", Tokens.muted)
                }

                ui.section(col, "输入法", 18)
                ui.primaryButton(col, "设为默认输入法", 4) {
                    act("设为默认输入法") { tools.setDefaultIme() }
                }
                ui.secondaryButton(col, "启用本输入法", 8) {
                    act("启用本输入法") { tools.enableIme() }
                }
                ArmedButton(ui, "强制重启输入法", "再点一次确认重启") {
                    act("强制重启输入法") { tools.restartIme() }
                }.addTo(col, 8)
                ui.hint(col, "强制重启会先 force-stop 本进程，设置页可能跟着退出，属于预期行为。")

                ui.section(col, "备份与诊断", 18)
                ui.secondaryButton(col, "备份配置到本地", 4) { backup() }
                ui.secondaryButton(col, "导出诊断包", 8) {
                    act("导出诊断包") { tools.exportDiagnostics() }
                }
                ui.hint(col, "备份写到 Android/data/com.eta.ime/files/eta_ime-<时间戳>.xml，只复制 shared_prefs，不动其它数据。")

                ui.section(col, "设备状态", 18)
                kvCard(
                    ui, col, "当前默认输入法",
                    when {
                        !loaded -> "读取中…"
                        defIme.isBlank() -> "需 Root 才能读取（系统限制，非故障）"
                        else -> defIme
                    },
                    mono = true
                )
                kvCard(
                    ui, col, "前台应用包名",
                    when {
                        !loaded -> "读取中…"
                        fg.isBlank() -> "需 Root 才能读取"
                        else -> fg
                    },
                    mono = true
                )
                kvCard(
                    ui, col, "已启用输入法",
                    when {
                        !loaded -> "读取中…"
                        imes.isEmpty() -> "系统没返回启用的输入法（先去系统设置里勾选）"
                        else -> imes.joinToString("\n")
                    },
                    mono = true
                )
                ui.secondaryButton(col, if (busy) "执行中…" else "重新检测", 12) { load() }
                ui.hint(col, "以上三项都来自系统实测，不会写入任何东西。没有 Root 时前两项读不到是系统限制；「已启用输入法」走输入法框架的公开接口，不需要 Root。")
            }
            rebuild()
            if (!loaded) load()
        }
    }

    // ------------------------------------------------------------------ 5 AI 提示词

    private fun pagePrompts(nav: NavHost, prefs: Prefs) {
        val ui = nav.ui
        val store = PromptStore(ui.a)

        nav.open("AI 提示词", null, null) { s ->
            var render: (() -> Unit)? = null
            val rebuild: () -> Unit = { render?.invoke() }

            render = {
                s.col.removeAllViews()
                val col = s.col
                val all = store.all()
                ui.section(col, "键盘动作 ${all.count { it.enabled }}/${all.size} 已启用", 8)
                for (p in all) promptRow(ui, col, p, store, rebuild)
                ui.hint(col, "开关决定这条动作是否出现在键盘「交给 Eta」面板里；内置条目不可删、不可改模板，只能停用。")
                ui.hint(col, "长按自定义条目可直接删除。")
                ui.primaryButton(col, "新增提示词", 14) {
                    addPrompt(nav, prefs, store, rebuild)
                }
                ArmedButton(ui, "恢复内置", "再点一次确认清空自定义") {
                    store.reset()
                    rebuild()
                    ui.toast("已恢复内置 6 条，自定义条目已清空")
                }.addTo(col, 8)
                ui.hint(col, "模板里用 {text} 代表输入框内容，发送时整段替换。恢复内置会丢掉全部自定义条目，需要连点两次确认。")
            }
            rebuild()
        }
    }

    private fun promptRow(
        ui: Ui,
        col: LinearLayout,
        p: Prompt,
        store: PromptStore,
        onChange: () -> Unit,
    ) {
        val card = ui.card(col)
        val line = LinearLayout(ui.a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(15f), ui.dp(12f), ui.dp(14f), ui.dp(12f))
        }
        val txt = LinearLayout(ui.a).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(ui.a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(ui.text(p.name, 15.5f, Tokens.ink, bold = true))
        if (p.builtin) {
            val tag = ui.text("内置", 10.5f, Tokens.accent, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(ui.dp(6f), ui.dp(2f), ui.dp(6f), ui.dp(2f))
                background = GradientDrawable().apply {
                    cornerRadius = ui.dp(7f).toFloat()
                    setColor(Tokens.accentSoft)
                }
            }
            head.addView(tag, LinearLayout.LayoutParams(-2, -2).also {
                it.marginStart = ui.dp(6f)
            })
        }
        txt.addView(head)

        val sub = ui.text(snippet(p.template), 12.5f, Tokens.muted)
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        sub.setPadding(0, ui.dp(3f), 0, 0)
        txt.addView(sub)

        line.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(
            Switch(ui.a, p.enabled, Tokens.accentSoft) { on ->
                store.toggle(p.id, on)
                ui.toast(if (on) "已启用「${p.name}」" else "已停用「${p.name}」")
            },
            LinearLayout.LayoutParams(ui.dp(48f), ui.dp(28f))
        )
        if (!p.builtin) {
            line.setOnLongClickListener {
                store.remove(p.id)
                ui.toast("已删除「${p.name}」")
                onChange()
                true
            }
        }
        card.addView(line, LinearLayout.LayoutParams(-1, -2))
    }

    private fun addPrompt(
        nav: NavHost,
        prefs: Prefs,
        store: PromptStore,
        onSaved: () -> Unit,
    ) {
        val ui = nav.ui
        nav.open("新增提示词", null, null) { s ->
            val col = s.col
            ui.section(col, "名称", 8)
            val name = ui.input(col, "例如：写周报", "")
            ui.section(col, "模板", 18)
            val tpl = ui.input(col, "用 {text} 代表输入框内容", "").apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                gravity = Gravity.TOP
                setMinLines(4)
            }
            ui.hint(col, "模板里用 {text} 代表输入框内容，发送时整段替换；建议写清语气和输出格式。")
            ui.primaryButton(col, "保存", 14) {
                val n = name.text.toString().trim()
                val t = tpl.text.toString().trim()
                when {
                    n.isEmpty() -> ui.toast("先给这条动作起个名字")
                    t.isEmpty() -> ui.toast("模板不能为空")
                    !t.contains("{text}") -> ui.toast("模板里要留 {text} 占位")
                    else -> {
                        store.add(n, t)
                        ui.toast("已保存「$n」")
                        nav.pop()
                        onSaved()
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ 6 Eta 连接

    private fun pageEta(nav: NavHost, prefs: Prefs) {
        val ui = nav.ui
        val app = ui.a

        var busy = false
        var statusOk = false
        var status: String? = null
        var render: (() -> Unit)? = null
        val rebuild: () -> Unit = { render?.invoke() }

        fun save(base: EditText, key: EditText, model: EditText) {
            prefs.baseUrl = base.text.toString().trim()
            prefs.apiKey = key.text.toString().trim()
            prefs.model = model.text.toString().trim()
        }

        fun test() {
            if (busy) return
            if (!prefs.configured) {
                ui.toast("先把地址、密钥和模型填完")
                return
            }
            busy = true
            status = null
            rebuild()
            Thread {
                var ok = false
                var msg = ""
                try {
                    val reply = EtaClient.ping(prefs)
                    ok = true
                    msg = "连接成功，模型回了：${reply.take(80)}"
                } catch (t: Throwable) {
                    CrashLogger.log(app, "SysTab.eta.ping", t)
                    msg = "连接失败：${t.message?.take(180) ?: t.javaClass.simpleName}"
                }
                main.post {
                    busy = false
                    statusOk = ok
                    status = msg
                    rebuild()
                    ui.toast(if (ok) "连接成功" else "连接失败，详情见下方卡片")
                }
            }.start()
        }

        fun importEta(base: EditText, key: EditText, model: EditText) {
            ui.toast("正在读取 Eta 配置…")
            Thread {
                var ok = false
                var msg = "未找到 Eta 配置"
                var summary = ""
                try {
                    val list = EtaClient.importFromEta(app)
                    val p = list.firstOrNull()
                    if (p == null) {
                        msg = "未找到 Eta 配置"
                    } else {
                        prefs.baseUrl = p.baseUrl
                        prefs.apiKey = p.apiKey
                        val m = p.models.firstOrNull()
                        if (!m.isNullOrBlank()) prefs.model = m
                        ok = true
                        summary = "${p.name} · ${prefs.baseUrl}"
                    }
                } catch (t: Throwable) {
                    CrashLogger.log(app, "SysTab.eta.import", t)
                    msg = "未找到 Eta 配置"
                }
                main.post {
                    if (ok) {
                        base.setText(prefs.baseUrl)
                        key.setText(prefs.apiKey)
                        model.setText(prefs.model)
                        ui.toast("已读取：${summary.take(60)}")
                    } else {
                        ui.toast(msg)
                    }
                }
            }.start()
        }

        nav.open("Eta 连接", Icons.LINK, null) { s ->
            render = {
                s.col.removeAllViews()
                val col = s.col
                ui.section(col, "后端地址", 8)
                val base = ui.input(col, "https://…", prefs.baseUrl)
                ui.section(col, "API Key", 18)
                val key = ui.input(col, "sk-…", prefs.apiKey)
                ui.section(col, "模型名", 18)
                val model = ui.input(col, "gpt-4o-mini", prefs.model)
                // 侧载 config.json 里可能带 provider_name，之前只写不读，这里让它在页面上露一次面
                if (prefs.providerName.isNotBlank()) {
                    ui.hint(col, "服务端标识：${prefs.providerName}")
                }

                ui.primaryButton(col, "保存", 12) {
                    save(base, key, model)
                    ui.toast(
                        if (prefs.configured) "已保存"
                        else "已保存，但还有字段没填完"
                    )
                }
                ui.buttonPair(
                    col, if (busy) "测试中…" else "测试连接", "从 Eta 读取配置",
                    {
                        save(base, key, model)
                        test()
                    },
                    { importEta(base, key, model) },
                    10
                )

                if (status != null) {
                    ui.section(col, if (statusOk) "测试结果" else "测试失败", 18)
                    noteCard(ui, col, null, status ?: "")
                }
                ui.hint(col, "地址填到 /v1 或直接填完整的 /chat/completions 都行，缺 /v1 会自动补。密钥只存本机。")
                ui.hint(col, "「从 Eta 读取配置」会用 Root 读出 Eta 的 databases/eta.db，取第一条启用中的 provider 与它的第一个模型。")
            }
            rebuild()
        }
    }

    // ------------------------------------------------------------------ 7 协议与隐私

    private fun pageTerms(nav: NavHost, prefs: Prefs) {
        val ui = nav.ui
        nav.open("协议与隐私", null, null) { s ->
            val col = s.col
            ui.section(col, "用户协议", 8)
            noteCard(
                ui, col,
                "一句话：个人自用构建，按现状提供，只在自己的设备上用。",
                "1. 本输入法为个人自用构建，按「现状」提供，不承诺可用性，也不提供商业支持。\n" +
                    "2. 仅限在你本人拥有或已获授权的设备上安装与使用。\n" +
                    "3. 不得用于采集他人输入内容、搭建云端输入服务或其它侵犯他人隐私的用途。\n" +
                    "4. 本输入法不使用云输入：候选与词频全部在本机计算，不上传任何按键或文本。\n" +
                    "5. 词库与个性化数据全部存放在本机应用私有目录，卸载即删除。\n" +
                    "6. Root 相关功能会调用系统命令，风险与后果由使用者自行承担。\n" +
                    "7. AI 功能需要你自己配置后端与密钥，费用与合规由你自行负责。\n" +
                    "8. 你可以随时卸载、清空个性化数据或恢复内置提示词，无需通知任何人。\n" +
                    "9. 协议随版本发布更新，继续使用即视为接受新版。"
            )

            ui.section(col, "隐私政策", 18)
            noteCard(
                ui, col,
                "结论：不采集输入内容，不联网上传，个性化数据只在本机。",
                "· 不会记录输入内容原文：候选词、上屏文字只存在于当前输入会话，不落盘、不联网。\n" +
                    "· 个性化只统计词频与按键次数，存在 /data/data/com.eta.ime/files/personal.json，里面没有整句文本。\n" +
                    "· 这个文件可以一键清空：主页 → 个性化 → 清空学习数据；卸载输入法也会全部删除。\n" +
                    "· AI 功能只在你主动点按「交给 Eta」时，把当次选中的文字发给你自己配置的后端地址。\n" +
                    "· 不接入任何第三方统计、广告或崩溃上传 SDK；崩溃日志只写本机 files/crash。\n" +
                    "· 剪贴板历史只存在本机设置里，不联网、不上传；可随时清空。\n" +
                    "· 诊断包需要手动导出，导出后由你自己决定交给谁。"
            )

            ui.section(col, "开源声明", 18)
            noteCard(
                ui, col,
                "词库来自 jieba dict 与 pinyin-data，均为 MIT 许可。",
                "· jieba dict（MIT）：中文词表与词频来源。\n" +
                    "· pinyin-data（MIT）：汉字拼音与多音字数据来源。\n" +
                    "· 双拼键位与全拼码表由上述数据自行整理，随 APK 打包，不联网更新。\n" +
                    "· 界面图标全部用 Canvas 手绘，未使用任何第三方图标库。"
            )

            ui.secondaryButton(col, "查看完整协议", 14) {
                nav.open("用户协议与隐私政策", Icons.SHIELD, null) { t ->
                    val c = t.col
                    ui.section(c, "用户协议", 8)
                    noteCard(
                        ui, c, "1. 服务性质",
                        "本输入法（包名 com.eta.ime，下称「本软件」）是一个个人自用的开源构建，不是商业产品。" +
                            "作者按现状提供，不保证没有缺陷，也不承诺任何响应时间或支持义务。"
                    )
                    noteCard(
                        ui, c, "2. 使用范围",
                        "你可以在自己拥有或已获授权的设备上自由安装、使用、复制与修改本软件。" +
                            "未经设备所有者同意，不得将其安装在他人设备上；不得用于批量采集他人输入内容、" +
                            "搭建云端输入服务、或任何侵犯他人隐私与数据权益的用途。"
                    )
                    noteCard(
                        ui, c, "3. 数据与隐私",
                        "本软件不使用云输入，候选与词频都在本机计算，不上传按键、候选或文本。" +
                            "词库与个性化数据存放在应用私有目录，随卸载删除。" +
                            "唯一的联网行为是：AI 功能（你主动触发时，把当次选中文字发给你配置的后端）与更新检查（拉取发布页信息）。"
                    )
                    noteCard(
                        ui, c, "4. Root 与系统操作",
                        "设默认输入法、启停输入法、备份配置、导出诊断这些功能通过 su 执行系统命令，" +
                            "属于设备所有者本人授权范围内的高级操作。使用它们造成的数据损坏或系统异常，由使用者自行承担。"
                    )
                    noteCard(
                        ui, c, "5. 免责与终止",
                        "在法律允许的范围内，作者不对因使用本软件产生的间接损失负责。" +
                            "你可以随时停止使用并卸载；卸载即视为终止本协议。协议随版本更新，继续使用即视为接受新版。"
                    )

                    ui.section(c, "隐私政策", 22)
                    noteCard(
                        ui, c, "1. 我们收集什么",
                        "不收集。没有账号系统，没有埋点，没有设备指纹。" +
                            "本软件不申请联网以外的任何敏感权限用于数据回传；输入内容不会以任何形式离开设备。"
                    )
                    noteCard(
                        ui, c, "2. 个性化数据",
                        "只统计「哪个词被选了多少次」「哪个键按了多少次」，存在 /data/data/com.eta.ime/files/personal.json。" +
                            "文件里没有整句文本、没有上下文、没有时间线。可随时在设置里一键清空。"
                    )
                    noteCard(
                        ui, c, "3. AI 功能",
                        "只有你主动点按「交给 Eta」时，当次选中的文字才会发往你在设置里填写的后端地址。" +
                            "请求带你的 API Key，直连你配置的服务器，不经过任何中转。删掉配置即彻底关闭该功能。"
                    )
                    noteCard(
                        ui, c, "4. 剪贴板与诊断",
                        "剪贴板历史仅保存在本机 SharedPreferences，供键盘快捷粘贴，不上传。" +
                            "诊断包需要你手动导出，导出的文本由你自己保管与转交。"
                    )

                    ui.section(c, "开源许可", 22)
                    noteCard(
                        ui, c, "MIT License 摘要",
                        "jieba dict 与 pinyin-data 均以 MIT 许可发布：允许使用、复制、修改、合并、发布、分发、再许可与销售，" +
                            "条件是保留版权声明与许可声明；软件按现状提供，不附带任何明示或暗示担保。"
                    )
                    noteCard(
                        ui, c, "自写部分",
                        "界面、输入引擎粘合层、AI 面板与设置页为本项目自写，不含任何第三方统计、广告或崩溃上传 SDK。"
                    )
                    ui.hint(c, "这是本地只读文本页，长按可选中复制；滚动到底即全部内容。")
                }
            }
            ui.hint(col, "以上为完整摘要，点「查看完整协议」看逐条正文。")
        }
    }

    // ------------------------------------------------------------------ 8 关于

    private fun pageAbout(nav: NavHost, prefs: Prefs) {
        val ui = nav.ui
        val app = ui.a

        var busy = false
        var kb = -1
        var words = -1
        var dictReady = false
        var apkMb = ""
        var asked = false
        var render: (() -> Unit)? = null
        val rebuild: () -> Unit = { render?.invoke() }

        /** 词库体量与条数都现场从 assets 里数，读不到就记 -1，交给 dictText 显示「—」 */
        fun loadSize() {
            if (asked) return
            asked = true
            Thread {
                var k = -1
                var n = -1
                try {
                    k = assetKb(app, "pinyin.txt")
                } catch (t: Throwable) {
                    CrashLogger.log(app, "SysTab.about.assets.size", t)
                }
                try {
                    n = assetLines(app, "pinyin.txt")
                } catch (t: Throwable) {
                    CrashLogger.log(app, "SysTab.about.assets.lines", t)
                }
                val mb = try {
                    val len = File(app.applicationInfo.sourceDir).length()
                    String.format(Locale.US, "%.1f MB", len / 1024.0 / 1024.0)
                } catch (t: Throwable) {
                    "—"
                }
                main.post {
                    kb = k
                    words = n
                    dictReady = true
                    apkMb = mb
                    rebuild()
                }
            }.start()
        }

        fun checkUpdate() {
            if (busy) return
            busy = true
            ui.toast("正在检查更新…")
            Thread {
                var msg = ""
                try {
                    val r = Updater.check(prefs.updateRepo)
                    val cur = CrashLogger.versionName(app)
                    msg = when {
                        r == null -> "没取到发布信息，仓库可能还没发版"
                        Updater.isNewer(cur, r.tag) -> "发现新版本 ${r.tag}"
                        else -> "已是最新版本（远端 ${r.tag}）"
                    }
                } catch (t: Throwable) {
                    CrashLogger.log(app, "SysTab.about.update", t)
                    msg = "检查失败：${t.message?.take(120) ?: t.javaClass.simpleName}"
                }
                main.post {
                    busy = false
                    ui.toast(msg)
                }
            }.start()
        }

        nav.open("关于 Eta 输入法", Icons.BELL, null) { s ->
            render = {
                s.col.removeAllViews()
                val col = s.col
                ui.statsCard(
                    col,
                    listOf(
                        CrashLogger.versionName(app) to "版本",
                        CrashLogger.versionCode(app).toString() to "构建号",
                        (if (apkMb.isBlank()) "…" else apkMb) to "APK 大小"
                    )
                )
                kvCard(ui, col, "构建", "个人自用构建")
                kvCard(ui, col, "签名", "CN=EtaIME (personal build)", mono = true)
                kvCard(
                    ui, col, "词库",
                    dictText(kb, words, dictReady),
                    mono = true
                )

                ui.secondaryButton(col, if (busy) "检查中…" else "检查更新", 14) { checkUpdate() }
                ui.hint(col, "更新只做静默检查：拉到最新的发布标签就提示，不会自动下载或安装。")
                ui.hint(col, "仓库：${if (prefs.updateRepo.isBlank()) Updater.REPO else prefs.updateRepo}；可在 Eta 连接的侧载 config.json 里用 update_repo 覆盖。")
                ui.hint(col, "包名 com.eta.ime · 无第三方 SDK · 无账号体系。")
                loadSize()
            }
            rebuild()
        }
    }

    // ------------------------------------------------------------------ 小工具

    /** 卡片：加粗引题 + 正文（正文按 4dp 行距铺开） */
    private fun noteCard(ui: Ui, parent: LinearLayout, title: String?, body: String) {
        val card = ui.card(parent)
        val box = LinearLayout(ui.a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(16f), ui.dp(14f), ui.dp(16f), ui.dp(14f))
        }
        if (!title.isNullOrEmpty()) {
            box.addView(ui.text(title, 14.5f, Tokens.ink, bold = true).also {
                it.setLineSpacing(ui.dp(3f).toFloat(), 1f)
            })
        }
        val t = ui.text(body, 13f, Tokens.muted).also {
            it.setLineSpacing(ui.dp(4.5f).toFloat(), 1f)
        }
        if (!title.isNullOrEmpty()) t.setPadding(0, ui.dp(7f), 0, 0)
        box.addView(t)
        card.addView(box, LinearLayout.LayoutParams(-1, -2))
    }

    /** 只读键值卡：小字标签 + 可换行的值 */
    private fun kvCard(ui: Ui, parent: LinearLayout, label: String, value: String, mono: Boolean = false) {
        val card = ui.card(parent)
        val box = LinearLayout(ui.a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(16f), ui.dp(12f), ui.dp(16f), ui.dp(12f))
        }
        box.addView(ui.text(label, 12.5f, Tokens.muted))
        val v = ui.text(value.ifBlank { "—" }, 13.5f, Tokens.ink, bold = true, mono = mono)
        v.setPadding(0, ui.dp(4f), 0, 0)
        v.setLineSpacing(ui.dp(3f).toFloat(), 1f)
        box.addView(v)
        card.addView(box, LinearLayout.LayoutParams(-1, -2))
    }

    /** 状态大卡：一句结论 + 一句解释，颜色由调用方按状态给 */
    private fun stateCard(ui: Ui, parent: LinearLayout, title: String, sub: String, color: Int) {
        val card = ui.card(parent)
        val box = LinearLayout(ui.a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(17f), ui.dp(16f), ui.dp(17f), ui.dp(16f))
        }
        box.addView(ui.text(title, 18f, color, bold = true))
        val t = ui.text(sub, 12.5f, Tokens.muted)
        t.setPadding(0, ui.dp(6f), 0, 0)
        t.setLineSpacing(ui.dp(4f).toFloat(), 1f)
        box.addView(t)
        card.addView(box, LinearLayout.LayoutParams(-1, -2))
    }

    /**
     * 两段点击确认按钮：第一次点把文字改成红字「再点一次确认…」，3 秒内再点才真的执行，
     * 超时自动退回原文案。视觉与「重置全部偏好」那套一致：浅底 + 主色字。
     */
    private class ArmedButton(
        private val ui: Ui,
        private val label: String,
        private val armedLabel: String,
        private val run: () -> Unit,
    ) {
        private val main = Handler(Looper.getMainLooper())
        private var armed = false
        private val tick = Runnable { disarm() }

        val view: TextView = ui.text(label, 15f, Tokens.accent, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(18f), ui.dp(14f), ui.dp(18f), ui.dp(14f))
            background = GradientDrawable().apply {
                cornerRadius = ui.dp(15f).toFloat()
                setColor(Tokens.accentSoft)
            }
            isClickable = true
            setOnClickListener {
                if (!armed) {
                    armed = true
                    text = armedLabel
                    setTextColor(Tokens.danger)
                    main.removeCallbacks(tick)
                    main.postDelayed(tick, 3000L)
                } else {
                    disarm()
                    run()
                }
            }
        }

        fun addTo(parent: LinearLayout, gap: Int = 8) {
            parent.addView(view, LinearLayout.LayoutParams(-1, -2).also {
                it.topMargin = ui.dp(gap.toFloat())
            })
        }

        private fun disarm() {
            armed = false
            main.removeCallbacks(tick)
            view.text = label
            view.setTextColor(Tokens.accent)
        }
    }

    /** assets 文件的实际字节数换算成 KB：资产可能被压缩，openFd 不一定可用，所以按流统计 */
    private fun assetKb(ctx: android.app.Activity, name: String): Int {
        var total = 0L
        ctx.assets.open(name).use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = ins.read(buf)
                if (r <= 0) break
                total += r.toLong()
            }
        }
        return ((total + 512L) / 1024L).toInt()
    }

    /** assets 文件里的有效词条行数，口径与 PinyinEngine.load() 一致：跳过空行与 # 注释 */
    private fun assetLines(ctx: android.app.Activity, name: String): Int {
        var n = 0
        ctx.assets.open(name).use { ins ->
            java.io.BufferedReader(java.io.InputStreamReader(ins, Charsets.UTF_8)).forEachLine { raw ->
                val s = raw.trim()
                if (s.isNotEmpty() && !s.startsWith("#")) n++
            }
        }
        return n
    }

    /** 词库一行：条数与体量都现场算，读不出来就显示「—」，不放写死的数字 */
    private fun dictText(kb: Int, words: Int, ready: Boolean): String = when {
        !ready -> "读取中…"
        kb < 0 && words < 0 -> "—"
        words < 0 -> "约 $kb KB"
        kb < 0 -> "$words 条"
        else -> "$words 条 / 约 $kb KB"
    }

    private fun snippet(template: String): String {
        val flat = template.replace("\n", " ").replace("\r", " ").trim()
        return if (flat.length <= 30) flat else flat.take(30) + "…"
    }

    private fun logLabel(level: String): String {
        val id = level.uppercase(Locale.US)
        return "$id · ${LOG_TEXT[id] ?: "常规"}"
    }

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
}
