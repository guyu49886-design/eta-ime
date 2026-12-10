import android.content.Context
import com.eta.ime.data.Personal
import com.eta.ime.pinyin.PinyinEngine
import com.eta.ime.pinyin.Schemes
import java.io.File

private val CODES = listOf(
    "bzd", "nh", "wsm", "zmy", "hd", "ms", "ky", "xx",
    "mwt", "qs", "hh", "nn", "nzd", "zm", "bhys", "xkl",
    // ü 音节回归：这几条以前因为音节表没有 lv/nv 而完全拿不到简拼
    "ls", "kaolv", "gailv", "nver",
)

fun main(args: Array<String>) {
    val dir = File(if (args.isNotEmpty()) args[0] else "/tmp/wk-engine/app/src/main/assets")
    val ctx = Context(dir)
    val t0 = System.currentTimeMillis()
    val eng = PinyinEngine(ctx)
    // 引擎后台线程在 loadMs 赋值前会先放行 ready，这里等它把简拼索引也建完
    while (eng.stats().third <= 0L) {
        Thread.sleep(10)
        if (System.currentTimeMillis() - t0 > 60_000) break
    }
    val (keys, words, loadMs) = eng.stats()
    println("BOOT wall=${System.currentTimeMillis() - t0}ms keys=$keys words=$words loadMs=$loadMs")

    var worst = 0L
    for (c in CODES) {
        val s = System.nanoTime()
        val top = eng.candidates(c, 12)
        val ms = (System.nanoTime() - s) / 1_000_000
        worst = maxOf(worst, ms)
        println("%-5s %3dms %s".format(c, ms, top.joinToString(" ")))
    }
    println("WORST_FIRSTSCREEN_MS=$worst")

    // 双拼：小鹤 nihc = ni + hao -> 你好；引擎应先还原全拼再走同一套打分
    Schemes.ensureLoaded(ctx)
    val dec = Schemes.decode("flypy", "nihc")
    println("DECODE flypy nihc = ${dec.take(6)}")
    println("SHUANGPIN nihc  = ${eng.candidates("nihc", 8, "flypy").joinToString(" ")}")

    // 记忆：同码选过的词必须置顶（用 Personal 共享状态直接模拟"用户点了一次"）
    val p = Personal(ctx)
    val before = eng.candidates("nh", 6)
    p.onPick("nh", "女孩")
    p.onPick("nh", "女孩")
    val after = eng.candidates("nh", 6)
    println("MEM before=$before")
    println("MEM after =$after  pinned=${after.firstOrNull() == "女孩"} boost=${p.boost("nh", "女孩")}")

    // 码->词：学一个新码也能记住
    p.onPick("wsm", "我说么")
    println("MEM wsm   =${eng.candidates("wsm", 6)}")

    // 双拼下记忆按「按键串」存：小鹤 nihc 选过 女孩，下次同一个码还要置顶
    p.onPick("nihc", "女孩")
    val sp = eng.candidates("nihc", 6, "flypy")
    println("MEM flypy nihc=$sp pinned=${sp.firstOrNull() == "女孩"}")

    // 回归：高频码下「刚选过的新词」必须置顶。
    // 真机复现过的场景：bzd 下「不知道」累计 5 次，用户选了一次「部长的」，
    // 旧 topFor 按累计次数排（5 > 1），新词永远排在第二位。
    repeat(5) { p.onPick("bzd", "不知道") }
    Thread.sleep(5)
    p.onPick("bzd", "部长的")
    val bzd = eng.candidates("bzd", 12)
    println("MEM bzd highfreq=$bzd")
    println("MEM bzd pinned_new=${bzd.firstOrNull() == "部长的"}")

    // 反向：再选回「不知道」，它也应该立刻回到第一位（recency 是双向的）
    Thread.sleep(5)
    p.onPick("bzd", "不知道")
    println("MEM bzd back=${eng.candidates("bzd", 12).firstOrNull()}")
}
