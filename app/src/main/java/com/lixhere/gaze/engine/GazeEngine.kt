package com.lixhere.gaze.engine

import android.graphics.Bitmap

/**
 * GazeEngine —— 人脸/眼部关键点提取引擎的统一抽象。
 *
 * 实现类负责「给一张图，告诉我两只眼的关键点」，
 * 不涉及角度解算（那是 GazeCore 的事）。
 *
 * feature 数组布局（长度 12，写入前 9 个为 GazeCore.update 所需）：
 *   [0] A 外眼角 x   [1] A 内眼角 x   [2] A 开合像素   [3] A 虹膜中心 x
 *   [4] B 外眼角 x   [5] B 内眼角 x   [6] B 开合像素   [7] B 虹膜中心 x
 *   [8] 头部水平特征（见 HeadFeature）
 *   [9..11] 供叠加层绘制使用
 *
 * draw 数组（长度 12）：给 UI 叠加层画框用的坐标。
 */
interface GazeEngine {

    /** 引擎名（用于日志/界面显示）。 */
    fun getName(): String

    /** 是否检测到虹膜（478 点模型才有，否则只有 468 点）。 */
    fun getHasIris(): Boolean

    /**
     * 处理一帧。
     *
     * @param bitmap        输入图像（已是直立方向）
     * @param timestampMs   单调递增时间戳
     * @param feature       输出：特征数组（见上）
     * @param draw          输出：绘制坐标
     * @param rotationDeg   图像旋转角度（0/90/180/270），用于坐标还原
     */
    fun process(
        bitmap: Bitmap,
        timestampMs: Long,
        feature: FloatArray,
        draw: FloatArray,
        rotationDeg: Int
    ): EngineResult

    /** 直立后的画面尺寸（宽, 高）。未初始化返回 (0, 0)。 */
    fun uprightFrameSize(): Pair<Int, Int>

    /** 释放资源。 */
    fun close()
}

/**
 * @param hasFace 本帧是否检测到人脸
 * @param status  状态文本（"OK" 或失败原因，供界面显示）
 */
class EngineResult(val hasFace: Boolean, val status: String) {
    companion object {
        fun miss(reason: String) = EngineResult(false, reason)
    }
}
