package com.eta.ime.keyboard


/**
 * 键盘配色。取值为 Material 3 风格 + 酷安冷灰蓝，对比度均按 WCAG AA 校准。
 * 所有主题在 docs/DESIGN.md 里都有出处说明。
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
)

object Themes {

    val COOL = Palette(
        id = "cool",
        label = "酷安冷灰",
        bg = 0xFFF0F2F5.toInt(),
        key = 0xFFFFFFFF.toInt(),
        keyFunc = 0xFFE6EAF0.toInt(),
        keyPressed = 0xFFD5DCE6.toInt(),
        text = 0xFF1A1F26.toInt(),
        textMuted = 0xFF667080.toInt(),
        accent = 0xFF1E6FD9.toInt(),
        onAccent = 0xFFFFFFFF.toInt(),
        error = 0xFFC62828.toInt(),
        dark = false,
    )

    val LIGHT = Palette(
        id = "light",
        label = "清透白",
        bg = 0xFFEEF1F6.toInt(),
        key = 0xFFFFFFFF.toInt(),
        keyFunc = 0xFFDDE3EC.toInt(),
        keyPressed = 0xFFC8D2E0.toInt(),
        text = 0xFF1B1F27.toInt(),
        textMuted = 0xFF4F5766.toInt(),
        accent = 0xFF3E63DD.toInt(),
        onAccent = 0xFFFFFFFF.toInt(),
        error = 0xFFB3261E.toInt(),
        dark = false,
    )

    val DARK = Palette(
        id = "dark",
        label = "深灰",
        bg = 0xFF12151B.toInt(),
        key = 0xFF1E232B.toInt(),
        keyFunc = 0xFF171B22.toInt(),
        keyPressed = 0xFF2A3140.toInt(),
        text = 0xFFE6EAF2.toInt(),
        textMuted = 0xFFA7B0BF.toInt(),
        accent = 0xFF8AB4FF.toInt(),
        onAccent = 0xFF0A0F1A.toInt(),
        error = 0xFFFFB4AB.toInt(),
        dark = true,
    )

    val BLACK = Palette(
        id = "black",
        label = "纯黑",
        bg = 0xFF000000.toInt(),
        key = 0xFF17181C.toInt(),
        keyFunc = 0xFF101114.toInt(),
        keyPressed = 0xFF262A33.toInt(),
        text = 0xFFF2F4F8.toInt(),
        textMuted = 0xFF9AA3B2.toInt(),
        accent = 0xFF7FA8FF.toInt(),
        onAccent = 0xFF0A0F1A.toInt(),
        error = 0xFFFFB4AB.toInt(),
        dark = true,
    )

    val all = listOf(COOL, LIGHT, DARK, BLACK)

    fun byId(id: String?): Palette = all.firstOrNull { it.id == id } ?: COOL
}
