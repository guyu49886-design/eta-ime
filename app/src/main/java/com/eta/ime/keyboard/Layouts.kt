package com.eta.ime.keyboard

import android.content.Context
import android.content.SharedPreferences
import com.eta.ime.R
import org.json.JSONArray
import org.json.JSONObject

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

    /**
     * 小米输入法风四行字母区：
     *
     * ```
     * Q W E R T Y U I O P                10 键
     *  A S D F G H J K L                 9 键，左右各留半键宽
     * ⇧ Z X C V B N M ⌫                  9 键，Shift/退格与字母等宽
     * 123 ｜ , ｜ 空格(麦克风) ｜ 中/英 ｜ 发送
     * ```
     *
     * 字母标签一律存小写：上屏走 [ImeService.typeChar] 的小写路径，
     * 键帽显示由 [KeyboardView] 统一转大写，Shift 只改「按下状态」不改标签。
     * 回车不再用图标，label 只是占位，实际文字由 imeOptions 动态决定。
     */
    val letters = listOf(
        listOf(
            c("q"), c("w"), c("e"), c("r"), c("t"), c("y"), c("u"), c("i"), c("o"), c("p")
        ),
        listOf(
            c("a"), c("s"), c("d"), c("f"), c("g"), c("h"), c("j"), c("k"), c("l")
        ),
        listOf(
            Key(type = KeyType.SHIFT, icon = R.drawable.ic_shift, weight = 1f),
            c("z"), c("x"), c("c"), c("v"), c("b"), c("n"), c("m"),
            Key(type = KeyType.BACKSPACE, icon = R.drawable.ic_backspace, weight = 1f)
        ),
        listOf(
            Key(type = KeyType.SYM, label = "123", weight = 1.35f),
            c(",", "，"),
            Key(type = KeyType.SPACE, weight = 3.4f),
            Key(type = KeyType.LANG, label = "中/英", weight = 1.35f),
            Key(type = KeyType.ENTER, label = "发送", weight = 1.5f)
        )
    )

    /**
     * 小布输入法风四行（照抄 `com.oplus.keyboard` 1.8.33.17 的 `res/raw/qwerty_pinyin.json`）。
     *
     * 设计基准 360×198：字母键 29.9、SHIFT/⌫/123/发送 42、中英 36、逗号句号 30、空格 98→拉伸。
     * 这里把它的像素值直接当 weight（字母 29.9 = 1.0），[KeyboardView] 按行归一化，换屏幕不跑版。
     *
     * ```
     * Q W E R T Y U I O P                     10 键
     *  A S D F G H J K L                      9 键，居中缩进
     * ⇧ Z X C V B N M ⌫                       9 键，Shift/退格 1.4×
     * 123 ，空格 。中/英 发送                  6 键
     * ```
     *
     * 与小布原版的一处差异：它底行有 7 键（符号、数字、逗号、空格、句号、中英、发送），
     * Eta 没有独立数字页，`123` 键同时承担数字与符号，因此省掉「数字」键，
     * 空余宽度按它自己的拉伸规则并进空格（98 → 113）。这是唯一改动，其余宽度逐一对应。
     */
    val oplusLetters = listOf(
        listOf(
            c("q"), c("w"), c("e"), c("r"), c("t"), c("y"), c("u"), c("i"), c("o"), c("p")
        ),
        listOf(
            c("a"), c("s"), c("d"), c("f"), c("g"), c("h"), c("j"), c("k"), c("l")
        ),
        listOf(
            Key(type = KeyType.SHIFT, icon = R.drawable.ic_shift, weight = 1.405f),
            c("z"), c("x"), c("c"), c("v"), c("b"), c("n"), c("m"),
            Key(type = KeyType.BACKSPACE, icon = R.drawable.ic_backspace, weight = 1.405f)
        ),
        listOf(
            Key(type = KeyType.SYM, label = "123", weight = 1.405f),
            c(",", "，"),
            Key(type = KeyType.SPACE, weight = 3.78f),
            c(".", "。"),
            Key(type = KeyType.LANG, label = "中/英", weight = 1.204f),
            Key(type = KeyType.ENTER, label = "发送", weight = 1.405f)
        )
    )

    /** 按外观方案取字母页：小布方案用 [oplusLetters]，其余沿用 [letters]。 */
    fun lettersFor(styleId: String): List<List<Key>> =
        if (styleId == Palette.STYLE_OPLUS) oplusLetters else letters

    /**
     * 数字 / 符号页。底行回车同样改成文字标签（图标位留空），
     * 保证「123」页的回车和字母页长得一样。
     */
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
            Key(type = KeyType.ENTER, label = "发送", weight = 1.3f)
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

