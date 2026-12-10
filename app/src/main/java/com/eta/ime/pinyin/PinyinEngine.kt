package com.eta.ime.pinyin

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.eta.ime.data.Personal
import java.io.BufferedReader
import java.io.InputStreamReader

private const val TAG = "PinyinEngine"

/**
 * 拼音候选引擎（分层打分版）。
 *
 * 词库格式（assets/pinyin.txt，UTF-8，纯文本可读）：
 *      ni 你 呢 尼 泥
 *      nihao 你好
 * 每个读音一行；**行序就是全局词频序**，行内词序是该读音下的词频序。
 * 这样既不需要在文本里塞频次（体积），又能让排序有真实的频次依据：
 * 加载时把 (键行号, 词在行内位置) 换算成一个单调递减的 freq 代理值。
 *
 * 候选分四层，严格按优先级拼：
 *   1) 精确匹配：整串拼音 == 词的完整拼音（dict[code]）
 *   2) 简拼匹配：首字母串 == 输入（bzd -> 不知道），以及首字母串前缀（bz -> 不知道）
 *   3) 前缀匹配：词拼音以输入串开头，按词频降序
 *   4) 单字兜底：同音字/前缀音节的单字，按频次
 * 层内按 `词频 * 长度权重 * 用户记忆加权` 排序，用户记忆（码->词）永远置顶。
 *
 * 双拼：先把按键码还原成全拼音节串（Schemes.decode），再走同一套打分。
 */
class PinyinEngine(private val ctx: Context) {

    /** 一个拼音键：行号（词频代理）+ 候选词（已按词频排好） */
    private class Entry(val rank: Int, val words: Array<String>)

    private val dict = HashMap<String, Entry>(1 shl 19)
    /** 词库读写锁：buildInitials 迭代 dict 时 learn() 可能插新键，直接迭代会 CME（整进程崩） */
    private val dictLock = Any()
    /** 按字典序排好的键，前缀匹配二分用 */
    @Volatile private var sortedKeys: Array<String> = emptyArray()
    /** 简拼索引：首字母串（已排序）+ 对应拼音键，两个平行数组，二分查前缀 */
    @Volatile private var initCodes: Array<String> = emptyArray()
    @Volatile private var initKeys: Array<String> = emptyArray()
    private var wordCount = 0
    private var loadMs = 0L
    private var initialsMs = 0L

    private val lock = java.lang.Object()
    @Volatile
    private var ready = false
    /** 词库加载失败（OOM / 资源损坏）：查询直接返回空候选，不再每键阻塞 4 秒 */
    @Volatile
    private var failed = false

    /** 码->词记忆；延迟创建，构造本身不碰磁盘 */
    private val personal: Personal? by lazy {
        try {
            Personal(ctx)
        } catch (_: Throwable) {
            null
        }
    }

    init {
        Thread({
            val t0 = SystemClock.uptimeMillis()
            try {
                loadDict()
            } catch (t: Throwable) {
                failed = true
                Log.e(TAG, "loadDict threw: $t")
            }
            // 词库一解析完就放行：简拼索引还要再花一两百毫秒，不能让它挡住第一屏候选
            ready = !failed
            synchronized(lock) { lock.notifyAll() }
            val tMid = SystemClock.uptimeMillis()
            try {
                if (!failed) buildInitials()
                loadMs = tMid - t0
                initialsMs = SystemClock.uptimeMillis() - tMid
                // personal.json 也在这条后台线程里预读，避免第一次查候选时在主线程读盘
                personal?.warmup()
                migrateUserWords()
            } catch (t: Throwable) {
                Log.w(TAG, "initials/warmup failed: $t")
            }
            Log.i(TAG, "dict loaded in $loadMs ms (initials $initialsMs ms), keys=${dict.size}, words=$wordCount, initials=${initCodes.size}, failed=$failed")
        }, "eta-ime-dict").apply { priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    /**
     * 老版本把每次选词 append 到 files/user_words.txt（键盘线程直接写盘，文件还会无限长）。
     * 现在改成 Personal 的「码->词」节流落盘，这里把旧文件一次性搬进去，升级后手感不断档，
     * 搬完改名 .bak，下次不再重复读。
     */
    private fun migrateUserWords() {
        val p = personal ?: return
        val f = java.io.File(ctx.filesDir, "user_words.txt")
        if (!f.isFile) return
        var n = 0
        try {
            f.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (n >= 20000) break
                    val sp = line.indexOf(' ')
                    if (sp <= 0) continue
                    val code = line.substring(0, sp).trim()
                    val word = line.substring(sp + 1).trim()
                    if (code.isEmpty() || word.isEmpty() || word.length > 12) continue
                    p.onPick(code, word)
                    n++
                }
            }
            f.renameTo(java.io.File(ctx.filesDir, "user_words.txt.bak"))
            Log.i(TAG, "migrated $n old user_words.txt picks into personal codes")
        } catch (_: Throwable) {
        }
    }

