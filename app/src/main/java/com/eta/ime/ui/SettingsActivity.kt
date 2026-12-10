package com.eta.ime.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.eta.ime.ai.EtaClient
import com.eta.ime.crash.CrashLogger
import com.eta.ime.data.Prefs
import com.eta.ime.pinyin.Schemes
import com.eta.ime.keyboard.Themes
import com.eta.ime.update.Updater
import java.io.File

/**
 * 设置页。全部原生 View 手写，不引 AndroidX/Compose，包体小、启动快。
 */
class SettingsActivity : Activity() {

    private lateinit var prefs: Prefs
    private var bg = 0xFFF5F7FA.toInt()
    private var cardColor = Color.WHITE
    private var fg = 0xFF1A1F26.toInt()
    private var muted = 0xFF667080.toInt()
    private var accent = 0xFF1E6FD9.toInt()

    private lateinit var root: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var baseEdit: EditText
    private lateinit var keyEdit: EditText
    private lateinit var modelEdit: EditText
    private lateinit var updateText: TextView
    private lateinit var crashText: TextView

    private val providers = ArrayList<EtaClient.Provider>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        // 侧载配置优先：/sdcard/Android/data/<pkg>/files/config.json
        if (!prefs.configured) EtaClient.loadSidecar(this, prefs)
        applyPalette()

        val scroll = ScrollView(this).apply { setBackgroundColor(bg) }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        scroll.addView(root)
        setContentView(scroll)

        buildHeader()
        buildEnableCard()
        buildModelCard()
        buildAppearanceCard()
        buildFeedbackCard()
        buildUpdateCard()
        buildDiagnosticsCard()
        buildAboutCard()

        statusText.text = statusLine()