/**
 * 自定义键位的一条记录，字段与落盘 JSON 一一对应：
 * `{"k":"Q","w":1.0,"hidden":false}`。
 *
 * - [k]      键的稳定 id，见 [LayoutCustom.idOf]：字母是它的大写本身，功能键是 [KeyType] 名
 * - [w]      宽度系数（乘在基础权重上，0.6–2.0），行内按权重归一化，总和永远满宽
 * - [hidden] 隐藏但仍留在列表里，方便编辑器把它画成灰块再恢复
 */
data class CustomKey(val k: String, val w: Float = 1f, val hidden: Boolean = false)

/** [LayoutCustom.applyTo] 的结果：绘制用的行 + 哪几行真的套上了自定义（用来决定要不要保留半键缩进） */
class AppliedLayout(val rows: List<List<Key>>, val customized: BooleanArray)

/**
 * 自定义位置的读写与应用。
 *
 * 存储：`eta_ime` / `layout_custom_v1`，JSON 形如
 * `{"rows":[[{"k":"Q","w":1.0,"hidden":false}, ...], ...]}`
 *
 * 三条硬规则：
 * 1. 读不到、字段缺失、类型不对、行空 —— 任何异常都返回 null，调用方回落到默认布局，键盘绝不空白。
 * 2. 自定义里出现「当前布局没有的键」就整份忽略（例如切到符号页时 letters 的覆盖不该生效）。
 * 3. 每行都被隐藏光时该行退回默认，避免出现 0 宽度的一行。
 */
object LayoutCustom {

    const val FILE = "eta_ime"
    const val KEY = "layout_custom_v1"

    /** 宽度系数上下限，和编辑器里的滑块口径一致 */
    const val MIN_W = 0.6f
    const val MAX_W = 2.0f

    fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** 键的稳定 id：字母取大写（q → Q），功能键取类型名（ENTER / SPACE ...） */
    fun idOf(key: Key): String = when (key.type) {
        KeyType.CHAR -> key.label.trim().uppercase()
        else -> key.type.name
    }

    // ---------------- 序列化 ----------------

    fun encode(rows: List<List<CustomKey>>): String {
        val root = JSONObject()
        val arr = JSONArray()
        for (row in rows) {
            val r = JSONArray()
            for (ck in row) {
                r.put(
                    JSONObject().apply {
                        put("k", ck.k)
                        put("w", ck.w.coerceIn(MIN_W, MAX_W).toDouble())
                        put("hidden", ck.hidden)
                    }
                )
            }
            arr.put(r)
        }
        root.put("rows", arr)
        return root.toString()
    }

    /** 宽容解析：任何一处不合法就整体判失败（返回 null），不做半截加载 */
    fun parse(raw: String?): List<List<CustomKey>>? {
        if (raw.isNullOrBlank()) return null
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val rows = root.optJSONArray("rows") ?: return null
        if (rows.length() == 0) return null
        val out = ArrayList<List<CustomKey>>(rows.length())
        for (i in 0 until rows.length()) {
            val arr = rows.optJSONArray(i) ?: return null
            val row = ArrayList<CustomKey>(arr.length())
            for (j in 0 until arr.length()) {
                val o = arr.optJSONObject(j) ?: return null
                val k = o.optString("k", "").trim()
                if (k.isEmpty()) return null
                val wRaw = o.optDouble("w", 1.0)
                val w = if (wRaw.isNaN()) 1f else wRaw.toFloat().coerceIn(MIN_W, MAX_W)
                row.add(CustomKey(k, w, o.optBoolean("hidden", false)))
            }
            if (row.isEmpty()) return null
            out.add(row)
        }
        return out
    }

