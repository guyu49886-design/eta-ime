package com.eta.ime.root

import android.content.Context
import android.os.Build
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Root 能力集（纯逻辑，无 UI）。全部走 `su -c`，不依赖任何第三方库。
 *
 * 三条硬规矩：
 *  1. 每条命令都有超时（默认 8s），超时立刻 destroy()，绝不把输入法卡死；
 *  2. 没有 Root / su 被拒 / 命令不存在，统一返回 Result(false, "需要 Root") 或其他可读文案，不抛异常；
 *  3. stdout/stderr 都在独立线程里抽干，避免管道写满导致进程死锁。
 *
 * 注意：`restartIme()` 会 force-stop 自己，调用方进程可能在拿到结果前就被杀掉（见方法注释）。
 */
class RootTools(ctx: Context) {

    /** 统一返回：ok=进程退出码为 0，out=stdout 与 stderr 合并后的文本（已 trim） */
    data class Result(val ok: Boolean, val out: String)

    private companion object {
        /** shell 命令默认超时 */
        const val DEFAULT_TIMEOUT = 8000
        /** Root 探测结果缓存时长 */
        const val AVAIL_TTL_MS = 30_000L
        /** 预置 SharedPreferences 文件名（Prefs.kt 里 getSharedPreferences("eta_ime")） */
        const val PREFS_XML = "eta_ime.xml"
        /** 默认输入法 ID（与 AndroidManifest 里的 ImeService 对应） */
        const val DEFAULT_IME = "com.eta.ime/.ImeService"
        /** 诊断包目录 */
        const val DIAG_DIR = "/data/local/tmp/eta/diag"
        /**
         * su 候选路径。KernelSU 把 su 挂在 /system/bin，Magisk 在 /debug_ramdisk 与 /system/bin，
         * 老设备常用 /system/xbin。App 进程的 PATH 不一定包含它们，逐个试才不会误判成「未 Root」。
         */
        val SU_BINS = listOf(
            "/system/bin/su",
            "su",
            "/debug_ramdisk/su",
            "/sbin/su",
            "/system/xbin/su",
            "/data/adb/ksu/bin/su",
        )
    }

    private val app: Context = ctx.applicationContext
    private val pkg: String = app.packageName

    @Volatile
    private var availOk = false

    @Volatile
    private var availAt = 0L

    // ------------------------------------------------------------------ Root 探测

    /**
     * 实测 `su -c id -u` 是否返回 0，结果缓存 30 秒（失败也缓存，避免反复弹授权框）。
     */
    fun available(): Boolean {
        val now = System.currentTimeMillis()
        if (availAt != 0L && now - availAt in 0..(AVAIL_TTL_MS - 1)) return availOk
        val r = runSu("id -u", 6000)
        val ok = r.ok && r.out.lineSequence().any { it.trim() == "0" }
        availOk = ok
        availAt = now
        return ok
    }

    // ------------------------------------------------------------------ 执行内核

    /**
     * 跑一条命令（`su -c cmd`）。超时返回 ok=false 且带上已读到的输出，方便排障。
     */
    fun shell(cmd: String, timeoutMs: Int = DEFAULT_TIMEOUT): Result {
        if (cmd.isBlank()) return Result(false, "空命令")
        return runSu(cmd, timeoutMs)
    }