    private fun awaitReady() {
        if (ready || failed) return
        synchronized(lock) {
            var rounds = 2
            while (!ready && !failed && rounds > 0) {
                lock.wait(4000)
                rounds--
            }
            if (!ready) failed = true
        }
    }

    // ------------------------------------------------------------------ 加载

    private fun loadDict() {
        try {
            ctx.assets.open("pinyin.txt").use { ins ->
                BufferedReader(InputStreamReader(ins, Charsets.UTF_8), 1 shl 16).forEachLine { raw ->
                    val n = raw.length
                    if (n == 0 || raw[0] == '#') return@forEachLine
                    var i = 0
                    while (i < n && raw[i] == ' ') i++
                    if (i >= n) return@forEachLine
                    var j = i
                    while (j < n && raw[j] != ' ' && raw[j] != '\t') j++
                    val py = raw.substring(i, j).lowercase()
                    if (py.isEmpty()) return@forEachLine
                    // 手工切词，不用 split/正则：3.7MB 词库靠这个把加载压在几百毫秒
                    var count = 0
                    var k = j
                    while (k < n) {
                        while (k < n && (raw[k] == ' ' || raw[k] == '\t')) k++
                        if (k >= n) break
                        val s = k
                        while (k < n && raw[k] != ' ' && raw[k] != '\t') k++
                        if (k > s) count++
                    }
                    if (count == 0) return@forEachLine
                    val arr = arrayOfNulls<String>(count)
                    var idx = 0
                    k = j
                    while (k < n && idx < count) {
                        while (k < n && (raw[k] == ' ' || raw[k] == '\t')) k++
                        if (k >= n) break
                        val s = k
                        while (k < n && raw[k] != ' ' && raw[k] != '\t') k++
                        if (k > s) arr[idx++] = raw.substring(s, k)
                    }
                    @Suppress("UNCHECKED_CAST")
                    val words = arr as Array<String>
                    dict[py] = Entry(dict.size, words)
                    wordCount += words.size
                }
            }
            sortedKeys = dict.keys.toTypedArray().also { it.sort() }
        } catch (t: Throwable) {
            Log.e(TAG, "loadDict failed: $t")
            failed = true
        }
    }

    /**
     * 建简拼索引：每个拼音键只收**一条**首字母串（最长音节优先的切分），
     * 两个平行数组按 (首字母串, 拼音键) 排序，查询时二分定位，代价 log n + 命中数。
     * 常见键 16.5 万条 × 一条 3 字母串，比「一个键存 3 种切法」省 2/3 内存。
     */
    private fun buildInitials() {
        // 先取快照再迭代：learn() 可能在另一条线程往 dict 插新键
        val snapshot = synchronized(dictLock) { ArrayList(dict.keys) }
        val codes = ArrayList<String>(snapshot.size)
        val keys = ArrayList<String>(snapshot.size)
        for (k in snapshot) {
            val ini = initialsOf(k) ?: continue
            codes.add(ini)
            keys.add(k)
        }
        val order = codes.indices.sortedWith(compareBy({ codes[it] }, { keys[it] }))
        initCodes = Array(order.size) { codes[order[it]] }
        initKeys = Array(order.size) { keys[order[it]] }
    }

    private val sbTmp = StringBuilder(24)

