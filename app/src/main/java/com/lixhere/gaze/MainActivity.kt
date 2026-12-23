package com.lixhere.gaze

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.lixhere.gaze.android.GazeAnalyzer
import com.lixhere.gaze.android.GazeUiFrame
import com.lixhere.gaze.core.GazeCore
import com.lixhere.gaze.ui.GazeBarView
import com.lixhere.gaze.ui.GazeOverlay
import com.lixhere.gaze.vibe.VibeController
import com.lixhere.gaze.video.VideoRecorder

/**
 * 主界面：相机预览 + 眼部叠加 + 角度条 + 诊断 HUD。
 *
 * 数据流：
 *   CameraX ImageAnalysis -> GazeAnalyzer.analyze()
 *     -> MediaPipeEngine 提特征 -> GazeCore 算角度
 *       -> GazeUiFrame -> MainActivity.renderFrame()（主线程）
 *         -> GazeOverlay 画框 / GazeBarView 画角度条 / VibeController 驱动震动
 */
class MainActivity : AppCompatActivity() {

    private lateinit var core: GazeCore
    private lateinit var vibe: VibeController
    private lateinit var analyzer: GazeAnalyzer
    private lateinit var recorder: VideoRecorder

    private lateinit var previewView: PreviewView
    private lateinit var overlay: GazeOverlay
    private lateinit var bar: GazeBarView

    private lateinit var tvState: TextView
    private lateinit var tvDir: TextView
    private lateinit var tvYaw: TextView
    private lateinit var tvVibe: TextView
    private lateinit var tvEngine: TextView
    private lateinit var tvDiag: TextView
    private lateinit var tvRecState: TextView
    private lateinit var btnVibe: TextView
    private lateinit var btnSmooth: TextView
    private lateinit var btnTol: TextView
    private lateinit var btnHead: TextView
    private lateinit var btnGpu: TextView
    private lateinit var btnSway: TextView
    private lateinit var btnRecord: ImageView? 

    private var latest: GazeUiFrame? = null
    private var morePanel: View? = null

    private var useGpu = true
    private var recordingAvailable = false

    // 平滑档位（emaAlpha）：高=0.55 / 中=0.40 / 低=0.28 / 很慢=0.18
    private val smoothSteps = floatArrayOf(0.55f, 0.40f, 0.28f, 0.18f)
    private val smoothNames = arrayOf("高", "中", "低", "很慢")
    private var smoothIdx = 1

    // 容差档位（度）
    private val tolSteps = floatArrayOf(3f, 5f, 8f, 12f, 16f, 20f)
    private var tolIdx = 2

    // 摆头自检
    private var swayRunning = false
    private var swayStartMs = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val hudTick = object : Runnable {
        override fun run() {
            if (swayRunning && System.currentTimeMillis() - swayStartMs >= SWAY_MS) {
                btnSway.performClick()
            }
            try {
                renderFrame()
            } catch (_: Exception) {
            }
            handler.postDelayed(this, HUD_INTERVAL_MS)
        }
    }

    private val permCam = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCamera() else toast("需要相机权限")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashReporter.install(this)
        setContentView(R.layout.activity_main)

        core = GazeCore()
        vibe = VibeController(this)
        recorder = VideoRecorder(this) { onVideoState(it) }

        bindViews()
        loadPrefs()
        applySmooth()
        applyTolerance()
        wireButtons()

        if (hasPermission(Manifest.permission.CAMERA)) startCamera()
        else permCam.launch(Manifest.permission.CAMERA)

