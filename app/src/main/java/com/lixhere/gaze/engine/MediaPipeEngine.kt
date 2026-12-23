package com.lixhere.gaze.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import com.lixhere.gaze.core.HeadFeature
import kotlin.math.abs

/**
 * MediaPipeEngine —— 基于 MediaPipe FaceLandmarker 的关键点提取。
 *
 * 输入 478 个归一化关键点（x, y ∈ [0,1]），输出简化为「两眼 + 头部特征」。
 *
 * 关键点索引（已反编译确认）：
 *   A 眼（画面左侧）：33 外眼角、133 内眼角、159 上眼睑、145 下眼睑
 *   B 眼（画面右侧）：263 外眼角、362 内眼角、386 上眼睑、374 下眼睑
 *   虹膜：468-472 为 A 眼（5 点取均值），473-477 为 B 眼
 *   头部水平：NOSE_TIP(1) 相对两外眼角中点的偏移
 *
 * 稳健性处理：
 *   - 连续 15 帧检测不到人脸 -> 切换旋转策略（自动转正 / 不旋转）
 *   - 关键点 < 387 视为不足（该模型需要至少 387 点才有眼睑）
 *   - < 478 则没有虹膜，hasIris=false
 */
class MediaPipeEngine private constructor(
    context: Context,
    private val useGpu: Boolean
) : GazeEngine {

    private val appContext = context.applicationContext

    private var landmarker: FaceLandmarker? = null
    private var hasIris = false
    private var uprightW = 0
    private var uprightH = 0
    private var noFaceStreak = 0
    private var rotStrategy = 0
    private var currentGpu = useGpu
    private var pendingGpu: Boolean? = null

    private val rotateCache = HashMap<Int, Bitmap>()

    fun ensureInitialized() {
        if (landmarker != null) return
        try {
            val base = BaseOptions.builder()
                .setModelAssetPath(MODEL_ASSET)
                .setDelegate(if (currentGpu) Delegate.GPU else Delegate.CPU)
                .build()
            val opts = FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(base)
                .setRunningMode(RunningMode.VIDEO)
                .setNumFaces(1)
                .setOutputFaceBlendshapes(false)
                .setMinFaceDetectionConfidence(0.5f)
                .setMinFacePresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .build()
            landmarker = FaceLandmarker.createFromOptions(appContext, opts)
        } catch (e: Exception) {
            Log.w(TAG, "推理器初始化失败", e)
            landmarker = null
        }
    }

    fun initialized(): Boolean = landmarker != null

    fun requestDelegate(gpu: Boolean) {
        pendingGpu = gpu
    }

    private fun applyPending() {
        val g = pendingGpu ?: return
        pendingGpu = null
        if (g == currentGpu) return
        currentGpu = g
        close()
        ensureInitialized()
    }

    override fun getName(): String = if (currentGpu) "MediaPipe-GPU" else "MediaPipe-CPU"

    override fun getHasIris(): Boolean = hasIris

    override fun uprightFrameSize(): Pair<Int, Int> = uprightW to uprightH

    override fun close() {
        try {
            landmarker?.close()
        } catch (_: Exception) {
        }
        landmarker = null
        rotateCache.clear()
    }

    override fun process(
        bitmap: Bitmap,
        timestampMs: Long,
        feature: FloatArray,
        draw: FloatArray,
        rotationDeg: Int
    ): EngineResult {
        applyPending()
        val lm = landmarker ?: return EngineResult.miss("推理器未就绪")

        val rot = if (rotStrategy == 0) rotationDeg else 0
        val upright = if (rot != 0) rotateBitmap(bitmap, rot) else bitmap
        uprightW = upright.width
        uprightH = upright.height

        val mpImage = BitmapImageBuilder(upright).build() as MPImage
        val result: FaceLandmarkerResult = try {
            lm.detectForVideo(mpImage, timestampMs)
        } catch (e: Exception) {
            Log.w(TAG, "推理失败", e)
            return EngineResult.miss("推理异常")
        }

        val faces = result.faceLandmarks()
        if (faces.isEmpty()) {
            // 连续无人脸：切换旋转策略重试
            noFaceStreak++
            if (noFaceStreak >= AUTO_SWITCH_FRAMES) {
                noFaceStreak = 0
                rotStrategy = 1 - rotStrategy
                Log.i(TAG, "连续 $AUTO_SWITCH_FRAMES 帧无人脸 → 旋转策略切换为 $rotStrategy（0=按CameraX角度转正, 1=不旋转）")
            }
            return EngineResult.miss("未检测到人脸")
        }
        noFaceStreak = 0

        val p = faces[0]
        if (p.size < 387) return EngineResult.miss("关键点不足(${p.size})")
        hasIris = p.size >= 478

        // A 眼：外 33、内 133、上 159、下 145
        val aOuter = p[33].x()
        val aInner = p[133].x()
        val aOpen = abs(p[145].y() - p[159].y())

        // B 眼：外 263、内 362、上 386、下 374
        val bOuter = p[263].x()
        val bInner = p[362].x()
        val bOpen = abs(p[374].y() - p[386].y())

        var aIrisX: Float
        var aIrisY: Float
        var bIrisX: Float
        var bIrisY: Float

        if (hasIris) {
            // 虹膜：468-472（A 眼 5 点均值）、473-477（B 眼）
            var ax = 0f; var ay = 0f
            for (i in 468 until 473) { ax += p[i].x(); ay += p[i].y() }
            aIrisX = ax / 5f; aIrisY = ay / 5f

            var bx = 0f; var by = 0f
            for (i in 473 until 478) { bx += p[i].x(); by += p[i].y() }
            bIrisX = bx / 5f; bIrisY = by / 5f
        } else {
            // 无虹膜：退化为眼睑中点
            aIrisX = (aOuter + aInner) * 0.5f
            bIrisX = (bOuter + bInner) * 0.5f
            aIrisY = (p[159].y() + p[145].y()) * 0.5f
            bIrisY = (p[386].y() + p[374].y()) * 0.5f
        }

        // 统一为「左」在左（按外眼角 x 比较）
        val swap = aIrisX > bIrisX
        if (swap) {
            val t = aIrisX; aIrisX = bIrisX; bIrisX = t
            val t2 = aIrisY; aIrisY = bIrisY; bIrisY = t2
        }

        val headNx = HeadFeature.nx(p[1].x(), aOuter, bOuter)

        // 写入特征数组
        feature[0] = aOuter
        feature[1] = aInner
        feature[2] = aOpen
        feature[3] = aIrisX
        feature[4] = bOuter
        feature[5] = bInner
        feature[6] = bOpen
        feature[7] = bIrisX
        feature[8] = headNx

        // 绘制用
        writeRect(draw, 0, aOuter, p[159].y(), aInner, p[145].y())
        writeRect(draw, 4, bOuter, p[386].y(), bInner, p[374].y())
        draw[8] = aIrisX; draw[9] = aIrisY
        draw[10] = bIrisX; draw[11] = bIrisY

        return EngineResult(true, "OK")
    }

    private fun writeRect(arr: FloatArray, off: Int, x0: Float, y0: Float, x1: Float, y1: Float) {
        if (off + 3 >= arr.size) return
        arr[off] = minOf(x0, x1)
        arr[off + 1] = minOf(y0, y1)
        arr[off + 2] = maxOf(x0, x1)
        arr[off + 3] = maxOf(y0, y1)
    }

    private fun rotateBitmap(src: Bitmap, deg: Int): Bitmap {
        rotateCache[deg]?.recycle()
        val m = Matrix().apply { postRotate(deg.toFloat()) }
        val r = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        rotateCache[deg] = r
        return r
    }

    companion object {
        private const val TAG = "MediaPipeEngine"
        private const val MODEL_ASSET = "face_landmarker.task"
        private const val AUTO_SWITCH_FRAMES = 15

        fun createDeferred(context: Context, useGpu: Boolean): MediaPipeEngine =
            MediaPipeEngine(context, useGpu)
    }
}
