package com.lixhere.gaze.core

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt

/**
 * GazeCore —— 眼神方向估计的核心算法（纯计算，无 Android 依赖）。
 *
 * 设计目标：只回答一个问题 —— 「眼睛相对镜头偏了多少度」。
 * 不做 3D 重建、不做瞳孔分割，只用一个稳定可测的几何量：
 *
 *   对每只眼，取「虹膜中心」相对「该眼内外眼角中点」的偏移，
 *   除以「该眼宽度」归一化，得到 s ∈ [-1, 1]（负=画面左侧，正=右侧）。
 *
 *   s = (irisX - (outerX + innerX)/2) / |outerX - innerX|
 *
 * 为什么用眼角做基准而不是瞳孔本身：
 *   - 眼角是骨性标志，头不动时位置稳定，可作「坐标系原点」
 *   - 眼宽随头部远近/视角变化，作分母可抵消尺度变化
 *   - 单眼即可解算，双眼结果取平均，坏一只不影响
 *
 * 之后依次做：
 *   1. 头补偿：sx += c1 * nx（nx 为鼻梁相对眼眶中点的水平偏移，见 HeadFeature）
 *   2. EMA 平滑：抑制逐帧抖动
 *   3. 角度映射：无标定时用 asin(s)（近似针孔模型），有标定时用分段线性插值
 *   4. 死区：|yaw| < deadZoneDeg 视为「正视」，不震动
 *
 * 所有参数默认值来自反编译产物 com.lixhere.gaze 3.9-video。
 */
class GazeCore {

    // ---------- 可调参数 ----------

    /** 原始归一化偏移到角度的放大系数。默认 2.5。 */
    var gainX: Float = 2.5f

    /** EMA 平滑系数，越小越平滑越迟钝。默认 0.35（对应界面「中」档）。 */
    var emaAlpha: Float = 0.35f

    /** 死区（度）。|yaw| 小于该值视为正视、不震动。默认 2.5°。 */
    var deadZoneDeg: Float = 2.5f

    /** 眼睛开合比例门限：开合像素 < minOpenRatio * 眼宽 时该眼丢弃。默认 0.12。 */
    var minOpenRatio: Float = 0.12f

    /** 单眼最小像素宽度，低于此值认为该眼不可用。默认 14px。 */
    var minEyePx: Float = 14f

    /** 眨眼保持时长（毫秒）。信号丢失但未超时，沿用上一帧结论。默认 250ms。 */
    var blinkHoldMs: Long = 250L

    /** 输出方向符号。+1 表示画面右侧为正角度，-1 表示翻转。默认 +1。 */
    var signOut: Int = 1

    // ---------- 只读状态（供 UI 读取） ----------

    /** 输出偏航角（度）。正视≈0，正=偏画面右侧，负=偏左侧。 */
    var yaw: Float = 0f
        private set

    /** 方向判定：1=偏右，-1=偏左，0=死区内。 */
    var side: Int = 0
        private set

    /** 纯眼球部分的角度（未叠加头补偿），用于诊断显示。 */
    var eyeDeg: Float = 0f
        private set

    /** 头部姿态贡献的角度，用于诊断显示。 */
    var headDeg: Float = 0f
        private set

    /** 本帧参与计算的眼睛数量（0/1/2）。 */
    var eyeUsed: Int = 0
        private set

    /** 本帧结果是否有效。 */
    var valid: Boolean = false
        private set

    /** 是否处于「眨眼保持」状态（沿用上一帧结果）。 */
    var holding: Boolean = false
        private set

    /** 最近一帧的原始归一化水平偏移（未加头补偿）。 */
    var rawSx: Float = 0f
        private set

    // ---------- 内部状态 ----------

    private var frameWidthPx: Float = 640f
    private var minEyeWidthNorm: Float = minEyePx / 640f

    private var ema: Float = 0f
    private var emaInit: Boolean = false

    private var hasHeld: Boolean = false
    private var heldYaw: Float = 0f
    private var lastTs: Long = 0L

    // ---------- 头补偿 ----------

    /** 头补偿开关。由 swayFinish() 成功后置 true。 */
    var headComp: Boolean = false
        private set

    /** 头补偿系数：sx 中与头偏相关的斜率取负。 */
    var c1: Float = 0f
        private set

    // ---------- 分段线性标定锚点 ----------

    private val anchF = FloatArray(6)   // 特征值（归一化 s）
    private val anchD = FloatArray(6)   // 对应角度（度）
    private var anchN = 0
    private var anchMono = false        // 锚点是否单调（可安全插值）

    // ---------- 摆头自检（最小二乘）累加器 ----------

    private var swOn = false
    private var swN = 0L
    private var swSx = 0.0
    private var swSxx = 0.0
    private var swNx = 0.0
    private var swNxx = 0.0
    private var swCross = 0.0
    private var swMin = Float.MAX_VALUE
    private var swMax = -Float.MAX_VALUE

