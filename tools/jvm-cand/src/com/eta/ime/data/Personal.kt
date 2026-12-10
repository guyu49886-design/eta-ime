package com.eta.ime.data

import android.content.Context

/**
 * JVM 测试桩：**只**实现 PinyinEngine 用到的四个方法，用于不开设备验证候选排序。
 *
 * 生产版 Personal 把所有可变状态放在 companion 里（进程内共享、落盘 personal.json），
 * 这里保留同样的 companion 语义，但完全不碰磁盘——测试要的是排序，不是持久化。
 */
class Personal(@Suppress("UNUSED_PARAMETER") ctx: Context) {

    fun onPick(code: String, word: String) {
        val c = code.lowercase()
        val m = codes.getOrPut(c) { HashMap() }
        m[word] = (m[word] ?: 0) + 1
        rev++
    }

    fun revision(): Int = rev

    fun boost(code: String, word: String): Int = codes[code.lowercase()]?.get(word) ?: 0

    fun topFor(code: String, limit: Int): List<String> {
        val m = codes[code.lowercase()] ?: return emptyList()
        return m.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(limit).map { it.key }
    }

    fun warmup() {}

    companion object {
        val codes = HashMap<String, HashMap<String, Int>>()
        var rev = 0
    }
}
