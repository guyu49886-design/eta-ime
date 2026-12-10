package com.eta.ime.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.InputMethodManager
import com.eta.ime.root.RootTools

/**
 * 输入法状态查询。
 *
 * 注意：targetSdk 34 起直接读 `Settings.Secure.enabled_input_methods /
 * default_input_method` 会抛 SecurityException（这两个键只对 targetSdk ≤ 33 开放），
 * 所以「是否启用」走 InputMethodManager 的公开接口，
 * 「当前默认是谁」走一次 Root 查询并缓存（没有 Root 时保持上次的值/未知）。
 */
object ImeState {

    const val PKG = "com.eta.ime"
    const val ID = "com.eta.ime/.ImeService"

    private fun imm(ctx: Context): InputMethodManager? =
        ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager

    /** 是否已在系统里勾选启用 */
    fun enabled(ctx: Context): Boolean = try {
        imm(ctx)?.enabledInputMethodList?.any { it.packageName == PKG } == true
    } catch (_: Throwable) {
        false
    }

    /** 是否已安装到当前用户 */
    fun installed(ctx: Context): Boolean = try {
        imm(ctx)?.inputMethodList?.any { it.packageName == PKG } == true
    } catch (_: Throwable) {
        false
    }

    /** 已启用的输入法，形如 com.xxx/.YyyIme；InputMethodInfo.id 本身就是「包名/类名」，不要再拼包名 */
    fun allEnabled(ctx: Context): List<String> = try {
        imm(ctx)?.enabledInputMethodList?.map { it.id } ?: emptyList()
    } catch (_: Throwable) {
        emptyList()
    }

    @Volatile
    private var cachedDefault = ""

    /** 上次查到的默认输入法（可能为空） */
    fun rememberedDefault(): String = cachedDefault

    fun isDefault(): Boolean = cachedDefault.substringBefore("/").trim() == PKG

    /** 后台问一次 Root：当前默认输入法 id */
    fun refreshDefault(ctx: Context, done: (String) -> Unit) {
        val app = ctx.applicationContext
        Thread {
            val v = try {
                RootTools(app).getDefaultIme().trim()
            } catch (_: Throwable) {
                ""
            }
            // 只有拿到形如 com.xxx/.YyyIme 才算有效，否则保留旧值
            val ok = v.contains("/") && v.contains(".") && !v.contains(" ")
            if (ok) cachedDefault = v
            Handler(Looper.getMainLooper()).post { done(cachedDefault) }
        }.start()
    }
}