        handler.post(hudTick)
    }

    // ============================================================
    //  视图绑定
    // ============================================================

    private fun bindViews() {
        previewView = findViewById(R.id.previewView)
        overlay = findViewById(R.id.overlay)
        bar = findViewById(R.id.gazeBar)

        tvState = findViewById(R.id.tvState)
        tvDir = findViewById(R.id.tvDir)
        tvYaw = findViewById(R.id.tvYaw)
        tvVibe = findViewById(R.id.tvVibe)
        tvEngine = findViewById(R.id.tvEngine)
        tvDiag = findViewById(R.id.tvDiag)
        tvRecState = findViewById(R.id.tvRecState)

        btnVibe = findViewById(R.id.btnVibe)
        btnSmooth = findViewById(R.id.btnSmooth)
        btnTol = findViewById(R.id.btnTol)
        btnHead = findViewById(R.id.btnHead)
        btnGpu = findViewById(R.id.btnGpu)
        btnSway = findViewById(R.id.btnSway)
        btnRecord = findViewById<View?>(R.id.btnRecord) as? ImageView
        morePanel = findViewById<View?>(R.id.morePanel)

        bar.listener = object : GazeBarView.OnToleranceListener {
            override fun onToleranceChanged(deg: Float) {
                vibe.toleranceDeg = deg
                btnTol.text = "容差 ±%.0f°".format(deg)
                savePrefs()
            }
        }
    }

    // ============================================================
    //  相机
    // ============================================================

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                analyzer = GazeAnalyzer(applicationContext, core) { frame ->
                    latest = frame
                }
                analysis.setAnalyzer(camExecutor, analyzer)

                val selector = CameraSelector.DEFAULT_FRONT_CAMERA

                val group = UseCaseGroup.Builder()
                    .addUseCase(preview)
                    .addUseCase(analysis)
                    .build()

                provider.unbindAll()
                provider.bindToLifecycle(this, selector, group)
                overlay.mirrored = true
            } catch (e: Exception) {
                toast("相机初始化失败：" + e.message)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private val camExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    // ============================================================
    //  每帧渲染
    // ============================================================

    private fun renderFrame() {
        val f = latest ?: return
        if (f.frameW > 0 && f.frameH > 0) core.setFrameSize(f.frameW, f.frameH)

        overlay.frame = f
        bar.yaw = f.yaw
        bar.valid = f.valid

        // 驱动震动（核心：偏离越多震得越急，正视静默）
        vibe.update(f.yaw, f.valid)
        bar.hz = vibe.currentHz()

        // HUD 文本
        overlay.hudLine2 = "eye %+.1f  eyes %d  %s".format(
            f.eyeDeg, f.eyeUsed, if (f.hasIris) "虹膜" else "无虹膜")
        overlay.hudLine3 = "%s  %.1fms".format(f.engineName, f.diagMs)
        overlay.hudLine4 = f.diagStatus

        tvYaw.text = "%.1f°".format(f.yaw)
        tvEngine.text = f.engineName
        tvDiag.text = "成功 %d · 无脸 %d · 异常 %d · %.0fms".format(
            f.diagOk, f.diagNoFace, f.diagErr, f.diagMs)
        tvVibe.text = if (vibe.enabled) "震动 %.0f Hz".format(vibe.currentHz()) else "震动 关"

        when {
            !f.hasFace -> { tvState.text = "无脸"; tvDir.text = "—" }
            !f.valid -> { tvState.text = "无读数"; tvDir.text = "—" }
            f.yaw > vibe.toleranceDeg -> { tvState.text = "偏离"; tvDir.text = "偏右" }
            f.yaw < -vibe.toleranceDeg -> { tvState.text = "偏离"; tvDir.text = "偏左" }
            else -> { tvState.text = "正视"; tvDir.text = "范围内" }
        }
    }

    // ============================================================
    //  按钮
    // ============================================================

    private fun wireButtons() {
        btnVibe.setOnClickListener {
            vibe.enabled = !vibe.enabled
            if (!vibe.enabled) vibe.stop()
            btnVibe.text = if (vibe.enabled) "震动 开" else "震动 关"
            savePrefs()
        }

        btnSmooth.setOnClickListener {
            smoothIdx = (smoothIdx + 1) % smoothSteps.size
            applySmooth()
            savePrefs()
        }

        btnTol.setOnClickListener {
            tolIdx = (tolIdx + 1) % tolSteps.size
            applyTolerance()
        }

        btnHead.setOnClickListener {
            if (core.headComp) {
                core.headComp = false
                btnHead.text = "头补偿 关"
            } else {
                core.headComp = true
                btnHead.text = "头补偿ON"
            }
            savePrefs()
        }

        btnGpu.setOnClickListener {
            useGpu = !useGpu
            analyzer.requestGpu(useGpu)
            btnGpu.text = if (useGpu) "GPU" else "CPU"
        }

        btnSway.setOnClickListener { toggleSway() }

        btnRecord?.setOnClickListener { toggleRecord() }
    }

    private fun applySmooth() {
        core.emaAlpha = smoothSteps[smoothIdx]
        btnSmooth.text = "平滑 " + smoothNames[smoothIdx]
    }

    private fun applyTolerance() {
        val deg = tolSteps[tolIdx]
        vibe.toleranceDeg = deg
        bar.tolerance = deg
        btnTol.text = "容差 ±%.0f°".format(deg)
        savePrefs()
    }

    // ---- 摆头自检 ----

    private fun toggleSway() {
        if (!swayRunning) {
            core.swayStart()
            swayRunning = true
            swayStartMs = System.currentTimeMillis()
            btnSway.text = "结束自检"
            toast("3 秒内：眼看镜头，头缓慢左右转")
        } else {
            swayRunning = false
            val c1 = core.swayFinish()
            btnSway.text = "摆动自检"
            if (c1 == 0f) {
                toast("样本不足，请重试")
            } else {
                savePrefs()
                toast("c1=%+.2f σ %.2f°→%.2f°".format(c1, core.sigmaBefore, core.sigmaAfter))
            }
        }
    }

    // ---- 录像 ----

    private fun toggleRecord() {
        if (recorder.isRecording()) {
            recorder.stop()
        } else {
            if (!recordingAvailable) {
                toast("本机录像组件不可用（相机被占用或不支持）")
                return
            }
            recorder.start()
        }
    }

    private fun onVideoState(state: VideoRecorder.State) {
        when (state) {
            is VideoRecorder.State.Recording -> tvRecState.text = "录制中"
            is VideoRecorder.State.Saved -> toast("视频已保存到相册")
            is VideoRecorder.State.Failed -> toast("录制失败：" + state.reason)
            VideoRecorder.State.Idle -> tvRecState.text = "未录制"
        }
    }

    // ============================================================
    //  持久化
    // ============================================================

    private fun loadPrefs() {
        val sp = getSharedPreferences(PREFS, 0)
        core.c1 = sp.getFloat("c1", 0f)
        core.headComp = sp.getBoolean("headComp", false)
        core.emaAlpha = sp.getFloat("emaAlpha", 0.40f)
        vibe.toleranceDeg = sp.getFloat("tolerance", 8f)
        vibe.enabled = sp.getBoolean("vibeEnabled", true)
        smoothIdx = sp.getInt("smoothIdx", 1)
        tolIdx = sp.getInt("tolIdx", 2)
    }

    private fun savePrefs() {
        getSharedPreferences(PREFS, 0).edit()
            .putFloat("c1", core.c1)
            .putBoolean("headComp", core.headComp)
            .putFloat("emaAlpha", core.emaAlpha)
            .putFloat("tolerance", vibe.toleranceDeg)
            .putBoolean("vibeEnabled", vibe.enabled)
            .putInt("smoothIdx", smoothIdx)
            .putInt("tolIdx", tolIdx)
            .apply()
    }

    // ============================================================
    //  生命周期
    // ============================================================

    override fun onResume() {
        super.onResume()
        handler.post(hudTick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(hudTick)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(hudTick)
        try { analyzer.close() } catch (_: Exception) {}
        try { vibe.release() } catch (_: Exception) {}
        try { recorder.release() } catch (_: Exception) {}
        camExecutor.shutdown()
    }

    private fun hasPermission(p: String): Boolean =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val PREFS = "lix_prefs_v3"
        private const val HUD_INTERVAL_MS = 250L
        private const val SWAY_MS = 3000L
    }
}
