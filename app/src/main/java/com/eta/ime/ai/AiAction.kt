package com.eta.ime.ai

import com.eta.ime.data.Prefs

/** 键盘上「交给 Eta」的预设动作。prompt 里 {text} 会被替换成选中/光标前的原文。 */
enum class AiAction(
    val id: String,
    val label: String,
    val replaceSource: Boolean,
    val prompt: String,
) {
    POLISH(
        "polish", "润色", true,
        "把下面这段文字改写得更通顺自然，保持原意和原语言，只输出改写结果，不要解释、不要引号：\n\n{text}"
    ),
    TRANSLATE(
        "translate", "翻译", true,
        "翻译下面这段文字：中文译成英文，英文译成中文，其他语言译成中文。只输出译文，不要解释：\n\n{text}"
    ),
    CONTINUE(
        "continue", "续写", false,
        "接着下面这段文字自然地续写一到两句，风格、语言、人称保持一致，只输出续写的部分：\n\n{text}"
    ),
    SHORTEN(
        "shorten", "精简", true,
        "把下面这段文字压缩得更精简，保留全部关键信息，只输出结果：\n\n{text}"
    ),
    FORMAL(
        "formal", "正式", true,
        "把下面这段文字改写成正式、礼貌的书面表达，只输出结果：\n\n{text}"
    ),
    EXPLAIN(
        "explain", "解释", true,
        "用一句话解释下面这段文字的意思，只输出这一句解释：\n\n{text}"
    );

    fun build(text: String): String = prompt.replace("{text}", text)

    companion object {
        fun byId(id: String?): AiAction? = values().firstOrNull { it.id == id }

        fun systemPrompt(prefs: Prefs): String {
            val custom = prefs.systemPrompt
            val base = if (custom.isBlank())
                "你是手机输入法的写作助手。严格只输出最终文本：不要解释、不要前后缀、不要引号、不要 markdown 代码块。"
            else custom
            return if (prefs.useEtaMemory) {
                val mem = prefs.memoryText
                if (mem.isBlank()) base
                else base + "\n\n以下是你知道的用户长期背景（来自 Eta 记忆），仅在相关时参考，不要复述：\n" + mem.take(4000)
            } else base
        }
    }
}
