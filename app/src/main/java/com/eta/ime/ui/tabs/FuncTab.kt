package com.eta.ime.ui.tabs

import android.content.SharedPreferences
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.eta.ime.crash.CrashLogger
import com.eta.ime.data.Personal
import com.eta.ime.data.Prefs
import com.eta.ime.keyboard.SoundFx
import com.eta.ime.root.RootTools
import com.eta.ime.ui.Icons
import com.eta.ime.ui.NavHost
import com.eta.ime.ui.Screen
import com.eta.ime.ui.Tokens
import java.io.File
import java.util.Locale

/**
 * 「功能」Tab：一级入口 + 11 个二级页。
 *
 * 只消费 [com.eta.ime.ui.Ui] 提供的组件（白卡 / 分段 / 开关 / 滑杆 / 按钮），
 * 不自己画卡片、不写死颜色；需要但没有进 Prefs 的键（自动填充、文字编辑、
 * 底栏、跨设备剪切板）就地读写名为 eta_ime 的 SharedPreferences，前缀刻意
 * 与 Prefs.kt 里的键名保持同一命名风格，后续搬进 Prefs 不需要迁移数据。
 */
object FuncTab {

    // ------------------------------------------------------------------ 一级页

    fun build(nav: NavHost, prefs: Prefs, col: LinearLayout) {
        val ui = nav.ui

        ui.section(col, "输入操作")
        ui.row(col, Icons.WAVE, "下滑手势", "按键下滑动作绑定") {
            pageGesture(nav, prefs)
        }
        ui.row(col, Icons.CLIPBOARD, "剪切板增强", "跨设备内容与剪切板限制") {
            pageClip(nav, prefs)
        }
        ui.row(col, Icons.VIBRATE, "触感反馈", "自定义微信输入法震动") {
            pageHaptic(nav, prefs)
        }
        ui.row(col, Icons.NOTE, "触感音效", "替换微信输入法按键音") {
            pageSound(nav, prefs)
        }

        ui.section(col, "扩展")
        ui.row(col, Icons.NOTE, "常用语管理", "编辑、排序与导入导出") {
            pagePhrases(nav, prefs)
        }
        ui.row(col, Icons.BOOK, "用户词库", "预览学习词条与导出 TXT") {
            pageWords(nav, prefs)
        }
        ui.row(col, Icons.CLOUD, "全量备份", "备份与恢复词库、常用语及词频") {
            pageBackup(nav)
        }
        ui.row(col, Icons.KEYBOARD, "输入法底栏", "自定义底栏与系统底栏设置") {
            pageBottomBar(nav)
        }
        ui.row(col, Icons.DOTS, "其他", "更多功能设置") {
            pageMisc(nav, prefs)
        }

        ui.hint(col, "以上功能只作用于本机输入法，不上传输入内容。带「Root」字样的能力在没有 su 时会退回普通文件读写。")
    }

    // ------------------------------------------------------------------ 页面骨架

    /** 丢掉栈顶这一页并按同一标题重建（选完就刷新的页面全走这里） */
    private fun reopen(nav: NavHost, title: String, icons: Int?, block: (Screen) -> Unit) {
        nav.pop()
        nav.open(title, icons, null) { s -> block(s) }
    }

    private fun sp(nav: NavHost): SharedPreferences =
        nav.ui.a.getSharedPreferences("eta_ime", 0)

    private fun flag(sp: SharedPreferences, key: String, def: Boolean): Boolean =
        try {
            sp.getBoolean(key, def)
        } catch (_: Throwable) {
            def
        }

    private fun setFlag(sp: SharedPreferences, key: String, v: Boolean) {
        try {
            sp.edit().putBoolean(key, v).apply()
        } catch (_: Throwable) {
        }
    }

    private fun num(sp: SharedPreferences, key: String, def: Int): Int =
        try {
            sp.getInt(key, def)
        } catch (_: Throwable) {
            def
        }

    private fun setNum(sp: SharedPreferences, key: String, v: Int) {
        try {
            sp.edit().putInt(key, v).apply()
        } catch (_: Throwable) {
        }
    }

