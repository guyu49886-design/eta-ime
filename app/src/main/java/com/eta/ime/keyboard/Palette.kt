package com.eta.ime.keyboard

/**
 * 键盘配色 + 外观几何。
 *
 * 1.5.0 起键盘有三套外观方案（wetype / gboard / classic），差异不只在颜色，
 * 还有键帽圆角、投影、键间距、字号、空格圆角、回车的填充方式。
 * 这些几何量统一挂在 Palette 上，[KeyboardView] 绘制时直接读字段，
 * 不再有硬编码。新增字段全部带默认值，旧的 Themes.XXX 调用点与
 * `Palette(...)` 具名构造不需要改动。
 *
 * 每个主题多带一个 [hint] 色，专门给双拼键位提示用（比正文更浅一级，不抢视线）。
 */
data class Palette(
    val id: String,
    val label: String,
    val bg: Int,
    val key: Int,
    val keyFunc: Int,
    val keyPressed: Int,
    val text: Int,
    val textMuted: Int,
    val accent: Int,
    val onAccent: Int,
    val error: Int,
    val dark: Boolean,
    // ---- 1.5.0 新增：外观方案几何量（默认值 = 微信输入法风，即当前线）----
    /** 方案标识：wetype / gboard / classic，仅用于内部判断，不影响旧字段 */
    val styleId: String = STYLE_WETYPE,
    /** 键帽圆角，dp */
    val keyRadiusDp: Float = 6.5f,
    /** 键帽投影下沉高度，dp；0 表示不画投影 */
    val shadowDp: Float = 0.7f,
    /** 键与键之间的间距，dp */
    val keyGapDp: Float = 5f,
    /** 键名字号，sp（dp 口径按字号直接乘 density） */
    val textSizeSp: Float = 22f,
    /** 空格键单独一套圆角，dp（gboard 是 26dp 的大胶囊） */
    val spaceRadiusDp: Float = 6.5f,
    /** 回车键是否用主色填充 + 反白图标 */
    val enterFilled: Boolean = false,
    /** 顶部工具栏底色，null 表示跟随键盘底色 */
    val toolbarBg: Int? = null,
) {
    /** 键帽描边：微信输入法是「白键 + 极轻投影」，几乎不描边；保留极淡轮廓给深色主题 */
    val keyStroke: Int
        get() = when (styleId) {
            STYLE_GBOARD -> 0x00000000
            STYLE_CLASSIC -> if (dark) 0x1AFFFFFF else 0x1A0F1B22
            else -> if (dark) 0x14FFFFFF else 0x08000000
        }

    /** 双拼键位提示色 */
    val hint: Int get() = if (dark) 0x70FFFFFF else 0x7A101828

    /** 键盘底色到键帽之间的过渡层（候选栏、动作栏底板） */
    val bar: Int get() = bg

    companion object {
        const val STYLE_OPLUS = "oplus"
        const val STYLE_WETYPE = "wetype"
        const val STYLE_GBOARD = "gboard"
        const val STYLE_CLASSIC = "classic"

        /** 四套方案的合法 id，给设置页做选项用（oplus 在最前 = 设置页默认展示项） */
        val styles = listOf(STYLE_OPLUS, STYLE_WETYPE, STYLE_GBOARD, STYLE_CLASSIC)

        /** 宽容解析：任何脏值都回落到 wetype，避免老配置把键盘画成空白 */
        fun normalizeStyle(style: String?): String {
            val s = style?.trim()?.lowercase().orEmpty()
            return when (s) {
                STYLE_OPLUS, "oppo", "xiaobu", "iqqi", "coloros" -> STYLE_OPLUS
                STYLE_GBOARD, "google", "g" -> STYLE_GBOARD
                STYLE_CLASSIC, "v13", "legacy" -> STYLE_CLASSIC
                else -> STYLE_WETYPE
            }
        }

        /**
         * 按方案返回一整套配色 + 几何。
         * wetype 直接复用主题体系的数值（见 [Themes]），这里只补齐深色版本。
         */
        fun forStyle(style: String, dark: Boolean): Palette = when (normalizeStyle(style)) {
            STYLE_OPLUS -> oplus(dark)
            STYLE_GBOARD -> gboard(dark)
            STYLE_CLASSIC -> classic(dark)
            else -> wetype(dark)
        }

        /**
         * 小布输入法风（OPPO com.oplus.keyboard 1.8.33.17）。
         *
         * 数值全部照抄它的资源表与布局 JSON，不是估算：
         * - 键盘底 `color_keyboard_bg_light` = #e2e4e7（浅）/ 面板底 `color_dark_mode_cover_bg` = #2c2d2e（深）
         * - 功能键底 `color_func_key_bg_light` = #c6cbcf
         * - 键帽纯白 / 功能键略深，键距 5（design-px × 屏宽/360）
         * - 圆角 8（`input/view/body/t.java:1028` 的 `8.0 × 屏宽/360`，不是 JSON 里的 6.0）
         * - 选中蓝 #0066ff（浅）/ #5c9dff（深）
         * - 发送键不填充强调色，与其它功能键同色（小布原样）
         *
         * 深色键底在它的资源里没有独立 color 名，取比键盘底亮一档的 #3a3b3d 保持层级，
         * 与 #2c2d2e 同族；这是唯一一处推导值，实机对照后可再校。
         */
        private fun oplus(dark: Boolean): Palette = if (!dark) {
            Palette(
                id = "oplus",
                label = "小布风",
                bg = 0xFFE2E4E7.toInt(),
                key = 0xFFFFFFFF.toInt(),
                keyFunc = 0xFFC6CBCF.toInt(),
                keyPressed = 0xFFD3D7DB.toInt(),
                text = 0xFF1A1A1A.toInt(),
                textMuted = 0xFF8A8A8A.toInt(),
                accent = 0xFF0066FF.toInt(),
                onAccent = 0xFFFFFFFF.toInt(),
                error = 0xFFE84026.toInt(),
                dark = false,
                styleId = STYLE_OPLUS,
                keyRadiusDp = 8f,
                shadowDp = 1f,
                keyGapDp = 5f,
                textSizeSp = 17.5f,
                spaceRadiusDp = 8f,
                enterFilled = false,
                toolbarBg = 0xFFE2E4E7.toInt(),
            )
        } else {
            Palette(
                id = "oplus",
                label = "小布风",
                bg = 0xFF2C2D2E.toInt(),
                key = 0xFF3A3B3D.toInt(),
                keyFunc = 0xFF333436.toInt(),
                keyPressed = 0xFF4A4C4E.toInt(),
                text = 0xFFE6E6E6.toInt(),
                textMuted = 0xFF9A9A9A.toInt(),
                accent = 0xFF5C9DFF.toInt(),
                onAccent = 0xFF101215.toInt(),
                error = 0xFFFFB4AB.toInt(),
                dark = true,
                styleId = STYLE_OPLUS,
                keyRadiusDp = 8f,
                shadowDp = 1f,
                keyGapDp = 5f,
                textSizeSp = 17.5f,
                spaceRadiusDp = 8f,
                enterFilled = false,
                toolbarBg = 0xFF2C2D2E.toInt(),
            )
        }

        /**
         * 跟随系统强调色（Android 12+ 的 Material You 取色）。
         *
         * 之前设置页有个「动态取色」开关，值写进了 [Prefs.dynamicColor] 却没人读，等于摆设。
         * 这里把系统主题里的 accent1 色板接进来：只替换强调色与反白色，
         * 键盘底色、键帽、正文色都不动，保证文字对比度不被壁纸色带偏。
         * 取不到（老系统 / 主题未提供）就原样返回，绝不让键盘变空白。
         */
        fun withDynamicAccent(ctx: android.content.Context, base: Palette): Palette {
            val resId = if (base.dark) {
                android.R.color.system_accent1_200
            } else {
                android.R.color.system_accent1_500
            }
            val c = runCatching { ctx.getColor(resId) }.getOrNull() ?: return base
            if (android.graphics.Color.alpha(c) < 0xFF) return base
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
            val on = if (lum > 0.62) 0xFF10141A.toInt() else 0xFFFFFFFF.toInt()
            return base.copy(accent = c, onAccent = on)
        }

        /** 微信输入法风：浅灰底 + 纯白键帽 + 微信绿，小圆角 + 0.7dp 投影 */
        private fun wetype(dark: Boolean): Palette = if (!dark) {
            Palette(
                id = "wetype",
                label = "微信风",
                bg = 0xFFF2F3F5.toInt(),
                key = 0xFFFFFFFF.toInt(),
                keyFunc = 0xFFF7F8FA.toInt(),
                keyPressed = 0xFFE2E4E8.toInt(),
                text = 0xFF10141A.toInt(),
                textMuted = 0xFF7A8089.toInt(),
                accent = 0xFF07C160.toInt(),
                onAccent = 0xFFFFFFFF.toInt(),
                error = 0xFFFA5151.toInt(),
                dark = false,
                styleId = STYLE_WETYPE,
                keyRadiusDp = 4f,
                shadowDp = 0.5f,
                keyGapDp = 4.5f,
                textSizeSp = 22f,
                spaceRadiusDp = 4f,
                enterFilled = true,
                toolbarBg = 0xFFF7F8FA.toInt(),
            )
        } else {
            Palette(
                id = "wetype",
                label = "微信风",
                bg = 0xFF111318.toInt(),
                key = 0xFF23272F.toInt(),
                keyFunc = 0xFF1A1D23.toInt(),
                keyPressed = 0xFF343A46.toInt(),
                text = 0xFFE9ECF3.toInt(),
                textMuted = 0xFF9AA3B2.toInt(),
                accent = 0xFF07C160.toInt(),
                onAccent = 0xFFFFFFFF.toInt(),
                error = 0xFFFFB4AB.toInt(),
                dark = true,
                styleId = STYLE_WETYPE,
                keyRadiusDp = 4f,
                shadowDp = 0.5f,
                keyGapDp = 4.5f,
                textSizeSp = 22f,
                spaceRadiusDp = 4f,
                enterFilled = true,
                toolbarBg = 0xFF15181D.toInt(),
            )
        }

        /** 谷歌风：20dp 键帽胶囊、4dp 间距、零投影零描边，回车填蓝 */
        private fun gboard(dark: Boolean): Palette = if (!dark) {
            Palette(
                id = "gboard",
                label = "谷歌风",
                bg = 0xFFF1F3F4.toInt(),
                key = 0xFFFFFFFF.toInt(),
                keyFunc = 0xFFE8EAED.toInt(),
                keyPressed = 0xFFD2E3FC.toInt(),
                text = 0xFF202124.toInt(),
                textMuted = 0xFF5F6368.toInt(),
                accent = 0xFF1A73E8.toInt(),
                onAccent = 0xFFFFFFFF.toInt(),
                error = 0xFFD93025.toInt(),
                dark = false,
                styleId = STYLE_GBOARD,
                keyRadiusDp = 20f,
                shadowDp = 0f,
                keyGapDp = 4f,
                textSizeSp = 21f,
                spaceRadiusDp = 26f,
                enterFilled = true,
                toolbarBg = 0xFFF8F9FA.toInt(),
            )
        } else {
            Palette(
                id = "gboard",
                label = "谷歌风",
                bg = 0xFF202124.toInt(),
                key = 0xFF303134.toInt(),
                keyFunc = 0xFF3C4043.toInt(),
                keyPressed = 0xFF2C4A72.toInt(),
                text = 0xFFE8EAED.toInt(),
                textMuted = 0xFF9AA0A6.toInt(),
                accent = 0xFF8AB4F8.toInt(),
                onAccent = 0xFF202124.toInt(),
                error = 0xFFFFB4AB.toInt(),
                dark = true,
                styleId = STYLE_GBOARD,
                keyRadiusDp = 20f,
                shadowDp = 0f,
                keyGapDp = 4f,
                textSizeSp = 21f,
                spaceRadiusDp = 26f,
                enterFilled = true,
                toolbarBg = 0xFF202124.toInt(),
            )
        }

        /** 1.3.0 经典：4dp 直角风、无投影；浅色主题键帽 #ECEFF1 字 #263238，深色键帽 #2B2F33 白字 */
        private fun classic(dark: Boolean): Palette = if (!dark) {
            Palette(
                id = "classic",
                label = "经典",
                bg = 0xFFE4E8EB.toInt(),
                key = 0xFFECEFF1.toInt(),
                keyFunc = 0xFFDDE2E6.toInt(),
                keyPressed = 0xFFC9D0D6.toInt(),
                text = 0xFF263238.toInt(),
                textMuted = 0xFF62727A.toInt(),
                accent = 0xFF2F6F63.toInt(),
                onAccent = 0xFFFFFFFF.toInt(),
                error = 0xFFB3261E.toInt(),
                dark = false,
                styleId = STYLE_CLASSIC,
                keyRadiusDp = 4f,
                shadowDp = 0f,
                keyGapDp = 5f,
                textSizeSp = 22f,
                spaceRadiusDp = 4f,
                enterFilled = false,
                toolbarBg = 0xFFE4E8EB.toInt(),
            )
        } else {
            Palette(
                id = "classic",
                label = "经典",
                bg = 0xFF17191C.toInt(),
                key = 0xFF2B2F33.toInt(),
                keyFunc = 0xFF23262A.toInt(),
                keyPressed = 0xFF3C4247.toInt(),
                text = 0xFFFFFFFF.toInt(),
                textMuted = 0xFF9AA0A6.toInt(),
                accent = 0xFF2F6F63.toInt(),
                onAccent = 0xFFFFFFFF.toInt(),
                error = 0xFFFFB4AB.toInt(),
                dark = true,
                styleId = STYLE_CLASSIC,
                keyRadiusDp = 4f,
                shadowDp = 0f,
                keyGapDp = 5f,
                textSizeSp = 22f,
                spaceRadiusDp = 4f,
                enterFilled = false,
                toolbarBg = 0xFF1B1E21.toInt(),
            )
        }
    }
}

