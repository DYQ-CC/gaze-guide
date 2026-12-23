package com.lixhere.gaze.vibe

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import kotlin.math.abs

/**
 * VibeController —— 把「偏离了多少度」翻译成「震得多急」。
 *
 * 核心思路：不是简单的「偏离就震、正视不震」，而是**连续调制**。
 *   - 偏离越大 -> 频率越高（4Hz → 28Hz）
 *   - 偏离越大 -> 振幅越强（60 → 255，需硬件支持 amplitude control）
 *
 * 这样用户不用看屏幕也能靠体感判断「还差多少」：
 * 震动越来越急，说明越来越接近目标；震动停了，就是正视了。
 *
 * 频率公式（反编译还原）：
 *   k    = clamp((|yaw| - tolerance) / 25, 0, 1)
 *   freq = 24 * k + 4           Hz
 *   amp  = 60 + 195 * k         (0~255)
 *
 * 波形构造：
 *   period = 1000 / freq        ms
 *   on     = period * 0.30      ms（振动占空比 30%）
 *   off    = period - on
 *   -> VibrationEffect.createWaveform(longArrayOf(on, off), repeat=0)
 *
 * 降频保护：频率变化小于 8% 时不重建波形，避免每帧都调 vibrate() 造成抖动。
 */
class VibeController(context: Context) {

    private val vibrator: Vibrator? = run {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE)
                        as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (e: Exception) {
            Log.w(TAG, "获取振动服务失败", e)
            null
        }
    }

    /** 硬件是否支持振幅控制（部分机型只能开关，不能调强弱）。 */
    val hasAmplitudeControl: Boolean = vibrator?.hasAmplitudeControl() ?: false

    /** 震动开关（用户可关）。 */
    var enabled: Boolean = true

    /** 容差（度）：|yaw| 小于它就不震。默认 8°，界面可在 3/5/8/12/16/20 档切换。 */
    var toleranceDeg: Float = 8f

    /** 是否正在震动。 */
    var isVibrating: Boolean = false
        private set

    /** 是否处于「偏离中」（最后一次 update 有输出）。 */
    var active: Boolean = false
        private set

    /** 最近一次使用的频率（Hz）。 */
    var lastFreq: Float = 0f
        private set

    /**
     * 每帧调用：根据当前偏航角驱动震动。
     *
     * @param yaw    当前偏航角（度），正=偏右，负=偏左
     * @param valid  本帧信号是否有效；无效或 NaN 时停止震动
     */
    fun update(yaw: Float, valid: Boolean) {
        if (!enabled || !valid || vibrator == null) {
            stop()
            return
        }
        if (yaw.isNaN() || yaw.isInfinite()) {
            stop()
            return
        }

        val excess = abs(yaw) - toleranceDeg
        if (excess <= 0f) {
            stop()
            return
        }

        // 归一化偏离程度：超出容差 25° 即满强度
        val k = (excess / 25f).coerceIn(0f, 1f)

        val freq = 24f * k + 4f
        val amp = (60 + 195f * k).toInt().coerceIn(if (hasAmplitudeControl) 0 else 1, 255)

        startOrUpdate(freq, amp)
        active = true
        lastFreq = freq
    }

    /** 停止震动。 */
    fun stop() {
        if (isVibrating) {
            try {
                vibrator?.cancel()
            } catch (_: Exception) {
            }
            isVibrating = false
        }
        active = false
    }

    /** 当前频率（Hz），未震动时为 0。 */
    fun currentHz(): Float = if (isVibrating) lastFreq else 0f

    private fun startOrUpdate(freq: Float, amp: Int) {
        val v = vibrator ?: return

        // 频率变化太小（<8%）不重建波形，避免高频调用
        if (isVibrating) {
            val delta = abs(freq - lastFreq) / maxOf(lastFreq, 0.001f)
            if (delta < 0.08f) return
        }

        // 周期与占空比
        val period = (1000f / freq).toLong().coerceIn(20L, 400L)
        val on = (period * 0.30f).toLong().coerceIn(8L, 200L)
        val off = maxOf(period - on, 8L)

        try {
            if (!v.hasVibrator()) return
            val effect = if (hasAmplitudeControl) {
                VibrationEffect.createWaveform(longArrayOf(on, off), intArrayOf(amp, 0), 0)
            } else {
                VibrationEffect.createWaveform(longArrayOf(on, off), 0)
            }
            v.vibrate(effect)
            isVibrating = true
        } catch (e: Exception) {
            Log.w(TAG, "震动失败", e)
            stop()
        }
    }

    /** 释放资源。 */
    fun release() {
        stop()
    }

    companion object {
        private const val TAG = "VibeController"
    }
}