    private fun str(sp: SharedPreferences, key: String, def: String): String =
        try {
            sp.getString(key, def) ?: def
        } catch (_: Throwable) {
            def
        }

    private fun setStr(sp: SharedPreferences, key: String, v: String) {
        try {
            sp.edit().putString(key, v).apply()
        } catch (_: Throwable) {
        }
    }

    /** 卡片内的一条 0.5dp 发丝线 */
    private fun divider(nav: NavHost, parent: LinearLayout, insetDp: Float = 16f) {
        val ui = nav.ui
        val v = View(ui.a)
        v.setBackgroundColor(Tokens.hair)
        parent.addView(v, LinearLayout.LayoutParams(-1, maxOf(1, ui.dp(0.5f))).also {
            it.marginStart = ui.dp(insetDp)
            it.marginEnd = ui.dp(insetDp)
        })
    }

    private fun sizeText(bytes: Long): String =
        if (bytes < 1024L) "$bytes B"
        else String.format(Locale.US, "%.1f KB", bytes / 1024.0)

    // ------------------------------------------------------------------ 1 下滑手势

    private val GESTURES: List<Pair<String, String>> = listOf(
        "none" to "无动作",
        "copy" to "复制",
        "paste" to "粘贴",
        "select_all" to "全选",
        "undo" to "撤销",
        "emoji" to "表情",
        "lang" to "中英切换",
    )

    private fun pageGesture(nav: NavHost, prefs: Prefs, re: Boolean = false) {
        if (re) {
            reopen(nav, "下滑手势", null) { s -> gestureBody(nav, prefs, s) }
        } else {
            nav.open("下滑手势") { s -> gestureBody(nav, prefs, s) }
        }
    }

    private fun gestureBody(nav: NavHost, prefs: Prefs, s: Screen) {
        val ui = nav.ui
        ui.section(s.col, "按键布局", top = 6)
        // 九宫格还没做：选中后 toast 并整页重建，视觉上自动退回 26 键
        ui.segmentRow(
            s.col, "布局",
            listOf("day" to "26 键", "nine" to "九宫格"),
            "day",
        ) { id ->
            if (id == "nine") {
                nav.toast("九宫格布局将在后续版本提供")
                pageGesture(nav, prefs, true)
            }
        }
        ui.section(s.col, "下滑动作")
        val cur = prefs.gestureDownAction
        GESTURES.forEach { (id, label) ->
            ui.row(
                s.col, null, label, id,
                value = if (cur == id) "✓" else null,
                chevron = false,
            ) {
                prefs.gestureDownAction = id
                nav.toast(if (id == "none") "已关闭下滑动作" else "下滑 = $label")
                pageGesture(nav, prefs, true)
            }
        }
        ui.hint(
            s.col,
            "按住 26 键的字母键往下滑约 34dp 触发该动作；横滑仍然走原来的选词逻辑，不会误触。"
                    + "复制 / 粘贴 / 全选 / 撤销走当前输入框的编辑能力，表情会打开表情面板，中英切换等于按一次 Shift。"
        )
    }

    // ------------------------------------------------------------------ 2 剪切板增强

    private fun pageClip(nav: NavHost, prefs: Prefs, re: Boolean = false) {
        if (re) {
            reopen(nav, "剪切板增强", Icons.REFRESH) { s -> clipBody(nav, prefs, s) }
        } else {
            nav.open("剪切板增强", Icons.REFRESH, onAction = {
                nav.toast("已刷新")
                pageClip(nav, prefs, true)
            }) { s -> clipBody(nav, prefs, s) }
        }
    }

