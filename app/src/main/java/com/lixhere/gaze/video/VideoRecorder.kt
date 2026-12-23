package com.lixhere.gaze.video

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.camera.core.UseCaseGroup
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * VideoRecorder —— 录制「自检过程」视频（可选功能）。
 *
 * 用途：给用户/治疗师回看自己的眼神调整过程。
 * 录完自动复制到相册目录 Movies/LIXLINKSHere（Android 10+ 走 MediaStore，
 * 之前走直接文件复制）。
 *
 * 文件名：LIX_yyyyMMdd_HHmmss.mp4
 * 画质：FHD / HD / SD 自动降级。
 */
class VideoRecorder(
    private val context: Context,
    private val onState: (State) -> Unit
) {

    sealed class State {
        object Idle : State()
        object Recording : State()
        object Saved : State()
        data class Failed(val reason: String) : State()
    }

    private var videoCapture: VideoCapture? = null
    private var activeRecording: Recording? = null
    private var activeFile: File? = null
    private var isRecording = false
    private var startTs = 0L

    /** 必须由外部（MainActivity）在绑定相机的 UseCaseGroup 里加入本 capture。 */
    fun buildCapture(): VideoCapture {
        videoCapture?.let { return it }
        val rec = Recorder.Builder()
            .setQualitySelector(
                QualitySelector.fromOrderedList(
                    listOf(Quality.FHD, Quality.HD, Quality.SD),
                    FallbackStrategy.higherQualityOrLowerThan(Quality.SD)
                )
            )
            .build()
        val cap = VideoCapture.withOutput(rec)
        videoCapture = cap
        return cap
    }

    fun isRecording(): Boolean = isRecording

    /** 开始录制。 */
    fun start() {
        if (isRecording) return
        val cap = videoCapture
        if (cap == null) {
            onState(State.Failed("录像组件未就绪"))
            return
        }
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir
        if (!base.exists()) base.mkdirs()
        val name = "LIX_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(base, "$name.mp4")
        activeFile = file

        val opts = FileOutputOptions.Builder(file).build()
        try {
            val rec = cap.output.prepareRecording(context, opts)
            activeRecording = rec.start(context.mainExecutor) { ev -> handleEvent(ev) }
            isRecording = true
            startTs = System.currentTimeMillis()
            onState(State.Recording)
        } catch (e: Exception) {
            Log.w(TAG, "开始录制失败", e)
            onState(State.Failed("开始录制失败"))
        }
    }

    /** 停止录制。 */
    fun stop() {
        try {
            activeRecording?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "停止录制异常", e)
        }
        activeRecording = null
        isRecording = false
    }

    private fun handleEvent(ev: VideoRecordEvent) {
        when (ev) {
            is VideoRecordEvent.Finalize -> {
                isRecording = false
                val err = ev.error
                if (err != VideoRecordEvent.Finalize.ERROR_NONE) {
                    onState(State.Failed("录制失败，错误码 $err"))
                    return
                }
                val f = activeFile
                if (f == null || !f.exists()) {
                    onState(State.Failed("无有效数据"))
                    return
                }
                val ok = publishToGallery(f)
                onState(if (ok) State.Saved else State.Failed("未能复制到相册"))
            }
            else -> {}
        }
    }

    /** 复制到系统相册（Movies/LIXLINKSHere）。 */
    private fun publishToGallery(file: File): Boolean {
        val cr = context.contentResolver
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, RELATIVE_DIR)
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return false
                cr.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                cr.update(uri, values, null, null)
                true
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_MOVIES), "LIXLINKSHere")
                if (!dir.exists()) dir.mkdirs()
                val dst = File(dir, file.name)
                file.copyTo(dst, overwrite = true)
                true
            }
        } catch (e: Exception) {
            Log.w(TAG, "复制到相册失败", e)
            false
        }
    }

    fun release() {
        stop()
        videoCapture = null
    }

    companion object {
        private const val TAG = "VideoRecorder"
        private const val RELATIVE_DIR = "Movies/LIXLINKSHere"
    }
}
