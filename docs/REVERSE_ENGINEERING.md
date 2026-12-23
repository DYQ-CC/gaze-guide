# 逆向过程记录

## 起点

一个 56.8 MB 的 APK：`base.apk.1`（微信接收的安装包被加了 `.1` 后缀）。
没有原工程，只能从二进制反推。

## 环境准备

本机没有 JDK / jadx / apktool。装了：

| 工具 | 版本 | 用途 |
|---|---|---|
| OpenJDK | 17.0.2 | 运行 jadx |
| jadx | 1.5.0 | Java 反编译（因内存不足未能完成） |
| androguard | 4.1.4 | Python 侧 dex 解析 / 字节码读取 |

> jadx 在本机受限于虚拟内存（剩余 ~400MB），反编译大 dex 会 OOM。
> 最终改用 androguard 直接读 `DalvikCode` 的指令列表，逐条还原。

## 包结构

```
classes.dex    9.8 MB  androidx / kotlin 等依赖
classes2.dex   516 KB  R 类
classes3.dex   6 KB    VibeController
classes4.dex   16 KB   GazeBarView / GazeOverlay
classes5.dex   65 KB   MainActivity / 引擎 / CrashReporter
classes6.dex   10 KB   GazeCore / HeadFeature
classes7.dex   16 KB   VideoRecorder
classes8.dex   17 KB   GazeAnalyzer / GazeUiFrame
classes9.dex   8.2 MB  MediaPipe / TFLite
```

业务代码只有约 140 KB —— 集中在 3~8 号 dex。

## 还原方法

1. **类清单**：`DEX.get_classes()` 列出全部类、字段、方法名
2. **常量**：读 `<init>` / `<clinit>` 的 `const/high16`、`fill-array-data-payload`，
   用 `struct.unpack('<f', ...)` 还原浮点值
3. **逻辑**：读每个方法的 `get_bc().get_instructions()`，
   按 Dalvik 指令语义逐条翻译
4. **资源**：`AXMLPrinter` 解码 `AndroidManifest.xml` 和 `activity_main.xml`；
   `resources.arsc` 正则提取中文字符串

### 常量还原示例

```python
# <init> 里的指令
const/high16 v0, 1075838976   → 2.5      (gainX)
const v1, 1051931443          → 0.35     (emaAlpha)
const v0, 1039516303          → 0.12     (minOpenRatio)
const/high16 v0, 1096810496   → 14.0     (minEyePx)
const-wide/16 v0, 250         → 250      (blinkHoldMs)

# fill-array-data-payload（小端 float 序列）
b'\xcd\xcc\x0c? ...' → [0.55, 0.40, 0.28, 0.18]   (平滑档)
b'\x00\x00@@ ...'    → [3, 5, 8, 12, 16, 20]        (容差档)
```

### 逻辑还原示例（GazeCore.update 核心）

字节码：

```
aget v7, v1, v6        # input[0]  (左外眼角)
aget v9, v1, v8        # input[1]  (左内眼角)
sub-float v7, v7, v9
invoke-static Math.abs
...
aget v11, v1, v3       # input[3]  (左虹膜)
sub-float v11, v11, v9 # iris - mid
neg-float v11
div-float v11, v7      # / width
add-float v4, v4, v11  # 累加
add-int/lit8 v5, v5, 1 # 有效眼计数
```

翻译为：

```kotlin
val w = abs(input[0] - input[1])
if (w >= minEyeWidthNorm && input[2] >= minOpenRatio * w) {
    val mid = (input[0] + input[1]) * 0.5f
    acc += -(input[3] - mid) / w
    used++
}
```

### 关键点索引的确定

`MediaPipeEngine.process` 里依次取了 `p[33].x()`、`p[133].x()`、
`p[159].y()`、`p[145].y()`、`p[263].x()`、`p[362].x()`、`p[386].y()`、
`p[374].y()`，以及 468–472、473–477 的循环求和 —— 正好对应 MediaPipe
478 点模型的左眼/右眼/虹膜定义。

## 反编译产物对照

| 原类 | 重建文件 | 还原度 |
|---|---|---|
| `core/GazeCore` | `core/GazeCore.kt` | 逐方法还原（update/piecewise/sway*/holdOrInvalid 等） |
| `core/HeadFeature` | `core/HeadFeature.kt` | 完整 |
| `vibe/VibeController` | `vibe/VibeController.kt` | 完整（含 8% 降频、占空比） |
| `engine/MediaPipeEngine` | `engine/MediaPipeEngine.kt` | 特征提取完整；初始化部分按 MediaPipe Tasks API 重写 |
| `engine/ImageRotation` | `engine/ImageRotation.kt` | 完整 |
| `android/GazeAnalyzer` | `android/GazeAnalyzer.kt` | 切换阈值完整；相机绑定部分按 CameraX 重写 |
| `android/GazeUiFrame` | `android/GazeUiFrame.kt` | 完整 |
| `ui/GazeBarView` | `ui/GazeBarView.kt` | 绘制逻辑按指令还原（颜色/尺寸/量程） |
| `ui/GazeOverlay` | `ui/GazeOverlay.kt` | 绘制逻辑按指令还原 |
| `video/VideoRecorder` | `video/VideoRecorder.kt` | 完整（MediaStore 路径 Movies/LIXLINKSHere） |
| `MainActivity` | `MainActivity.kt` | 绑定/按钮/HUD 按指令还原 |
| `CrashReporter` | `CrashReporter.kt` | 完整 |
| `MlKitEngine` | 未重建 | 原 APK 中即为空实现（占位） |

## 未能还原的部分

- **ML Kit 引擎**：原 APK 的 `MlKitEngine` 的 `REAL` 是 `companion object`
  里的一个 lambda 占位，没有真实实现；`switchToMlKit()` 只记日志。
- **jNI 库**：`libmediapipe_tasks_vision_jni.so` 是 MediaPipe 官方预编译产物，
  不需要还原，直接依赖 MediaPipe Tasks 库即可。
- **资源图标**：`mipmap` 里的启动图标未复制，重建工程用默认图标。

## 校验

重建后的核心公式与原字节码逐条比对过：

| 检查项 | 原值 | 重建值 |
|---|---|---|
| gainX | 2.5 | 2.5 |
| emaAlpha 默认 | 0.35 | 0.35 |
| deadZone | 2.5 | 2.5 |
| minOpenRatio | 0.12 | 0.12 |
| blinkHoldMs | 250 | 250 |
| 频率公式 | 24k+4 | 24k+4 |
| 振幅公式 | 60+195k | 60+195k |
| 占空比 | 0.30 | 0.30 |
| 容差档 | 3/5/8/12/16/20 | 同 |
| 平滑档 | 0.55/0.40/0.28/0.18 | 同 |
