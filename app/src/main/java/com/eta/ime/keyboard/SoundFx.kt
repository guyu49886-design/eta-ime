package com.eta.ime.keyboard

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.eta.ime.R
import com.eta.ime.data.Prefs

/**
 * 按键音。素材是本机合成的三个极短 WAV（约 6 / 15 / 19ms），
 * 参数按微信输入法实测口径：峰值 -5dBFS、低频为主、不刺耳；
 * 音色不另塞素材，靠 SoundPool 的播放速率微调，包体只多了 3.6KB。
 */
class SoundFx(ctx: Context) {

    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(6)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val click = pool.load(ctx, R.raw.eta_click, 1)
    private val del = pool.load(ctx, R.raw.eta_delete, 1)
    private val action = pool.load(ctx, R.raw.eta_action, 1)

    fun play(prefs: Prefs, kind: Int) {
        val vol = (prefs.soundVolume / 100f).coerceIn(0f, 1f)
        if (vol <= 0f) return
        play(kind, vol, rateOf(prefs.soundTimbre))
    }

    /** 设置页试听：不读 Prefs，直接给一组参数 */
    fun preview(kind: Int, volume: Float, timbre: String) {
        play(kind, volume.coerceIn(0f, 1f), rateOf(timbre))
    }

    private fun play(kind: Int, vol: Float, rate: Float) {
        val id = when (kind) {
            DELETE -> del
            ACTION -> action
            else -> click
        }
        if (id == 0) return
        pool.play(id, vol, vol, 1, 0, rate)
    }

    private fun rateOf(timbre: String): Float = when (timbre) {
        "crisp" -> 1.18f
        "soft" -> 0.86f
        else -> 1.0f
    }

    fun release() {
        pool.release()
    }

    companion object {
        const val CLICK = 0
        const val DELETE = 1
        const val ACTION = 2
    }
}
