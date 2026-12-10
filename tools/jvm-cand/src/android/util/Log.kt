package android.util

object Log {
    @JvmStatic
    fun i(tag: String, msg: String): Int {
        println("I/$tag: $msg")
        return 0
    }

    @JvmStatic
    fun w(tag: String, msg: String): Int = i(tag, msg)

    @JvmStatic
    fun e(tag: String, msg: String): Int = i(tag, msg)
}
