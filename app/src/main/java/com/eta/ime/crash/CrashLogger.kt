package com.eta.ime.crash

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 本地崩溃落盘。不接任何第三方 SDK，也不自动上传：
 * 用户可在「设置 → 诊断」里查看/导出，愿意的话自己贴到 GitHub Issue。
 */
object CrashLogger {

    private const val MAX_FILES = 20

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val def = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { write(app, t, e) }
            def?.uncaughtException(t, e)
        }
    }

    private fun dir(ctx: Context) = File(ctx.filesDir, "crash").apply { mkdirs() }

    fun write(ctx: Context, t: Thread, e: Throwable) {
        val sw = StringWriter()
        PrintWriter(sw).use { e.printStackTrace(it) }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val body = buildString {
            appendLine("time=$stamp")
            appendLine("thread=${t.name}")
            appendLine("device=${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("android=${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("app=${ctx.packageName} ${versionName(ctx)} (${versionCode(ctx)})")
            appendLine("----")
            appendLine(sw.toString())
        }
        File(dir(ctx), "crash-$stamp.txt").writeText(body)
        dir(ctx).listFiles()?.sortedBy { it.lastModified() }?.dropLast(MAX_FILES)?.forEach { it.delete() }
    }

    /** 非致命异常也落一份，排障时能对上「哪个动作坏了」 */
    fun log(ctx: Context, where: String, e: Throwable) {
        runCatching { write(ctx, Thread.currentThread(), RuntimeException("[$where] ${e.message}", e)) }
    }

    fun list(ctx: Context): List<File> =
        dir(ctx).listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun versionName(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")

    fun versionCode(ctx: Context): Long = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode
        else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }.getOrDefault(0L)
}
