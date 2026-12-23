# 架构与数据流

## 模块分层

```
┌─────────────────────────────────────────────────────────────┐
│  MainActivity                                               │
│  绑定 CameraX、启动分析、每 250ms 刷新 HUD、响应按钮         │
└───────┬─────────────────────────────────────────────────────┘
        │ 每帧回调 latest = GazeUiFrame
        ▼
┌─────────────────────────────────────────────────────────────┐
│  GazeAnalyzer  (ImageAnalysis.Analyzer)                     │
│  ImageProxy → Bitmap → Engine.process → GazeCore.update     │
│  双引擎切换：MediaPipe ⇄ ML Kit（30 帧无人脸 / 60 帧成功）    │
└───────┬──────────────────────────┬──────────────────────────┘
        │                          │
        ▼                          ▼
┌───────────────────┐   ┌──────────────────────────────────┐
│  GazeEngine 接口   │   │  GazeCore  (纯计算，零依赖)       │
│  ┌──────────────┐ │   │  ┌────────────────────────────┐  │
│  │MediaPipeEngine│ │   │  │ setFrameSize / configure    │  │
│  │ (478 关键点)  │ │   │  │ update(input[9], ts) → yaw   │  │
│  └──────────────┘ │   │  │ swayStart / swayFinish       │  │
│  ┌──────────────┐ │   │  │ setAnchor / piecewise        │  │
│  │MlKitEngine(占位)│   │  └────────────────────────────┘  │
│  └──────────────┘ │   └──────────────────────────────────┘
└───────────────────┘                         │
                                              │ yaw, valid, eyeUsed
                                              ▼
                              ┌──────────────────────────────┐
                              │  GazeUiFrame（数据帧）        │
                              └───────┬──────────────┬───────┘
                                      │              │
                                      ▼              ▼
                              ┌──────────────┐  ┌──────────────────┐
                              │ GazeOverlay  │  │ VibeController   │
                              │ 眼部框/虹膜点 │  │ 变频震动          │
                              │ + HUD        │  │ (4~28Hz, 60~255) │
                              └──────────────┘  └──────────────────┘
                                      ▲
                              ┌──────────────┐
                              │ GazeBarView  │
                              │ ±30° 角度条   │
                              └──────────────┘
```

## 线程模型

| 线程 | 职责 |
|---|---|
| 主线程 | 视图、HUD 刷新（`Handler.postDelayed(hudTick, 250ms)`）、按钮 |
| `camExecutor`（单线程） | `GazeAnalyzer.analyze()`：推理 + 角度解算 |
| `gaze-engine-init`（daemon） | MediaPipe 引擎懒加载（首次初始化慢，不能卡主线程） |

数据帧不可变语义：`GazeUiFrame` 每次分析新建一个，主线程只读。
`latest` 字段赋值是单次引用替换（非 volatile，但读到的旧帧只会稍旧一帧，可接受）。

## 关键接口

### GazeEngine

```kotlin
interface GazeEngine {
    fun getName(): String
    fun getHasIris(): Boolean
    fun process(bitmap: Bitmap, timestampMs: Long,
                feature: FloatArray, draw: FloatArray,
                rotationDeg: Int): EngineResult
    fun uprightFrameSize(): Pair<Int, Int>
    fun close()
}
```

- `feature[0..8]` 是 GazeCore 的输入（见下）
- `draw[0..11]` 是叠加层绘制坐标
- 引擎不碰角度、不碰震动 —— 只产出关键点

### GazeCore.update 的输入布局

| 下标 | 含义 |
|---|---|
| 0,1,2,3 | A 眼：外眼角 x、内眼角 x、开合像素、虹膜中心 x |
| 4,5,6,7 | B 眼：同上 |
| 8 | 头部水平特征 nx |

## 状态机（界面）

```
            ┌───────────┐
   hasFace=false →      │  无脸  ──→ 震动停止
            └───────────┘
            ┌───────────┐
   valid=false  →       │  无读数 ──→ 震动停止
            └───────────┘
            ┌───────────┐
   |yaw|≤容差   →       │  正视  ──→ 震动停止（静默）
            └───────────┘
            ┌───────────┐
   |yaw|>容差   →       │  偏离  ──→ 震动（频率∝偏离）
            └───────────┘
```

## 双引擎切换

```
默认 MediaPipe
   │ 连续 30 帧 hasFace=false
   ▼
尝试 switchToMlKit()
   │ 本构建：ML Kit 未启用 → 仅记录状态，保持 MediaPipe
   │ （若启用：ML Kit 连续 60 帧成功 → switchToMediaPipe）
   ▼
MediaPipe
```

旋转策略：MediaPipe 连续 15 帧无人脸时翻转 `rotStrategy`
（0=按 CameraX 角度旋转，1=不旋转），用于应对竖屏/横屏/反戴等场景。
