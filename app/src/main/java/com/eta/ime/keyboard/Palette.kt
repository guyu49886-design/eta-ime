package com.eta.ime.keyboard

/**
 * 键盘配色。取值为 Material 3 风格 + 低饱和中性色，对比度按 WCAG AA 校准。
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
) {
    /** 键帽描边：微信输入法是「白键 + 极轻投影」，几乎不描边；保留极淡轮廓给深色主题 */
    val keyStroke: Int get() = if (dark) 0x14FFFFFF else 0x08000000
    /** 双拼键位提示色 */
    val hint: Int get() = if (dark) 0x70FFFFFF else 0x7A101828
    /** 键盘底色到键帽之间的过渡层（候选栏、动作栏底板） */
    val bar: Int get() = bg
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
