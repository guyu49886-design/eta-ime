package com.eta.ime.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.eta.ime.crash.CrashLogger
import com.eta.ime.data.Prefs
import com.eta.ime.root.RootTools

/**
 * 首次启动的开屏 + 分步引导（单个 Activity，内部 5 个 Step）。
 *
 * Step 0 开屏欢迎 · Step 1 启用输入法 · Step 2 设为默认 · Step 3 权限与体验 · Step 4 协议
 *
 * 全部原生 View + Canvas 手绘，没有 XML 布局，不依赖 AndroidX / Compose。
 * 页面切换：拆掉旧的 View 树 → 重建 → alpha 0→1 + translationY 14dp→0（200ms 淡入上浮）。
 * 返回：targetSdk 36 下 onBackPressed 不再被分发，统一走 OnBackInvokedDispatcher。
 */
class OnboardingActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var ui: Ui

    private lateinit var header: LinearLayout
    private var defaultQueried = false
    private lateinit var pageHost: FrameLayout
    private lateinit var actionHost: LinearLayout
    private lateinit var counter: TextView

    /** 顶部 4 段进度条的 drawable，随步骤改色 */
    private val segments = ArrayList<GradientDrawable>()

    private var step = 0
    private var agreeing = false
    private var settingDefault = false
    private var checkBox: OnbCheckView? = null
    private var doneBtn: View? = null

    private var insetTop = 0
    private var insetBottom = 0
    private val main = Handler(Looper.getMainLooper())

    private companion object {
        const val IME_ID = "com.eta.ime/.ImeService"
        const val IME_PKG = "com.eta.ime"
        const val SEGMENTS = 4
        const val REQ_NOTIFY = 1
        const val PERM_NOTIFY = "android.permission.POST_NOTIFICATIONS"
        const val GREEN = 0xFF3BA55D.toInt()
        const val GREY = 0xFFB9C6C1.toInt()
    }

    // ------------------------------------------------------------------ 生命周期

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        Tokens.set(prefs.darkMode == "dark")
        ui = Ui(this)
        setupWindow()

        val root = FrameLayout(this).apply { setBackgroundColor(Tokens.bg) }

        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // ---- 顶部：4 段细进度条 + 右上角「n/4」 ----
        header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(22f), ui.dp(12f), ui.dp(22f), 0)
        }
        val barRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 0 until SEGMENTS) {
            val seg = GradientDrawable().apply {
                cornerRadius = ui.dp(2f).toFloat()
                setColor(Tokens.accentSoft)
            }
            segments.add(seg)
            barRow.addView(View(this).apply { background = seg }, LinearLayout.LayoutParams(
                0, ui.dp(4f), 1f
            ).also { it.marginEnd = ui.dp(4f) })
        }
        header.addView(barRow, LinearLayout.LayoutParams(-1, -2))

        counter = ui.text("1/4", 12f, Tokens.muted).apply {
            gravity = Gravity.END
            letterSpacing = 0.06f
            setPadding(0, ui.dp(11f), 0, 0)
        }
        header.addView(counter, LinearLayout.LayoutParams(-1, -2))

        // ---- 中部：页面宿主 ----
        pageHost = FrameLayout(this)

        // ---- 底部：主按钮 / 次按钮 / 留白 ----
        actionHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(22f), ui.dp(6f), ui.dp(22f), ui.dp(16f))
        }

        column.addView(header, LinearLayout.LayoutParams(-1, -2))
        column.addView(pageHost, LinearLayout.LayoutParams(-1, 0, 1f))
        column.addView(actionHost, LinearLayout.LayoutParams(-1, -2))
        root.addView(column, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            insetTop = bars.top
            insetBottom = bars.bottom
            applyInsets()
            insets
        }
        root.requestApplyInsets()

        // targetSdk 33+ 预测式返回：注册回调，Step>0 回退一步，Step==0 退出
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) { goBack() }
        }

        render(false)
    }

    /** 手动控边到边：透明状态栏 / 导航栏 + 深浅图标跟随 Tokens */
    private fun setupWindow() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val lightMask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            try {
                // decorView 还没挂上时 getInsetsController 会 NPE，兜住
                window.insetsController?.setSystemBarsAppearance(
                    if (Tokens.dark) 0 else lightMask, lightMask
                )
            } catch (_: Throwable) {
            }
        }
        window.isNavigationBarContrastEnforced = false
    }

    private fun applyInsets() {
        header.setPadding(ui.dp(22f), insetTop + ui.dp(12f), ui.dp(22f), 0)
        actionHost.setPadding(ui.dp(22f), ui.dp(6f), ui.dp(22f), insetBottom + ui.dp(16f))
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 从系统设置回来时刷新状态卡（已启用 / 已设为默认 / 权限）
        if (hasFocus && step in 1..3) render(false)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIFY) {
            val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            ui.toast(if (ok) "通知权限已开启" else "已拒绝，可稍后在系统设置里打开")
            if (step == 3) render(false)
        }
    }

    // ------------------------------------------------------------------ 步骤调度

    private fun setStep(s: Int) {
        val next = s.coerceIn(0, 4)
        if (next == step) return
        step = next
        render(true)
    }

    private fun goBack() {
        if (step > 0) setStep(step - 1) else finish()
    }

    private fun render(animate: Boolean) {
        pageHost.removeAllViews()
        checkBox = null
        doneBtn = null
        when (step) {
            0 -> buildWelcome()
            1 -> buildEnable()
            2 -> buildDefault()
            3 -> buildPermissions()
            else -> buildTerms()
        }
        counter.text = "${minOf(step, SEGMENTS - 1) + 1}/$SEGMENTS"
        paintProgress()
        if (animate) {
            val v = pageHost.getChildAt(pageHost.childCount - 1) ?: return
            v.alpha = 0f
            v.translationY = ui.dp(14f).toFloat()
            v.animate().alpha(1f).translationY(0f).setDuration(200)
                .setInterpolator(DecelerateInterpolator(1.4f)).start()
        }
    }

    private fun paintProgress() {
        val active = minOf(step, SEGMENTS - 1)
        for (i in segments.indices) {
            segments[i].setColor(if (i <= active) Tokens.accent else Tokens.accentSoft)
        }
    }

    // ------------------------------------------------------------------ 公共骨架

    /** 新建一页滚动内容；center=true 时内容垂直居中（开屏用） */
    private fun newPage(center: Boolean): LinearLayout {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (center) Gravity.CENTER else Gravity.TOP
            setPadding(ui.dp(22f), ui.dp(8f), ui.dp(22f), ui.dp(20f))
        }
        scroll.addView(col, FrameLayout.LayoutParams(-1, if (center) -1 else -2))
        pageHost.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        return col
    }

    private fun heading(col: LinearLayout, title: String, desc: String?) {
        col.addView(ui.text(title, 25f, Tokens.ink, bold = true))
        if (!desc.isNullOrEmpty()) {
            val d = ui.text(desc, 13.5f, Tokens.muted)
            d.setLineSpacing(ui.dp(5f).toFloat(), 1f)
            col.addView(d, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = ui.dp(10f) })
        }
    }

    /** 底部三区：主按钮 / 次按钮 / 留白 */
    private fun actions(
        primary: String,
        secondary: String?,
        onPrimary: () -> Unit,
        onSecondary: (() -> Unit)? = null,
        primaryEnabled: Boolean = true,
    ) {
        actionHost.removeAllViews()
        val p = ui.primaryButton(actionHost, primary, 0) { onPrimary() }
        p.alpha = if (primaryEnabled) 1f else 0.45f
        ui.pressable(p)
        doneBtn = p
        if (!secondary.isNullOrEmpty()) {
            val s = ui.secondaryButton(actionHost, secondary, 9) { onSecondary?.invoke() }
            ui.pressable(s)
        }
        actionHost.addView(View(this), LinearLayout.LayoutParams(-1, ui.dp(4f)))
    }

    private fun dot(color: Int): View = View(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setSize(ui.dp(9f), ui.dp(9f))
        }
    }

    // ------------------------------------------------------------------ Step 0 开屏

    private fun buildWelcome() {
        val col = newPage(center = true)
        col.addView(OnbLogoView(this), LinearLayout.LayoutParams(ui.dp(120f), ui.dp(120f)).also {
            it.gravity = Gravity.CENTER_HORIZONTAL
        })
        col.addView(ui.text("Eta 输入法", 28f, Tokens.ink, bold = true).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = ui.dp(26f) })
        col.addView(ui.text("干净、快、只属于你的输入法", 14f, Tokens.muted).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = ui.dp(10f) })
        col.addView(ui.text("版本 " + CrashLogger.versionName(this), 12f, Tokens.muted).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.04f
        }, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = ui.dp(8f) })

        actions("开始设置", "跳过，直接使用", { setStep(1) }, { skipAll() })
    }

    private fun skipAll() {
        if (!prefs.tosAccepted) {
            ui.toast("先看一眼协议再开始")
            setStep(4)
            return
        }
        prefs.onboardingDone = true
        finish()
    }

    // ------------------------------------------------------------------ Step 1 启用输入法

    private fun buildEnable() {
        val col = newPage(center = false)
        heading(
            col, "第一步 · 启用输入法",
            "Android 需要你手动在系统设置里打开 Eta 输入法才能使用。"
        )

        val on = imeEnabled()
        val card = ui.card(col, 6)
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(16f), ui.dp(16f), ui.dp(16f), ui.dp(16f))
        }
        line.addView(dot(if (on) GREEN else GREY), LinearLayout.LayoutParams(
            ui.dp(9f), ui.dp(9f)
        ).also { it.marginEnd = ui.dp(12f) })
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        txt.addView(ui.text(if (on) "已启用" else "未启用", 17f, Tokens.ink, bold = true))
        txt.addView(ui.text(
            if (on) "系统输入法列表里已经有 Eta 输入法" else "在「可用输入法」里把 Eta 输入法开关打开",
            12.5f, Tokens.muted
        ).also { it.setPadding(0, ui.dp(4f), 0, 0) })
        line.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(line, LinearLayout.LayoutParams(-1, -2))

        val h = ui.hint(col, "打开系统设置后找到 Eta 输入法并启用，回到本页会自动刷新状态。")
        h.setPadding(ui.dp(8f), ui.dp(10f), ui.dp(8f), 0)

        actions("打开系统输入法设置", "我已完成，下一步", { openImeSettings() }, {
            if (!imeEnabled()) ui.toast("输入法还没启用，稍后可在系统设置里打开")
            setStep(2)
        })
    }

    private fun imeEnabled(): Boolean = ImeState.enabled(this)

    private fun openImeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        } catch (e: Throwable) {
            ui.toast("打不开系统输入法设置：" + (e.message ?: "未知错误"))
        }
    }

    // ------------------------------------------------------------------ Step 2 设为默认

    private fun buildDefault() {
        val col = newPage(center = false)
        heading(col, "第二步 · 设为默认", "把 Eta 设为当前输入法，才能在任意 App 里唤起。")

        // 只在第一次进入本步时后台问一次 Root，否则 render→refresh→render 会自己转圈
        if (!defaultQueried) {
            defaultQueried = true
            ImeState.refreshDefault(this) { if (step == 2) { defaultQueried = true; render(false) } }
        }
        val cur = currentIme()
        val isEta = cur.contains(IME_PKG)
        val card = ui.card(col, 6)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(16f), ui.dp(15f), ui.dp(16f), ui.dp(15f))
        }
        box.addView(ui.text("当前默认输入法", 12.5f, Tokens.muted))
        box.addView(ui.text(if (cur.isEmpty()) "未获取（可到系统设置里查看）" else cur, 15f, Tokens.ink, bold = true).apply {
            setLineSpacing(ui.dp(4f).toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = ui.dp(6f) })

        val state = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        state.addView(dot(if (isEta) GREEN else GREY), LinearLayout.LayoutParams(
            ui.dp(9f), ui.dp(9f)
        ).also { it.marginEnd = ui.dp(9f) })
        state.addView(ui.text(
            if (isEta) "就是 Eta 输入法" else "还不是 Eta 输入法",
            12.5f, if (isEta) Tokens.accent else Tokens.muted, bold = isEta
        ))
        box.addView(state, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = ui.dp(10f) })
        card.addView(box, LinearLayout.LayoutParams(-1, -2))

        val h = ui.hint(col, "有 Root 时直接写入系统设置；没有 Root 会打开系统设置让你手动选一次。")
        h.setPadding(ui.dp(8f), ui.dp(10f), ui.dp(8f), 0)

        val skip = ui.text("先跳过，稍后到设置里再开 ›", 13f, Tokens.muted, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, ui.dp(20f), 0, 0)
            isClickable = true
            setOnClickListener { setStep(3) }
        }
        col.addView(skip, LinearLayout.LayoutParams(-1, -2))

        actions("一键设为默认", "打开输入法选择器", { oneKeyDefault() }, { openImePicker() })
    }

    private fun currentIme(): String = ImeState.rememberedDefault()

    /** 先试 Root（su 在后台线程，别卡主线程），失败退化为打开系统设置 */
    private fun oneKeyDefault() {
        if (settingDefault) return
        settingDefault = true
        ui.toast("正在尝试用 Root 设为默认…")
        Thread {
            val rt = RootTools(this)
            val ok = rt.available()
            val r = if (ok) rt.setDefaultIme() else null
            main.post {
                settingDefault = false
                if (r != null && r.ok) {
                    ui.toast("已把 Eta 设为默认输入法")
                    if (step == 2) render(false)
                } else {
                    ui.toast("请手动选择 Eta 输入法")
                    openImeSettings()
                }
            }
        }.start()
    }

    private fun openImePicker() {
        try {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SUBTYPE_SETTINGS))
        } catch (_: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            } catch (e: Throwable) {
                ui.toast("打不开输入法选择器：" + (e.message ?: "未知错误"))
            }
        }
    }

    // ------------------------------------------------------------------ Step 3 权限与体验

    private fun buildPermissions() {
        val col = newPage(center = false)
        heading(
            col, "第三步 · 权限与体验",
            "以下权限都可随时在系统设置里关闭，不影响键盘基本输入。"
        )

        val notifOn = notifGranted()
        permCard(
            col, Icons.BELL, "通知权限",
            "用于更新提示和崩溃提示，不推送广告。",
            if (notifOn) "已允许" else "未允许", notifOn, "去开启"
        ) { requestNotify() }

        val batteryOk = isIgnoringBattery()
        permCard(
            col, Icons.SHIELD, "忽略电池优化",
            "避免系统休眠时把输入法后台进程回收。",
            if (batteryOk) "已忽略" else "未忽略", batteryOk, "去开启"
        ) { openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), null) }

        val a11yOk = accessibilityOn()
        permCard(
            col, Icons.LINK, "无障碍（可选）",
            "仅用于「交给 Eta」在其它 App 里跨应用取词。",
            if (a11yOk) "已开启" else "未开启", a11yOk, "去开启"
        ) { openSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), null) }

        val overlayOk = overlayOn()
        permCard(
            col, Icons.LAYERS, "悬浮窗（可选）",
            "用于键盘上浮面板，不开启也能正常打字。",
            if (overlayOk) "已允许" else "未允许", overlayOk, "去开启"
        ) {
            openSettings(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
                null
            )
        }

        actions("继续", null, { setStep(4) })
    }

    private fun permCard(
        parent: LinearLayout,
        icon: Int,
        title: String,
        desc: String,
        state: String,
        ok: Boolean,
        action: String,
        onTap: () -> Unit,
    ) {
        val card = ui.card(parent, 5)
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(14f), ui.dp(13f), ui.dp(12f), ui.dp(13f))
        }
        val badge = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = ui.dp(12f).toFloat()
                setColor(Tokens.accentSoft)
            }
            addView(GlyphView(this@OnboardingActivity, icon, Tokens.accent, 20f),
                FrameLayout.LayoutParams(ui.dp(20f), ui.dp(20f)).also { it.gravity = Gravity.CENTER })
        }
        line.addView(badge, LinearLayout.LayoutParams(ui.dp(40f), ui.dp(40f)).also {
            it.marginEnd = ui.dp(11f)
        })

        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(ui.text(title, 15.5f, Tokens.ink, bold = true))
        body.addView(ui.text(desc, 11.5f, Tokens.muted).also {
            it.setLineSpacing(ui.dp(3f).toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = ui.dp(3f) })
        body.addView(ui.text(state, 11.5f, if (ok) Tokens.accent else Tokens.muted, bold = ok),
            LinearLayout.LayoutParams(-1, -2).also { it.topMargin = ui.dp(4f) })
        line.addView(body, LinearLayout.LayoutParams(0, -2, 1f))

        val pill = ui.text(action, 12f, Tokens.accent, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(13f), ui.dp(8f), ui.dp(13f), ui.dp(8f))
            background = GradientDrawable().apply {
                cornerRadius = ui.dp(12f).toFloat()
                setColor(Tokens.accentSoft)
            }
            isClickable = true
            setOnClickListener { onTap() }
        }
        ui.pressable(pill, 0.94f)
        line.addView(pill, LinearLayout.LayoutParams(-2, -2).also { it.marginStart = ui.dp(8f) })
        card.addView(line, LinearLayout.LayoutParams(-1, -2))
    }

    private fun notifGranted(): Boolean = try {
        if (Build.VERSION.SDK_INT >= 33) {
            checkSelfPermission(PERM_NOTIFY) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    } catch (_: Throwable) {
        false
    }

    private fun requestNotify() {
        if (Build.VERSION.SDK_INT >= 33 && !notifGranted()) {
            requestPermissions(arrayOf(PERM_NOTIFY), REQ_NOTIFY)
        } else {
            ui.toast("通知权限已开启，无需重复申请")
        }
    }

    private fun isIgnoringBattery(): Boolean = try {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(packageName)
    } catch (_: Throwable) {
        false
    }

    private fun accessibilityOn(): Boolean = try {
        val v = Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: ""
        v.contains(packageName)
    } catch (_: Throwable) {
        false
    }

    private fun overlayOn(): Boolean = try {
        Settings.canDrawOverlays(this)
    } catch (_: Throwable) {
        false
    }

    private fun openSettings(intent: Intent, fallback: String?) {
        try {
            startActivity(intent)
        } catch (e: Throwable) {
            ui.toast(fallback ?: ("打不开系统设置：" + (e.message ?: "未知错误")))
        }
    }

    // ------------------------------------------------------------------ Step 4 协议

    private fun buildTerms() {
        val col = newPage(center = false)
        heading(col, "最后一步 · 协议", null)

        val card = ui.card(col, 6)
        val sv = ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(16f), ui.dp(14f), ui.dp(16f), ui.dp(16f))
        }
        body.addView(ui.text(TERMS_TEXT, 12.5f, Tokens.ink).apply {
            setLineSpacing(ui.dp(6f).toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, -2))
        sv.addView(body, FrameLayout.LayoutParams(-1, -2))
        card.addView(sv, LinearLayout.LayoutParams(-1, ui.dp(240f)))

        val agreeCard = ui.card(col, 6)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(15f), ui.dp(15f), ui.dp(15f), ui.dp(15f))
            isClickable = true
            setOnClickListener { toggleAgree() }
        }
        val cb = OnbCheckView(this).apply { checked = agreeing }
        checkBox = cb
        row.addView(cb, LinearLayout.LayoutParams(ui.dp(24f), ui.dp(24f)).also {
            it.marginEnd = ui.dp(12f)
        })
        row.addView(ui.text("我已阅读并同意《用户协议》与《隐私政策》", 13.5f, Tokens.ink).apply {
            setLineSpacing(ui.dp(4f).toFloat(), 1f)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        ui.pressable(row, 0.99f)
        agreeCard.addView(row, LinearLayout.LayoutParams(-1, -2))

        actions(
            "完成", "不同意并退出",
            { finishOnboarding() }, { finishAffinity() },
            primaryEnabled = agreeing
        )
    }

    private fun toggleAgree() {
        agreeing = !agreeing
        checkBox?.checked = agreeing
        doneBtn?.alpha = if (agreeing) 1f else 0.45f
    }

    private fun finishOnboarding() {
        if (!agreeing) {
            ui.toast("请先勾选同意")
            return
        }
        prefs.tosAccepted = true
        prefs.onboardingDone = true
        startActivity(Intent(this, SettingsActivity::class.java))
        finish()
    }
}