    // ============================================================
    //  配置
    // ============================================================

    /** 设置画面尺寸，并重算归一化最小眼宽。 */
    fun setFrameSize(w: Int, h: Int) {
        frameWidthPx = maxOf(w, 1).toFloat()
        minEyeWidthNorm = minEyePx / minOf(frameWidthPx, maxOf(h, 1).toFloat())
    }

    /** 调整最小眼宽像素门限。 */
    fun configure(frameW: Int, minPx: Float = minEyePx) {
        minEyePx = minPx
        minEyeWidthNorm = minPx / maxOf(frameW.toFloat(), 1f)
    }

    /** 清空全部状态（回到刚启动的样子）。 */
    fun reset() {
        clearAnchors()
        c1 = 0f
        headComp = false
        signOut = 1
        swOn = false
        valid = false
        holding = false
        yaw = 0f
        side = 0
        eyeDeg = 0f
        headDeg = 0f
        eyeUsed = 0
        rawSx = 0f
        hasHeld = false
    }

    // ============================================================
    //  主入口
    // ============================================================

    /**
     * 处理一帧特征。
     *
     * @param input 长度为 9 的数组，布局固定：
     *   [0] 左眼外眼角 x   [1] 左眼内眼角 x   [2] 左眼开合像素   [3] 左眼虹膜中心 x
     *   [4] 右眼外眼角 x   [5] 右眼内眼角 x   [6] 右眼开合像素   [7] 右眼虹膜中心 x
     *   [8] 头部水平特征 nx（见 HeadFeature，无则 0）
     * @param ts 单调递增的时间戳（毫秒）
     * @return 本帧是否有效
     */
    fun update(input: FloatArray, ts: Long): Boolean {
        var acc = 0f
        var used = 0

        // 左眼
        run {
            val w = abs(input[0] - input[1])
            if (w >= minEyeWidthNorm && input[2] >= minOpenRatio * w) {
                val mid = (input[0] + input[1]) * 0.5f
                acc += -(input[3] - mid) / w
                used++
            }
        }
        // 右眼
        run {
            val w = abs(input[4] - input[5])
            if (w >= minEyeWidthNorm && input[6] >= minOpenRatio * w) {
                val mid = (input[4] + input[5]) * 0.5f
                acc += -(input[7] - mid) / w
                used++
            }
        }

        eyeUsed = used
        if (used == 0) return holdOrInvalid(ts)

        // 双眼平均后放大
        val sx = acc / used * gainX
        rawSx = sx

        // 摆头自检期间累计样本
        if (swOn) accumulate(sx, input[8])

        // 头补偿：减去与头偏相关的分量
        val headTerm = if (headComp) c1 * input[8] else 0f
        val corrected = sx + headTerm

        // 限幅 -> EMA 平滑
        val clamped = clamp(corrected, -0.95f, 0.95f)
        ema = if (emaInit) emaAlpha * clamped + (1f - emaAlpha) * ema else clamped
        emaInit = true

        // 角度映射：有标定用分段线性，无标定用 asin（针孔近似）
        val deg = if (anchorsOk()) piecewise(ema)
                  else asin(clamp(ema, -0.95f, 0.95f).toDouble()).toFloat() * RAD2DEG

        yaw = signOut * deg
        side = when {
            yaw > deadZoneDeg -> 1
            yaw < -deadZoneDeg -> -1
            else -> 0
        }

        // 诊断量：纯眼球角 & 头部贡献角
        eyeDeg = asin(clamp(sx, -0.95f, 0.95f).toDouble()).toFloat() * RAD2DEG
        headDeg = if (headComp)
            asin(clamp(c1 * input[8], -0.95f, 0.95f).toDouble()).toFloat() * RAD2DEG
        else 0f

        heldYaw = yaw
        lastTs = ts
        hasHeld = true
        valid = true
        holding = false
        return true
    }

    /** 人脸丢失时的回调入口。 */
    fun onFaceLost(ts: Long): Boolean = holdOrInvalid(ts)

    // ============================================================
    //  丢失保持
    // ============================================================

    /**
     * 信号丢失时的处理：
     * 若距上次有效帧未超过 blinkHoldMs，沿用上次角度（眨眼不误报），
     * 否则判为无效并清空。
     */
    private fun holdOrInvalid(ts: Long): Boolean {
        eyeUsed = 0
        if (hasHeld && ts - lastTs <= blinkHoldMs) {
            yaw = heldYaw
            side = when {
                yaw > deadZoneDeg -> 1
                yaw < -deadZoneDeg -> -1
                else -> 0
            }
            valid = true
            holding = true
            return true
        }
        yaw = 0f
        side = 0
        eyeDeg = 0f
        headDeg = 0f
        valid = false
        holding = false
        emaInit = false
        hasHeld = false
        return false
    }