    private fun clipBody(nav: NavHost, prefs: Prefs, s: Screen) {
        val ui = nav.ui
        val s1 = sp(nav)

        ui.section(s.col, "剪切板设置", top = 6)
        ui.toggleRow(
            s.col, "显示跨设备剪切板", "显示其它设备同步过来的剪切板记录",
            flag(s1, "clip_cross_device", true),
        ) { setFlag(s1, "clip_cross_device", it) }
        ui.toggleRow(
            s.col, "显示新收到的跨设备剪切板内容", "新内容到达时置顶显示一条提醒",
            flag(s1, "clip_cross_new", true),
        ) { setFlag(s1, "clip_cross_new", it) }
        ui.toggleRow(
            s.col, "解除存留时间限制", "延长未固定内容的保存时间",
            prefs.clipUnlimitedTime,
        ) { prefs.clipUnlimitedTime = it }
        ui.toggleRow(
            s.col, "解除复制字数限制", "允许保存超过原字数限制的文本",
            prefs.clipUnlimitedChars,
        ) { prefs.clipUnlimitedChars = it }
        ui.toggleRow(
            s.col, "显示图片", "在微信输入法剪切板中显示图片记录",
            prefs.clipShowImages,
        ) { prefs.clipShowImages = it }

        ui.section(s.col, "保留与显示")
        ui.segmentRow(
            s.col, "图片高度",
            listOf("one" to "一行", "two" to "两行"),
            prefs.clipImageRows,
        ) { id -> prefs.clipImageRows = id }
        ui.segmentRow(
            s.col, "图片位置",
            listOf("left" to "靠左", "center" to "居中", "right" to "靠右"),
            prefs.clipImageAlign,
        ) { id -> prefs.clipImageAlign = id }
        ui.sliderRow(
            s.col, "上下边距", 0, 16, prefs.clipPaddingDp,
            format = { "$it dp" },
        ) { prefs.clipPaddingDp = it }

        val clear = ui.text("清空剪切板历史", 16f, Tokens.danger, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(18f), ui.dp(16f), ui.dp(18f), ui.dp(16f))
            isClickable = true
        }
        var clearArmed = false
        clear.setOnClickListener {
            // 剪贴板历史删了就找不回，跟「重置全部偏好」用同一套两段确认
            if (!clearArmed) {
                clearArmed = true
                clear.text = "再点一次确认清空"
                return@setOnClickListener
            }
            clearArmed = false
            clear.text = "清空剪切板历史"
            prefs.clipboardHistory = ""
            nav.toast("剪切板历史已清空")
        }
        ui.pressable(clear, 0.985f)
        s.col.addView(clear, LinearLayout.LayoutParams(-1, -2).also {
            it.topMargin = ui.dp(20f)
        })
        ui.hint(
            s.col,
            "跨设备剪切板依赖系统剪切板同步能力，本机没有对应服务时这两项开关不会产生副作用；"
                    + "清空只删本输入法保存的历史，不动系统剪贴板。"
        )
    }

    // ------------------------------------------------------------------ 3 触感反馈

    private fun pageHaptic(nav: NavHost, prefs: Prefs, re: Boolean = false) {
        if (re) {
            reopen(nav, "触感反馈", null) { s -> hapticBody(nav, prefs, s) }
        } else {
            nav.open("触感反馈") { s -> hapticBody(nav, prefs, s) }
        }
    }

    private fun hapticBody(nav: NavHost, prefs: Prefs, s: Screen) {
        val ui = nav.ui

        ui.section(s.col, "震动", top = 6)
        ui.toggleRow(s.col, "按键震动", "按下按键时给一次短震", prefs.vibrate) {
            prefs.vibrate = it
        }
        ui.sliderRow(
            s.col, "震动时长", 5, 40, prefs.vibrateMs.coerceIn(5, 40),
            format = { "$it ms" },
        ) { prefs.vibrateMs = it }
        ui.sliderRow(
            s.col, "震动强度", 10, 255, prefs.vibrateAmplitude.coerceIn(10, 255),
            format = { "$it" },
        ) { prefs.vibrateAmplitude = it }
        ui.toggleRow(s.col, "松手再震一次", "抬起手指时补一记更短的震动", prefs.vibrateOnRelease) {
            prefs.vibrateOnRelease = it
        }

        ui.primaryButton(s.col, "试一下", gap = 14) {
            vibrateOnce(nav, prefs)
        }
        ui.hint(
            s.col,
            "微信输入法的实测口径是 15ms / 强度 60：短到不拖沓，又能在玻璃上感觉到一下。"
                    + "部分机型把强度调到 255 也不明显，那是马达本身的上限，不是设置没生效。"
        )
    }

    private fun vibrateOnce(nav: NavHost, prefs: Prefs) {
        val vk: Vibrator? = try {
            nav.ui.a.getSystemService(Vibrator::class.java)
        } catch (_: Throwable) {
            null
        }
        if (vk == null || !vk.hasVibrator()) {
            nav.toast("这台设备没有可用的振动马达")
            return
        }
        val ms = prefs.vibrateMs.coerceIn(1, 400).toLong()
        val amp = prefs.vibrateAmplitude.coerceIn(1, 255)
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                vk.vibrate(VibrationEffect.createOneShot(ms, amp))
            } else {
                @Suppress("DEPRECATION")
                vk.vibrate(ms)
            }
        } catch (e: Throwable) {
            nav.toast("震动失败：${e.message ?: "系统拒绝"}")
        }
    }

    // ------------------------------------------------------------------ 4 触感音效

    private fun pageSound(nav: NavHost, prefs: Prefs, re: Boolean = false) {
        if (re) {
            reopen(nav, "触感音效", null) { s -> soundBody(nav, prefs, s) }
        } else {
            nav.open("触感音效") { s -> soundBody(nav, prefs, s) }
        }
    }

    private fun soundBody(nav: NavHost, prefs: Prefs, s: Screen) {
        val ui = nav.ui

        ui.section(s.col, "按键音", top = 6)
        ui.toggleRow(s.col, "按键音效", "按下按键播放短促的咔哒声", prefs.sound) {
            prefs.sound = it
        }
        ui.sliderRow(
            s.col, "按键音音量", 0, 100, prefs.soundVolume.coerceIn(0, 100),
            format = { "$it%" },
        ) { prefs.soundVolume = it }
        ui.segmentRow(
            s.col, "音色",
            listOf("warm" to "温和", "crisp" to "清脆", "soft" to "沉闷"),
            prefs.soundTimbre,
        ) { id ->
            prefs.soundTimbre = id
            nav.toast("音色：${timbreLabel(id)}")
        }

        ui.primaryButton(s.col, "试听", gap = 14) {
            try {
                val fx = SoundFx(nav.ui.a)
                fx.preview(SoundFx.CLICK, prefs.soundVolume / 100f, prefs.soundTimbre)
                // 约 1.2s 后释放 SoundPool，避免每次试听都留一个实例
                s.col.postDelayed({
                    try {
                        fx.release()
                    } catch (_: Throwable) {
                    }
                }, 1200L)
            } catch (e: Throwable) {
                nav.toast("音效不可用：${e.message ?: "音频设备被占用"}")
            }
        }
        ui.hint(
            s.col,
            "音色不另存素材，靠播放速率微调：温和 1.00×、清脆 1.18×、沉闷 0.86×，"
                    + "所以三种音色的时长与包络一致，只是听感高低不同。"
        )
    }

    private fun timbreLabel(id: String): String = when (id) {
        "crisp" -> "清脆"
        "soft" -> "沉闷"
        else -> "温和"
    }

    // ------------------------------------------------------------------ 5 常用语管理

    private fun pagePhrases(nav: NavHost, prefs: Prefs, re: Boolean = false) {
        if (re) {
            reopen(nav, "常用语管理", null) { s -> phrasesBody(nav, prefs, s) }
        } else {
            nav.open("常用语管理") { s -> phrasesBody(nav, prefs, s) }
        }
    }

    private fun phraseList(prefs: Prefs): List<String> =
        prefs.customPhrases.lines().map { it.trim() }.filter { it.isNotEmpty() }

    private fun phrasesBody(nav: NavHost, prefs: Prefs, s: Screen) {
        val ui = nav.ui
        val list = phraseList(prefs)

        ui.section(s.col, "已保存 ${list.size} 条", top = 6)
        val card = ui.card(s.col)
        if (list.isEmpty()) {
            card.addView(ui.text("还没有常用语，在下面添加一条。", 13f, Tokens.muted).also {
                it.setPadding(ui.dp(16f), ui.dp(16f), ui.dp(16f), ui.dp(16f))
            }, LinearLayout.LayoutParams(-1, -2))
        } else {
            list.forEachIndexed { idx, phrase ->
                if (idx > 0) divider(nav, card)
                val line = LinearLayout(ui.a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(ui.dp(16f), ui.dp(13f), ui.dp(12f), ui.dp(13f))
                }
                line.addView(ui.text(phrase, 15.5f, Tokens.ink), LinearLayout.LayoutParams(0, -2, 1f))
                // 删除只挂在「删除」上：整行可点会让误触直接丢词条
                val del = ui.text("删除", 13f, Tokens.danger).also {
                    it.setPadding(ui.dp(8f), ui.dp(2f), ui.dp(2f), ui.dp(2f))
                    it.isClickable = true
                }
                var delArmed = false
                del.setOnClickListener {
                    if (!delArmed) {
                        delArmed = true
                        del.text = "确认删"
                        return@setOnClickListener
                    }
                    val kept = ArrayList(list)
                    if (idx in kept.indices) kept.removeAt(idx)
                    prefs.customPhrases = kept.joinToString("\n")
                    nav.toast("已删除")
                    pagePhrases(nav, prefs, true)
                }
                line.addView(del)
                card.addView(line, LinearLayout.LayoutParams(-1, -2))
            }
        }

        ui.section(s.col, "新增")
        val et = ui.input(s.col, "比如：在开会，稍后回复", "")
        ui.primaryButton(s.col, "新增常用语") {
            val t = et.text.toString().trim()
            if (t.isEmpty()) {
                nav.toast("先输入内容")
            } else {
                prefs.customPhrases = (phraseList(prefs) + t).joinToString("\n")
                nav.toast("已添加")
                pagePhrases(nav, prefs, true)
            }
        }

        ui.secondaryButton(s.col, "导出为 TXT") {
            val dir = nav.ui.a.getExternalFilesDir(null)
            val body = phraseList(prefs).joinToString("\n")
            if (dir == null) {
                nav.toast("外部目录不可用")
            } else {
                val f = File(dir, "eta-ime-phrases.txt")
                try {
                    f.writeText(body)
                    nav.toast("已导出 ${phraseList(prefs).size} 条：${f.absolutePath}")
                } catch (e: Throwable) {
                    nav.toast("导出失败：${e.message ?: "写入被拒绝"}")
                }
            }
        }
        ui.hint(s.col, "一行一条，按保存顺序生效；删除是立即写盘的，导出文件每次覆盖写入。")
    }

    // ------------------------------------------------------------------ 6 用户词库

    private fun pageWords(nav: NavHost, prefs: Prefs, re: Boolean = false) {
        if (re) {
            reopen(nav, "用户词库", null) { s -> wordsBody(nav, prefs, s) }
        } else {
            nav.open("用户词库") { s -> wordsBody(nav, prefs, s) }
        }
    }

    private fun wordsBody(nav: NavHost, prefs: Prefs, s: Screen) {
        val ui = nav.ui
        val p = Personal(ui.a)
        val st = p.stats()
        ui.section(s.col, "学习统计", top = 6)
        ui.statsCard(
            s.col,
            listOf(
                st.keys.toString() to "按键",
                st.chars.toString() to "上屏字数",
                st.words.toString() to "词条",
            ),
        )
        ui.hint(s.col, "只统计次数，不保存上下文；整段超过 200 字的上屏不会进词频。")

        val top = p.topWords(50)
        ui.section(s.col, "高频词 Top ${top.size}")
        val card = ui.card(s.col)
        if (top.isEmpty()) {
            card.addView(ui.text("还没有学习到词条，多打几句就出来了。", 13f, Tokens.muted).also {
                it.setPadding(ui.dp(16f), ui.dp(16f), ui.dp(16f), ui.dp(16f))
            }, LinearLayout.LayoutParams(-1, -2))
        } else {
            top.forEachIndexed { idx, pair ->
                if (idx > 0) divider(nav, card)
                val line = LinearLayout(ui.a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(ui.dp(16f), ui.dp(11f), ui.dp(16f), ui.dp(11f))
                }
                line.addView(ui.text(pair.first, 15f, Tokens.ink), LinearLayout.LayoutParams(0, -2, 1f))
                line.addView(ui.text(pair.second.toString(), 13f, Tokens.muted))
                card.addView(line, LinearLayout.LayoutParams(-1, -2))
            }
        }

        ui.secondaryButton(s.col, "导出 TXT", gap = 14) {
            val dir = ui.a.getExternalFilesDir(null)
            if (dir == null) {
                nav.toast("外部目录不可用")
            } else {
                val f = File(dir, "eta-ime-words.txt")
                try {
                    f.writeText(p.exportTxt())
                    nav.toast("已导出：${f.absolutePath}")
                } catch (e: Throwable) {
                    nav.toast("导出失败：${e.message ?: "写入被拒绝"}")
                }
            }
        }
        val clear = ui.text("清空词库", 16f, Tokens.danger, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(18f), ui.dp(15f), ui.dp(18f), ui.dp(15f))
            isClickable = true
        }
        var clearArmed = false
        clear.setOnClickListener {
            if (!clearArmed) {
                clearArmed = true
                clear.text = "再点一次确认清空"
                return@setOnClickListener
            }
            clearArmed = false
            clear.text = "清空词库"
            try {
                p.clear()
                nav.toast("词库已清空")
                pageWords(nav, prefs, true)
            } catch (e: Throwable) {
                nav.toast("清空失败：${e.message ?: "文件被占用"}")
            }
        }
        ui.pressable(clear, 0.985f)
        s.col.addView(clear, LinearLayout.LayoutParams(-1, -2).also {
            it.topMargin = ui.dp(18f)
        })
        ui.hint(s.col, "清空会删掉 personal.json 里的词频与按键统计，不可撤销。")
    }

    // ------------------------------------------------------------------ 7 全量备份

    private fun pageBackup(nav: NavHost, re: Boolean = false) {
        if (re) {
            reopen(nav, "全量备份", null) { s -> backupBody(nav, s) }
        } else {
            nav.open("全量备份") { s -> backupBody(nav, s) }
        }
    }

    private fun backupDir(nav: NavHost): File {
        val app = nav.ui.a
        val base = app.getExternalFilesDir(null) ?: app.filesDir
        return File(base, "backup")
    }

    private fun dirText(dir: File): String {
        val files = try {
            dir.listFiles()
        } catch (_: Throwable) {
            null
        }
        if (files == null || files.isEmpty()) return "备份目录为空：${dir.absolutePath}"
        val sb = StringBuilder()
        files.sortedBy { it.name }.forEach {
            sb.append(it.name).append("    ").append(sizeText(it.length())).append('\n')
        }
        sb.append(dir.absolutePath)
        return sb.toString()
    }

    private fun backupBody(nav: NavHost, s: Screen) {
        val ui = nav.ui
        val app = ui.a
        val dir = backupDir(nav)

        ui.section(s.col, "本地备份", top = 6)
        val card = ui.card(s.col)
        val status = ui.text("", 12.5f, Tokens.muted).apply {
            setLineSpacing(ui.dp(4f).toFloat(), 1f)
            setTextIsSelectable(true)
        }
        card.addView(status, LinearLayout.LayoutParams(-1, -2).also {
            it.setMargins(ui.dp(16f), ui.dp(14f), ui.dp(16f), ui.dp(14f))
        })
        status.text = dirText(dir)

        ui.primaryButton(s.col, "备份到本地", gap = 12) {
            val lines = ArrayList<String>()
            try {
                if (!dir.exists()) dir.mkdirs()
            } catch (_: Throwable) {
            }
            if (!dir.isDirectory) {
                status.text = "无法创建备份目录：${dir.absolutePath}"
                nav.toast("备份目录不可写")
                return@primaryButton
            }

            // 1) 词频 / 统计：先落盘，避免把内存里还没写的几次按键丢掉
            try {
                Personal(app).flush()
            } catch (_: Throwable) {
            }
            val personal = File(app.filesDir, "personal.json")
            if (personal.exists() && personal.length() > 0L) {
                val dest = File(dir, "personal.json")
                try {
                    personal.copyTo(dest, true)
                    lines.add("personal.json    ${sizeText(dest.length())}")
                } catch (e: Throwable) {
                    lines.add("personal.json    复制失败（${e.message ?: "IO"}）")
                }
            } else {
                lines.add("personal.json    尚未生成")
            }

            // 2) 设置：有 Root 走 RootTools（会顺带 chmod 644），否则按同 uid 直拷
            val destXml = File(dir, "eta_ime.xml")
            val rt = RootTools(app)
            var done = false
            if (rt.available()) {
                val r = rt.backupPrefs(destXml)
                if (r.ok && destXml.exists() && destXml.length() > 0L) {
                    lines.add("eta_ime.xml    ${sizeText(destXml.length())}（Root）")
                    done = true
                }
            }
            if (!done) {
                val src = File(app.applicationInfo.dataDir, "shared_prefs/eta_ime.xml")
                if (src.exists()) {
                    try {
                        src.copyTo(destXml, true)
                        lines.add("eta_ime.xml    ${sizeText(destXml.length())}")
                    } catch (e: Throwable) {
                        lines.add("eta_ime.xml    复制失败（${e.message ?: "IO"}）")
                    }
                } else {
                    lines.add("eta_ime.xml    尚未生成")
                }
            }
            status.text = lines.joinToString("\n") + "\n" + dir.absolutePath
            nav.toast("已备份到 ${dir.absolutePath}")
        }

        var restoreArmed = false
        ui.secondaryButton(s.col, "从备份恢复", gap = 8) {
            if (!restoreArmed) {
                restoreArmed = true
                nav.toast("再点一次开始恢复，会用备份覆盖当前设置与词库")
                return@secondaryButton
            }
            restoreArmed = false
            val xmlBak = File(dir, "eta_ime.xml")
            val pBak = File(dir, "personal.json")
            if (!xmlBak.exists() && !pBak.exists()) {
                nav.toast("备份目录里还没有文件")
                return@secondaryButton
            }
            val lines = ArrayList<String>()

            if (pBak.exists() && pBak.length() > 0L) {
                try {
                    pBak.copyTo(File(app.filesDir, "personal.json"), true)
                    lines.add("personal.json    已恢复")
                } catch (e: Throwable) {
                    lines.add("personal.json    恢复失败（${e.message ?: "IO"}）")
                }
            }

            if (xmlBak.exists() && xmlBak.length() > 0L) {
                val rt = RootTools(app)
                val r = if (rt.available()) rt.restorePrefs(xmlBak) else RootTools.Result(false, "无 Root")
                if (r.ok) {
                    lines.add("eta_ime.xml    已恢复（Root）")
                } else {
                    try {
                        xmlBak.copyTo(File(app.applicationInfo.dataDir, "shared_prefs/eta_ime.xml"), true)
                        lines.add("eta_ime.xml    已写入（无 Root，当前进程可能覆盖）")
                    } catch (e: Throwable) {
                        lines.add("eta_ime.xml    恢复失败（${e.message ?: "权限不足"}）")
                    }
                }
            }
            status.text = lines.joinToString("\n")
            nav.toast("重启输入法后生效")
        }

        ui.secondaryButton(s.col, "查看备份目录", gap = 8) {
            status.text = dirText(dir)
            nav.toast(dir.absolutePath)
        }

        ui.hint(
            s.col,
            "备份内容：personal.json（词频、按键与上屏统计）+ shared_prefs/eta_ime.xml（全部开关）。"
                    + "恢复覆盖的是正在使用的设置文件，必须重启输入法（或重新勾选一次）才生效。"
        )
    }

    // ------------------------------------------------------------------ 8 输入法底栏

    private fun pageBottomBar(nav: NavHost, re: Boolean = false) {
        if (re) {
            reopen(nav, "输入法底栏", null) { s -> bottomBarBody(nav, s) }
        } else {
            nav.open("输入法底栏") { s -> bottomBarBody(nav, s) }
        }
    }

    private fun bottomBarBody(nav: NavHost, s: Screen) {
        val ui = nav.ui
        val s1 = sp(nav)

        ui.section(s.col, "底栏", top = 6)
        ui.segmentRow(
            s.col, "底栏样式",
            listOf("follow" to "跟随系统", "custom" to "自定义"),
            str(s1, "bottom_bar_mode", "follow"),
        ) { id ->
            setStr(s1, "bottom_bar_mode", id)
            nav.toast(if (id == "follow") "底栏跟随系统手势条" else "底栏改用自定义高度")
        }
        ui.sliderRow(
            s.col, "底栏高度", 44, 64,
            num(s1, "bottom_bar_dp", 48).coerceIn(44, 64),
            format = { "$it dp" },
        ) { setNum(s1, "bottom_bar_dp", it) }
        ui.toggleRow(
            s.col, "显示候选栏", "键盘顶部常驻候选词条",
            flag(s1, "show_cand_bar", true),
        ) { setFlag(s1, "show_cand_bar", it) }

        ui.hint(
            s.col,
            "跟随系统时底栏高度等于当前导航条 / 手势区高度，自定义后不再随系统变化；"
                    + "候选栏常驻指的是它始终占住键盘顶部一行，关掉后候选只在输入时以浮层出现。"
        )
    }

    // ------------------------------------------------------------------ 9 其他

    private fun pageMisc(nav: NavHost, prefs: Prefs, re: Boolean = false) {
        if (re) {
            reopen(nav, "其他", null) { s -> miscBody(nav, prefs, s) }
        } else {
            nav.open("其他") { s -> miscBody(nav, prefs, s) }
        }
    }

    private fun miscBody(nav: NavHost, prefs: Prefs, s: Screen) {
        val ui = nav.ui

        ui.section(s.col, "崩溃日志", top = 6)
        val files = try {
            CrashLogger.list(ui.a)
        } catch (_: Throwable) {
            emptyList<File>()
        }
        val latest = files.firstOrNull()
        val body = if (latest == null) {
            "没有崩溃记录。"
        } else {
            val head = "${latest.name}    ${sizeText(latest.length())}\n\n"
            head + try {
                latest.readText().take(4000)
            } catch (e: Throwable) {
                "读取失败：${e.message ?: "无权限"}"
            }
        }
        val card = ui.card(s.col)
        val sv = ScrollView(ui.a).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val logText = ui.text(body, 11.5f, Tokens.muted, mono = true).apply {
            setLineSpacing(ui.dp(3f).toFloat(), 1f)
            setTextIsSelectable(true)
            setPadding(ui.dp(14f), ui.dp(6f), ui.dp(14f), ui.dp(6f))
        }
        sv.addView(logText, LinearLayout.LayoutParams(-1, -2))
        card.addView(sv, LinearLayout.LayoutParams(-1, ui.dp(260f)))

        ui.row(s.col, Icons.REFRESH, "共 ${files.size} 份崩溃记录", "点这里重新读取最新一份", chevron = false) {
            pageMisc(nav, prefs, true)
        }
        ui.hint(s.col, "只显示最近一份的前 4000 字；崩溃文件按时间保留最近 20 份，不上传任何地方。")

        ui.section(s.col, "更新")
        ui.row(s.col, Icons.DOWNLOAD, "检查更新", "到「设置 · 关于」里查询并下载新版本", chevron = false) {}

        ui.section(s.col, "重置")
        val reset = ui.text("重置全部偏好", 16f, Tokens.danger, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(18f), ui.dp(16f), ui.dp(18f), ui.dp(16f))
            isClickable = true
        }
        var armed = false
        reset.setOnClickListener {
            if (!armed) {
                armed = true
                reset.text = "再点一次确认重置"
                return@setOnClickListener
            }
            sp(nav).edit().clear().apply()
            // 引导与协议状态必须留下，否则重进设置页会被踢回首启引导
            sp(nav).edit().putBoolean("tos_accepted", true).putBoolean("onboarding_done", true).apply()
            nav.toast("已重置全部偏好")
            reset.postDelayed({
                try {
                    ui.a.recreate()
                } catch (_: Throwable) {
                }
            }, 520L)
        }
        ui.pressable(reset, 0.985f)
        s.col.addView(reset, LinearLayout.LayoutParams(-1, -2).also {
            it.topMargin = ui.dp(6f)
        })
        ui.hint(
            s.col,
            "重置会清空 eta_ime 里的全部键：接口地址、密钥、外观、手势、常用语与词频开关都回默认值，"
                    + "personal.json 词库不在清除范围内（要单独清请用「用户词库 → 清空词库」）。"
        )
    }
}