    private fun runSu(cmd: String, timeoutMs: Int): Result {
        val t = when {
            timeoutMs <= 0 -> DEFAULT_TIMEOUT
            timeoutMs > 60_000 -> 60_000
            else -> timeoutMs
        }.toLong()

        var p: Process? = null
        val outBuf = StringBuilder(256)
        val errBuf = StringBuilder(128)
        return try {
            val proc = execSu(cmd)
            p = proc
            // stdout / stderr 各起一个守护线程抽干，主线程只负责 waitFor 计时
            val tOut = pump(proc.inputStream, outBuf)
            val tErr = pump(proc.errorStream, errBuf)

            val done = try {
                proc.waitFor(t, TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {
                false
            }
            if (!done) {
                try {
                    proc.destroy()
                } catch (_: Throwable) {
                }
            }
            try {
                tOut.join(600)
            } catch (_: Throwable) {
            }
            try {
                tErr.join(600)
            } catch (_: Throwable) {
            }

            val text = merge(outBuf, errBuf)
            when {
                !done -> Result(false, (if (text.isBlank()) "" else text + "\n") + "超时（${t}ms）")
                else -> {
                    val code = try {
                        proc.exitValue()
                    } catch (_: Throwable) {
                        -1
                    }
                    Result(code == 0, text)
                }
            }
        } catch (e: Throwable) {
            // su 不存在 / 授权被拒：IOException 或 SecurityException 都落这里
            try {
                p?.destroy()
            } catch (_: Throwable) {
            }
            res(false, outBuf, errBuf) { "需要 Root" }
        }
    }

    /** 依次尝试常见 su 路径，返回第一个能真正启动的进程；全部启动失败才抛最后一个异常 */
    private fun execSu(cmd: String): Process {
        var last: Throwable? = null
        for (bin in SU_BINS) {
            try {
                return Runtime.getRuntime().exec(arrayOf(bin, "-c", cmd))
            } catch (e: Throwable) {
                last = e
            }
        }
        throw last ?: IllegalStateException("找不到 su")
    }

    /** 读一个流到缓冲区；线程守护化，进程被 destroy 后自然结束 */
    private fun pump(src: java.io.InputStream, sb: StringBuilder): Thread {
        val th = Thread {
            try {
                BufferedReader(InputStreamReader(src, Charsets.UTF_8)).use { r ->
                    var line = r.readLine()
                    var guard = 0
                    while (line != null && guard < 20_000) {
                        synchronized(sb) { sb.append(line).append('\n') }
                        line = r.readLine()
                        guard += 1
                    }
                }
            } catch (_: Throwable) {
                // 流被关闭（超时 destroy）时正常走这里
            }
        }
        th.isDaemon = true
        th.start()
        return th
    }

    private fun merge(a: StringBuilder, b: StringBuilder): String {
        val s1 = synchronized(a) { a.toString() }
        val s2 = synchronized(b) { b.toString() }
        val joined = if (s2.isBlank()) s1 else if (s1.isBlank()) s2 else "$s1$s2"
        return joined.trim()
    }

    private inline fun res(
        ok: Boolean,
        a: StringBuilder,
        b: StringBuilder,
        msg: () -> String
    ): Result {
        val text = merge(a, b)
        return Result(ok, if (text.isBlank()) msg() else "$text\n${msg()}")
    }

    /** POSIX 单引号转义，路径里有空格 / 单引号也不会被拆开 */
    private fun q(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    // ------------------------------------------------------------------ 输入法开关

    /** 设为默认输入法：settings put secure default_input_method */
    fun setDefaultIme(id: String = DEFAULT_IME): Result {
        if (!available()) return Result(false, "需要 Root")
        val r = shell("settings put secure default_input_method ${q(id)}")
        if (r.out.startsWith("Error") || r.out.contains("Exception")) return Result(false, r.out.ifBlank { "写入失败" })
        return Result(r.ok, if (r.ok) "已设为 $id" else r.out.ifBlank { "写入失败" })
    }

    /** 读当前默认输入法；失败返回空串 */
    fun getDefaultIme(): String {
        val r = shell("settings get secure default_input_method", 6000)
        if (r.out.isBlank()) return ""
        val line = r.out.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return if (line == "null") "" else line
    }

    /** 在系统里勾选（启用）本输入法：ime enable <id> */
    fun enableIme(id: String = DEFAULT_IME): Result {
        if (!available()) return Result(false, "需要 Root")
        val r = shell("ime enable ${q(id)}")
        return Result(r.ok, if (r.ok) "已启用 $id" else r.out.ifBlank { "启用失败" })
    }

    /** 已启用输入法列表（ime list -s）；失败返回空列表 */
    fun listEnabledImes(): List<String> {
        val r = shell("ime list -s", 6000)
        if (r.out.isBlank()) return emptyList()
        return r.out.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.contains('/') && !it.contains(' ') }
            .toList()
    }

    // ------------------------------------------------------------------ 前台应用

    /**
     * 当前前台包名。先看窗口焦点（dumpsys window 的 mCurrentFocus，最贴近「用户此刻在哪个 App 里打字」），
     * 再退回 ActivityRecord（mResumedActivity / topResumedActivity）；都拿不到返回 ""。
     * 注意：多显示器/虚拟屏场景下 dumpsys activity 会列出多条，窗口焦点更可信。
     */
    fun foregroundPackage(): String {
        val r = shell("dumpsys window 2>/dev/null | grep -E 'mCurrentFocus|mFocusedApp' | head -n 3", 6000)
        pkgFrom(r.out)?.let { return it }
        val r2 = shell(
            "dumpsys activity activities 2>/dev/null " +
                "| grep -E 'mResumedActivity|topResumedActivity|mFocusedApp' | head -n 5",
            6000
        )
        pkgFrom(r2.out)?.let { return it }
        return ""
    }

    /** 从 dumpsys 若干行里抠包名：焦点行优先，其次任意一条 ActivityRecord */
    private fun pkgFrom(text: String): String? {
        var first: String? = null
        for (line in text.lineSequence()) {
            val m = RE_ACTIVITY.find(line) ?: continue
            val name = m.groupValues[1]
            if (name == "android" || name == "null") continue
            if (line.contains("mCurrentFocus") || line.contains("ResumedActivity")) return name
            if (first == null) first = name
        }
        return first
    }

    private val RE_ACTIVITY = Regex("([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/")

    // ------------------------------------------------------------------ 诊断包

    /**
     * 打包诊断文本到 /data/local/tmp/eta/diag/diag-<ts>.txt（chmod 644）。
     * 内容只有版本、ROM、输入法状态和日志，不碰任何用户输入内容。
     */
    fun exportDiagnostics(): Result {
        if (!available()) return Result(false, "需要 Root")
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dest = "$DIAG_DIR/diag-$stamp.txt"

        // 整份打包只发一次 su：header 用 printf 写，其余各节由 sh 顺序追加，
        // 这样即使中途超时也只阻塞一次超时窗口（8s），不会因为多次 su 累积成几十秒。
        val header = buildString {
            appendLine("==== Eta 输入法诊断包 ====")
            appendLine("生成时间: $stamp")
            appendLine("应用: $pkg ${versionName()} (${versionCode()})")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("ROM: ${Build.MANUFACTURER} ${Build.MODEL} / ${Build.DISPLAY}")
            appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString(",")}")
            appendLine("Root: 可用")
            appendLine()
        }
        val b = StringBuilder(1024)
        b.append("mkdir -p $DIAG_DIR && { printf '%s' ").append(q(header)).append("; ")
        b.append("echo '---- ime list -s ----'; ime list -s; ")
        b.append("echo '---- default_input_method ----'; settings get secure default_input_method; ")
        b.append("echo '---- ROM 属性 ----'; getprop ro.build.fingerprint; ")
        b.append("getprop ro.build.version.incremental; getprop ro.miui.ui.version.name; ")
        b.append("getprop ro.product.device; ")
        b.append("echo '---- dumpsys input_method（com.eta.ime 相关 40 行）----'; ")
        b.append("dumpsys input_method 2>/dev/null | grep -i 'eta.ime' | head -n 40; ")
        b.append("echo '---- logcat（EtaIME / EtaBack / EtaIme 最近 200 行）----'; ")
        b.append("logcat -d 2>/dev/null | grep -E 'EtaIME|EtaBack|EtaIme' | tail -n 200; ")
        b.append("echo '==== END ===='; } > ").append(q(dest)).append(" 2>&1; ")
        b.append("chmod 644 ").append(q(dest)).append(" && echo ETA_DIAG_OK && wc -c < ").append(q(dest))

        val r = shell(b.toString(), DEFAULT_TIMEOUT)
        if (!r.ok || !r.out.contains("ETA_DIAG_OK")) {
            return Result(false, r.out.ifBlank { "导出失败" })
        }
        // 末尾一行是文件字节数，太小说明基本没抓到东西
        val size = r.out.lineSequence().lastOrNull { it.trim().all { ch -> ch.isDigit() } }
            ?.trim()?.toLongOrNull() ?: 0L
        if (size <= 0L) return Result(false, "文件写入为空：$dest")
        return Result(true, dest)
    }

    // ------------------------------------------------------------------ 配置备份 / 恢复

    /**
     * 应用私有数据目录。多用户 / 双开 / coexist 容器里 /data/data/<pkg> 不一定是真身，
     * 所以先读 dumpsys package 的 dataDir=，读不到再退回 /data/data/<pkg>。
     */
    private fun dataDir(): String {
        val r = shell("dumpsys package $pkg 2>/dev/null | grep -m1 'dataDir='", 6000)
        for (line in r.out.lineSequence()) {
            val v = line.substringAfter("dataDir=", "").trim()
            if (v.startsWith("/") && v != "null") return v.trimEnd('/')
        }
        return "/data/data/$pkg"
    }


    /** 把 /data/data/<pkg>/shared_prefs/eta_ime.xml 复制到 file（父目录自动创建） */
    fun backupPrefs(file: File): Result {
        if (!available()) return Result(false, "需要 Root")
        val src = "${dataDir()}/shared_prefs/$PREFS_XML"
        val dst = file.absolutePath
        val parent = file.parentFile?.absolutePath
        val pre = if (parent.isNullOrEmpty()) "" else "mkdir -p ${q(parent)} && "
        val r = shell(
            "${pre}cp -f ${q(src)} ${q(dst)} && chmod 644 ${q(dst)} && echo ETA_BAK_OK",
            12_000
        )
        return if (r.ok && r.out.contains("ETA_BAK_OK")) Result(true, dst)
        else Result(false, r.out.ifBlank { "备份失败（可能还没有设置文件）" })
    }

    /**
     * 反向：把 file 写回 shared_prefs/eta_ime.xml，chmod 660 + chown 到应用 uid。
     * 覆盖的是正在使用的设置文件，**必须重启输入法才生效**；建议先 backupPrefs() 备份一份。
     */
    fun restorePrefs(file: File): Result {
        if (!available()) return Result(false, "需要 Root")
        if (!exists(file)) return Result(false, "文件不存在：${file.absolutePath}")
        val dstDir = "${dataDir()}/shared_prefs"
        val dst = "$dstDir/$PREFS_XML"
        val uid = try {
            app.applicationInfo.uid
        } catch (_: Throwable) {
            -1
        }
        val chown = if (uid > 0) " && chown $uid:$uid ${q(dst)}" else ""
        val r = shell(
            "mkdir -p ${q(dstDir)} && cp -f ${q(file.absolutePath)} ${q(dst)} " +
                "&& chmod 660 ${q(dst)}$chown && echo ETA_RES_OK",
            15_000
        )
        return if (r.ok && r.out.contains("ETA_RES_OK")) {
            Result(true, "已恢复 ${file.name}，需重启输入法生效")
        } else {
            Result(false, r.out.ifBlank { "恢复失败" })
        }
    }

    /** 文件是否存在；权限异常按不存在处理 */
    private fun exists(f: File): Boolean = try {
        f.exists()
    } catch (_: Throwable) {
        false
    }

    // ------------------------------------------------------------------ 重启

    /**
     * 重启输入法：am force-stop + ime enable + ime set。
     *
     * 注意：force-stop 杀的是本应用自己，调用方进程很可能在拿到 Result 之前就没了；
     * 需要回调的场景请在调用前先落好状态，别指望这里的返回值。
     * 失败时降级为单纯的 `ime set`（不发 force-stop，至少能切回来）。
     */
    fun restartIme(): Result {
        if (!available()) return Result(false, "需要 Root")
        val id = DEFAULT_IME
        val r = shell(
            "am force-stop $pkg; sleep 1; ime enable ${q(id)}; ime set ${q(id)}; ime list -s",
            20_000
        )
        if (r.ok && r.out.contains(pkg)) return Result(true, r.out)
        val r2 = shell("ime set ${q(id)}", 8000)
        return Result(r2.ok, if (r2.ok) "已切回 $id（force-stop 路径失败）" else r2.out.ifBlank { "重启失败" })
    }

    // ------------------------------------------------------------------ 剪贴板

    /**
     * 尽力读原始剪贴板文本。Android 10+ 官方没有 shell 读剪贴板的接口，
     * 这里按「cmd clipboard get → service call clipboard」顺序碰运气：
     * 拿到什么原样返回（service call 返回的是 Parcel dump，需要调用方自己再解析），全失败返回 ""。
     */
    fun readClipboardRaw(): String {
        val tries = listOf(
            "cmd clipboard get",
            "service call clipboard 1",
            "service call clipboard 2"
        )
        for (c in tries) {
            val r = shell(c, 4000)
            val t = r.out.trim()
            if (t.isEmpty()) continue
            val low = t.lowercase(Locale.US)
            if (low.contains("unknown") || low.contains("no shell command") ||
                low.contains("exception") || low.contains("denied") ||
                low.contains("error:") || t == "null"
            ) continue
            // service call 的 Parcel dump 里，空剪贴板写成 "No items"（字符串列里是 N.o. .i.t.e.m.s）
            if (t.filter { it.isLetter() }.lowercase(Locale.US).contains("noitems")) continue
            return t
        }
        return ""
    }

    // ------------------------------------------------------------------ 小工具

    private fun versionName(): String = try {
        app.packageManager.getPackageInfo(pkg, 0).versionName ?: "?"
    } catch (_: Throwable) {
        "?"
    }

    @Suppress("DEPRECATION")
    private fun versionCode(): Long = try {
        val pi = app.packageManager.getPackageInfo(pkg, 0)
        pi.versionCode.toLong()
    } catch (_: Throwable) {
        -1L
    }
}