    // ============================================================
    //  分段线性标定
    // ============================================================

    /**
     * 添加一个标定锚点：特征值 f 对应角度 d（度）。
     * 保持锚点按 f 升序（新点若更小则顺延），并重算单调性与 EMA 状态。
     */
    fun setAnchor(f: Float, d: Float) {
        if (anchN >= anchF.size) return
        var i = anchN
        while (i > 0 && anchF[i - 1] > f) {
            anchF[i] = anchF[i - 1]
            anchD[i] = anchD[i - 1]
            i--
        }
        anchF[i] = f
        anchD[i] = d
        anchN++
        recomputeMono()
        emaInit = false
        hasHeld = false
    }

    /** 清空锚点。 */
    fun clearAnchors() {
        anchN = 0
        anchMono = false
        emaInit = false
        hasHeld = false
    }

    /** 锚点数量。 */
    fun anchorsCount(): Int = anchN

    /** 是否可安全插值：锚点数 ≥ 3 且单调。 */
    fun anchorsOk(): Boolean = anchN >= 3 && anchMono

    private fun recomputeMono() {
        anchMono = false
        if (anchN < 2) return
        var inc = true
        var dec = true
        for (i in 0 until anchN - 1) {
            val diff = anchD[i + 1] - anchD[i]
            if (diff <= 1e-6f) inc = false
            if (diff >= -1e-6f) dec = false
        }
        anchMono = inc || dec
    }

    /** 分段线性插值：f 映射到角度。锚点 < 1 时返回 0。 */
    private fun piecewise(f: Float): Float {
        if (anchN == 1) return anchD[0]
        if (f <= anchF[0]) return anchD[0]
        if (f >= anchF[anchN - 1]) return anchD[anchN - 1]
        var i = 0
        while (i < anchN - 1) {
            if (f <= anchF[i + 1]) {
                val span = anchF[i + 1] - anchF[i]
                if (span < 1e-6f) return anchD[i]
                val t = (f - anchF[i]) / span
                return anchD[i] + t * (anchD[i + 1] - anchD[i])
            }
            i++
        }
        return anchD[anchN - 1]
    }

    // ============================================================
    //  摆头自检（最小二乘估计头补偿系数）
    // ============================================================

    /** 开始自检：清空累加器。之后 3 秒内用户应「眼看镜头、头缓慢左右转」。 */
    fun swayStart() {
        swOn = true
        swN = 0L
        swSx = 0.0
        swSxx = 0.0
        swNx = 0.0
        swNxx = 0.0
        swCross = 0.0
        swMin = Float.MAX_VALUE
        swMax = -Float.MAX_VALUE
    }

    private fun accumulate(sx: Float, nx: Float) {
        swN++
        swSx += sx
        swSxx += sx * sx
        swNx += nx
        swNxx += nx * nx
        swCross += sx * nx
        if (nx < swMin) swMin = nx
        if (nx > swMax) swMax = nx
    }

    /**
     * 结束自检，用最小二乘拟合 sx = a + slope * nx，取 c1 = -slope 作为头补偿系数。
     *
     * 样本不足（<20 帧）或头摆动幅度太小（<0.05）时返回 0，表示本次无效。
     *
     * @return c1（0 表示无效）
     */
    fun swayFinish(): Float {
        swOn = false
        if (swN < 20) return 0f
        if (swMax - swMin < 0.05f) return 0f

        val n = swN.toDouble()
        val meanNx = swNx / n
        val meanSx = swSx / n
        val meanNxx = swNxx / n
        val varN = meanNxx - meanNx * meanNx
        if (varN < 1e-9) return 0f

        val meanCross = swCross / n
        val cov = meanCross - meanNx * meanSx
        val slope = cov / varN
        val c = clamp(-slope.toFloat(), -1f, 2f)

        val meanSxx = swSxx / n
        val varS = meanSxx - meanSx * meanSx
        sigmaBefore = sqrt(maxOf(varS, 0.0)) * RAD2DEG
        val after = varS + 2.0 * c * cov + c * c * varN
        sigmaAfter = sqrt(maxOf(after, 0.0)) * RAD2DEG

        c1 = c
        headComp = true
        clearAnchors()
        return c
    }

    /** 自检前（未补偿）的角度标准差，用于评估补偿效果。 */
    var sigmaBefore: Float = 0f
        private set

    /** 自检后（补偿后）的角度标准差。 */
    var sigmaAfter: Float = 0f
        private set

    private fun clamp(v: Float, lo: Float, hi: Float): Float =
        when {
            v < lo -> lo
            v > hi -> hi
            else -> v
        }

    companion object {
        private const val RAD2DEG = 57.29578f
    }
}
