package com.eta.ime.pinyin

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

private const val TAG = "PinyinEngine"

/**
 * 轻量拼音候选引擎：全拼精确匹配 + 前缀补全 + 用户新词记忆。
 * 词库格式（assets/pinyin.txt，UTF-8）：
 *      ni 你 呢 尼
 *      nihao 你好
 * 想接完整词库时，把 Rime 词表按同样格式导出覆盖即可（见 docs/DESIGN.md）。
 * 简拼/双拼/九宫格是后续扩展点，接口已留在 [candidates]。
 */
class PinyinEngine(private val ctx: Context) {

    // LinkedHashMap 保序：词库按词频写入，前缀补全时高频词自然排前面
    private val dict = LinkedHashMap<String, MutableList<String>>()
    private val keyOrder = ArrayList<String>()
    /** 读音 -> 词频排名（就是写入顺序），前缀补全时据此排序，避免遍历全表 */
    private val rank = HashMap<String, Int>()
    /** 用户选过的词，最近一次在前；候选排序时把这些词整体提到最前（这就是「越打越顺手」） */
    private val userOrder = ArrayList<String>()
    private var userIndex: HashMap<String, Int>? = null
    /** 排好序的键表，前缀补全用二分定位，别每敲一个键都扫 6 万条 */
    private var sortedKeys: List<String> = emptyList()
    private var sortedDirty = true
    // 简拼索引：首字母串 -> 高频词（ni hao -> nh）
    private val initials = HashMap<String, MutableList<String>>()
    private val userFile = File(ctx.filesDir, "user_words.txt")
    private val lock = java.lang.Object()
    @Volatile
    private var ready = false