        if (intent.hasExtra("shot")) {
            scroll.postDelayed({ saveShot(scroll, intent.getStringExtra("shot") ?: "settings") }, 700)
        }
    }

    private fun saveShot(v: View, name: String) {
        runCatching {
            val bmp = android.graphics.Bitmap.createBitmap(
                v.width.coerceAtLeast(1), v.height.coerceAtLeast(1),
                android.graphics.Bitmap.Config.ARGB_8888
            )
            v.draw(android.graphics.Canvas(bmp))
            val f = java.io.File(getExternalFilesDir(null), "$name.png")
            java.io.FileOutputStream(f).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            android.util.Log.i("EtaIME", "shot saved: ${f.absolutePath} ${f.length()}B")
        }.onFailure { android.util.Log.w("EtaIME", "shot failed", it) }
    }

    override fun onResume() {
        super.onResume()
        refreshCrashText()
    }

    private fun applyPalette() {
        val p = Themes.byId(prefs.theme)
        if (p.dark) {
            bg = 0xFF0F1115.toInt(); cardColor = 0xFF1A1D22.toInt()
            fg = 0xFFE9EDF2.toInt(); muted = 0xFF98A2B3.toInt(); accent = p.accent
        } else {
            bg = 0xFFF0F2F5.toInt(); cardColor = Color.WHITE
            fg = 0xFF1A1F26.toInt(); muted = 0xFF667080.toInt(); accent = p.accent
        }
    }

    // ---------------- 各区块 ----------------

    private fun buildHeader() {
        root.addView(text("Eta 输入法", 26, fg, true).apply {
            setPadding(dp(4), dp(4), 0, dp(2))
        })
        root.addView(
            text("版本 ${CrashLogger.versionName(this)} · 本地优先 · 不收集任何输入内容", 12, muted).apply {
                setPadding(dp(4), 0, 0, dp(12))
            })
        statusText = text("", 12, muted).apply { setPadding(dp(4), 0, 0, dp(8)) }
        root.addView(statusText)
    }

    private fun buildEnableCard() {
        val c = card("启用")
        c.addView(rowButton("打开输入法设置") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        c.addView(rowButton("切换输入法") {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        })
        c.addView(rowButton("键盘外观预览（看配色/间距）") {
            startActivity(Intent(this, KeyboardPreviewActivity::class.java))
        })
        c.addView(rowButton("键盘自测（打几个字看看）") {
            startActivity(Intent(this, KeyboardTestActivity::class.java))
        })
    }

    private fun buildModelCard() {
        val c = card("模型（连接 Eta）")
        c.addView(
            text(
                "优先复用 Eta 里的同一套 provider / key / 模型。点下面的按钮会读取 Eta 的数据库（需要 root，会弹一次授权）。" +
                        "也可以手动填写，或把 config.json 放到 /sdcard/Android/data/${packageName}/files/ 下自动载入。",
                12, muted
            ).apply { setPadding(0, 0, 0, dp(10)) }
        )

        c.addView(rowButton("① 从 Eta 导入配置") { doImport() })

        baseEdit = field("Base URL", prefs.baseUrl, InputType.TYPE_TEXT_VARIATION_URI)
        keyEdit = field("API Key", prefs.apiKey, InputType.TYPE_TEXT_VARIATION_PASSWORD)
        modelEdit = field("模型 ID", prefs.model, InputType.TYPE_CLASS_TEXT)
        c.addView(label("Base URL"))
        c.addView(baseEdit)
        c.addView(label("API Key"))
        c.addView(keyEdit)
        c.addView(label("模型"))
        c.addView(modelEdit)

        c.addView(rowButton("② 保存并测试") { saveAndTest() })
    }

    private fun buildAppearanceCard() {
        val c = card("外观")
        c.addView(label("输入方案"))
        val schemeChips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // 七种方案一行放不下，包两层流式排布
        }
        fun addSchemeChips(row: LinearLayout, items: List<Pair<String, String>>) {
            items.forEach { (id, name) ->
                val on = prefs.scheme == id
                val t = text(name, 13, if (on) Color.WHITE else fg)
                t.gravity = Gravity.CENTER
                t.setPadding(dp(11), dp(7), dp(11), dp(7))
                t.background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(if (on) accent else cardColor)
                    if (!on) setStroke(dp(1), 0x22000000)
                }
                t.setOnClickListener {
                    prefs.scheme = id
                    recreate()
                }
                row.addView(t, LinearLayout.LayoutParams(WRAP, WRAP).also { it.marginEnd = dp(6) })
            }
        }
        val all = Schemes.LIST
        addSchemeChips(schemeChips, all.take(4))
        c.addView(schemeChips)
        val schemeChips2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        addSchemeChips(schemeChips2, all.drop(4))
        c.addView(schemeChips2)
        c.addView(
            text("双拼下点中/英键上方的「中/英」是切中英，长按它可以直接换方案；微软/搜狗/紫光的 ing 在分号键上。", 12, muted)
                .apply { setPadding(0, dp(8), 0, 0) }
        )
        c.addView(rowSwitch("显示双拼键位提示（键帽右下角的小韵母）", prefs.showRimeHints) { on ->
            prefs.showRimeHints = on
        })

        c.addView(label("主题"))
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        Themes.all.forEach { theme ->
            val t = text(theme.label, 13, if (prefs.theme == theme.id) Color.WHITE else fg)
            t.gravity = Gravity.CENTER
            t.setPadding(dp(12), dp(7), dp(12), dp(7))
            t.background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(if (prefs.theme == theme.id) accent else cardColor)
                if (prefs.theme != theme.id) setStroke(dp(1), 0x22000000)
            }
            t.setOnClickListener {
                prefs.theme = theme.id
                recreate()
            }
            chips.addView(t, LinearLayout.LayoutParams(WRAP, WRAP).also {
                it.marginEnd = dp(8)
            })
        }
        c.addView(chips)

        val seek = SeekBar(this).apply {
            max = 120
            progress = prefs.keyboardHeightDp - 220
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    prefs.keyboardHeightDp = 220 + p
                    (root.findViewWithTag<TextView>("heightLabel"))?.text =
                        "键盘高度：${220 + p}dp"
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        val heightLabel = label("键盘高度：${prefs.keyboardHeightDp}dp").apply { tag = "heightLabel" }
        c.addView(heightLabel)
        c.addView(seek)

        c.addView(rowSwitch("显示顶部 AI 动作栏", prefs.showActionBar) { prefs.showActionBar = it })
    }

    private fun buildFeedbackCard() {
        val c = card("手感")
        c.addView(rowSwitch("按键震动", prefs.vibrate) { prefs.vibrate = it })
        c.addView(rowSwitch("按键音", prefs.sound) { prefs.sound = it })
        c.addView(
            rowSwitch("把 Eta 的记忆用作写作背景（可选，仅本地）", prefs.useEtaMemory) { on ->
                if (on) {
                    if (!EtaClient.importMemory(this)) {
                        toast("读取 Eta 记忆失败（root 未授权或文件不存在）")
                        prefs.useEtaMemory = false
                        return@rowSwitch
                    }
                }
                prefs.useEtaMemory = on
            }
        )
    }

    private fun buildUpdateCard() {
        val c = card("更新")
        c.addView(
            text("只在后台静默检查版本，绝不自作主张安装。", 12, muted)
                .apply { setPadding(0, 0, 0, dp(8)) }
        )
        updateText = text("", 12, muted)
        c.addView(updateText)
        c.addView(rowSwitch("允许自动检查更新", prefs.autoCheckUpdate) { prefs.autoCheckUpdate = it })
        c.addView(rowButton("立即检查更新") { checkUpdate() })
    }

    private fun buildDiagnosticsCard() {
        val c = card("诊断")
        crashText = text("", 12, muted)
        c.addView(crashText)
        c.addView(rowButton("导出崩溃日志") { exportCrashes() })
        c.addView(rowButton("清空日志") {
            CrashLogger.list(this).forEach { it.delete() }
            refreshCrashText()
        })
    }

    private fun buildAboutCard() {
        val c = card("关于")
        c.addView(
            text(
                "开源许可：Material Symbols 图标（Apache-2.0，google/material-design-icons）；" +
                        "布局尺寸参考 FlorisBoard（Apache-2.0）。本项目代码 Apache-2.0。",
                11, muted
            )
        )
        c.addView(rowButton("在 GitHub 上查看") {
            runCatching {
                startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${Updater.REPO}"))
                )
            }
        })
    }

    // ---------------- 行为 ----------------

    private fun doImport() {
        statusText.text = "正在读取 Eta 数据库…"
        Thread {
            var list: List<EtaClient.Provider>? = null
            var err: String? = null
            try {
                list = EtaClient.importFromEta(this)
            } catch (e: Exception) {
                err = e.message
            }
            runOnUiThread {
                if (err != null) {
                    statusText.text = "导入失败：$err"
                    return@runOnUiThread
                }
                if (list.isNullOrEmpty()) {
                    statusText.text = "Eta 里没有已启用且填了 Key 的 provider"
                    return@runOnUiThread
                }
                providers.clear()
                providers.addAll(list)
                val p = providers.firstOrNull { it.id == prefs.providerName }
                    ?: providers.firstOrNull { it.id.contains("deepseek") }
                    ?: providers.first()
                baseEdit.setText(p.baseUrl)
                keyEdit.setText(p.apiKey)
                val m = p.models.firstOrNull { it == prefs.model } ?: p.models.firstOrNull() ?: ""
                modelEdit.setText(m)
                prefs.providerName = p.id
                statusText.text = "导入成功：${p.name} / $m（点「保存并测试」写入）"
            }
        }.start()
    }

    private fun saveAndTest() {
        prefs.baseUrl = baseEdit.text.toString().trim()
        prefs.apiKey = keyEdit.text.toString().trim()
        prefs.model = modelEdit.text.toString().trim()
        if (!prefs.configured) {
            toast("Base URL / Key / 模型 都要填")
            return
        }
        statusText.text = "已保存，正在测试…"
        Thread {
            val msg = try {
                "连接正常，模型回了：${EtaClient.ping(prefs)}"
            } catch (e: Exception) {
                "连接失败：${e.message}"
            }
            runOnUiThread { statusText.text = "$msg（${prefs.providerName}）" }
        }.start()
    }

    private fun checkUpdate() {
        updateText.text = "检查中…"
        Thread {
            val r = runCatching { Updater.check(prefs.updateRepo) }.getOrNull()
            runOnUiThread {
                when {
                    r == null -> updateText.text = "检查失败：网络或仓库未发布"
                    !Updater.isNewer(CrashLogger.versionName(this), r.tag) ->
                        updateText.text = "已是最新（${CrashLogger.versionName(this)}）"
                    else -> {
                        updateText.text = "发现 ${r.tag}：${r.notes.take(60).replace('\n', ' ')}"
                        updateText.setOnClickListener {
                            Thread {
                                runCatching {
                                    val f = Updater.download(this, r.apkUrl)
                                    runOnUiThread {
                                        if (!Updater.canInstall(this)) Updater.openInstallPermission(this)
                                        else Updater.install(this, f)
                                    }
                                }.onFailure { e ->
                                    runOnUiThread { toast("下载失败：${e.message}") }
                                }
                            }.start()
                        }
                    }
                }
            }
        }.start()
    }

    private fun exportCrashes() {
        val files = CrashLogger.list(this)
        if (files.isEmpty()) {
            toast("没有崩溃日志")
            return
        }
        val out = File(cacheDir, "eta-ime-crash.txt")
        out.writeText(files.joinToString("\n\n=====\n\n") { it.readText() })
        val uri = Uri.parse("content://${packageName}.apk/${out.name}")
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(i, "导出日志"))
    }

    private fun refreshCrashText() {
        val n = CrashLogger.list(this).size
        crashText.text = if (n == 0) "没有崩溃记录" else "本地有 $n 条崩溃记录（只存在手机上）"
    }

    private fun statusLine(): String =
        if (prefs.configured) "当前：${prefs.providerName.ifBlank { "自定义" }} / ${prefs.model}"
        else "尚未配置模型"

    // ---------------- UI 小工具 ----------------

    private fun card(title: String): LinearLayout {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(cardColor)
                cornerRadius = dp(18).toFloat()
            }
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).also { it.bottomMargin = dp(12) }
        }
        wrap.addView(text(title, 15, fg, true).apply { setPadding(0, 0, 0, dp(8)) })
        root.addView(wrap)
        return wrap
    }

    private fun label(s: String): TextView =
        text(s, 12, muted).apply { setPadding(0, dp(8), 0, dp(2)) }

    private fun text(s: String, size: Int, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = s
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun field(hintText: String, value: String, inputType: Int): EditText =
        EditText(this).apply {
            hint = hintText
            setText(value)
            this.inputType = inputType
            setSingleLine(true)
            // 注意顺序：setSingleLine / setInputType 会重置 transformation，必须放在最后
            if (inputType == InputType.TYPE_TEXT_VARIATION_PASSWORD) {
                setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance())
            }
            textSize = 13f
            setTextColor(fg)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(if (prefs.theme == "dark" || prefs.theme == "black") 0xFF14171B.toInt() else 0xFFF4F6F9.toInt())
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), 0x14000000)
            }
        }

    private fun rowButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 13f
            isAllCaps = false
            setTextColor(accent)
            background = GradientDrawable().apply {
                setColor(if (prefs.theme == "dark" || prefs.theme == "black") 0xFF1F242C.toInt() else 0xFFEFF3F9.toInt())
                cornerRadius = dp(12).toFloat()
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(MATCH, dp(44)).also { it.topMargin = dp(6) }
        }

    private fun rowSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit): Switch =
        Switch(this).apply {
            text = label
            textSize = 13f
            setTextColor(fg)
            isChecked = checked
            setPadding(0, dp(6), 0, dp(6))
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics)
            .toInt()

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
