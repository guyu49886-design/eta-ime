package com.eta.ime.pinyin

import android.content.Context

/**
 * 进程内唯一的 [PinyinEngine]。
 *
 * 为什么必须有它：ImeService 常驻进程已经持有一份 6.5MB 词库 + 简拼索引（实测单实例 69.7MB 堆），
 * 设置页的「键盘预览」再 new 一份就是两份常驻且预览页不释放 —— 进程 PSS 直接翻倍
 * （实测 52.9MB → 113.3MB 就是这么来的，小内存机必被 LMK 杀掉键盘）。
 *
 * 所有构造点统一走这里；预览页用完不释放也没关系，因为本来就不该有第二份。
 */
object EngineHolder {

    @Volatile
    private var inst: PinyinEngine? = null

    fun of(ctx: Context): PinyinEngine =
        inst ?: synchronized(this) {
            inst ?: PinyinEngine(ctx.applicationContext).also { inst = it }
        }
}
