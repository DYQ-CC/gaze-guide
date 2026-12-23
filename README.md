# 视线引导 · Gaze Guide（LIXLINKSHere 逆向重建版）

> 一个「用震动把眼球叫回镜头」的 Android 应用。
>
> 目标用户：需要对着镜头录口播视频的人 —— 尤其是视力障碍者。
> 录视频时人常常不自觉把目光移开，这个应用用前置摄像头实时判断
> 你的眼睛有没有盯着镜头：盯着就安静，偏了就震动，偏得越多震得越急。

本仓库是对一个已停止维护的 APK（`com.lixhere.gaze`，版本 `3.9-video`）
的**逆向还原与源码重建**，保留原始算法、参数与交互设计，并把反编译得到的
逻辑整理成可编译的 Kotlin 工程。

---

## 它是怎么工作的

```
CameraX 前置摄像头
      │  每帧 320×240
      ▼
MediaPipe FaceLandmarker（478 关键点）
      │  提取：两眼外/内眼角、上下眼睑、虹膜中心、鼻尖
      ▼
GazeCore  ← 核心算法（纯计算，无 Android 依赖）
      │  1. 每只眼：虹膜相对眼角的归一化偏移 s ∈ [-1,1]
      │  2. 双眼平均
      │  3. 头补偿：sx += c1 * nx
      │  4. EMA 平滑
      │  5. 角度映射：asin(s) 或分段线性标定
      │  6. 死区：|yaw| < deadZone 视为正视
      ▼
VibeController
      │  偏离 > 容差 才震；偏离越大，频率越高、振幅越强
      ▼
震动 + 屏幕角度条
```

**判定规则只有一句话**：
`|偏航角| ≤ 容差` → 正视（不震动）；超出 → 震动，越偏越急。

---

## 关键设计（逆向还原）

### 1. 为什么用「眼角」而不是「瞳孔」

瞳孔本身不可靠：光照、瞳孔大小、镜片反光都会让它忽大忽小。
但**眼角是骨性标志** —— 头不动，外眼角和内眼角的位置就是稳定的。

所以算法把「眼睛」当成一把尺子：

```
s = (虹膜中心x − 内外眼角中点x) / |外眼角x − 内眼角x|
```

- 分母是眼宽 → 自动抵消「离镜头远近」造成的尺度变化
- 分子是偏移 → 直接反映「看左还是看右」
- **单眼即可独立解算**，双眼取平均；一只眼被眼镜框挡住也不影响

### 2. 头偏了怎么办：摆头自检（最小二乘）

头向左转，眼睛即使盯着镜头，虹膜在画面里也会偏。原应用用一个
**3 秒自检**来解决：

1. 用户点「摆动自检」
2. 3 秒内「眼看镜头，头缓慢左右转」
3. 应用记录每帧的 `(sx, nx)` 样本（nx=鼻尖相对眼眶中点的偏移）
4. 最小二乘拟合 `sx = a + slope·nx`，取 `c1 = -slope`
5. 之后每帧 `sx += c1·nx`，把头动的影响扣掉

自检结束会报告 `σ before → σ after`（补偿前后角度标准差），
让你**用数字确认补偿有没生效**。如果补偿后 σ 没变小，说明没练好，
可能反而引入误差 —— 这个设计很诚实。

### 3. 震动为什么要「变频率」

固定节奏的震动只能告诉你「偏了」，不能告诉你「偏多少」。
原应用把偏离程度映射成震动频率：

```
k    = clamp((|yaw| - 容差) / 25, 0, 1)   // 超出容差 25° 即满强度
freq = 24·k + 4        // 4 Hz → 28 Hz
amp  = 60 + 195·k      // 60 → 255（需硬件支持振幅控制）
```

震得越急 = 越接近目标；**震动停下 = 正视了**。
用户不需要看屏幕，靠体感就能收窄。

> 注：Android 的 `VibrationEffect.createWaveform` 能指定 `(on, off)` 节奏，
> 占空比取 30%（`on = period × 0.30`）。这是能在 API 24+ 上做「连续变频震动」
> 的少数可行方式。

### 4. 双引擎 + 自动降级

- 默认 **MediaPipe**（478 点，带虹膜）
- 连续 30 帧检测不到人脸 → 尝试切 **ML Kit**（兜底，本构建未启用）
- ML Kit 连续 60 帧成功 → 切回 MediaPipe
- 连续 15 帧无人脸 → 自动切换「旋转策略」（0=按机身角度转正 / 1=不旋转）

### 5. 眨眼不误报

信号丢失（闭眼/眨眼）时不是立刻判「偏离」，而是**保持上一帧结论 250ms**
（`blinkHoldMs`）。超过 250ms 才判无效（`holding=false` → 停止震动）。

---

## 参数总表（全部从 APK 字节码还原）

| 参数 | 默认值 | 说明 |
|---|---|---|
| `gainX` | 2.5 | 归一化偏移 → 角度的放大系数 |
| `emaAlpha` | 0.35（中档 0.40） | EMA 平滑系数，越小越稳越迟钝 |
| `deadZoneDeg` | 2.5° | 死区，|yaw| 小于此值视为正视 |
| `minOpenRatio` | 0.12 | 开合像素 < 0.12×眼宽 → 该眼丢弃 |
| `minEyePx` | 14 px | 单眼最小像素宽度 |
| `blinkHoldMs` | 250 ms | 眨眼保持时长 |
| `toleranceDeg` | 8° | 容差档位：3 / 5 / 8 / 12 / 16 / 20 |
| `smoothSteps` | 0.55/0.40/0.28/0.18 | 平滑档：高 / 中 / 低 / 很慢 |
| 满幅偏离 | 25° | 超出容差 25° 即满强度震动 |
| 震动频率 | 4 → 28 Hz | `24k + 4` |
| 震动振幅 | 60 → 255 | `60 + 195k`，占空比 30% |
| 角度条量程 | ±30° | 屏幕底部滑块 |
| HUD 刷新 | 250 ms | 状态栏刷新间隔 |
| 摆头自检 | 3 s | 至少 20 帧；头摆幅 ≥ 0.05 |

