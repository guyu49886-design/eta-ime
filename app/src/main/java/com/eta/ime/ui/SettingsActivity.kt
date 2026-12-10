package com.eta.ime.ui

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.eta.ime.data.Personal
import com.eta.ime.data.Prefs
import com.eta.ime.root.RootTools
import com.eta.ime.ui.tabs.FuncTab
import com.eta.ime.ui.tabs.LookTab
import com.eta.ime.ui.tabs.SysTab
import com.eta.ime.update.Updater
import java.util.Locale

/** 内置词库体积的进程内缓存，避免每次重建主页都读一遍 assets */
private var dictKbCache: String? = null

/**
 * 设置页外壳：主页 / 功能 / 美化 / 设置 四个 Tab + 页面栈。
 * 主体内容分别由 tabs/FuncTab、tabs/LookTab、tabs/SysTab 提供，主页在这里。
 */
class SettingsActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var ui: Ui
    private lateinit var nav: NavHost
    private lateinit var frame: FrameLayout
    private var tab = 0
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        // 首启或未同意协议 → 先走引导
        if (!prefs.onboardingDone || !prefs.tosAccepted) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }
        val dark = when (prefs.darkMode) {
            "dark" -> true
            "light" -> false
            // auto / 其它：跟随系统夜间模式，而不是一律当浅色
            else -> (resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        Tokens.set(dark)
        ui = Ui(this)
        // 整页底色：顶部一道极淡渐变落到中性浅灰，Dock 悬浮在上面
        frame = FrameLayout(this).apply {
            background = Tokens.backdrop()
            clipChildren = false
        }
        setContentView(frame)
        applySystemBars(dark)
        frame.setOnApplyWindowInsetsListener { v, insets ->
            // 边到边窗口下把状态栏 / 手势条让出来，Dock 的「距底 12dp」才不会被导航条吃掉
            val bars = insets.getInsets(
                android.view.WindowInsets.Type.systemBars() or
                    android.view.WindowInsets.Type.displayCutout()
            )
            if (v.paddingTop != bars.top || v.paddingBottom != bars.bottom) {
                v.setPadding(0, bars.top, 0, bars.bottom)
            }
            insets
        }
        frame.requestApplyInsets()
        nav = NavHost(ui, frame)
        nav.setExit { finish() }
        // 主页有状态卡与统计，从二级页回来重建一次；其它 Tab 的一级页是纯列表，不重建
        nav.onRootBack = { if (tab == 0) showTab(0) }
        showTab(intent?.getIntExtra("tab", 0) ?: 0)
        ImeState.refreshDefault(this) {
            if (tab == 0 && nav.depth == 1) showTab(0)
        }
        registerBack()
    }

    override fun onResume() {
        super.onResume()
        // 从系统设置回来后刷新主页状态
        if (::nav.isInitialized && nav.depth == 1 && tab == 0) showTab(0)
    }

    private fun applySystemBars(dark: Boolean) {
        val controller = window.insetsController ?: return
        val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        controller.setSystemBarsAppearance(if (dark) 0 else mask, mask)
    }

    private fun registerBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                if (nav.depth > 1) nav.pop() else finish()
            }
        }
    }

    @Deprecated("targetSdk 33 以下走这里")
    override fun onBackPressed() {
        if (::nav.isInitialized && nav.depth > 1) nav.pop() else finish()
    }

    private fun showTab(i: Int) {
        tab = i.coerceIn(0, 3)
        val titles = arrayOf("主页", "功能", "美化", "设置")
        val screen = ui.screen(titles[tab], tab) { showTab(it) }
        when (tab) {
            0 -> buildHome(screen.col)
            1 -> FuncTab.build(nav, prefs, screen.col)
            2 -> LookTab.build(nav, prefs, screen.col)
            3 -> SysTab.build(nav, prefs, screen.col)
        }
        nav.setRoot(screen.root)
    }

    // ---------------- 主页 ----------------

    private fun buildHome(col: LinearLayout) {
        val enabled = enabledImes().contains("com.eta.ime/.ImeService")
        val isDefault = defaultIme().startsWith("com.eta.ime")

        // 状态卡
        val status = ui.card(col, 5)
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(ui.dp(16f), ui.dp(15f), ui.dp(16f), 0)
        }
        val dot = android.view.View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(if (isDefault && enabled) Tokens.accent else 0xFFC9A227.toInt())
            }
        }
        head.addView(dot, LinearLayout.LayoutParams(ui.dp(9f), ui.dp(9f)).also {
            it.gravity = android.view.Gravity.CENTER_VERTICAL
            it.marginEnd = ui.dp(9f)
        })
        head.addView(ui.text(
            if (isDefault && enabled) "正在使用 Eta 输入法" else "Eta 输入法未设为默认",
            17f, Tokens.ink, bold = true
        ), LinearLayout.LayoutParams(0, -2, 1f))
        status.addView(head, LinearLayout.LayoutParams(-1, -2))

        status.addView(ui.text(
            when {
                !enabled -> "还差一步：在系统设置里启用"
                isDefault -> "所有应用都已切到 Eta 输入法"
                else -> "已在系统中启用，点下方按钮设为默认"
            },
            12.5f, Tokens.muted
        ).also { it.setPadding(ui.dp(34f), ui.dp(5f), ui.dp(16f), 0) }, LinearLayout.LayoutParams(-1, -2))

        val btnWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(ui.dp(14f), ui.dp(13f), ui.dp(14f), ui.dp(4f))
        }
        if (!enabled) {
            btnWrap.addView(pill("启用输入法", true) { openImeSettings() }, LinearLayout.LayoutParams(0, -2, 1f).also {
                it.marginEnd = ui.dp(5f)
            })
        }
        if (!isDefault) {
            btnWrap.addView(pill("设为默认", enabled) { setDefault() }, LinearLayout.LayoutParams(0, -2, 1f).also {
                // 只有与「启用输入法」并排时才需要左边距，单独一个按钮要两端对齐卡片
                if (!enabled) it.marginStart = ui.dp(5f)
            })
        }
        if (enabled && isDefault) {
            btnWrap.addView(pill("键盘预览", true) { openPreview() }, LinearLayout.LayoutParams(-1, -2))
        }
        status.addView(btnWrap, LinearLayout.LayoutParams(-1, -2))
        status.addView(android.view.View(this), LinearLayout.LayoutParams(-1, ui.dp(12f)))

        // 统计
        val p = Personal(this)
        val st = p.stats()
        ui.statsCard(
            col,
            listOf(
                fmt(st.keys) to "按键",
                fmt(st.chars) to "上屏字数",
                st.words.toString() to "记忆词条",
                dictKb() to "内置词库",
            ), 12
        )

        ui.section(col, "当前键盘")
        ui.segmentRow(
            col, "外观方案",
            listOf("wetype" to "微信", "gboard" to "谷歌", "classic" to "经典"),
            prefs.keyboardStyle
        ) { id ->
            prefs.keyboardStyle = id
            ui.toast("已切换到「${styleLabel(id)}」，键盘下次弹出生效")
        }
        // 输入方案分段（7 个，两行）
        ui.section(col, "输入方案", 10)
        val schemes = listOf(
            "qp" to "全拼", "flypy" to "小鹤", "zrm" to "自然码", "mspy" to "微软",
            "sogou" to "搜狗", "abc" to "智能ABC", "ziguang" to "紫光"
        )
        ui.segmentRow(col, "方案", schemes.take(4), prefs.scheme) { id ->
            prefs.scheme = id
            ui.toast("输入方案已切到「${schemeLabel(id)}」")
            // 两行分段绑同一个字段，重建整页让两行选中态同步
            showTab(0)
        }
        ui.segmentRow(col, "", schemes.drop(4), prefs.scheme) { id ->
            prefs.scheme = id
            ui.toast("输入方案已切到「${schemeLabel(id)}」")
            showTab(0)
        }

        ui.section(col, "Eta 与 AI")
        ui.row(col, Icons.LINK, "Eta 连接", "后端地址、密钥与模型", onClick = {
            SysTab.openEta(nav, prefs)
        })
        ui.row(col, Icons.SPARKLE, "AI 提示词", "管理键盘上「交给 Eta」的动作", onClick = {
            SysTab.openPrompts(nav, prefs)
        })
        ui.row(col, Icons.SHIELD, "个性化记忆", personalSummary(st), onClick = {
            nav.open("个性化记忆") { s ->
                ui.hint(
                    s.col,
                    "只统计词频与按键次数，不记录、不上传任何输入内容原文。数据存在本机 private 目录，可随时清空。"
                )
                ui.toggleRow(s.col, "启用个性化", "按你的用词习惯调整候选顺序", prefs.personalEnabled) {
                    prefs.personalEnabled = it
                }
                ui.toggleRow(s.col, "学习新词", "把上屏的词记进本机词频表", prefs.personalLearning) {
                    prefs.personalLearning = it
                }
                ui.statsCard(
                    s.col,
                    listOf(st.keys.toString() to "按键", st.chars.toString() to "上屏字数",
                        st.words.toString() to "词条", st.lastDay.ifBlank { "—" } to "最近活跃"),
                    12
                )
                var memArmed = false
                ui.buttonPair(
                    s.col, "导出词频", "清空记忆",
                    {
                        try {
                            val f = java.io.File(filesDir, "eta-ime-words.txt")
                            f.writeText(p.exportTxt())
                            ui.toast("已导出到 ${f.absolutePath}")
                        } catch (e: Throwable) {
                            ui.toast("导出失败：${e.message ?: "写入被拒绝"}")
                        }
                    },
                    {
                        if (!memArmed) {
                            memArmed = true
                            ui.toast("再点一次确认清空本机记忆")
                        } else {
                            memArmed = false
                            p.clear()
                            ui.toast("已清空本机记忆")
                            showTab(0)
                        }
                    }
                )
            }
        })

        ui.section(col, "其它")
        ui.row(col, Icons.KEYBOARD, "键盘测试", "把当前外观渲染成静态预览", onClick = { openPreview() })
        ui.row(col, Icons.CLOUD, "检查更新", "查询最新版本，需手动下载安装", value = Updater.currentVersion(this), onClick = {
            checkUpdate()
        })
        ui.row(col, Icons.GEAR, "重看首次引导", "重新走一遍启用与协议流程", onClick = {
            startActivity(Intent(this, OnboardingActivity::class.java))
        })
        ui.hint(col, "Eta 输入法 · 本机自用构建 · 所有输入与个性化数据都留在本机，不联网、不走云端输入。")
    }

    private fun pill(label: String, primary: Boolean, onClick: () -> Unit) =
        ui.text(label, 14.5f, if (primary) Tokens.onAccent else Tokens.accent, bold = true).apply {
            gravity = android.view.Gravity.CENTER
            setPadding(ui.dp(8f), ui.dp(14f), ui.dp(8f), ui.dp(14f))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = ui.dp(16f).toFloat()
                setColor(if (primary) Tokens.accent else Tokens.accentSoft)
            }
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun fmt(n: Long): String =
        if (n >= 10000) String.format("%.1f万", n / 10000.0) else n.toString()

    private fun imeLabel(isDefault: Boolean): String =
        if (isDefault) "当前默认输入法" else "尚未设为默认"

    /** 内置词库体积：优先 openFd 拿长度，压缩存储时退回流统计，结果进程内缓存一次 */
    private fun dictKb(): String {
        dictKbCache?.let { return it }
        var n = -1L
        try {
            assets.openFd("pinyin.txt").use { n = it.length }
        } catch (_: Throwable) {
            n = try {
                assets.open("pinyin.txt").use { ins ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val r = ins.read(buf)
                        if (r <= 0) break
                        total += r
                    }
                    total
                }
            } catch (_: Throwable) {
                -1L
            }
        }
        val s = if (n > 0) String.format(Locale.US, "%.1f MB", n / 1048576.0) else "—"
        dictKbCache = s
        return s
    }

    private fun styleLabel(id: String) = when (id) {
        "gboard" -> "谷歌"
        "classic" -> "经典"
        else -> "微信"
    }

    private fun schemeLabel(id: String) = when (id) {
        "flypy" -> "小鹤双拼"
        "zrm" -> "自然码"
        "mspy" -> "微软双拼"
        "sogou" -> "搜狗双拼"
        "abc" -> "智能ABC"
        "ziguang" -> "紫光双拼"
        else -> "全拼"
    }

    private fun personalSummary(st: Personal.Stats): String =
        if (st.words == 0) "还没学到东西，多用用就会记住你的用词" else "已记住 ${st.words} 个词 · ${fmt(st.keys)} 次按键"

    private fun enabledImes(): String =
        if (ImeState.enabled(this)) "com.eta.ime/.ImeService" else ""

    private fun defaultIme(): String = ImeState.rememberedDefault()

    private fun openImeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        } catch (_: Exception) {
            ui.toast("无法打开系统输入法设置")
        }
    }

    private fun openPreview() {
        try {
            startActivity(Intent(this, KeyboardPreviewActivity::class.java).apply {
                putExtra("theme", prefs.theme)
                putExtra("scheme", prefs.scheme)
            })
        } catch (_: Exception) {
            ui.toast("预览页启动失败")
        }
    }

    private fun setDefault() {
        ui.toast("正在设置…")
        Thread {
            val rt = RootTools(this)
            val r = rt.setDefaultIme()
            main.post {
                if (r.ok) {
                    ui.toast("已设为默认输入法")
                    showTab(0)
                } else {
                    ui.toast("需要手动选择：${r.out.take(40)}")
                    openImeSettings()
                }
            }
        }.start()
    }

    private fun checkUpdate() {
        ui.toast("正在检查…")
        Thread {
            val rel = try {
                if (prefs.updateRepo.isBlank()) Updater.check() else Updater.check(prefs.updateRepo)
            } catch (_: Exception) {
                null
            }
            main.post {
                val cur = Updater.currentVersion(this)
                if (rel == null) {
                    ui.toast("检查失败，稍后再试")
                } else if (Updater.isNewer(cur, rel.tag)) {
                    ui.toast("有新版 ${rel.tag}（当前 $cur）")
                } else {
                    ui.toast("已是最新版本 $cur")
                }
            }
        }.start()
    }
}
