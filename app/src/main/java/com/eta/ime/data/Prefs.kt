package com.eta.ime.data

import android.content.Context
import android.content.SharedPreferences

/**
 * 全部设置集中在这里，键名与 README 里的说明一致。
 */
class Prefs(ctx: Context) {

    private val spContext: Context = ctx.applicationContext

    private val sp: SharedPreferences =
        spContext.getSharedPreferences("eta_ime", Context.MODE_PRIVATE)

    private fun put(k: String, v: String) = sp.edit().putString(k, v).apply()
    private fun put(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()
    private fun put(k: String, v: Int) = sp.edit().putInt(k, v).apply()

    // ---- Eta 后端 ----
    var baseUrl: String
        get() = sp.getString("base_url", "") ?: ""
        set(v) = put("base_url", v)

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(v) = put("api_key", v)

    var model: String
        get() = sp.getString("model", "") ?: ""
        set(v) = put("model", v)

    var providerName: String
        get() = sp.getString("provider_name", "") ?: ""
        set(v) = put("provider_name", v)

    /** 覆盖更新检查的仓库（owner/repo），留空用代码里的常量 */
    var updateRepo: String
        get() = sp.getString("update_repo", "") ?: ""
        set(v) = put("update_repo", v)

    val configured: Boolean get() = baseUrl.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank()

    var useEtaMemory: Boolean
        get() = sp.getBoolean("use_eta_memory", false)
        set(v) = put("use_eta_memory", v)

    var systemPrompt: String
        get() = sp.getString("system_prompt", "") ?: ""
        set(v) = put("system_prompt", v)

    // ---- 外观 ----
    var theme: String
        get() = sp.getString("theme", "cool") ?: "cool"
        set(v) = put("theme", v)

    /** 输入方案：qp 全拼 / flypy 小鹤 / zrm 自然码 / mspy 微软 / sogou 搜狗 / abc / ziguang */
    /** 双拼键位提示（键帽右下角的小韵母），默认开 */
    var showRimeHints: Boolean
        get() = sp.getBoolean("show_rime_hints", true)
        set(v) = put("show_rime_hints", v)

    var scheme: String
        get() = sp.getString("input_scheme", "qp") ?: "qp"
        set(v) = put("input_scheme", v)

    var keyboardHeightDp: Int
        get() = sp.getInt("keyboard_height_dp", 268)
        set(v) = put("keyboard_height_dp", v)

    var showActionBar: Boolean
        get() = sp.getBoolean("show_action_bar", true)
        set(v) = put("show_action_bar", v)

    // ---- 反馈 ----
    var vibrate: Boolean
        get() = sp.getBoolean("vibrate", true)
        set(v) = put("vibrate", v)

    var sound: Boolean
        get() = sp.getBoolean("sound", false)
        set(v) = put("sound", v)

    var vibrateMs: Int
        get() = sp.getInt("vibrate_ms", 18)
        set(v) = put("vibrate_ms", v)

    // ---- 更新 ----
    var autoCheckUpdate: Boolean
        get() = sp.getBoolean("auto_check_update", true)
        set(v) = put("auto_check_update", v)

    var lastUpdateCheck: Long
        get() = sp.getLong("last_update_check", 0L)
        set(v) = sp.edit().putLong("last_update_check", v).apply()

    var skippedVersion: String
        get() = sp.getString("skipped_version", "") ?: ""
        set(v) = put("skipped_version", v)

    // ---- 其他 ----
    var clipboardHistory: String
        get() = sp.getString("clipboard_history", "") ?: ""
        set(v) = put("clipboard_history", v)

    var firstRun: Boolean
        get() = sp.getBoolean("first_run", true)
        set(v) = put("first_run", v)

    /** Eta 记忆文件（从 Eta 私有目录复制过来的一份副本），用于人格融合 */
    val memoryText: String
        get() = try {
            val f = java.io.File(spContext.filesDir, "eta_memory.md")
            if (f.exists()) f.readText().take(8000) else ""
        } catch (_: Exception) {
            ""
        }
}
