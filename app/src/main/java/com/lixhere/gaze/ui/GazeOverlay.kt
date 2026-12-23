package com.lixhere.gaze.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import com.lixhere.gaze.android.GazeUiFrame
import kotlin.math.abs

/**
 * GazeOverlay —— 盖在相机预览上的绘制层。
 *
 * 画三样东西：
 *   1. 左右眼外接框（绿）
 *   2. 虹膜中心点（橙）
 *   3. 顶部 HUD 文本（偏航角、方向、诊断信息）
 *
 * 坐标是归一化 0~1（来自检测引擎），这里按 View 尺寸缩放。
 * mirrored=true 表示预览镜像（前置摄像头），需要水平翻转。
 */
class GazeOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    var frame: GazeUiFrame? = null
        set(v) { field = v; invalidate() }

    var hudLine2: String = ""
    var hudLine3: String = ""
    var hudLine4: String = ""

    /** 前置摄像头预览是镜像的，绘制时需水平翻转。 */
    var mirrored: Boolean = true

    var previewMatrix: Matrix? = null

    private val pBig = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.CYAN; textSize = 22f * resources.displayMetrics.density
        typeface = android.graphics.Typeface.create("sans-serif", 1)
    }
    private val pMid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 255, 0); textSize = 13f * resources.displayMetrics.density
    }
    private val pSmall = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.YELLOW; textSize = 11f * resources.displayMetrics.density
    }
    private val pEye = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GREEN; style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val pIris = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 140, 0); style = Paint.Style.FILL
    }
    private val pDot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.RED; style = Paint.Style.FILL
    }

    private val rectPts = FloatArray(8)
    private val irisPt = FloatArray(2)
    private val eyePath = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val f = frame ?: return
        val w = width.toFloat()
        val h = height.toFloat()

        // 状态颜色
        val okColor = Color.rgb(84, 220, 160)
        val warnColor = Color.rgb(255, 176, 60)
        val errColor = Color.rgb(255, 92, 92)

        val txt: String
        val color: Int
        when {
            !f.hasFace -> { txt = "NO FACE"; color = errColor }
            !f.valid -> { txt = "GAZE: --"; color = warnColor }
            f.yaw > 0.05f -> { txt = "GAZE: R %.1f°".format(abs(f.yaw)); color = errColor }
            f.yaw < -0.05f -> { txt = "GAZE: L %.1f°".format(abs(f.yaw)); color = errColor }
            else -> { txt = "GAZE: 正视"; color = okColor }
        }

        // 顶部 HUD
        pBig.color = color
        canvas.drawText(txt, 14f, 30f * resources.displayMetrics.density, pBig)
        canvas.drawText(hudLine2, 14f, 48f * resources.displayMetrics.density, pMid)
        canvas.drawText(hudLine3, 14f, 64f * resources.displayMetrics.density, pSmall)
        canvas.drawText(hudLine4, 14f, 78f * resources.displayMetrics.density, pSmall)

        // 眼部框 + 虹膜
        if (f.hasFace) {
            f.aRect?.let { drawEye(canvas, it, w, h) }
            f.bRect?.let { drawEye(canvas, it, w, h) }
            f.aIris?.let { drawIris(canvas, it, w, h) }
            f.bIris?.let { drawIris(canvas, it, w, h) }
        }
    }

    private fun mapX(x: Float, w: Float): Float =
        (if (mirrored) 1f - x else x) * w

    private fun drawEye(canvas: Canvas, r: FloatArray, w: Float, h: Float) {
        val x0 = mapX(r[0], w); val x1 = mapX(r[2], w)
        val left = minOf(x0, x1); val right = maxOf(x0, x1)
        val top = r[1] * h; val bottom = r[3] * h
        eyePath.reset()
        eyePath.moveTo(left, top)
        eyePath.lineTo(right, top)
        eyePath.lineTo(right, bottom)
        eyePath.lineTo(left, bottom)
        eyePath.close()
        canvas.drawPath(eyePath, pEye)
    }

    private fun drawIris(canvas: Canvas, pt: FloatArray, w: Float, h: Float) {
        val cx = mapX(pt[0], w); val cy = pt[1] * h
        canvas.drawCircle(cx, cy, 6f, pIris)
    }
}