    /**
     * 取一个拼音键的首字母串，只取一条：**最长音节优先**的切分。
     *  - zenmeyang -> zen-me-yang -> zmy
     *  - xian       -> xian         -> x   （「西安」这种 xi+an 的歧义不再单列，
     *    真按 xa 打字的人极少，而每个键多存一条要多 50 字节 × 16 万 = 8MB）
     * 更长的词用「首字母前缀」层兜住：什么时候 -> smsh，用户打 sms 时按前缀命中。
     */
    private fun initialsOf(key: String): String? {
        if (key.isEmpty() || key.length > 24) return null
        val sb = StringBuilder(8)
        return if (dfsFirst(key, 0, sb)) sb.toString() else null
    }

    /** DFS，长的音节优先；只要第一条走通的切法 */
    private fun dfsFirst(key: String, pos: Int, sb: StringBuilder): Boolean {
        if (pos == key.length) return sb.isNotEmpty()
        var node = sylRoot
        val ends = IntArray(6)
        var cnt = 0
        var i = pos
        while (i < key.length && i - pos < SYL_MAX) {
            node = node.children?.get(key[i]) ?: break
            i++
            if (node.terminal) ends[cnt++] = i
        }
        // 从最长音节往回试
        for (k in cnt - 1 downTo 0) {
            val end = ends[k]
            sb.append(key[pos])
            if (dfsFirst(key, end, sb)) return true
            sb.setLength(sb.length - 1)
        }
        return false
    }

    // ------------------------------------------------------------------ 记忆

    /**
     * 用户选词：记「码 -> 词」。双拼先还原成全拼，否则下次同一个码永远查不到。
     */
    fun learnByCode(code: String, scheme: String, word: String) {
        if (code.isBlank() || word.isBlank()) return
        val p = personal
        if (p != null) {
            try {
                p.onPick(code.lowercase(), word)
            } catch (_: Throwable) {
            }
        }
        val alts = if (Schemes.isShuangpin(scheme)) {
            Schemes.ensureLoaded(ctx)
            Schemes.decode(scheme, code)
        } else {
            listOf(code)
        }
        if (alts.isEmpty()) return
        alts.take(4).forEach { py -> if (py.isNotBlank()) learn(py, word) }
    }

    /** 兼容旧调用：把词提到该拼音键最前（进程内生效，落盘在 Personal 里） */
    fun learn(pinyin: String, word: String) {
        if (pinyin.isBlank() || word.isBlank()) return
        memoKey = ""
        synchronized(dictLock) {
            val e = dict[pinyin]
            if (e == null) {
                dict[pinyin] = Entry(dict.size, arrayOf(word))
                // 二分插入而不是整表重排：27 万键 sort 一次 60ms，而且就卡在按键线程上
                val arr = sortedKeys
                var lo = 0
                var hi = arr.size - 1
                var hit = -1
                while (lo <= hi) {
                    val mid = (lo + hi) ushr 1
                    val c = arr[mid].compareTo(pinyin)
                    if (c == 0) { hit = mid; break }
                    if (c < 0) lo = mid + 1 else hi = mid - 1
                }
                if (hit < 0) {
                    @Suppress("UNCHECKED_CAST")
                    val ns = arr.copyOf(arr.size + 1) as Array<String>
                    System.arraycopy(arr, 0, ns, 0, lo)
                    ns[lo] = pinyin
                    System.arraycopy(arr, lo, ns, lo + 1, arr.size - lo)
                    sortedKeys = ns
                }
                wordCount += 1
                return
            }
            val list = e.words
            if (list.firstOrNull() == word) return
            val out = ArrayList<String>(list.size + 1)
            out.add(word)
            for (w in list) if (w != word) out.add(w)
            dict[pinyin] = Entry(e.rank, out.toTypedArray())
        }
    }

    private fun boost(code: String, word: String): Int {
        val p = personal ?: return 0
        return try {
            p.boost(code, word)
        } catch (_: Throwable) {
            0
        }
    }

    // ------------------------------------------------------------------ 查询

    // 只缓存最近一次查询：候选条每次按键都会重算，重复调用直接命中
    @Volatile private var memoKey: String = ""
    @Volatile private var memoVal: List<String> = emptyList()

    fun candidates(input: String, limit: Int = 24, scheme: String = Schemes.QP): List<String> {
        val py = input.lowercase()
        if (py.isEmpty()) return emptyList()
        awaitReady()
        // 缓存 key 里带「码->词」版本号：用户选过一次词，下一次查同一个码就必须重算
        val ck = "$scheme|$limit|${rev()}|$py"
        if (ck == memoKey) return memoVal
        val res = compute(py, limit, scheme)
        memoKey = ck
        memoVal = res
        return res
    }