### MediaPipe 关键点索引

| 用途 | 索引 |
|---|---|
| 左眼外眼角 / 内眼角 | 33 / 133 |
| 左眼上 / 下眼睑 | 159 / 145 |
| 右眼外眼角 / 内眼角 | 263 / 362 |
| 右眼上 / 下眼睑 | 386 / 374 |
| 左虹膜（5 点均值） | 468–472 |
| 右虹膜（5 点均值） | 473–477 |
| 鼻尖 | 1 |

---

## 目录结构

```
gaze-guide/
├── app/src/main/
│   ├── java/com/lixhere/gaze/
│   │   ├── MainActivity.kt          # 主界面：绑定相机/SDK、渲染 HUD
│   │   ├── CrashReporter.kt         # 未捕获异常落盘
│   │   ├── core/
│   │   │   ├── GazeCore.kt          # ★ 核心算法（纯计算）
│   │   │   └── HeadFeature.kt       # 头部水平特征 nx
│   │   ├── engine/
│   │   │   ├── GazeEngine.kt        # 引擎接口 + EngineResult
│   │   │   ├── MediaPipeEngine.kt   # MediaPipe FaceLandmarker 实现
│   │   │   └── ImageRotation.kt     # 旋转坐标还原
│   │   ├── android/
│   │   │   ├── GazeAnalyzer.kt      # CameraX Analyzer + 双引擎切换
│   │   │   └── GazeUiFrame.kt       # 检测线程 → UI 线程的数据帧
│   │   ├── vibe/VibeController.kt   # ★ 变频震动
│   │   ├── ui/
│   │   │   ├── GazeBarView.kt       # 底部角度条（可拖动容差手柄）
│   │   │   └── GazeOverlay.kt       # 眼部框 + 虹膜点 + HUD
│   │   └── video/VideoRecorder.kt   # 录像（保存到相册 Movies/LIXLINKSHere）
│   ├── res/layout/activity_main.xml # 单页布局
│   └── AndroidManifest.xml
├── docs/
│   ├── ARCHITECTURE.md              # 架构与数据流
│   ├── ALGORITHM.md                 # 算法细节与公式推导
│   └── REVERSE_ENGINEERING.md       # 逆向过程与还原方法
├── tools/
│   └── dex_dump.py                  # 从 dex 提取类/方法/常量的脚本
├── REVERSE_NOTES.md                 # 逆向发现（原版行为对照 + 已知差异）
├── BUILD.md                         # 构建与运行说明
└── LICENSE                          # MIT
```

---

## 原始 APK 基本信息

| 项 | 值 |
|---|---|
| 包名 | `com.lixhere.gaze` |
| 应用名 | `LIXLINKSHere` |
| 版本 | `3.9-video`（versionCode 1） |
| minSdk / targetSdk | 24 / 34 |
| 权限 | CAMERA, RECORD_AUDIO, VIBRATE, INTERNET, ACCESS_NETWORK_STATE |
| 依赖 | MediaPipe Tasks Vision、CameraX、Material |
| 模型 | `assets/face_landmarker.task` |

---

## 构建

需要 Android Studio（或命令行 + Android SDK 34）：

```bash
# 1. 把 app/ 目录作为 Android 工程打开
# 2. 放入模型文件：
#    app/src/main/assets/face_landmarker.task
#    （来自 MediaPipe 官方 face_landmarker float16 模型）
# 3. 同步 Gradle，运行即可
```

> 本仓库的源码是**按反编译字节码逐方法重建**的，不是原工程的逐字复制
> （原工程已被作者遗失）。因此首次编译可能需要补少量 import / 资源。
> 核心算法（`GazeCore.kt`、`VibeController.kt`、`HeadFeature.kt`）
> 已按字节码逐条指令还原，参数与公式与原版一致。

---

## 已知差异与注意事项

详见 `REVERSE_NOTES.md`。要点：

1. **ML Kit 兜底未启用** — 原版把 ML Kit 作为 MediaPipe 连续失败的后备，
   但本构建的 `switchToMlKit()` 实际只打了个日志（原 APK 的
   `MlKitEngine` 是 `companion object` 里一个未实现的占位）。
2. **录像组件在重建版中未接入 UseCaseGroup** — `VideoRecorder.buildCapture()`
   需要在 `startCamera()` 里加入 `UseCaseGroup` 才生效，当前未接。
3. **`ImageRotation` 只用于绘制坐标还原** — 算法的 s 值基于直立坐标系，
   不受旋转影响；绘制叠加层时才需要它。
4. 原版 `debuggable=true`、`allowBackup=true`，重建版建议关闭。

---

## 许可证

MIT License。算法与设计源自原应用（作者未公开），本仓库仅做
学习/无障碍方向的技术还原。作者与版权归原开发者所有。

---

## 为什么做这个

> 「让每一个人都有尊严地活着。」

录口播视频时，不敢直视镜头是一个很小但很真实的问题。
对视力障碍者它更严重 —— 他们看不见自己的眼神。

这个应用不炫技、不联网、不需要注册，只做一件事：
**用一下震动，帮你把目光叫回镜头。**
