package com.lixhere.gaze.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * GazeBarView —— 屏幕底部的「角度水平条」。
 *
 * 一条 -30° ~ +30° 的刻度条：
 *   - 中间 0° 为「正视」
 *   - 绿色区间 = 容差范围（±tolerance）
 *   - 指针 = 当前 yaw
 *   - 指针超出绿色区间 = 判定偏离（变红）
 *
 * 支持拖动指针来调容差（拖动范围手柄）。
 */
class GazeBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    /** 当前偏航角（度）。 */
    var yaw: Float = 0f
        set(v) { field = v; invalidate() }

    /** 容差（度）。 */
    var tolerance: Float = 8f
        set(v) { field = v; invalidate() }

    /** 本帧是否有效。 */
    var valid: Boolean = false
        set(v) { field = v; invalidate() }

    /** 震动是否开启（影响颜色）。 */
    var vibeEnabled: Boolean = true
        set(v) { field = v; invalidate() }

    /** 当前震动频率（Hz），用于文字显示。 */
    var hz: Float = 0f
        set(v) { field = v; invalidate() }

    /** 容差被拖动时的回调。 */
    interface OnToleranceListener {
        fun onToleranceChanged(deg: Float)
    }

    var listener: OnToleranceListener? = null

    private var density = resources.displayMetrics.density

    private val pTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(32, 40, 46); style = Paint.Style.FILL
    }
    private val pSafe = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(84, 150, 60); style = Paint.Style.FILL
    }
    private val pSafeEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(61, 220, 151); style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val pPointer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 192, 72); style = Paint.Style.FILL
    }
    private val pPointerSafe = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(130, 150, 90); style = Paint.Style.FILL
    }
    private val pHandle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(130, 150, 90); style = Paint.Style.FILL
    }
    private val pHandleHot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(139, 152, 122); style = Paint.Style.FILL
    }
    private val pLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(139, 152, 122); textSize = 10f * density
        typeface = android.graphics.Typeface.create("sans-serif", 0)
    }
    private val pVal = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(139, 152, 122); textSize = 13f * density
        typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
    }

    private val rect = RectF()
    private val path = Path()
    private var dragTarget = 0   // 0=无, 1=左容差, 2=右容差

    private fun dp(v: Float) = v * density
    private fun angleToX(deg: Float): Float {
        val n = (deg / 30f).coerceIn(-1f, 1f)   // SCALE_DEG = 30
        return width / 2f + width / 2f * n
    }
    private fun xToAngle(x: Float): Float {
        val n = (x - width / 2f) / (width / 2f)
        return n * 30f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val pad = dp(6f)
        val trackTop = dp(18f)
        val trackH = dp(22f)

        rect.set(pad, trackTop, w - pad, trackTop + trackH)
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, pTrack)

        // 容差区间
        val lx = angleToX(-tolerance).coerceAtLeast(pad)
        val rx = angleToX(tolerance).coerceAtMost(w - pad)
        rect.set(lx, trackTop, rx, trackTop + trackH)
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, pSafe)
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, pSafeEdge)

        // 中心线
        val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(105, 115, 90); strokeWidth = 1.5f * dp(1f)
        }
        canvas.drawLine(w / 2f, trackTop - dp(2f), w / 2f, trackTop + trackH + dp(2f), centerPaint)

        // 指针
        if (valid) {
            val px = angleToX(yaw).coerceIn(pad, w - pad)
            val inside = abs(yaw) <= tolerance
            canvas.drawCircle(px, trackTop + trackH / 2f, dp(4f),
                if (inside) pPointerSafe else pPointer)
            pVal.textAlign = Paint.Align.CENTER
            canvas.drawText("%.1f°".format(yaw), px.coerceIn(dp(30f), w - dp(30f)),
                trackTop - dp(4f), pVal)
        } else {
            pLabel.textAlign = Paint.Align.CENTER
            canvas.drawText("无读数", w / 2f, trackTop - dp(4f), pLabel)
        }

        // 容差手柄
        drawHandle(canvas, lx, trackTop, trackH, dragTarget == 1)
        drawHandle(canvas, rx, trackTop, trackH, dragTarget == 2)

        // 频率文字
        if (hz > 0f) {
            pLabel.textAlign = Paint.Align.RIGHT
            canvas.drawText("震动 %.0f Hz".format(hz), w - pad, height - dp(2f), pLabel)
        }
    }

    private fun drawHandle(canvas: Canvas, x: Float, top: Float, h: Float, hot: Boolean) {
        val p = if (hot) pHandleHot else pHandle
        canvas.drawCircle(x, top + h / 2f, dp(5f), p)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val lx = angleToX(-tolerance)
                val rx = angleToX(tolerance)
                val hit = dp(18f)
                dragTarget = when {
                    abs(event.x - lx) < hit -> 1
                    abs(event.x - rx) < hit -> 2
                    else -> 0
                }
                if (dragTarget != 0) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragTarget != 0) {
                    val deg = abs(xToAngle(event.x)).coerceIn(3f, 20f)
                    tolerance = deg
                    listener?.onToleranceChanged(deg)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragTarget = 0
                invalidate()
            }
        }
        return super.onTouchEvent(event)
    }

    companion object {
        private const val SCALE_DEG = 30f
    }
}