// ---------------------------------------------------------------------- 自绘控件

/** 开屏 logo：accent 圆角方块 + 白色粗线 E */
private class OnbLogoView(ctx: Context) : View(ctx) {

    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        fill.color = Tokens.accent
        c.drawRoundRect(RectF(0f, 0f, w, h), 34f * d, 34f * d, fill)

        stroke.strokeWidth = 9.5f * d
        val x0 = w * 0.33f
        val x1 = w * 0.70f
        val y0 = h * 0.30f
        val y1 = h * 0.50f
        val y2 = h * 0.70f
        val p = Path()
        p.moveTo(x1, y0)
        p.lineTo(x0, y0)
        p.lineTo(x0, y2)
        p.lineTo(x1, y2)
        c.drawPath(p, stroke)
        c.drawLine(x0, y1, w * 0.63f, y1, stroke)
    }
}

/** 自绘勾选框：勾选态 = accent 填充 + 白勾，未选 = 1.5dp 描边 */
private class OnbCheckView(ctx: Context) : View(ctx) {

    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private var _checked = false
    var checked: Boolean
        get() = _checked
        set(v) {
            _checked = v
            invalidate()
        }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pad = 1.6f * d
        val r = RectF(pad, pad, w - pad, h - pad)
        val rad = 7f * d
        if (_checked) {
            p.style = Paint.Style.FILL
            p.color = Tokens.accent
            c.drawRoundRect(r, rad, rad, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2.2f * d
            p.strokeCap = Paint.Cap.ROUND
            p.strokeJoin = Paint.Join.ROUND
            p.color = Color.WHITE
            val path = Path()
            path.moveTo(w * 0.26f, h * 0.53f)
            path.lineTo(w * 0.43f, h * 0.69f)
            path.lineTo(w * 0.75f, h * 0.33f)
            c.drawPath(path, p)
        } else {
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.5f * d
            p.color = Tokens.muted
            c.drawRoundRect(r, rad, rad, p)
        }
    }
}

