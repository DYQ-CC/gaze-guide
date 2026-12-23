package com.lixhere.gaze.android

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.lixhere.gaze.core.GazeCore
import com.lixhere.gaze.engine.EngineResult
import com.lixhere.gaze.engine.GazeEngine
import com.lixhere.gaze.engine.MediaPipeEngine

/**
 * GazeAnalyzer —— CameraX 的 ImageAnalysis.Analyzer 实现。
 *
 * 每帧：
 *   1. ImageProxy -> Bitmap
 *   2. 交给当前引擎提取关键点（feature 数组）
 *   3. GazeCore.update() 算角度
 *   4. 回调 onFrame 给 UI 线程
 *
 * 双引擎自动切换：
 *   - 默认 MediaPipe；连续 30 帧无人脸 → 尝试切到 ML Kit（若可用）
 *   - ML Kit 连续 60 帧成功 → 切回 MediaPipe（ML Kit 只在兜底时用）
 *   - ML Kit 不可用时维持 MediaPipe
 */
class GazeAnalyzer(
    private val appContext: Context,
    private val core: GazeCore,
    private val onFrame: (GazeUiFrame) -> Unit
) : ImageAnalysis.Analyzer, SensorEventListener {

    private val featureBuf = FloatArray(12)
    private val drawBuf = FloatArray(12)

    private var engine: GazeEngine? = null
    private var useMlKit = false
    private var requestGpu = true
    private var cameraUsable = true

    private var mpFailStreak = 0
    private var mlkOkStreak = 0

    private var nOk = 0
    private var nNoFace = 0
    private var nErr = 0
    private var lastMs = 0f
    private var status = ""

    private var lastFrameW = 0
    private var lastFrameH = 0
    private var deviceRotation = 0

    private val sensorMgr = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private var accelSensor: Sensor? = null
    private var lastLoggedRotation = -1

    init {
        accelSensor = sensorMgr?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        sensorMgr?.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_NORMAL)
        initEngineAsync()
    }

    /** 后台线程初始化引擎（MediaPipe 首次加载较慢，不能卡主线程）。 */
    private fun initEngineAsync() {
        Thread({
            try {
                val e = MediaPipeEngine.createDeferred(appContext, requestGpu)
                e.ensureInitialized()
                if (e.initialized()) {
                    engine = e
                    status = "初始化完成"
                } else {
                    status = "初始化失败"
                }
            } catch (ex: Exception) {
                status = "引擎初始化异常"
            }
        }, "gaze-engine-init").apply { isDaemon = true }.start()
    }

    fun currentEngineName(): String = engine?.getName() ?: "未就绪"

    fun isUsingMlKit(): Boolean = useMlKit

    fun requestGpu(gpu: Boolean) {
        requestGpu = gpu
        (engine as? MediaPipeEngine)?.requestDelegate(gpu)
    }

    /** 相机不可用时提前返回，避免空转。 */
    fun markCameraUnusable() {
        cameraUsable = false
    }

    override fun analyze(image: ImageProxy) {
        if (!cameraUsable) {
            image.close()
            return
        }
        val t0 = System.nanoTime()
        try {
            val bmp = image.toBitmap()
            val tsMs = image.imageInfo.timestamp / 1_000_000L
            val rot = image.imageInfo.rotationDegrees

            val e = engine
            if (e == null) {
                status = "引擎未就绪"
                image.close()
                return
            }

            val res = e.process(bmp, tsMs, featureBuf, drawBuf, rot)
            val (uw, uh) = e.uprightFrameSize()
            if (uw > 0 && uh > 0) {
                lastFrameW = uw
                lastFrameH = uh
            } else {
                lastFrameW = bmp.width
                lastFrameH = bmp.height
            }
            lastMs = (System.nanoTime() - t0) / 1_000_000f
            handle(res)
        } catch (ex: Exception) {
            nErr++
            status = "分析异常: ${ex.message}"
        } finally {
            try {
                image.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun handle(res: EngineResult) {
        if (!res.hasFace) {
            nNoFace++
            core.onFaceLost(SystemClock.uptimeMillis())
            status = res.status
            if (!useMlKit) {
                mpFailStreak++
                if (mpFailStreak >= 30) switchToMlKit()
            }
            onFrame(buildFrame(false))
            return
        }

        nOk++
        status = res.status
        mpFailStreak = 0

        if (useMlKit) {
            mlkOkStreak++
            if (mlkOkStreak >= 60) switchToMediaPipe(requestGpu)
        }

        core.update(featureBuf, SystemClock.uptimeMillis())
        onFrame(buildFrame(true))
    }

    private fun buildFrame(hasFace: Boolean): GazeUiFrame {
        val f = GazeUiFrame()
        f.hasFace = hasFace
        f.valid = core.valid
        f.holding = core.holding
        f.yaw = core.yaw
        f.eyeDeg = core.eyeDeg
        f.headDeg = core.headDeg
        f.eyeUsed = core.eyeUsed
        f.c1 = core.c1
        f.headComp = core.headComp
        f.engineName = engine?.getName() ?: "未就绪"
        f.diagOk = nOk
        f.diagNoFace = nNoFace
        f.diagErr = nErr
        f.diagMs = lastMs
        f.diagStatus = status
        f.hasIris = hasFace && (engine?.getHasIris() ?: false)
        f.deviceRotation = deviceRotation
        f.frameW = lastFrameW
        f.frameH = lastFrameH
        if (hasFace) {
            f.aRect = drawBuf.copyOfRange(0, 4)
            f.bRect = drawBuf.copyOfRange(4, 8)
            f.aIris = floatArrayOf(drawBuf[8], drawBuf[9])
            f.bIris = floatArrayOf(drawBuf[10], drawBuf[11])
        }
        return f
    }

    private fun switchToMediaPipe(gpu: Boolean) {
        val old = engine
        try {
            val e = MediaPipeEngine.createDeferred(appContext, gpu)
            e.ensureInitialized()
            if (e.initialized()) {
                engine = e
                useMlKit = false
                mpFailStreak = 0
                mlkOkStreak = 0
                try {
                    old?.close()
                } catch (_: Exception) {
                }
            } else {
                status = "切换后端失败"
            }
        } catch (ex: Exception) {
            status = "切换后端失败(${ex.message})"
        }
    }

    private fun switchToMlKit() {
        mpFailStreak = 0
        // 本构建未启用 ML Kit：仅记录状态
        status = "未启用ML Kit"
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return
        // 用重力方向估算设备旋转（0/90/180/270）
        val ax = event.values[0]
        val ay = event.values[1]
        val rot = when {
            ay < -6f -> 0
            ax > 6f -> 270
            ay > 6f -> 180
            ax < -6f -> 90
            else -> deviceRotation
        }
        if (rot != lastLoggedRotation) {
            lastLoggedRotation = rot
            deviceRotation = rot
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    fun close() {
        try {
            sensorMgr?.unregisterListener(this)
        } catch (_: Exception) {
        }
        try {
            engine?.close()
        } catch (_: Exception) {
        }
        engine = null
    }

    companion object {
        private const val TAG = "GazeAnalyzer"
    }
}
