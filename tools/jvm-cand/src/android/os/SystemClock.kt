package android.os

object SystemClock {
    @JvmStatic
    fun uptimeMillis(): Long = System.nanoTime() / 1_000_000L
}
