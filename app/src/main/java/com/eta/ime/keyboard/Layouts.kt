package com.eta.ime.keyboard

import com.eta.ime.R

enum class KeyType {
    CHAR, SHIFT, BACKSPACE, ENTER, SPACE, LANG, SYM, ABC, AI, CLIP, EMOJI, SETTINGS
}

data class Key(
    val label: String = "",
    val type: KeyType = KeyType.CHAR,
    val weight: Float = 1f,
    val icon: Int = 0,
    val popup: String? = null,
)

/** 键盘布局。数值参考 FlorisBoard(Apache-2.0) 的键宽/间距与 HeliBoard 的行高比例。 */
object Layouts {

    private fun c(s: String, popup: String? = null) = Key(s, KeyType.CHAR, 1f, 0, popup)

    val letters = listOf(        listOf(
            c("q"), c("w"), c("e"), c("r"), c("t"), c("y"), c("u"), c("i"), c("o"), c("p")
        ),
        listOf(
            c("a"), c("s"), c("d"), c("f"), c("g"), c("h"), c("j"), c("k"), c("l")
        ),
        listOf(
            Key(type = KeyType.SYM, icon = R.drawable.ic_more, weight = 1f),
            c("z"), c("x"), c("c"), c("v"), c("b"), c("n"), c("m"),
            Key(type = KeyType.BACKSPACE, icon = R.drawable.ic_backspace, weight = 1.4f)
        ),
        listOf(
            Key(type = KeyType.SHIFT, icon = R.drawable.ic_shift, weight = 1.2f),
            Key(type = KeyType.LANG, label = "中/英", weight = 1.3f),
            c("，", "、"),
            Key(type = KeyType.SPACE, weight = 2.6f),
            c("。", "？"),
            Key(type = KeyType.AI, icon = R.drawable.ic_ai, weight = 1.2f),
            Key(type = KeyType.ENTER, icon = R.drawable.ic_enter, weight = 1.3f)
        )
    )

    val symbols = listOf(
        listOf(
            c("1", "！"), c("2", "@"), c("3", "#"), c("4", "$"), c("5", "%"),
            c("6", "…"), c("7", "&"), c("8", "*"), c("9", "（"), c("0", "）")
        ),
        listOf(
            c("-", "—"), c("/", "\\"), c(":", "："), c(";", "；"), c("(", "【"),
            c(")", "】"), c("？", "?"), c("！", "!"), c("\"", "“"), c("'", "‘")
        ),
        listOf(
            Key(type = KeyType.ABC, label = "ABC", weight = 1.4f),
            c("z"), c("x"), c("c"), c("v"), c("b"), c("n"), c("m"),
            Key(type = KeyType.BACKSPACE, icon = R.drawable.ic_backspace, weight = 1.4f)
        ),
        listOf(
            Key(type = KeyType.EMOJI, icon = R.drawable.ic_emoji, weight = 1.2f),
            Key(type = KeyType.LANG, label = "中/英", weight = 1.3f),
            c("，"), Key(type = KeyType.SPACE, weight = 2.6f), c("。"),
            Key(type = KeyType.AI, icon = R.drawable.ic_ai, weight = 1.2f),
            Key(type = KeyType.ENTER, icon = R.drawable.ic_enter, weight = 1.3f)
        )
    )

    /**
     * 27 键排布：微软 / 搜狗 / 紫光双拼把 ing 放在 `;` 上，
     * 中文态在第二行 L 右侧补一个分号键（切回英文或全拼时仍是标准 26 键）。
     */
    fun letters27(): List<List<Key>> {
        val rows = ArrayList<List<Key>>(4)
        letters.forEachIndexed { i, row ->
            rows.add(if (i == 1) row + Key(";", KeyType.CHAR, 1f, 0, null) else row)
        }
        return rows
    }
}
