package com.eta.ime.crash

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 本地崩溃与运行日志落盘。不接任何第三方 SDK，也不自动上传：
 * 用户可在「设置 → 诊断」里查看/导出，愿意的话自己贴到 GitHub Issue。
 *
 * 日志等级由「设置 → 日志等级」控制（SharedPreferences `eta_ime/log_level`，
 * 与 Prefs.logLevel 同一个键、同一套取值），顺序：
 *
 *     DEBUG(0) < INFO(1) < WARN(2) < ERROR(3)
 *
 * 低于当前等级的日志直接丢弃，不写文件、也不进 logcat；
 * ERROR 与所有崩溃捕获路径永久豁免，用户把等级调到 ERROR 也不会看不到崩溃。
 */
object CrashLogger {

    /** 日志级别，序数与 log_level 的取值一一对应 */
    enum class Level(val code: Int, val letter: String) {
        DEBUG(0, "D"),
        INFO(1, "I"),
        WARN(2, "W"),
        ERROR(3, "E");

        companion object {
            /** 容错解析：接受 DEBUG/INFO/WARN/ERROR、单字母、中文档位名，未知一律 INFO */
            fun of(raw: String?): Level = when (raw?.trim()?.uppercase(Locale.US)) {
                "DEBUG", "D", "详细" -> DEBUG
                "WARN", "W", "仅警告" -> WARN
                "ERROR", "E", "仅错误" -> ERROR
                else -> INFO
            }
        }
    }

    private const val MAX_FILES = 20

    // ---- 等级缓存 ----
    private const val SP_NAME = "eta_ime"
    private const val KEY_LEVEL = "log_level"
    private const val DEFAULT_LEVEL = "INFO"

    /** 缓存有效期：5 秒内不为每条日志读一次 SharedPreferences */
    private const val LEVEL_TTL_MS = 5_000L

    // ---- 文本日志 ----
    private const val LOG_DIR = "logs"
    private const val MAX_LOG_BYTES = 256L * 1024L
    private const val MAX_LOG_FILES = 7
    private const val LOGCAT_TAG_MAX = 23

    private val lock = Any()

    @Volatile
    private var levelCode: Int = Level.INFO.code

    @Volatile
    private var levelAt: Long = 0L

    @Volatile
    private var levelCtx: Context? = null

