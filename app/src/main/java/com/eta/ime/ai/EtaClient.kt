package com.eta.ime.ai

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.eta.ime.data.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * 与 Eta 的连接层。三条腿：
 *  1) 读 Eta 的 Room 数据库（model_providers / provider_models），复用同一 provider + key + 模型
 *  2) 侧载 config.json（/sdcard/Android/data/<pkg>/files/config.json），免手输
 *  3) 用上面拿到的配置直接打 OpenAI 兼容的 /v1/chat/completions
 */
object EtaClient {

    const val ETA_PKG = "io.github.mangi.eta.coexist"
    private const val ETA_DB = "/data/data/$ETA_PKG/databases/eta.db"
    private const val ETA_MEMORY = "/data/data/$ETA_PKG/files/memory/MEMORY.md"

    private val SU_PATHS = listOf(
        "su", "/system/bin/su", "/data/adb/ksu/bin/su", "/debug_ramdisk/su", "/sbin/su"
    )

    class Provider(
        val id: String,
        val type: String,
        val name: String,
        val baseUrl: String,
        val apiKey: String,
        val models: List<String>,
    )

    // ---------------- 读 Eta 配置 ----------------

    private fun suExec(cmd: String): Process {
        var last: Exception? = null
        for (s in SU_PATHS) {
            try {
                return ProcessBuilder(s, "-c", cmd).redirectErrorStream(true).start()
            } catch (e: Exception) {
                last = e
            }
        }
        throw IllegalStateException("没有可用的 su：${last?.message ?: ""}")
    }

    fun importFromEta(ctx: Context): List<Provider> {
        val dst = File(ctx.filesDir, "eta_snapshot.db")
        val p = suExec("cat $ETA_DB")
        p.inputStream.use { ins ->
            FileOutputStream(dst).use { out -> ins.copyTo(out, 64 * 1024) }
        }
        val code = p.waitFor()
        if (code != 0 || dst.length() < 4096) {
            throw IllegalStateException("读取 Eta 数据库失败（root 未授权？）code=$code size=${dst.length()}")
        }
        return readProviders(dst)
    }

    private fun readProviders(dbFile: File): List<Provider> {
        val out = ArrayList<Provider>()
        val db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        db.use {
            db.rawQuery(
                "select id,type,name,base_url,api_key from model_providers " +
                        "where is_enabled=1 and api_key!='' order by sort_order", null
            ).use { cur ->
                while (cur.moveToNext()) {
                    val id = cur.getString(0)
                    val models = ArrayList<String>()
                    db.rawQuery(
                        "select model_id from provider_models where provider_id=? and is_enabled=1 order by sort_order",
                        arrayOf(id)
                    ).use { m ->
                        while (m.moveToNext()) models.add(m.getString(0))
                    }
                    out.add(
                        Provider(
                            id, cur.getString(1), cur.getString(2),
                            cur.getString(3), cur.getString(4), models
                        )
                    )
                }
            }
        }
        return out
    }

    fun importMemory(ctx: Context): Boolean {
        return try {
            val p = suExec("cat $ETA_MEMORY")
            val buf = ByteArrayOutputStream()
            p.inputStream.use { it.copyTo(buf, 16 * 1024) }
            if (p.waitFor() != 0 || buf.size() < 10) return false
            File(ctx.filesDir, "eta_memory.md").writeBytes(buf.toByteArray())
            true
        } catch (_: Exception) {
            false
        }
    }

    /** 侧载配置：/sdcard/Android/data/<pkg>/files/config.json */
    fun loadSidecar(ctx: Context, prefs: Prefs): Boolean {
        return try {
            val f = File(ctx.getExternalFilesDir(null), "config.json")
            if (!f.exists()) return false
            val o = JSONObject(f.readText())
            if (o.has("base_url")) prefs.baseUrl = o.optString("base_url")
            if (o.has("api_key")) prefs.apiKey = o.optString("api_key")
            if (o.has("model")) prefs.model = o.optString("model")
            if (o.has("provider_name")) prefs.providerName = o.optString("provider_name")
            if (o.has("update_repo")) prefs.updateRepo = o.optString("update_repo")
            true
        } catch (_: Exception) {
            false
        }
    }

    // ---------------- 调用模型 ----------------

    private fun endpoint(base: String): String {
        var b = base.trim()
        if (b.endsWith("/chat/completions")) return b
        while (b.endsWith("/")) b = b.dropLast(1)
        if (!b.endsWith("/v1")) b += "/v1"
        return "$b/chat/completions"
    }

    fun chat(prefs: Prefs, system: String, user: String, timeoutMs: Int = 45_000): String {
        if (!prefs.configured) throw IllegalStateException("还没配置模型")
        val url = endpoint(prefs.baseUrl)
        val body = JSONObject().apply {
            put("model", prefs.model)
            put("stream", false)
            put("temperature", 0.6)
            put(
                "messages", JSONArray().apply {
                    if (system.isNotBlank()) put(JSONObject().put("role", "system").put("content", system))
                    put(JSONObject().put("role", "user").put("content", user))
                }
            )
        }
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 12_000
        conn.readTimeout = timeoutMs
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        conn.setRequestProperty("Authorization", "Bearer ${prefs.apiKey}")
        conn.setRequestProperty("Accept", "application/json")
        conn.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }

        val code = conn.responseCode
        val resp = (if (code >= 400) conn.errorStream else conn.inputStream)?.bufferedReader()?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code >= 400) throw IllegalStateException("HTTP $code：${resp.take(240)}")

        val choices = JSONObject(resp).optJSONArray("choices")
            ?: throw IllegalStateException("响应没有 choices：${resp.take(200)}")
        if (choices.length() == 0) throw IllegalStateException("响应 choices 为空")
        val first = choices.getJSONObject(0)
        val content = first.optJSONObject("message")?.optString("content")
            ?: first.optString("text")
        if (content.isNullOrBlank()) throw IllegalStateException("模型返回空内容")
        return content.trim()
    }

    fun ping(prefs: Prefs): String = chat(prefs, "只输出 OK 两个字母。", "ping", 20_000)
}
