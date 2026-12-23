package com.lixhere.gaze.engine

import kotlin.math.abs

/**
 * 图像旋转后的坐标还原工具。
 *
 * 关键点是在「旋转后（直立）坐标系」上算出来的，
 * 但叠加层要画在「原始帧坐标系」上，需要逆变换回去。
 *
 * 支持 0/90/180/270 度旋转。
 */
object ImageRotation {

    /** 旋转后的尺寸：90/270 时宽高互换。 */
    fun rotatedSize(w: Int, h: Int, deg: Int): Pair<Int, Int> {
        val d = ((deg % 360) + 360) % 360
        return if (d % 180 == 0) w to h else h to w
    }

    /** 旋转造成的坐标偏移（画幅平移量）。 */
    fun offset(w: Int, h: Int, deg: Int): Pair<Float, Float> {
        val d = ((deg % 360) + 360) % 360
        return when (d) {
            90 -> 0f to h.toFloat()
            180 -> w.toFloat() to h.toFloat()
            270 -> w.toFloat() to 0f
            else -> 0f to 0f
        }
    }

    /**
     * 把「直立坐标系」的点 (x, y) 映射回「原始帧坐标系」。
     *
     * @param x,y 直立坐标（像素）
     * @param w,h 原始帧尺寸
     * @param deg 旋转角度（顺时针，与 CameraX rotationDegrees 一致）
     */
    fun mapPoint(x: Float, y: Float, w: Int, h: Int, deg: Int): Pair<Float, Float> {
        val d = ((deg % 360) + 360) % 360
        val (rx, ry) = when (d) {
            90 -> y to -x
            180 -> -x to -y
            270 -> -y to x
            else -> x to y
        }
        val (ox, oy) = offset(w, h, d)
        return (rx + ox) to (ry + oy)
    }
}