    /** 单一格式化器，全部在 lock 内使用（SimpleDateFormat 非线程安全） */
    private val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
    private val stampFmt = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)

    /**
     * 设置页改等级时立刻生效，不必等 5 秒缓存过期。
     * SharedPreferences 只弱引用监听器，这里用 object 的 val 持有强引用，注册一次即可。
     */
    private val levelWatcher =
        SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
            if (key == null || key == KEY_LEVEL) {
                val code = runCatching {
                    Level.of(sp?.getString(KEY_LEVEL, DEFAULT_LEVEL)).code
                }.getOrDefault(Level.INFO.code)
                synchronized(lock) {
                    levelCode = code
                    levelAt = SystemClock.elapsedRealtime()
                }
            }
        }

    /** 初始化入口：装崩溃处理器，并把当前等级读进缓存 */
    fun install(ctx: Context) {
        val app = ctx.applicationContext
        levelCtx = app
        refreshLevel(app, force = true)
        runCatching {
            app.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(levelWatcher)
        }
        val def = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { write(app, t, e) }
            def?.uncaughtException(t, e)
        }
    }

    // ------------------------------------------------------------------ 等级

    private fun readLevel(ctx: Context): Int = runCatching {
        val sp = ctx.applicationContext.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
        Level.of(sp.getString(KEY_LEVEL, DEFAULT_LEVEL)).code
    }.getOrDefault(Level.INFO.code)

    /**
     * 刷新等级缓存：默认只在超过 [LEVEL_TTL_MS] 时读一次 SharedPreferences。
     * [force] 用于 install 与写崩溃文件这类低频路径。
     */
    private fun refreshLevel(ctx: Context?, force: Boolean = false) {
        val c = ctx ?: levelCtx ?: return
        if (!force && levelAt != 0L && SystemClock.elapsedRealtime() - levelAt < LEVEL_TTL_MS) return
        synchronized(lock) {
            if (!force && levelAt != 0L && SystemClock.elapsedRealtime() - levelAt < LEVEL_TTL_MS) return
            levelCode = readLevel(c)
            levelAt = SystemClock.elapsedRealtime()
            levelCtx = c.applicationContext
        }
    }

    /** 当前生效等级（供设置页/诊断包展示用） */
    fun currentLevel(ctx: Context): Level {
        refreshLevel(ctx)
        val code = levelCode
        return Level.values().firstOrNull { it.code == code } ?: Level.INFO
    }

    /**
     * 这条日志会不会真的落盘。调用方可先判断再拼开销大的 message。
     * ERROR 及以上永远是 true。
     */
    fun isEnabled(ctx: Context, level: Level = Level.INFO): Boolean {
        if (level.code >= Level.ERROR.code) return true
        refreshLevel(ctx)
        return level.code >= levelCode
    }

    // ------------------------------------------------------------------ 写日志

    /** 主入口：带级别写一条文本日志，默认 INFO；低于当前等级的调用在这里就被丢掉 */
    fun log(ctx: Context, tag: String, msg: String, level: Level = Level.INFO) {
        if (!isEnabled(ctx, level)) return
        emitLogcat(level, tag, msg)
        // 多行消息逐行补前缀，保证日志文件里每一行都是「时间 级别/tag: 内容」
        val lines = msg.split('\n')
        appendLine(ctx, if (lines.size == 1) formatLine(level, tag, msg)
        else lines.joinToString("\n") { formatLine(level, tag, it.trimEnd('\r')) })
    }

    /** 附带 Throwable 的日志，默认 ERROR（因此不受等级限制） */
    fun log(ctx: Context, tag: String, msg: String, t: Throwable?, level: Level = Level.ERROR) {
        val text = if (t == null) msg else "$msg: ${t.javaClass.name}: ${t.message}"
        if (!isEnabled(ctx, level)) return
        emitLogcat(level, tag, text)
        val body = buildString {
            appendLine(formatLine(level, tag, text))
            t?.let { appendLine(indent(cloneStackTrace(it))) }
        }
        appendLine(ctx, body.trimEnd())
    }

    fun d(ctx: Context, tag: String, msg: String) = log(ctx, tag, msg, Level.DEBUG)
    fun i(ctx: Context, tag: String, msg: String) = log(ctx, tag, msg, Level.INFO)
    fun w(ctx: Context, tag: String, msg: String) = log(ctx, tag, msg, Level.WARN)
    fun e(ctx: Context, tag: String, msg: String, t: Throwable? = null) =
        log(ctx, tag, msg, t, Level.ERROR)

    // ------------------------------------------------------------------ 崩溃

    /** 崩溃落盘到 files/crash，同时在文本日志里留一条 E 行。永不受等级限制。 */
    fun write(ctx: Context, t: Thread, e: Throwable) {
        refreshLevel(ctx, force = true)
        val stack = cloneStackTrace(e)
        val stamp = synchronized(lock) { stampFmt.format(Date()) }
        val time = nowLine()
        val body = buildString {
            appendLine("time=$time")
            appendLine("level=ERROR")
            appendLine("thread=${t.name}")
            appendLine("device=${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("app=${ctx.packageName} ${versionName(ctx)} (${versionCode(ctx)})")
            appendLine("----")
            appendLine(stack)
        }
        runCatching {
            File(dir(ctx), "crash-$stamp.txt").writeText(body)
            dir(ctx).listFiles()?.sortedBy { it.lastModified() }?.dropLast(MAX_FILES)?.forEach { it.delete() }
        }

        val line = formatLine(Level.ERROR, "Crash", "${t.name}: ${e.javaClass.name}: ${e.message}")
        emitLogcat(Level.ERROR, "Crash", "${e.javaClass.name}: ${e.message}")
        appendLine(ctx, buildString {
            appendLine(line)
            appendLine(indent(stack))
        })
    }

    /** 非致命异常也落一份，排障时能对上「哪个动作坏了」。走崩溃路径，不受等级限制 */
    fun log(ctx: Context, where: String, e: Throwable) {
        runCatching { write(ctx, Thread.currentThread(), RuntimeException("[$where] ${e.message}", e)) }
    }

    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()

    /** 文本日志文件（按修改时间倒序），供诊断包使用 */
    fun logFiles(ctx: Context): List<File> =
        logDir(ctx).listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()

    /** 最近 [max] 行文本日志，跨文件拼接 */
    fun recentLines(ctx: Context, max: Int = 200): List<String> {
        if (max <= 0) return emptyList()
        val out = ArrayList<String>(max)
        for (f in logFiles(ctx).sortedBy { it.lastModified() }) {
            val lines = runCatching { f.readLines() }.getOrDefault(emptyList())
            for (line in lines) {
                out.add(line)
                if (out.size > max) out.removeAt(0)
            }
        }
        return out
    }

    // ------------------------------------------------------------------ 内部

    private fun dir(ctx: Context) = File(ctx.filesDir, "crash").apply { mkdirs() }

    private fun logDir(ctx: Context) = File(ctx.filesDir, LOG_DIR).apply { mkdirs() }

    private fun todayLog(ctx: Context): File {
        val day = synchronized(lock) { dayFmt.format(Date()) }
        return File(logDir(ctx), "eta-$day.log")
    }

    /** `2026-12-10 15:04:05.123 W/tag: msg` */
    private fun formatLine(level: Level, tag: String, msg: String): String {
        val ts = synchronized(lock) { timeFmt.format(Date()) }
        return "$ts ${level.letter}/$tag: $msg"
    }

    private fun nowLine(): String = synchronized(lock) { timeFmt.format(Date()) }

    private fun appendLine(ctx: Context, text: String) {
        if (text.isEmpty()) return
        try {
            val f = todayLog(ctx)
            synchronized(lock) {
                if (f.length() >= MAX_LOG_BYTES) rotateLocked(f)
                f.appendText(if (text.endsWith("\n")) text else "$text\n")
                pruneLocked(f.parentFile)
            }
        } catch (t: Throwable) {
            runCatching { Log.w("EtaIME", "log write failed: ${t.message}") }
        }
    }

    private fun rotateLocked(f: File) {
        val stamp = stampFmt.format(Date())
        val old = File(f.parentFile, "${f.nameWithoutExtension}.$stamp.old.log")
        if (f.renameTo(old)) {
            synchronized(lock) {
                f.parentFile?.listFiles()
                    ?.filter { it.name.endsWith(".old.log") }
                    ?.sortedBy { it.lastModified() }
                    ?.dropLast(MAX_LOG_FILES)
                    ?.forEach { it.delete() }
            }
        } else {
            f.delete()
        }
    }

    private fun pruneLocked(parent: File?) {
        val all = parent?.listFiles()?.filter { it.name.endsWith(".log") } ?: return
        if (all.size <= MAX_LOG_FILES) return
        all.sortedBy { it.lastModified() }.dropLast(MAX_LOG_FILES).forEach { it.delete() }
    }

    private fun emitLogcat(level: Level, tag: String, msg: String) {
        val t = tag.take(LOGCAT_TAG_MAX)
        try {
            when (level) {
                Level.DEBUG -> Log.d(t, msg)
                Level.INFO -> Log.i(t, msg)
                Level.WARN -> Log.w(t, msg)
                Level.ERROR -> Log.e(t, msg)
            }
        } catch (_: Throwable) {
            // logcat 不可用（用户关了日志、tag 非法等）不影响落盘
        }
    }

    private fun cloneStackTrace(e: Throwable): String {
        val sw = StringWriter()
        PrintWriter(sw).use { e.printStackTrace(it) }
        return sw.toString()
    }

    private fun indent(text: String): String =
        text.lineSequence().joinToString("\n") { "    $it" }

    fun versionName(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")

    fun versionCode(ctx: Context): Long = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode
        else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }.getOrDefault(0L)
}