// ---------------------------------------------------------------------- 协议正文

private val TERMS_TEXT = """
    Eta 输入法 · 用户协议与隐私政策（摘要）

    一、这是个人自用构建
    Eta 输入法由个人开发、自用为主，没有商业运营，也没有在线账号体系。你可以自由安装、卸载，也可以改本机上的这份构建。

    二、不用云输入
    本输入法不接任何云输入服务。键盘上没有云候选开关，拼音切分、组词、候选排序全部离线在本机完成。

    三、不采集、不上传输入内容
    不采集输入内容，不上传输入内容，不做按键统计，不建用户画像，也没有三方统计 SDK、广告 SDK 或崩溃上报服务。崩溃日志只写在本机私有目录，要不要导出由你决定。

    四、个性化数据只存本机
    自造词、词频、个人词库、剪贴板增强记录都存在本机应用私有目录，随时可以在「设置 → 数据」里一键清空；卸载即清除。

    五、AI 功能只在你主动点按时工作
    只有你主动点候选栏上的「交给 Eta」，当选文字才会发往你自己在设置里填写的后端地址，Key 也是你自己填的。不点就不发，没有后台轮询，也没有静默上传。

    六、开源组件
    中文分词使用 jieba（MIT 许可证），拼音与字表数据来自 pinyin-data（MIT 许可证）。两份组件的版权与许可声明随仓库一起分发。

    七、责任
    本构建按「现状」提供，不承诺零缺陷。因使用本输入法导致的数据或设备问题由使用者自行承担；你随时可以卸载并换回系统输入法。
""".trimIndent()
