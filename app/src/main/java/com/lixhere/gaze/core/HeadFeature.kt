package com.lixhere.gaze.core

/**
 * 头部偏航的归一化特征。
 *
 * 用「鼻子相对两眼外角中点的水平偏移」占「两眼间距」的比例来近似头部转向：
 * 头往右转时，鼻子在画面里相对眼眶中点向右移动。
 *
 * 取值为 [-1, 1]，>0 表示头偏向画面右侧。
 * 两眼外角重合（间距 < eps，等价于正侧脸）时返回 0，避免除零。
 */
object HeadFeature {

    private const val EPS = 0.01f

    fun nx(noseX: Float, aOuterX: Float, bOuterX: Float): Float {
        val span = kotlin.math.abs(bOuterX - aOuterX)
        if (span < EPS) return 0f
        val mid = (aOuterX + bOuterX) * 0.5f
        return (noseX - mid) / span
    }
}