object Themes {

    /** 默认：微信白。浅灰底 + 纯白键帽 + 微信绿，键帽只有一层极轻投影，不做描边。 */
    val COOL = Palette(
        id = "cool",
        label = "微信白",
        bg = 0xFFF2F3F5.toInt(),
        key = 0xFFFFFFFF.toInt(),
        keyFunc = 0xFFF7F8FA.toInt(),
        keyPressed = 0xFFE2E4E8.toInt(),
        text = 0xFF10141A.toInt(),
        textMuted = 0xFF7A8089.toInt(),
        accent = 0xFF07C160.toInt(),
        onAccent = 0xFFFFFFFF.toInt(),
        error = 0xFFFA5151.toInt(),
        dark = false,
    )

    /** 清透白：几乎无色差，适合深色壁纸上的纯白面板 */
    val LIGHT = Palette(
        id = "light",
        label = "清透白",
        bg = 0xFFF7F8FA.toInt(),
        key = 0xFFFFFFFF.toInt(),
        keyFunc = 0xFFEDEFF3.toInt(),
        keyPressed = 0xFFD9DEE7.toInt(),
        text = 0xFF171A21.toInt(),
        textMuted = 0xFF6B7280.toInt(),
        accent = 0xFF3E63DD.toInt(),
        onAccent = 0xFFFFFFFF.toInt(),
        error = 0xFFB3261E.toInt(),
        dark = false,
    )