    private fun rev(): Int {
        val p = personal ?: return 0
        return try {
            p.revision()
        } catch (_: Throwable) {
            0
        }
    }

    private fun compute(code: String, limit: Int, scheme: String): List<String> {
        if (!Schemes.isShuangpin(scheme)) return rankQuery(code, limit)
        Schemes.ensureLoaded(ctx)
        val alts = Schemes.decode(scheme, code)
        if (alts.isEmpty()) return rankQuery(code, limit)
        // 双拼一个按键码会展开出十几条全拼串，按词频序轮流取，避免每条都扫全表
        val ordered = alts.sortedBy { dict[it]?.rank ?: Int.MAX_VALUE }
        val lists = ArrayList<List<String>>(ordered.size)
        val per = minOf(limit, 8)
        for (alt in ordered) {
            // 注意第三参：记忆按「用户实际敲的按键串」记（双拼码），不是展开后的全拼
            val l = rankQuery(alt, per, code)
            if (l.isNotEmpty()) lists.add(l)
            if (lists.size >= 8) break
        }
        if (lists.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        var round = 0
        while (out.size < limit && round < per) {
            var added = false
            for (l in lists) {
                val w = l.getOrNull(round) ?: continue
                if (out.add(w)) added = true
                if (out.size >= limit) break
            }
            if (!added) break
            round++
        }
        return out.toList()
    }

    /**
     * 打分：score = 词频代理 * 长度权重 * 用户记忆加权。
     *  - 词频代理：1e6 / (1 + 行号 + 行内位置*8)，行号越小越常用
     *  - 长度权重：1 + 0.05*(字数-1)，最多 +20%；长词更"完整"，但压不过频次
     *  - 用户记忆：同一 code 下选过的词 ×(3 + 1.2*次数)，并且计数最高的直接置顶
     */
    private fun scoreOf(rank: Int, pos: Int, word: String, code: String): Double {
        val freq = 1_000_000.0 / (1.0 + rank + pos * 8.0)
        val lenW = 1.0 + 0.05 * minOf(word.length - 1, 4)
        val b = boost(code, word)
        val userW = if (b > 0) 3.0 + minOf(b, 5) * 1.2 else 1.0
        return freq * lenW * userW
    }

    private class Hit(val word: String, val score: Double)

    /**
     * @param code 用来查词库的拼音键（双拼时是展开后的全拼）
     * @param mem  用来查「码->词」记忆的码（双拼时是原始按键串），两者在全拼下相同
     */
    private fun rankQuery(code: String, limit: Int, mem: String = code): List<String> {
        val out = ArrayList<String>(limit + 8)
        val seen = HashSet<String>(limit * 4)

        // 0) 用户记忆置顶：同一 code 下选过的词，按次数降序排最前
        val pinned = pinnedFor(mem)
        if (pinned.isNotEmpty()) {
            for (w in pinned) {
                if (seen.add(w)) out.add(w)
                if (out.size >= limit) return out
            }
        }

        // 1) 精确匹配：整串拼音 == 词的全拼
        val exact = dict[code]
        if (exact != null) {
            var i = 0
            while (i < exact.words.size && out.size < limit) {
                val w = exact.words[i]
                if (seen.add(w)) out.add(w)
                i++
                if (i >= 32) break   // 单音节键动辄几十个同音字，取前 32 个够了
            }
        }

        // 2) 简拼：首字母串完全等于输入（bzd -> 不知道 / nh -> 你好 / wsm -> 为什么）
        val hits = ArrayList<Hit>(64)
        collectInitials(code, exactOnly = true, hits = hits, mem = mem)
        // 3) 简拼前缀（bz -> 不知道），只在输入 >=2 字母时开，1 个字母会命中太多
        if (code.length in 2..6) collectInitials(code, exactOnly = false, hits = hits, mem = mem)
        if (hits.isNotEmpty()) {
            hits.sortWith(compareByDescending { it.score })
            for (h in hits) {
                if (seen.add(h.word)) out.add(h.word)
                if (out.size >= limit) return out
            }
        }

        // 4) 前缀匹配：词拼音以输入串开头，按词频降序
        if (out.size < limit) {
            val ph = ArrayList<Hit>(64)
            for (k in prefixKeys(code)) {
                if (k == code) continue
                val e = dict[k] ?: continue
                val w = e.words[0]
                ph.add(Hit(w, scoreOf(e.rank, 0, w, mem)))
                if (ph.size >= 400) break
            }
            ph.sortWith(compareByDescending { it.score })
            for (h in ph) {
                if (seen.add(h.word)) out.add(h.word)
                if (out.size >= limit) return out
            }
        }

        // 5) 单字兜底：同音字按频次继续补
        if (out.size < limit && exact != null) {
            var i = 32
            while (i < exact.words.size && out.size < limit) {
                val w = exact.words[i]
                if (seen.add(w)) out.add(w)
                i++
            }
        }

        // 6) 分段兜底：整串查不到词（jintiantianqi / nihaoma 这种整句拼音）时，
        //    把码切成两个词，拼出「今天天气」这种候选。只在没货时兜底，不抢正常层的位。
        if (out.isEmpty()) segmentFallback(code, limit, out, seen)

        if (out.isEmpty()) out.add(code)
        return out
    }

    /**
     * 两段切分：code = 前段键 + 后段键，两个键都要在词库里。
     * 代价 O(码长) 次哈希查找，长码也只多几微秒，不会拖慢首屏。
     */
    private fun segmentFallback(code: String, limit: Int, out: ArrayList<String>, seen: HashSet<String>) {
        val n = code.length
        if (n < 4) return
        val cands = ArrayList<Hit>(16)
        var i = 1
        while (i < n) {
            val a = dict[code.substring(0, i)]
            val b = dict[code.substring(i)]
            if (a != null && b != null) {
                val lw = a.words[0]
                val rw = b.words[0]
                val w = lw + rw
                if (w.length in 2..10) {
                    // 两段分数相加：宁要「我+要吃饭」也不要「我要吃+反」。
                    // 取 min 会偏向"两段都很常见"的组合，实测会把长尾段（要吃饭）压死。
                    cands.add(Hit(w, scoreOf(a.rank, 0, lw, code) + scoreOf(b.rank, 0, rw, code)))
                }
            }
            i++
        }
        if (cands.isEmpty()) return
        cands.sortWith(compareByDescending { it.score })
        for (h in cands) {
            if (seen.add(h.word)) out.add(h.word)
            if (out.size >= limit) return
        }
    }

    private fun pinnedFor(code: String): List<String> {
        val p = personal ?: return emptyList()
        return try {
            p.topFor(code, 6)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * 收集首字母匹配。
     * @param exactOnly true=首字母串完全相同；false=以 code 开头（前缀）
     */
    private fun collectInitials(code: String, exactOnly: Boolean, hits: ArrayList<Hit>, mem: String = code) {
        if (code.length > 6) return
        var lo = 0
        var hi = initCodes.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (initCodes[mid] < code) lo = mid + 1 else hi = mid
        }
        var i = lo
        var guard = 0
        while (i < initCodes.size && guard < 400) {
            val c = initCodes[i]
            if (exactOnly) {
                if (c != code) break
            } else {
                if (!c.startsWith(code)) break
            }
            val key = initKeys[i]
            val e = dict[key]
            if (e != null && key != code) {
                // 每个键贡献前 3 个词：bzd 命中 buzhidao 时，不知道 排第一即可
                var pos = 0
                while (pos < e.words.size && pos < 3) {
                    val w = e.words[pos]
                    hits.add(Hit(w, scoreOf(e.rank, pos, w, mem)))
                    pos++
                }
            }
            i++
            guard++
        }
    }

    /** 二分定位所有以 prefix 开头的键（已排序，代价 log n + 命中数） */
    private fun prefixKeys(prefix: String): List<String> {
        var lo = 0
        var hi = sortedKeys.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sortedKeys[mid] < prefix) lo = mid + 1 else hi = mid
        }
        val res = ArrayList<String>(16)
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

    /** 词库规模（设置页/自检用）：key 数、词条数、加载耗时 */
    fun stats(): Triple<Int, Int, Long> = Triple(dict.size, wordCount, loadMs)

    /** 把「码->词」记忆立刻落盘：换输入框 / 服务销毁时调，避免被系统杀时丢掉最近 5 秒的选词 */
    fun flush() {
        try {
            personal?.flush()
        } catch (_: Throwable) {
        }
    }

    private companion object {
        const val SYL_MAX = 6

        /** 音节表做成的查表集合（类加载期建一次，所有实例共享） */
        val SYLLABLES: HashSet<String> = HashSet<String>(512).also { set ->
            for (x in SYLLABLE_TABLE.split(' ')) if (x.isNotEmpty()) set.add(x)
        }

        /**
         * 音节前缀树：查音节只沿字符走，不用 substring。substring 是分配大户，
         * 16.5 万键全切一遍会产生百万级临时对象，实测让加载慢了约 700ms。
         * 放 companion：类加载期就建好，早于任何实例字段和加载线程。
         */
        class SylNode {
            var terminal = false
            var children: HashMap<Char, SylNode>? = null
        }

        val sylRoot: SylNode = SylNode().also { root ->
            for (x in SYLLABLES) {
                var node = root
                for (c in x) {
                    val m = node.children ?: HashMap<Char, SylNode>(4).also { node.children = it }
                    node = m.getOrPut(c) { SylNode() }
                }
                node.terminal = true
            }
        }


        /**
         * 标准普通话音节表（418 个，含 hm/hng/n/ng/m 这类叹词），
         * 只用于把拼音键切回音节以取首字母，与具体词库无关。
         */
        const val SYLLABLE_TABLE =
            "a ai an ang ao ba bai ban bang bao bei ben beng bi bian biao bie bin bing bo bu ca cai can " +
            "cang cao ce cen ceng cha chai chan chang chao che chen cheng chi chong chou chu chua chuai " +
            "chuan chuang chui chun chuo ci cong cou cu cuan cui cun cuo da dai dan dang dao de dei den " +
            "deng di dia dian diao die ding diu dong dou du duan dui dun duo e ei en eng er fa fan fang " +
            "fei fen feng fiao fo fou fu ga gai gan gang gao ge gei gen geng gong gou gu gua guai guan " +
            "guang gui gun guo ha hai han hang hao he hei hen heng hm hng hong hou hu hua huai huan " +
            "huang hui hun huo ji jia jian jiang jiao jie jin jing jiong jiu ju juan jue jun ka kai kan " +
            "kang kao ke kei ken keng kong kou ku kua kuai kuan kuang kui kun kuo la lai lan lang lao le " +
            "lei len leng li lia lian liang liao lie lin ling liu lo long lou lu luan lue lun luo m ma " +
            "mai man mang mao me mei men meng mi mian miao mie min ming miu mo mou mu n na nai nan nang " +
            "nao ne nei nen neng ng ni nia nian niang niao nie nin ning niu nong nou nu nuan nue nun nuo " +
            "o ou pa pai pan pang pao pei pen peng pi pian piao pie pin ping po pou pu qi qia qian qiang " +
            "qiao qie qin qing qiong qiu qu quan que qun ran rang rao re ren reng ri rong rou ru rua ruan " +
            "rui run ruo sa sai san sang sao se sen seng sha shai shan shang shao she shei shen sheng " +
            "shi shou shu shua shuai shuan shuang shui shun shuo si song sou su suan sui sun suo ta tai " +
            "tan tang tao te tei teng ti tian tiao tie ting tong tou tu tuan tui tun tuo wa wai wan wang " +
            "wei wen weng wo wu xi xia xian xiang xiao xie xin xing xiong xiu xu xuan xue xun ya yan yang " +
            "yao ye yi yin ying yo yong you yu yuan yue yun za zai zan zang zao ze zei zen zeng zha zhai " +
            "zhan zhang zhao zhe zhei zhen zheng zhi zhong zhou zhu zhua zhuai zhuan zhuang zhui zhun " +
            "zhuo zi zong zou zu zuan zui zun zuo " +
            /** ü 音节：白霜词库里写 lv/nv/lve/nve（lu 是「路」），缺这四条会让「律师/女儿/考虑/概率」全丢掉简拼 */
            "lv lve nv nve"
    }
}
