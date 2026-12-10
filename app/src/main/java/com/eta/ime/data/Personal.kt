package com.eta.ime.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * 个性化输入记忆（纯逻辑，无 UI）。
 *
 * 设计原则：
 *  1. 只落在 ctx.filesDir/personal.json 一个文件里，格式是 MySQL 风格的轻量 JSON；
 *  2. 所有磁盘 IO 一律 try/catch，失败只当作「这轮没记住」，绝不把异常抛给输入法主流程；
 *  3. 不联网、不写日志、不上报；绝不记录输入框以外的任何标识（不做 IMEI / 账号 / 设备 ID 之类的事）；
 *  4. 词频只保存上屏的「词」，不保存整句上下文，也就不可能还原用户写过的话。
 *
 * 写入节流：内存里攒够 20 次变更或距第一次变更满 5 秒才落盘；换句、切应用、退出前调 flush() 立即写。
 */
class Personal(ctx: Context) {

    /** 统计快照（keys=总按键数，chars=总上屏字数，words=词条数，lastDay=最近活跃日 yyyy-MM-dd） */
    data class Stats(
        val keys: Long,
        val chars: Long,
        val words: Int,
        val lastDay: String
    )

    private companion object {
        const val FILE_NAME = "personal.json"
        /** 总开关存在 SharedPreferences 的 eta_ime 里，键名固定 personal_enabled，默认开 */
        const val PREF_NAME = "eta_ime"
        const val KEY_ENABLED = "personal_enabled"

        /** 词条上限；超了按次数从少到多淘汰 */
        const val MAX_WORDS = 3000
        /** 淘汰时一次削到 2900，避免每次新增一个词就全表排序 */
        const val LOW_WORDS = 2900
        /** 包名记录上限 */
        const val MAX_APPS = 40

        /** 攒够这么多次变更立刻落盘 */
        const val FLUSH_EVERY = 20
        /** 否则最多等这么久（毫秒） */
        const val FLUSH_DELAY_MS = 5000L

        /** 单次上屏超过这个长度就不进词频（整段文章不是「词」） */
        const val MAX_COMMIT_LEN = 200
        /** 单词条长度上限 */
        const val MAX_WORD_LEN = 12

        /** 语气判定里「客气词」清单，命中即给该应用累计一次 polite */
        val POLITE = arrayOf("您好", "请", "敬", "谢谢", "感谢", "麻烦", "辛苦", "拜托")

        /** 码->词（v2）：输入码 -> (词 -> 次数)。上限按「对」计，超了按次数淘汰。 */
        const val MAX_CODES = 5000
        /** 淘汰时一次削到这里，避免每选一个词就全表排序 */
        const val LOW_CODES = 4400
        /** 单个码下最多记几个词 */
        const val MAX_PER_CODE = 12

        // ---- 进程内共享状态 -------------------------------------------------
        // ImeService / 设置页 / PinyinEngine 会各自 new Personal(ctx)，如果状态挂在实例上，
        // 谁最后 flush 谁就把别人的数据覆盖掉。所以所有可变状态都放 companion：
        // 单例语义，Kotlin 里实例方法可以直接引用，不需要改任何调用点。
        val lock = Any()
        /** 词 -> 次数 */
        val words = HashMap<String, Int>(256)
        /** 包名 -> 该应用的聚合记录 */
        val apps = HashMap<String, AppRec>()
        /** 输入方案 -> 次数（只做统计，不含任何内容） */
        val schemes = HashMap<String, Int>()
        /** 码 -> (词 -> 次数)，候选置顶就靠它 */
        val codes = HashMap<String, HashMap<String, Int>>(64)
        /**
         * 码 -> (词 -> 最近一次选中的时间戳 ms)。
         *
         * 与 codes 一一对应：codes 里记一次选中，picks 里记这次选中的时间。
         * 用途：候选置顶按「最近选过」优先。只按累计次数排会有个死结 ——
         * bzd 下「不知道」累计 5 次，用户新选「部长的」只有 1 次，永远顶不上去；
         * 改成按时间排，刚选的词立刻到第一位。
         */
        val picks = HashMap<String, HashMap<String, Long>>(64)
        var keys = 0L
        var chars = 0L
        var lastDay = ""
        @Volatile
        var loaded = false
        var dirty = 0
        /** 码->词表的修订号：每次选中/清空都 +1，引擎拿它做候选缓存失效 */
        @Volatile
        var pickRev = 0
        var timer: ScheduledFuture<*>? = null
        val io: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "eta-personal").apply { isDaemon = true }
        }
    }

    private val app: Context = ctx.applicationContext
    private val file = File(app.filesDir, FILE_NAME)
    private val sp = app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)


    /** 单个应用的聚合。字数累计用于算平均句长，polite 用于判语气。 */
    private class AppRec(var commits: Int, var chars: Int, var polite: Int)

    /** 落盘时的只读快照，避免写文件时还被输入线程改 */
    private class AppSnap(val commits: Int, val chars: Int, val polite: Int, val tone: String?)

    /** 整份快照：一次 flush 只读一遍内存态，落盘期间不占锁 */
    private class Snap(
        val words: HashMap<String, Int>,
        val apps: HashMap<String, AppSnap>,
        val schemes: HashMap<String, Int>,
        val codes: HashMap<String, HashMap<String, Int>>,
        val picks: HashMap<String, HashMap<String, Long>>,
        val keys: Long,
        val chars: Long,
        val lastDay: String
    )

    // ------------------------------------------------------------------ 读

    /** 首次访问时把 personal.json 读进内存；文件坏了就当作新库，不抛异常 */
    private fun ensureLoaded() {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            try {
                if (!file.exists()) return
                val txt = file.readText()
                if (txt.isBlank()) return
                val root = JSONObject(txt)
                keys = root.optLong("keys", 0L)
                chars = root.optLong("chars", 0L)
                lastDay = root.optString("lastDay", "")

                val w = root.optJSONObject("words")
                if (w != null) {
                    val it = w.keys()
                    while (it.hasNext()) {
                        val k = it.next()
                        val n = w.optInt(k, 0)
                        if (k.isNotEmpty() && n > 0) words[k] = n
                    }
                }
                val a = root.optJSONObject("apps")
                if (a != null) {
                    val it = a.keys()
                    while (it.hasNext()) {
                        val k = it.next()
                        val o = a.optJSONObject(k) ?: continue
                        apps[k] = AppRec(
                            o.optInt("commits", 0),
                            o.optInt("chars", 0),
                            o.optInt("polite", 0)
                        )
                    }
                }
                val s = root.optJSONObject("schemes")
                if (s != null) {
                    val it = s.keys()
                    while (it.hasNext()) {
                        val k = it.next()
                        schemes[k] = s.optInt(k, 0)
                    }
                }
                // v2 新增：码 -> 词 计数。v1 文件没有这个字段，读到就是空表，行为与旧版一致。
                val c = root.optJSONObject("codes")
                if (c != null) {
                    val ci = c.keys()
                    while (ci.hasNext()) {
                        val code = ci.next()
                        val o = c.optJSONObject(code) ?: continue
                        if (code.isEmpty()) continue
                        val m = HashMap<String, Int>(4)
                        val wi = o.keys()
                        while (wi.hasNext()) {
                            val w = wi.next()
                            val n = o.optInt(w, 0)
                            if (w.isNotEmpty() && n > 0) m[w] = n
                        }
                        if (m.isNotEmpty()) codes[code] = m
                    }
                }
                // v3 新增：码 -> 词 的最近选中时间。v2 文件没有这层，读到就是空表，
                // topFor 会退化成纯次数排序（与旧版行为一致），不会因为升级而乱序。
                val k2 = root.optJSONObject("picks")
                if (k2 != null) {
                    val ki = k2.keys()
                    while (ki.hasNext()) {
                        val code = ki.next()
                        val o = k2.optJSONObject(code) ?: continue
                        if (code.isEmpty()) continue
                        val m = HashMap<String, Long>(4)
                        val wi = o.keys()
                        while (wi.hasNext()) {
                            val w = wi.next()
                            val ts = o.optLong(w, 0L)
                            if (w.isNotEmpty() && ts > 0L) m[w] = ts
                        }
                        if (m.isNotEmpty()) picks[code] = m
                    }
                }
                // 文件格式版本：v1 只有 words/apps/schemes；v2 多一个 codes。读到未知版本也照常解析。
            } catch (_: Throwable) {
                // 文件损坏 / 权限异常：保持空库继续跑，下一轮落盘会把它覆盖掉
            }
        }
    }

    private fun enabled(): Boolean = try {
        sp.getBoolean(KEY_ENABLED, true)
    } catch (_: Throwable) {
        false
    }

    // ------------------------------------------------------------------ 记录

    /**
     * 记录一次上屏。
     * @param text 上屏文本；空串或超过 200 字直接丢弃（避免把整段文章灌进词频）
     * @param packageName 目标应用包名，可为 null（null 只累计全局统计）
     * @param scheme 当前输入方案（qp/flypy/...），只做次数统计
     */
    fun onCommit(text: String, packageName: String?, scheme: String) {
        if (text.isEmpty() || text.length > MAX_COMMIT_LEN) return
        if (!enabled()) return
        ensureLoaded()

        val pkg = packageName?.trim()?.take(64)?.takeIf { it.isNotEmpty() }
        val sch = scheme.trim().lowercase(Locale.US).take(16)
        val today = today()
        val tokens = tokenize(text)
        val polite = POLITE.any { text.contains(it) }

        synchronized(lock) {
            chars += text.length.toLong()
            lastDay = today
            if (sch.isNotEmpty()) schemes[sch] = (schemes[sch] ?: 0) + 1

            if (pkg != null) {
                val rec = apps[pkg] ?: AppRec(0, 0, 0).also { apps[pkg] = it }
                rec.commits += 1
                rec.chars += text.length
                if (polite) rec.polite += 1
                trimApps(pkg)
            }

            for (w in tokens) {
                words[w] = (words[w] ?: 0) + 1
            }
            trimWords()
        }
        mark()
    }

    /** 记录一次按键：只加一，不记内容、不记时间。 */
    fun onKey() {
        if (!enabled()) return
        ensureLoaded()
        synchronized(lock) {
            keys += 1
            lastDay = today()
        }
        mark()
    }

    // ------------------------------------------------------------------ 查询

    /** 该词的历史使用次数，给候选排序加权用；没记录返回 0。 */
    fun wordBoost(word: String): Int {
        if (word.isEmpty()) return 0
        if (!enabled()) return 0
        ensureLoaded()
        synchronized(lock) {
            return words[word] ?: 0
        }
    }

    /**
     * 用户选了某个候选：记「码 -> 词」。
     *
     * 与 onCommit 分工：
     *   onCommit 记「整段上屏文本」里的词频（统计用）；
     *   onPick   记「这个输入码下我选了哪个词」（候选置顶用）。
     * 码是按键串（全拼/双拼都记原样），所以 bzd->不知道 这种简拼也能记住。
     * 只在内存里改，落盘交给 mark() 的节流机制，绝不在键盘线程写磁盘。
     */
    fun onPick(code: String, word: String) {
        if (code.isEmpty() || word.isEmpty()) return
        if (code.length > 24 || word.length > MAX_WORD_LEN) return
        if (!enabled()) return
        ensureLoaded()
        val c = code.lowercase(Locale.US)
        synchronized(lock) {
            val m = codes[c] ?: HashMap<String, Int>(4).also { codes[c] = it }
            m[word] = (m[word] ?: 0) + 1
            // 同一时刻记下「这次选中的时间」，topFor 靠它把刚选的词顶到第一位
            val pk = picks[c] ?: HashMap<String, Long>(4).also { picks[c] = it }
            pk[word] = System.currentTimeMillis()
            // 单码下最多留 12 个词：再多说明这个码本身的候选就很杂，留高频的就够。
            // 淘汰时排除刚选中的词 —— 否则选了个新词（计数 1）会立刻把自己删掉。
            if (m.size > MAX_PER_CODE) {
                val victim = m.entries
                    .filter { it.key != word }
                    .minByOrNull { it.value }?.key
                if (victim != null) {
                    m.remove(victim)
                    pk.remove(victim)
                }
            }
            trimCodes()
            pickRev++
        }
        mark()
    }

    /** 码->词表的版本号。PinyinEngine 把它拼进候选缓存 key：选了词之后缓存自然失效。 */
    fun revision(): Int = pickRev

    /** 该输入码下这个词被选过几次；PinyinEngine 打分时乘上去 */
    fun boost(code: String, word: String): Int {
        if (code.isEmpty() || word.isEmpty()) return 0
        if (!enabled()) return 0
        ensureLoaded()
        synchronized(lock) {
            return codes[code.lowercase(Locale.US)]?.get(word) ?: 0
        }
    }

    /**
     * 该输入码下的候选置顶列表。
     *
     * 排序键：最近一次选中时间降序 → 累计次数降序 → 词字典序（保证稳定）。
     * 打头用「最近」而不是「累计次数」，是为了让刚选过的词立刻到第一位：
     * 高频码（bzd 下「不知道」已累计 5 次）如果按次数排，新选词永远顶不上去。
     * 老数据（v2 文件）没有时间戳，ts=0，退化成纯次数排序，与旧版一致。
     */
    fun topFor(code: String, limit: Int): List<String> {
        if (code.isEmpty() || limit <= 0) return emptyList()
        if (!enabled()) return emptyList()
        ensureLoaded()
        val key = code.lowercase(Locale.US)
        val snap = synchronized(lock) {
            val m = codes[key] ?: return emptyList()
            val p = picks[key]
            m.entries.map { Triple(it.key, it.value, p?.get(it.key) ?: 0L) }
        }
        return snap
            .sortedWith(
                compareByDescending<Triple<String, Int, Long>> { it.third }
                    .thenByDescending { it.second }
                    .thenBy { it.first }
            )
            .take(limit)
            .map { it.first }
    }

    /** 词库线程里预读一次，把 personal.json 的磁盘 IO 挪出键盘线程 */
    fun warmup() {
        ensureLoaded()
    }

    /**
     * 对当前应用的语气档位建议，返回 formal / casual / brief / null。
     *
     * 判定规则（写死，按顺序命中即返回）：
     *  1) formal：commits ≥ 10 且客气词命中 ≥ 3 次、且命中率 ≥ 15%
     *     —— 商务/客服场景「您好、请、谢谢」密度高，回话要收敛；
     *  2) brief：commits ≥ 20 且平均每次上屏字数 < 8
     *     —— 短句为主（聊天、验证码回填），候选要短、别啰嗦；
     *  3) casual：commits ≥ 20 且平均字数 ≥ 8
     *     —— 长句多（论坛、备忘录），可以放松语气；
     *  4) 其余（样本太少）返回 null，表示不给建议，别瞎猜。
     * 注：formal 放在 brief 前面，因为「客气」比「短」更能决定语气，短客套话也应该算 formal。
     */
    fun toneFor(packageName: String?): String? {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return null
        ensureLoaded()
        synchronized(lock) {
            val rec = apps[pkg] ?: return null
            return toneOf(rec)
        }
    }

    /** 纯函数版语气判定，toneFor 与落盘共用同一套阈值 */
    private fun toneOf(rec: AppRec): String? {
        val n = rec.commits
        if (n <= 0) return null
        val avg = rec.chars.toDouble() / n
        val politeRatio = rec.polite.toDouble() / n
        return when {
            n >= 10 && rec.polite >= 3 && politeRatio >= 0.15 -> "formal"
            n >= 20 && avg < 8.0 -> "brief"
            n >= 20 -> "casual"
            else -> null
        }
    }

    /** 统计快照。lastDay 是最近一次 onCommit/onKey 的日期。 */
    fun stats(): Stats {
        ensureLoaded()
        synchronized(lock) {
            return Stats(keys, chars, words.size, lastDay)
        }
    }

    /** 词库预览：全局 top N（按次数降序，同次数按字典序，保证稳定）。 */
    fun topWords(limit: Int = 50): List<Pair<String, Int>> {
        if (limit <= 0) return emptyList()
        ensureLoaded()
        val copy = synchronized(lock) { HashMap(words) }
        return copy.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(limit)
            .map { it.key to it.value }
    }

    /**
     * 导出为纯文本，每行 "词\t次数"，按次数降序；给「用户词库」页的分享/备份用。
     * v2 追加「码 -> 词」段：空行 + "#codes"，之后每行 "码\t词\t次数"。
     * 保留 #codes 之前的旧格式，老解析器读到 "#codes" 行忽略即可。
     */
    fun exportTxt(): String {
        ensureLoaded()
        val copy = synchronized(lock) { HashMap(words) }
        val sb = StringBuilder(copy.size * 16)
        copy.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .forEach { sb.append(it.key).append('\t').append(it.value).append('\n') }
        val cs = synchronized(lock) {
            val out = ArrayList<Triple<String, String, Int>>()
            for ((c, m) in codes) for ((w, n) in m) out.add(Triple(c, w, n))
            out
        }
        if (cs.isNotEmpty()) {
            sb.append('\n').append("#codes\n")
            cs.sortedWith(compareByDescending<Triple<String, String, Int>> { it.third }.thenBy { it.first }.thenBy { it.second })
                .forEach { sb.append(it.first).append('\t').append(it.second).append('\t').append(it.third).append('\n') }
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------ 开关 / 落盘

    /** 总开关（personal_enabled）。关掉后 onCommit/onKey 直接 return，查询也不加权。 */
    fun setEnabled(on: Boolean) {
        // 关闭前先把攒着的东西写掉，免得关一次丢一批
        if (!on) flush()
        try {
            sp.edit().putBoolean(KEY_ENABLED, on).apply()
        } catch (_: Throwable) {
            // 写 sp 失败也无所谓，下次启动按默认开处理
        }
    }

    /** 立即落盘（换句、切应用、退出、下拉刷新词库时调）。线程安全，可重复调用。 */
    fun flush() {
        val s = synchronized(lock) {
            ensureLoaded()
            // 没有变更且文件还在：不白写一次 flash
            if (dirty == 0 && fileExists()) return

            val w = HashMap(words)
            val sc = HashMap(schemes)
            val cd = HashMap<String, HashMap<String, Int>>(codes.size)
            for ((code, m) in codes) cd[code] = HashMap(m)
            val pd = HashMap<String, HashMap<String, Long>>(picks.size)
            for ((code, m) in picks) pd[code] = HashMap(m)
            val a = HashMap<String, AppSnap>(apps.size)
            for ((name, rec) in apps) {
                a[name] = AppSnap(rec.commits, rec.chars, rec.polite, toneOf(rec))
            }
            dirty = 0
            // 取消已排队的定时器，避免重复写
            val t = timer
            timer = null
            try {
                t?.cancel(false)
            } catch (_: Throwable) {
            }
            Snap(w, a, sc, cd, pd, keys, chars, lastDay)
        }
        val snapWords = s.words
        val snapApps = s.apps
        val snapSchemes = s.schemes
        val snapCodes = s.codes
        val snapPicks = s.picks
        val k = s.keys
        val c = s.chars
        val ld = s.lastDay

        val json = try {
            val root = JSONObject()
            root.put("v", 3)
            root.put("keys", k)
            root.put("chars", c)
            root.put("lastDay", ld)

            val w = JSONObject()
            for ((word, n) in snapWords) w.put(word, n)
            root.put("words", w)

            val a = JSONObject()
            for ((name, s) in snapApps) {
                val o = JSONObject()
                o.put("commits", s.commits)
                o.put("chars", s.chars)
                o.put("polite", s.polite)
                if (s.tone != null) o.put("tone", s.tone)
                a.put(name, o)
            }
            root.put("apps", a)

            val sc = JSONObject()
            for ((name, n) in snapSchemes) sc.put(name, n)
            root.put("schemes", sc)

            // v2：码 -> 词。逐层 JSONObject，读的时候 v1 文件没有这层，自然为空。
            val cd = JSONObject()
            for ((code, m) in snapCodes) {
                val o = JSONObject()
                for ((word, n) in m) o.put(word, n)
                cd.put(code, o)
            }
            root.put("codes", cd)

            // v3：码 -> 词 -> 最近选中时间（ms）。没有时间戳的老词不进这一层，
            // 读回来 ts=0 就走次数排序，不会把老数据误判成「刚从没选过」。
            val pj = JSONObject()
            for ((code, m) in snapPicks) {
                val o = JSONObject()
                for ((word, ts) in m) o.put(word, ts)
                pj.put(code, o)
            }
            root.put("picks", pj)
            root.toString()
        } catch (_: Throwable) {
            // 拼 JSON 失败（理论上只有非 ASCII 控制字符）：把这轮变更补回脏标记，下次再试
            synchronized(lock) { dirty += 1 }
            return
        }

        writeAtomic(json)
    }

    /** 读文件元数据也可能抛（极端权限问题），统一吞掉 */
    private fun fileExists(): Boolean = try {
        file.exists()
    } catch (_: Throwable) {
        false
    }

    /** 先写 .tmp 再 rename，避免写一半断电留下半个 JSON */
    private fun writeAtomic(text: String) {
        try {
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                // rename 失败（跨分区/被占用）就退化成直接覆盖
                file.writeText(text)
                try {
                    tmp.delete()
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
            // 磁盘满 / 只读：保持内存态，把这轮变更标回脏，等下次 flush 重试
            synchronized(lock) { dirty += 1 }
        }
    }

    /** 清空全部记忆并删除文件（开关状态不动）。 */
    fun clear() {
        val t = synchronized(lock) {
            ensureLoaded()
            words.clear()
            apps.clear()
            schemes.clear()
            codes.clear()
            picks.clear()
            pickRev++
            keys = 0L
            chars = 0L
            lastDay = ""
            dirty = 0
            val x = timer
            timer = null
            x
        }
        try {
            t?.cancel(false)
        } catch (_: Throwable) {
        }
        try {
            if (file.exists()) file.delete()
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------------ 内部

    /** 变更计数 + 节流：够 20 次立刻写，否则 5 秒后写 */
    private fun mark() {
        val flushNow: Boolean
        synchronized(lock) {
            dirty += 1
            flushNow = dirty >= FLUSH_EVERY
        }
        if (flushNow) {
            cancelTimer()
            try {
                io.execute { flush() }
            } catch (_: Throwable) {
            }
        } else {
            armTimer()
        }
    }

    private fun armTimer() {
        synchronized(lock) {
            if (timer != null) return
            try {
                timer = io.schedule({
                    synchronized(lock) { timer = null }
                    flush()
                }, FLUSH_DELAY_MS, TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {
                timer = null
            }
        }
    }

    private fun cancelTimer() {
        val t = synchronized(lock) {
            val x = timer
            timer = null
            x
        }
        try {
            t?.cancel(false)
        } catch (_: Throwable) {
        }
    }

    /** 码->词总条数超过上限时，按次数从少到多淘汰（一次削到 LOW_CODES） */
    private fun trimCodes() {
        var total = 0
        for (m in codes.values) total += m.size
        if (total <= MAX_CODES) return
        val all = ArrayList<Array<Any>>(total)
        for ((c, m) in codes) for ((w, n) in m) all.add(arrayOf(c, w, n))
        all.sortBy { it[2] as Int }
        var i = 0
        while (total > LOW_CODES && i < all.size) {
            val c = all[i][0] as String
            val w = all[i][1] as String
            val m = codes[c]
            if (m != null) {
                m.remove(w)
                picks[c]?.remove(w)
                if (m.isEmpty()) {
                    codes.remove(c)
                    picks.remove(c)
                } else if (picks[c]?.isEmpty() == true) {
                    picks.remove(c)
                }
            }
            total--
            i++
        }
    }

    /** 超出上限时按次数淘汰最少的（一次削到 LOW_WORDS，摊薄排序成本） */
    private fun trimWords() {
        if (words.size <= MAX_WORDS) return
        val sorted = words.entries.sortedBy { it.value }
        var i = 0
        while (words.size > LOW_WORDS && i < sorted.size) {
            words.remove(sorted[i].key)
            i += 1
        }
    }

    /** 包名记录超过 40 个时，淘汰 commits 最少的应用（刚记过的那个不淘汰，否则会来回抖动） */
    private fun trimApps(current: String) {
        if (apps.size <= MAX_APPS) return
        val victim = apps.entries
            .filter { it.key != current }
            .minByOrNull { it.value.commits } ?: return
        apps.remove(victim.key)
    }

    private fun today(): String = try {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    } catch (_: Throwable) {
        ""
    }

    /**
     * 极简分词，只为「记住用户爱打什么词」，不做语义理解：
     *  - 中文按连续汉字切段，整段长度 1..12 就记整段；更长的段再按 2 字滑窗补词（无分词器时的通用做法）；
     *  - 英文按 [A-Za-z]+ 切，长度 1..12 记原样（大小写不改）；
     *  - 数字、标点、表情一律不进词库。
     */
    private fun tokenize(text: String): List<String> {
        val out = ArrayList<String>(8)
        for (m in RE_HAN.findAll(text)) {
            val s = m.value
            if (s.length <= MAX_WORD_LEN) out.add(s)
            if (s.length > 2) {
                var i = 0
                while (i + 2 <= s.length) {
                    out.add(s.substring(i, i + 2))
                    i += 1
                }
            }
        }
        for (m in RE_LATIN.findAll(text)) {
            val s = m.value
            if (s.length in 1..MAX_WORD_LEN) out.add(s)
        }
        return out
    }

    private val RE_HAN = Regex("\\p{IsHan}+")
    private val RE_LATIN = Regex("[A-Za-z]+")
}
