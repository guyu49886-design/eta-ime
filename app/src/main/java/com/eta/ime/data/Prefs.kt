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

    init {
        // 1.4.0 起按键音默认打开、震动 15ms，对齐微信输入法的开箱手感。
        // 只在升级后第一次启动执行一次，之后尊重用户自己的开关。
        if (!sp.getBoolean("fx_v140_applied", false)) {
            sp.edit()
                .putBoolean("sound", true)
                .putInt("vibrate_ms", 15)
                .putInt("vibrate_amplitude", 60)
                .putBoolean("fx_v140_applied", true)
                .apply()
        }
    }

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
    /** 双拼键位提示（键帽底部的小韵母），默认开 */
    var showRimeHints: Boolean
        get() = sp.getBoolean("show_rime_hints", true)
        set(v) = put("show_rime_hints", v)

    var scheme: String
        get() = sp.getString("input_scheme", "qp") ?: "qp"
        set(v) = put("input_scheme", v)

    var keyboardHeightDp: Int
        get() = sp.getInt("keyboard_height_dp", 224)
        set(v) = put("keyboard_height_dp", v)

    var showActionBar: Boolean
        get() = sp.getBoolean("show_action_bar", true)
        set(v) = put("show_action_bar", v)

    // ---- 反馈（触感与音效，口径对齐微信输入法）----
    var vibrate: Boolean
        get() = sp.getBoolean("vibrate", true)
        set(v) = put("vibrate", v)

    var sound: Boolean
        get() = sp.getBoolean("sound", true)
        set(v) = put("sound", v)

    /** 按下震动时长，毫秒 */
    var vibrateMs: Int
        get() = sp.getInt("vibrate_ms", 15)
        set(v) = put("vibrate_ms", v)

    /** 震动强度 1–255，对应 VibrationEffect 的 amplitude */
    var vibrateAmplitude: Int
        get() = sp.getInt("vibrate_amplitude", 60)
        set(v) = put("vibrate_amplitude", v)

    /** 抬起（松手）是否再补一记短震 */
    var vibrateOnRelease: Boolean
        get() = sp.getBoolean("vibrate_on_release", false)
        set(v) = put("vibrate_on_release", v)

    /** 按键音音量 0–100 */
    var soundVolume: Int
        get() = sp.getInt("sound_volume", 55)
        set(v) = put("sound_volume", v)

    /** 音色：warm 温和 / crisp 清脆 / soft 沉闷 */
    var soundTimbre: String
        get() = sp.getString("sound_timbre", "warm") ?: "warm"
        set(v) = put("sound_timbre", v)

    // ---- 按键与布局 ----
    /** 键帽圆角，dp（微信输入法原值 18px@1080 ≈ 6.5dp） */
    var keyRadiusDp: Float
        get() = sp.getFloat("key_radius_dp", 6.5f)
        set(v) = sp.edit().putFloat("key_radius_dp", v).apply()

    /** 键帽投影高度，dp（原值 2px@1080 ≈ 0.7dp） */
    var keyShadowDp: Float
        get() = sp.getFloat("key_shadow_dp", 0.7f)
        set(v) = sp.edit().putFloat("key_shadow_dp", v).apply()

    /** 26 键下滑动作：none / copy / paste / select_all / undo / emoji / lang */
    var gestureDownAction: String
        get() = sp.getString("gesture_down_action", "none") ?: "none"
        set(v) = put("gesture_down_action", v)

    /** 常用语，一行一条 */
    var customPhrases: String
        get() = sp.getString("custom_phrases", "") ?: ""
        set(v) = put("custom_phrases", v)

    // ---- 其他 ----
    var clipboardHistory: String
        get() = sp.getString("clipboard_history", "") ?: ""
        set(v) = put("clipboard_history", v)

    // ---- 键盘外观方案 ----
    /** wetype 微信输入法风 / gboard 谷歌风 / classic 经典 */
    var keyboardStyle: String
        get() = sp.getString("keyboard_style", "wetype") ?: "wetype"
        set(v) = put("keyboard_style", v)

    /** 键盘顶部工具栏是否显示 */
    var kbToolbar: Boolean
        get() = sp.getBoolean("kb_toolbar", true)
        set(v) = put("kb_toolbar", v)

    // ---- 个性化 ----
    var personalEnabled: Boolean
        get() = sp.getBoolean("personal_enabled", true)
        set(v) = put("personal_enabled", v)

    var personalLearning: Boolean
        get() = sp.getBoolean("personal_learning", true)
        set(v) = put("personal_learning", v)

    // ---- 引导与协议 ----
    var tosAccepted: Boolean
        get() = sp.getBoolean("tos_accepted", false)
        set(v) = put("tos_accepted", v)

    var onboardingDone: Boolean
        get() = sp.getBoolean("onboarding_done", false)
        set(v) = put("onboarding_done", v)

    // ---- 日志 ----
    /** DEBUG / INFO / WARN / ERROR */
    var logLevel: String
        get() = sp.getString("log_level", "INFO") ?: "INFO"
        set(v) = put("log_level", v)

    // ---- 剪切板增强 ----
    var clipUnlimitedTime: Boolean
        get() = sp.getBoolean("clip_unlimited_time", true)
        set(v) = put("clip_unlimited_time", v)

    var clipUnlimitedChars: Boolean
        get() = sp.getBoolean("clip_unlimited_chars", true)
        set(v) = put("clip_unlimited_chars", v)

    var clipShowImages: Boolean
        get() = sp.getBoolean("clip_show_images", true)
        set(v) = put("clip_show_images", v)

    /** one / two */
    var clipImageRows: String
        get() = sp.getString("clip_image_rows", "one") ?: "one"
        set(v) = put("clip_image_rows", v)

    /** left / center / right */
    var clipImageAlign: String
        get() = sp.getString("clip_image_align", "center") ?: "center"
        set(v) = put("clip_image_align", v)

    var clipPaddingDp: Int
        get() = sp.getInt("clip_padding_dp", 4)
        set(v) = put("clip_padding_dp", v)

    // ---- 外观细节 ----
    /** auto / light / dark */
    var darkMode: String
        get() = sp.getString("dark_mode", "light") ?: "light"
        set(v) = put("dark_mode", v)

    var dynamicColor: Boolean
        get() = sp.getBoolean("dynamic_color", false)
        set(v) = put("dynamic_color", v)

    /** Eta 记忆文件（从 Eta 私有目录复制过来的一份副本），用于人格融合 */
    val memoryText: String
        get() = try {
            val f = java.io.File(spContext.filesDir, "eta_memory.md")
            if (f.exists()) f.readText().take(8000) else ""
        } catch (_: Exception) {
            ""
        }
}
