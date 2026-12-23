package com.lixhere.gaze.android

/**
 * 一帧分析结果 —— 从检测线程传给 UI 线程的数据载体。
 *
 * 字段按用途分三组：
 *   - 判定结果：yaw / side / valid / holding / eyeDeg / headDeg
 *   - 原始特征：eyeUsed / hasIris / headComp / yaw
 *   - 绘制信息：aRect / bRect / aIris / bIris / frameW / frameH
 *   - 诊断信息：diagOk / diagNoFace / diagErr / diagMs / diagStatus / engineName
 */
class GazeUiFrame {

    // ---- 判定 ----
    var yaw: Float = 0f
    var valid: Boolean = false
    var holding: Boolean = false
    var eyeDeg: Float = 0f
    var headDeg: Float = 0f
    var eyeUsed: Int = 0
    var hasIris: Boolean = false
    var headComp: Boolean = false

    // ---- 绘制（归一化 0~1 坐标，叠加层按 View 尺寸缩放）----
    var aRect: FloatArray? = null   // [x0,y0,x1,y1] 左眼外接框
    var bRect: FloatArray? = null   // 右眼
    var aIris: FloatArray? = null   // [x,y]
    var bIris: FloatArray? = null

    // ---- 帧信息 ----
    var frameW: Int = 0
    var frameH: Int = 0
    var deviceRotation: Int = 0

    // ---- 诊断 ----
    var diagOk: Int = 0
    var diagNoFace: Int = 0
    var diagErr: Int = 0
    var diagMs: Float = 0f
    var diagStatus: String = ""
    var engineName: String = ""

    // ---- 其它 ----
    var hasFace: Boolean = false
    var c1: Float = 0f
}
