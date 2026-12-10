package android.content

import java.io.File
import java.io.InputStream

/** 测试桩：只实现引擎用到的 assets.open(name) 与 filesDir */
class Context(val base: File) {
    val assets: Assets = Assets(base)
    val filesDir: File = base
}

class Assets(private val base: File) {
    fun open(name: String): InputStream = base.resolve(name).inputStream()
}