    fun load(ctx: Context): List<List<CustomKey>>? =
        runCatching { parse(prefs(ctx).getString(KEY, null)) }.getOrNull()

    fun save(ctx: Context, rows: List<List<CustomKey>>) {
        runCatching { prefs(ctx).edit().putString(KEY, encode(rows)).apply() }
    }

    fun clear(ctx: Context) {
        runCatching { prefs(ctx).edit().remove(KEY).apply() }
    }

    // ---------------- 应用 ----------------

    /**
     * 把自定义覆盖套到基础布局上。
     *
     * 全键池匹配：先把基础布局的所有键按 id 收进池子，再严格按自定义的行序取键，
     * 这样跨行交换（编辑器允许）也能正确还原；池子里没被提到的键（例如 27 键的 `;`）
     * 追加回它原来那一行的末尾，不会因为自定义而消失。
     *
     * 宽度：`weight = 基础权重 × 系数`，行内归一化由 [KeyboardView.rebuildRects] 负责，
     * 所以同一行的总和始终等于满宽。
     */
    fun applyTo(base: List<List<Key>>, custom: List<List<CustomKey>>?): AppliedLayout {
        val untouched = AppliedLayout(base, BooleanArray(base.size))
        if (custom.isNullOrEmpty() || base.isEmpty()) return untouched

        val pool = HashMap<String, ArrayDeque<Key>>()
        for (row in base) for (k in row) {
            pool.getOrPut(idOf(k)) { ArrayDeque() }.addLast(k)
        }
        // 自定义里出现基础布局没有的键 → 这份覆盖不是给当前布局的，整份忽略
        for (row in custom) for (ck in row) {
            if (pool[ck.k].isNullOrEmpty()) return untouched
        }

        val out = ArrayList<ArrayList<Key>>(custom.size)
        val flags = BooleanArray(maxOf(base.size, custom.size))
        for ((ri, custRow) in custom.withIndex()) {
            val row = ArrayList<Key>(custRow.size)
            var consumed = 0
            for (ck in custRow) {
                val queue = pool[ck.k] ?: continue
                val k = queue.removeFirstOrNull() ?: continue
                consumed++
                val factor = ck.w.coerceIn(MIN_W, MAX_W)
                if (!ck.hidden) row.add(k.copy(weight = k.weight * factor))
            }
            if (consumed == 0) return untouched
            if (row.isEmpty()) {
                // 整行被隐藏光：这一行退回默认，别让键盘出现一条空行
                val fallback = base.getOrNull(ri) ?: continue
                out.add(ArrayList(fallback))
            } else {
                out.add(row)
                // 只有当这一行真的和默认不一样时才算「改过」：
                // 否则仅仅打开过编辑器、在别的行调了宽度，A..L 行就会丢掉半键缩进。
                flags[ri] = !sameAsBase(custRow, base.getOrNull(ri))
            }
        }
        if (out.isEmpty()) return untouched

        // 没被自定义提到的键（27 键的分号等）放回原行末尾
        for ((ri, baseRow) in base.withIndex()) {
            for (k in baseRow) {
                val queue = pool[idOf(k)] ?: continue
                val idx = queue.indexOfFirst { it === k }
                if (idx < 0) continue
                queue.removeAt(idx)
                val target = out.getOrNull(ri) ?: continue
                target.add(k)
            }
        }
        return AppliedLayout(out, flags)
    }

    /** 自定义的某一行与基础布局的这一行是否一致（顺序、系数、隐藏都没动） */
    private fun sameAsBase(custRow: List<CustomKey>, baseRow: List<Key>?): Boolean {
        if (baseRow == null || baseRow.size != custRow.size) return false
        for (i in baseRow.indices) {
            val ck = custRow[i]
            if (ck.hidden) return false
            if (idOf(baseRow[i]) != ck.k) return false
            if (kotlin.math.abs(ck.w - 1f) > 0.001f) return false
        }
        return true
    }
}
