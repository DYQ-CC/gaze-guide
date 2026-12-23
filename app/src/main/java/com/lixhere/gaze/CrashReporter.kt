package com.lixhere.gaze

import android.content.Context
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * CrashReporter —— 把未捕获异常写到应用私有目录，便于离线排查问题。
 *
 * 文件位置：filesDir/crash_log.txt（只保留最近一次崩溃的堆栈）
 */
object CrashReporter {

    private const val TAG = "CrashReporter"
    private const val LOG_FILE = "crash_log.txt"
    private const val LOG_DIR = "crash"

    private var appContext: Context? = null
    private var lastCrash: String? = null

    fun install(context: Context) {
        appContext = context.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                writeToFile(context, throwable, thread)
            } catch (e: Exception) {
                Log.w(TAG, "写入崩溃日志失败", e)
            }
            prev?.uncaughtException(thread, throwable)
        }
        Log.i(TAG, "崩溃捕获器已安装")
    }

    private fun writeToFile(context: Context, t: Throwable, thread: Thread) {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val body = "时间: $ts\n线程: ${thread.name}\n\n${sw}"
        val dir = File(context.filesDir, LOG_DIR).apply { mkdirs() }
        val f = File(dir, LOG_FILE)
        try {
            f.writeText(body)
        } catch (e: Exception) {
            Log.w(TAG, "写文件失败", e)
        }
        lastCrash = body
    }

    /** 读取最近一次崩溃记录，无则返回 null。 */
    fun getLastCrash(context: Context): String? {
        lastCrash?.let { return it }
        val f = File(File(context.filesDir, LOG_DIR), LOG_FILE)
        if (!f.exists()) return null
        return try {
            f.readText()
        } catch (e: Exception) {
            null
        }
    }
}