    init {
        // 词库 2~3MB，放后台线程读：键盘先显示，第一次取候选时再等结果
        Thread({
            val t0 = SystemClock.uptimeMillis()
            load()
            Log.i(TAG, "dict loaded in ${SystemClock.uptimeMillis() - t0} ms, keys=${keyOrder.size}, words=${dict.values.sumOf { it.size }}")
            ready = true
            synchronized(lock) { lock.notifyAll() }
        }, "eta-ime-dict").apply { priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    /** 等词库就绪（只会在「键盘已显示但词库还没读完」的极短窗口里阻塞一次） */
    private fun awaitReady() {
        if (ready) return
        synchronized(lock) { while (!ready) lock.wait(3000) }
    }

    private fun load() {
        try {
            ctx.assets.open("pinyin.txt").use { ins ->
                BufferedReader(InputStreamReader(ins, Charsets.UTF_8)).forEachLine { raw ->
                    // 手工切空格、不建 Regex：2.5MB 词库靠这个从 600ms 压到 200ms 级
                    val n = raw.length
                    var i = 0
                    while (i < n && raw[i] == ' ') i++
                    if (i >= n || raw[i] == '#') return@forEachLine
                    var j = i
                    while (j < n && raw[j] != ' ' && raw[j] != '\t') j++
                    val py = raw.substring(i, j).lowercase()
                    if (py.isEmpty()) return@forEachLine
                    val exist = dict[py]
                    if (exist == null) {
                        rank[py] = keyOrder.size
                        keyOrder.add(py)
                        sortedDirty = true
                    }
                    val list = exist ?: ArrayList<String>(8).also { dict[py] = it }
                    var k = j
                    while (k < n) {
                        while (k < n && (raw[k] == ' ' || raw[k] == '\t')) k++
                        val s = k
                        while (k < n && raw[k] != ' ' && raw[k] != '\t') k++
                        if (k > s) list.add(raw.substring(s, k))
                    }
                }
            }
        } catch (_: Exception) {
        }
        try {
            ctx.assets.open("pinyin_initials.txt").use { ins ->
                BufferedReader(InputStreamReader(ins, Charsets.UTF_8)).forEachLine { raw ->
                    val n = raw.length
                    var i = 0
                    while (i < n && raw[i] == ' ') i++
                    if (i >= n || raw[i] == '#') return@forEachLine
                    var j = i
                    while (j < n && raw[j] != ' ') j++
                    val key = raw.substring(i, j)
                    if (key.isEmpty()) return@forEachLine
                    val l = ArrayList<String>(8)
                    var k = j
                    while (k < n) {
                        while (k < n && raw[k] == ' ') k++
                        val s = k
                        while (k < n && raw[k] != ' ') k++
                        if (k > s) l.add(raw.substring(s, k))
                    }
                    if (l.isNotEmpty()) initials[key] = l
                }
            }
        } catch (_: Exception) {
        }
        try {
            if (userFile.exists()) {
                userFile.readLines().forEach { line ->
                    val p = line.trim().split(Regex("\\s+"))
                    if (p.size >= 2) {
                        if (!dict.containsKey(p[0])) keyOrder.add(p[0])
                        dict.getOrPut(p[0]) { ArrayList() }.add(0, p[1])
                        userOrder.remove(p[1])
                        userOrder.add(0, p[1])
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    /**
     * 把「按键码 + 上屏词」记进用户词库。
     * 双拼的按键码不是拼音（小鹤 `i` 可能是 ch/zh/i…），必须先还原成候选来源的全拼音节再记，
     * 否则下次同一个码去查词库永远查不到——这就是「打字不记住」的根因之一。
     */
    fun learnByCode(code: String, scheme: String, word: String) {
        if (code.isBlank() || word.isBlank()) return
        val alts = if (Schemes.isShuangpin(scheme)) {
            Schemes.ensureLoaded(ctx)
            Schemes.decode(scheme, code)
        } else {
            listOf(code)
        }
        if (alts.isEmpty()) return
        // 单键码会展开出十几条音节，只记前几条：既保证下次同码能命中，又不会把词库写脏
        alts.take(4).forEach { py -> if (py.isNotBlank()) learn(py, word.lowercase()) }
    }

    /** 用户选过的词提到最前，并记住拼音映射（下次能直接打出来） */
    fun learn(pinyin: String, word: String) {
        if (pinyin.isBlank() || word.isBlank()) return
        memoKey = ""
        if (!dict.containsKey(pinyin)) {
            rank[pinyin] = keyOrder.size
            keyOrder.add(pinyin)
            sortedDirty = true
        }
        val list = dict.getOrPut(pinyin) { ArrayList() }
        if (list.firstOrNull() == word) return   // 已经在最前，不必重复写盘
        list.remove(word)
        list.add(0, word)
        userOrder.remove(word)
        userOrder.add(0, word)
        if (userOrder.size > 5000) userOrder.removeAt(userOrder.size - 1)
        userIndex = null
        try {
            userFile.appendText("$pinyin $word\n")
        } catch (_: Exception) {
        }
    }

    /** 二分定位所有以 prefix 开头的键（已排序，代价 log n + 命中数） */
    private fun prefixKeys(prefix: String): List<String> {
        if (sortedDirty) {
            sortedKeys = keyOrder.sorted()
            sortedDirty = false
        }
        var lo = 0
        var hi = sortedKeys.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sortedKeys[mid] < prefix) lo = mid + 1 else hi = mid
        }
        val res = ArrayList<String>()
        var i = lo
        while (i < sortedKeys.size) {
            val k = sortedKeys[i]
            if (!k.startsWith(prefix)) break
            res.add(k)
            if (res.size >= 600) break
            i++
        }
        return res
    }

    // 只缓存最近一次查询：候选条每次按键都会重算，重复调用直接命中
    private var memoKey: String = ""
    private var memoVal: List<String> = emptyList()

    fun candidates(input: String, limit: Int = 24, scheme: String = Schemes.QP): List<String> {
        val py = input.lowercase()
        if (py.isEmpty()) return emptyList()
        awaitReady()
        val ck = "$scheme|$limit|$py"
        if (ck == memoKey) return memoVal
        val raw = compute(py, limit, scheme)
        val res = promoteLearned(raw, limit)
        memoKey = ck
        memoVal = res
        return res
    }

    /** 把用户选过的词在这个候选集合里整体提到最前，其余保持原顺序（不改词库本身的词频） */
    private fun promoteLearned(list: List<String>, limit: Int): List<String> {
        if (list.isEmpty() || userOrder.isEmpty()) return list
        val idx = userIndex ?: HashMap<String, Int>(userOrder.size).also { m ->
            userOrder.forEachIndexed { i, w -> if (!m.containsKey(w)) m[w] = i }
            userIndex = m
        }
        val learned = list.filter { idx.containsKey(it) }.sortedBy { idx[it] ?: Int.MAX_VALUE }
        if (learned.isEmpty()) return list
        val learnedSet = HashSet(learned)
        val rest = list.filter { !learnedSet.contains(it) }
        return (learned + rest).take(limit)
    }

    private fun compute(py: String, limit: Int, scheme: String): List<String> {
        if (!Schemes.isShuangpin(scheme)) return candidatesQp(py, limit)
        Schemes.ensureLoaded(ctx)
        // 双拼：先把按键码还原成全拼串（半截输入会展开成多条），再走同一套词库
        val alts = Schemes.decode(scheme, py)
        if (alts.isEmpty()) return emptyList()
        // 按词频顺序展开前若干条全拼串（每条只取前 10 个），再轮流上屏：
        // 单键输入能把十几个音节的常用字都摆出来，长码也不会每键重算几十遍词表
        val ordered = alts.sortedBy { rank[it] ?: Int.MAX_VALUE }
        val perAlt = minOf(limit, 10)
        val lists = ArrayList<List<String>>(ordered.size)
        for (alt in ordered) {
            val l = candidatesQp(alt, perAlt, allowRaw = false)
            if (l.isNotEmpty()) lists.add(l)
            if (lists.size >= 10) break
        }
        if (lists.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        var round = 0
        while (out.size < limit && round < limit) {
            var added = false
            for (l in lists) {
                val w = l.getOrNull(round) ?: continue
                if (out.add(w)) added = true
            }
            if (!added) break
            round++
        }
        return out.toList().take(limit)
    }

    private fun candidatesQp(py: String, limit: Int, allowRaw: Boolean = true): List<String> {
        val out = LinkedHashSet<String>()
        // 纯声母输入（nh / zj / wm）直接走简拼索引
        val pureInitials = py.length >= 2 && py.none { it in "aeiou" }
        if (pureInitials) {
            initials[py]?.let { out.addAll(it.take(limit)) }
            if (out.isNotEmpty()) return out.toList().take(limit)
        }
        val exact = dict[py]
        // 1) 前两个单字（最常用）
        exact?.take(6)?.let { out.addAll(it) }
        // 2) 前缀词：二分定位前缀段，再按词频排名取，避免每敲一个键都扫全表
        if (out.size < limit) {
            val hits = ArrayList<Pair<Int, String>>()
            for (k in prefixKeys(py)) {
                if (k == py) continue
                val w = dict[k]?.firstOrNull() ?: continue
                hits.add((rank[k] ?: Int.MAX_VALUE) to w)
                if (hits.size >= 500) break
            }
            hits.sortBy { it.first }
            for (h in hits) {
                out.add(h.second)
                if (out.size >= limit) break
            }
        }
        // 3) 剩下的同音单字
        exact?.drop(6)?.let { out.addAll(it) }
        if (out.isEmpty() && allowRaw) out.add(py)
        return out.toList().take(limit)
    }
}
