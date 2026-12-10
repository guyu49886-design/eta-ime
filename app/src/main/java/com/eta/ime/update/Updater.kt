package com.eta.ime.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.eta.ime.crash.CrashLogger
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 更新：只做「静默检查」，绝不静默安装。
 * 检查到新版本后只在设置页/通知里提示，用户点「下载并安装」才下载，再由系统安装器确认。
 */
object Updater {

    /** 发布仓库，格式 owner/repo。发版前改成你自己的仓库；
     *  也可以在 config.json 里写 "update_repo": "你/eta-ime" 覆盖，不用重新编译。 */
    const val REPO = "guyu49886-design/eta-ime"

    data class Release(
        val tag: String,
        val notes: String,
        val apkUrl: String,
        val pageUrl: String,
    )

    fun check(repoOverride: String = ""): Release? {
        val repo = repoOverride.trim().ifBlank { REPO }
        val url = URL("https://api.github.com/repos/$repo/releases/latest")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 12000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "EtaIme-Updater")
        return try {
            if (conn.responseCode != 200) return null
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name")
            val assets = json.optJSONArray("assets")
            var apk = ""
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) {
                        apk = a.optString("browser_download_url")
                        break
                    }
                }
            }
            if (tag.isBlank() || apk.isBlank()) null
            else Release(tag, json.optString("body"), apk, json.optString("html_url"))
        } finally {
            conn.disconnect()
        }
    }

    fun isNewer(current: String, remote: String): Boolean {
        fun norm(s: String) = s.trim().removePrefix("v").split(".", "-")
            .mapNotNull { it.takeWhile { c -> c.isDigit() }.toIntOrNull() }
        val a = norm(current)
        val b = norm(remote)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (y > x) return true
            if (y < x) return false
        }
        return false
    }

    fun download(ctx: Context, url: String): File {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 60000
        conn.setRequestProperty("User-Agent", "EtaIme-Updater")
        val out = File(ctx.cacheDir, "eta-ime-update.apk")
        conn.inputStream.use { ins -> out.outputStream().use { ins.copyTo(it, 64 * 1024) } }
        conn.disconnect()
        if (out.length() < 100_000) throw IllegalStateException("下载的文件不对劲（${out.length()} 字节）")
        return out
    }

    fun canInstall(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 26) ctx.packageManager.canRequestPackageInstalls() else true

    fun openInstallPermission(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                .setData(Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        }
    }

    fun install(ctx: Context, apk: File) {
        val uri = Uri.parse("content://${ctx.packageName}.apk/${apk.name}")
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(i)
    }

    fun currentVersion(ctx: Context): String = CrashLogger.versionName(ctx)
}