    /** 暖沙：米色系，夜里看比纯白舒服 */
    val SAND = Palette(
        id = "sand",
        label = "暖沙",
        bg = 0xFFF3EEE6.toInt(),
        key = 0xFFFFFDF9.toInt(),
        keyFunc = 0xFFE8E0D3.toInt(),
        keyPressed = 0xFFD8CDB9.toInt(),
        text = 0xFF221D16.toInt(),
        textMuted = 0xFF6F6555.toInt(),
        accent = 0xFFB4690E.toInt(),
        onAccent = 0xFFFFFFFF.toInt(),
        error = 0xFFB3261E.toInt(),
        dark = false,
    )

    /** 深灰：偏蓝的中性深色，键帽浮起一档 */
    val DARK = Palette(
        id = "dark",
        label = "深灰",
        bg = 0xFF111318.toInt(),
        key = 0xFF23272F.toInt(),
        keyFunc = 0xFF1A1D23.toInt(),
        keyPressed = 0xFF343A46.toInt(),
        text = 0xFFE9ECF3.toInt(),
        textMuted = 0xFF9AA3B2.toInt(),
        accent = 0xFF07C160.toInt(),
        onAccent = 0xFFFFFFFF.toInt(),
        error = 0xFFFFB4AB.toInt(),
        dark = true,
    )

    /** 纯黑：OLED 省电 */
    val BLACK = Palette(
        id = "black",
        label = "纯黑",
        bg = 0xFF000000.toInt(),
        key = 0xFF17181C.toInt(),
        keyFunc = 0xFF0D0E11.toInt(),
        keyPressed = 0xFF2A2E37.toInt(),
        text = 0xFFF2F4F8.toInt(),
        textMuted = 0xFF98A1B0.toInt(),
        accent = 0xFF07C160.toInt(),
        onAccent = 0xFFFFFFFF.toInt(),
        error = 0xFFFFB4AB.toInt(),
        dark = true,
    )

    val all = listOf(COOL, LIGHT, SAND, DARK, BLACK)

    fun byId(id: String?): Palette = all.firstOrNull { it.id == id } ?: COOL
}
