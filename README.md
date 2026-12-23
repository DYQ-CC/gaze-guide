# 视线引导 · Gaze Guide

> **LIXLINKSHere** — 一个「用震动把目光叫回镜头」的 Android 应用。
>
> 本仓库是对一个已停止维护的 APK（`com.lixhere.gaze`，版本 `3.9-video`）的
> **逆向还原与源码重建**。算法、参数、交互设计全部来自对原 APK 字节码的逐条还原。

<p align="center">
  <img src="docs/images/story.svg" alt="项目初衷" width="100%">
</p>

---

## 一、开发初衷

### 一个很小、但很真实的问题

录口播视频的时候，人很难一直盯着镜头。

不是不想盯，是**盯着盯着眼睛就飘了** —— 飘到提词器上、飘到屏幕上自己的脸上、
飘到窗外。观众看回放的时候会觉得「这个人怎么老不看镜头」「好像心不在焉」。

对大多数人这只是个小毛病。但对**视力障碍者**来说，它要严重得多 ——
**他们看不见自己的眼神**，根本不知道自己偏了。

### 这个项目是怎么来的

这个应用的初衷，是**给盲人朋友做视觉引导**。

具体的使用场景是：**录口播视频**的时候，因为看不见，他们没有办法确认自己
是不是正视着手机。于是我们用前置摄像头做视觉识别，实时判断眼睛有没有
盯着镜头，再用**震动**告诉他们 —— 偏了，往哪偏、偏了多少，靠体感就能知道。

> **「让每一个人都有尊严地活着。」**

这句话是这个项目的底色。

不是同情，不是「帮助弱势群体」那种居高临下的姿态。
就是一个人对着镜头说话的时候，不该因为看不见而失去眼神交流的权利；
不该因为一个自己控制不了的小动作，在镜头前显得「不专业」；
不该需要别人在旁边提醒「你眼睛又飘了」。

一个震动，安静地、私密地、不打扰任何人地 —— 把目光叫回镜头。
这就是全部。

### 为什么现在以「逆向重建」的形式存在

原工程已经遗失了。作者手上只剩一个安装包 `base.apk.1`（微信接收时被加了 `.1` 后缀）。

原始意图很清晰，但代码没了 —— 所以我们把它从二进制里**抠了回来**：
把 56.8 MB 的安装包拆开，逐个 dex 读字节码，一行行还原成可读的 Kotlin 源码，
把散落在字节码里的浮点常量（`0.35`、`2.5`、`250`……）和 Dalvik 指令翻译回公式。

**现在这份代码是公开的、可编译的、可改进的。**
它不归属于某一个人 —— 它应该属于所有需要它的人。

### 给使用者的承诺

- **不联网**：没有账号、没有服务器、没有数据上传（原 APK 申请的 INTERNET 权限是
  MediaPipe/Play 服务依赖带入的，应用自身不发起网络请求）
- **不录音**：麦克风权限只用于「录音录像」这个可选功能，默认不启用
- **不录制**：只有你主动点「录像」才会录，默认什么都不留
- **不炫技**：只有一个页面，只做一件事 —— 盯着就安静，偏了就震

### English introduction

> **Gaze Guide / LIXLINKSHere** — an Android app that keeps your eyes on the camera.
>
> Originally built for blind and visually-impaired people who record talking-head
> videos: when you cannot see your own gaze, the app watches it for you through
> the front camera and tells you — with a vibration that gets faster the further
> you drift — to bring your eyes back to the lens.
>
> This repository is a **from-scratch reconstruction** of a discontinued APK
> (`com.lixhere.gaze`, v`3.9-video`). The original source was lost; everything
> here was recovered instruction-by-instruction from Dalvik bytecode.
>
> Silent when you look at the camera. Vibrates when you don't. The further you
> drift, the faster it pulses (4 → 28 Hz). That's the whole product.
>
> *"Everyone deserves to live with dignity."*

---

## 二、它是怎么工作的

```
CameraX 前置摄像头
      │  每帧 320×240（低分辨率，省电）
      ▼
MediaPipe FaceLandmarker（478 个面部关键点）
      │  提取：两眼外/内眼角、上下眼睑、虹膜中心、鼻尖
      ▼
GazeCore  ← 核心算法（纯计算，无 Android 依赖）
      │  1. 每只眼：虹膜相对眼角的归一化偏移 s ∈ [-1, 1]
      │  2. 双眼取平均
      │  3. 头补偿：sx += c1 · nx
      │  4. EMA 平滑（抑制逐帧抖动）
      │  5. 角度映射：asin(s) 或分段线性标定
      │  6. 死区：|yaw| < deadZone 视为「正视」
      ▼
VibeController
      │  偏离 > 容差 才震；偏离越大，频率越高、振幅越强
      ▼
震动 + 屏幕底部角度条
```

**判定规则只有一句话**：

> `|偏航角| ≤ 容差` → 正视（**不震动**）；超出 → 震动，越偏越急。

不震，就是对的。这就是「上电自启动」式的引导 —— 用户不需要看屏幕，
不需要学任何操作，只要**感觉震动停了**，就说明眼睛到位了。

---

## 三、核心设计（逆向还原）

### 1. 为什么用「眼角」而不是「瞳孔」

瞳孔本身不可靠：光照强弱、瞳孔缩放、镜片反光都会让它忽大忽小。

但**眼角是骨性标志** —— 头不动，外眼角和内眼角的位置就是稳定的。
所以算法把「眼睛」当成一把尺子：

```
s = −(虹膜中心x − 内外眼角中点x) / |外眼角x − 内眼角x|
```

| 项 | 作用 |
|---|---|
| 分母 = 眼宽 | 自动抵消「离镜头远近」造成的尺度变化 |
| 分子 = 偏移 | 直接反映「看左还是看右」 |
| 负号 | 让 `s > 0` 对应「偏画面右」，符合直觉 |
| 单眼即可算 | 双眼取平均；一只眼被眼镜框挡住也不影响 |

### 2. 头偏了怎么办：摆头自检（最小二乘）

头向左转，眼睛即使盯着镜头，虹膜在画面里也会偏。
原应用用一个 **3 秒自检** 来解决：

1. 用户点「摆动自检」
2. 3 秒内「眼看镜头，头缓慢左右转」
3. 应用记录每帧的 `(sx, nx)` 样本（`nx` = 鼻尖相对眼眶中点的偏移）
4. 最小二乘拟合 `sx = a + slope·nx`，取 `c1 = −slope`
5. 之后每帧 `sx += c1·nx`，把头动的影响扣掉

自检结束会报告 `σ before → σ after`（补偿前后的角度标准差），
让你**用数字确认补偿到底有没有生效**。
如果补偿后 σ 没变小，说明头没摆好 —— 可能反而引入误差。
这个反馈很诚实，不糊弄。

### 3. 震动为什么要「变频率」

固定节奏的震动只能告诉你「偏了」，不能告诉你「偏了多少」。

原应用把偏离程度映射成**震动频率**：

```
k    = clamp((|yaw| − 容差) / 25, 0, 1)   // 超出容差 25° 即满强度
freq = 24·k + 4                           // 4 Hz → 28 Hz
amp  = 60 + 195·k                         // 60 → 255（需硬件支持振幅控制）
```

**震得越急 = 越偏**；体感收窄，直到**震动停下 = 正视了**。

用户不需要看屏幕，靠手感就能把目光「收」回来。

> 行为细节：`VibrationEffect.createWaveform([on, off])`，占空比 30%
> （`on = period × 0.30`）。频率变化 < 8% 时不重建波形，避免每帧调用抖动。
> 这是能在 API 24+ 上做「连续变频震动」的少数可行方式。

### 4. 双引擎 + 自动降级

- 默认 **MediaPipe**（478 点，带虹膜）
- 连续 30 帧检测不到人脸 → 尝试切 **ML Kit** 兜底（本构建未启用）
- ML Kit 连续 60 帧成功 → 切回 MediaPipe
- 连续 15 帧无人脸 → 自动切换「旋转策略」（0=按机身角度转正 / 1=不旋转）

### 5. 眨眼不误报

信号丢失（闭眼/眨眼）时**不立刻判「偏离」**，而是保持上一帧结论 **250 ms**
（`blinkHoldMs`）。超过 250ms 才判无效（`holding=false` → 停止震动）。

**宁愿少报，不要误报** —— 误报一次，用户就会失去对这个工具的信任。

---

## 四、原始 APK 说明

### 4.1 基本信息

| 项 | 值 |
|---|---|
| 包名 | `com.lixhere.gaze` |
| 应用名 | `LIXLINKSHere` |
| 版本名 / 版本号 | `3.9-video` / `1` |
| 文件大小 | 56,797,344 字节（约 54.2 MB） |
| SHA-256 | `ba3ec34d8b08e33811069f4d8f116710e98b4e59ff8dc338da6421b250e37c3a` |
| minSdk / targetSdk / compileSdk | 24 / 34 / 34 |
| 入口 Activity | `com.lixhere.gaze.MainActivity` |
| 签名 | 自签名（`META-INF` 无标准 RSA/DSA 签名块，为调试/自有签名构建） |

### 4.2 权限声明

| 权限 | 用途 |
|---|---|
| `CAMERA` | 前置摄像头实时分析 |
| `VIBRATE` | 核心反馈通道（变频震动） |
| `RECORD_AUDIO` | 可选「录像」功能录制声音 |
| `INTERNET` | MediaPipe/Play 服务依赖带入（应用自身不发网络请求） |
| `ACCESS_NETWORK_STATE` | 同上 |

### 4.3 APK 内部结构

```
base.apk.1（56.8 MB）
├── classes.dex        10,209,872 B   androidx / kotlin 依赖
├── classes2.dex          524,500 B   R 资源类
├── classes3.dex            6,536 B   VibeController（震动）
├── classes4.dex           17,160 B   GazeBarView / GazeOverlay（界面自绘）
├── classes5.dex           66,996 B   MainActivity / 引擎 / CrashReporter
├── classes6.dex           10,536 B   GazeCore / HeadFeature（★ 核心算法）
├── classes7.dex           16,396 B   VideoRecorder（录像）
├── classes8.dex           17,152 B   GazeAnalyzer / GazeUiFrame（分析链路）
├── classes9.dex        8,532,220 B   MediaPipe / TensorFlow Lite
├── assets/
│   └── face_landmarker.task  3,758,596 B   MediaPipe 478 点人脸模型
├── lib/
│   ├── arm64-v8a/      14 MB   libmediapipe_tasks_vision_jni.so 等
│   ├── armeabi-v7a/   8.1 MB
│   ├── x86/            21 MB
│   └── x86_64/         48 KB
├── res/                ~2 MB   布局 / 图标 / 主题资源
├── AndroidManifest.xml
└── resources.arsc
```

### 4.4 第三方依赖版本（从 `META-INF/*.version` 读出）

| 依赖 | 版本 |
|---|---|
| `androidx.camera:camera-core` | 1.3.4 |
| `androidx.camera:camera-camera2` | 1.3.4 |
| `androidx.camera:camera-lifecycle` | 1.3.4 |
| `androidx.camera:camera-view` | 1.3.4 |
| `androidx.camera:camera-video` | 1.3.4 |
| `androidx.appcompat:appcompat` | 1.7.0 |
| MediaPipe Tasks Vision | 0.10.x（`com.google.mediapipe:tasks-vision`） |
| TensorFlow Lite | 由 MediaPipe Tasks 传递引入 |

### 4.5 原始 APK 下载（Release）

原始的安装包（原名 `base.apk.1`，微信接收时被加了 `.1` 后缀）作为
**GitHub Release 附件**分发 —— 因为它是 54 MB 的二进制，不适合直接进 git：

> **下载地址**
> https://github.com/DYQ-CC/gaze-guide/releases/download/v1.0-original-apk/base.apk
>
> Release 页面：https://github.com/DYQ-CC/gaze-guide/releases

| 项 | 值 |
|---|---|
| 文件名 | `base.apk`（原名 `base.apk.1`，改回 `.apk` 可直接安装） |
| 大小 | 56,797,344 字节（约 54.2 MB） |
| SHA-256 | `ba3ec34d8b08e33811069f4d8f116710e98b4e59ff8dc338da6421b250e37c3a` |
| MD5 | `16602df1cfd0ec5d3f26a52ab7ff8e06` |

本地仓库里的 `original/` 只放说明和校验，不放二进制：

```
original/
├── README.md         # APK 说明 + 自己复核逆向的步骤
└── base.apk.sha256   # SHA-256 校验（下载后核对用）
```

校验方式：

```bash
cd original
sha256sum -c base.apk.sha256   # 把下载的 base.apk 放到这里再校验，期望：base.apk: OK
```

**为什么单独发布**：让「逆向还原」这件事**可被复核** —— 任何人都可以拿原始
二进制和还原出来的源码对照，确认我们没有凭空编造算法。
同时不让 54 MB 的二进制拖慢每一次 `git clone`。

> 版权归原作者所有。若原作者认为不妥，可随时要求移除。

> **为什么要做这些还原**：这个应用已经没有人在维护了，但它解决的问题真实存在。
> 源码一旦丢了，工具就死了；把方法公开出来，问题才能被更多人接着解。

---

## 五、文件清单详解

> 下面按「文件 → 职责 → 从哪来」逐项说明。**每个源文件都可以独立阅读**，
> 它们是从 APK 字节码按方法逐个还原的，不是从某个开源仓库拷贝的。

### 5.1 根目录

| 文件 | 说明 |
|---|---|
| `README.md` | 本文件。项目介绍、开发初衷、原理、APK 说明、文件清单、构建指引 |
| `BUILD.md` | 构建与运行步骤、必需依赖、模型文件放置位置、常见问题 |
| `REVERSE_NOTES.md` | 逆向发现：原版行为对照、已知差异、未还原部分与原因 |
| `LICENSE` | MIT 许可证 |
| `original/` | 原始 APK 的说明 + SHA-256 校验（APK 本体在 Release，见 §4.5） |

### 5.2 应用源码（`app/src/main/java/com/lixhere/gaze/`）

| 文件 | 行数级别 | 职责 | 逆向还原度 |
|---|---|---|---|
| `MainActivity.kt` | 大 | **主界面**：绑定 CameraX、初始化 GazeCore/VibeController/VideoRecorder、每 250ms 刷新 HUD、处理全部按钮（震动/平滑/容差/头补偿/GPU/摆动自检/录像）、SharedPreferences 持久化（`lix_prefs_v3`） | 按字节码还原，相机绑定按 CameraX API 重写 |
| `CrashReporter.kt` | 小 | **崩溃捕获**：`Thread.setDefaultUncaughtExceptionHandler` 把堆栈写入 `filesDir/crash/crash_log.txt` | 完整 |
| `core/GazeCore.kt` | 大 | ★ **核心算法**：`update()` 里完成「归一化偏移 → 头补偿 → EMA → asin/分段线性 → 死区」全链路；`swayStart/swayFinish` 做最小二乘头补偿标定；`setAnchor/piecewise` 做分段线性角度标定 | **逐方法还原**（最关键的 177 条指令 `update` 完整翻译） |
| `core/HeadFeature.kt` | 小 | **头部水平特征** `nx = (鼻尖x − 眼角中点x) / 眼距` | 完整 |
| `engine/GazeEngine.kt` | 小 | **引擎接口**：`process(bitmap, ts, feature, draw, rotation)` 返回 `EngineResult`（`hasFace` + `status`） | 接口定义 |
| `engine/MediaPipeEngine.kt` | 大 | **MediaPipe 实现**：478 点 → 提取两眼眼角/眼睑/虹膜中心/鼻尖，填 `feature[0..8]`；连续 15 帧无人脸自动切换旋转策略；GPU/CPU delegate 热切换 | 特征提取完整；初始化按 MediaPipe Tasks API 重写 |
| `engine/ImageRotation.kt` | 小 | **旋转坐标还原**：0/90/180/270 度下把直立坐标映射回原始帧坐标 | 完整 |
| `android/GazeAnalyzer.kt` | 大 | **分析链路**（`ImageAnalysis.Analyzer`）：ImageProxy → Bitmap → 引擎 → GazeCore → 回调 GazeUiFrame；双引擎切换（30 帧失败 / 60 帧成功）；加速度计估算设备旋转 | 切换阈值完整；相机管线按 CameraX 重写 |
| `android/GazeUiFrame.kt` | 小 | **数据帧**：检测线程 → UI 线程的载体（yaw / valid / eyeUsed / hasIris / 绘制坐标 / 诊断计数） | 完整 |
| `vibe/VibeController.kt` | 中 | ★ **变频震动**：`update(yaw, valid)` 把偏离角度映射为 `freq = 24k+4`、`amp = 60+195k`；`VibrationEffect.createWaveform` 占空比 30%；8% 降频保护 | **完整**（含常量与分支） |
| `ui/GazeBarView.kt` | 中 | **底部角度条**：±30° 刻度，绿色容差区间，指针显示当前 yaw；可拖动两侧手柄调容差（3°~20°）；显示当前震动 Hz | 绘制逻辑按指令还原（颜色/尺寸/量程） |
| `ui/GazeOverlay.kt` | 中 | **叠加层**：画左右眼外接框、虹膜中心点、顶部 HUD 文本（角度/方向/诊断） | 绘制逻辑按指令还原 |
| `video/VideoRecorder.kt` | 中 | **录像**（可选）：CameraX `VideoCapture` + `QualitySelector`（FHD/HD/SD 自动降级）；录完复制到相册 `Movies/LIXLINKSHere`（Android 10+ 走 MediaStore） | 完整 |

### 5.3 资源（`app/src/main/res/`）

| 文件 | 说明 |
|---|---|
| `res/layout/activity_main.xml` | 单页布局：`PreviewView` + `GazeOverlay` + 顶栏状态 + 角度读数 + 底部角度条 + 按钮行 + 更多面板 |
| `res/values/strings.xml` | 应用名 `LIXLINKSHere` |
| `res/values/themes.xml` | `Theme.Gaze`（深色底 `#07090B`，无 ActionBar） |
| `AndroidManifest.xml` | 权限声明、MainActivity 注册（`configChanges` 避免旋转重建） |

### 5.4 文档（`docs/`）

| 文件 | 内容 |
|---|---|
| `docs/ALGORITHM.md` | **算法细节**：每一步的公式、推导、数值表（含每个常量对应的原始 float 位模式） |
| `docs/ARCHITECTURE.md` | **架构与数据流**：模块分层图、线程模型、接口定义、状态机、双引擎切换 |
| `docs/REVERSE_ENGINEERING.md` | **逆向过程**：工具链、包结构、还原方法、常量还原示例、字节码翻译示例、校验表 |

### 5.5 工具（`tools/`）

| 文件 | 说明 |
|---|---|
| `tools/dex_dump.py` | **dex 提取脚本**：列出类 / 方法 / 尝试还原浮点常量。逆向时用到的工具的最小整理版（依赖 `androguard`） |

---

## 六、参数总表（全部从 APK 字节码还原）

| 参数 | 默认值 | 说明 |
|---|---|---|
| `gainX` | 2.5 | 归一化偏移 → 角度的放大系数 |
| `emaAlpha` | 0.35（中档 0.40） | EMA 平滑系数，越小越稳越迟钝 |
| `deadZoneDeg` | 2.5° | 死区，\|yaw\| 小于此值视为正视 |
| `minOpenRatio` | 0.12 | 开合像素 < 0.12×眼宽 → 该眼丢弃 |
| `minEyePx` | 14 px | 单眼最小像素宽度 |
| `blinkHoldMs` | 250 ms | 眨眼保持时长 |
| `toleranceDeg` | 8° | 容差档位：3 / 5 / 8 / 12 / 16 / 20 |
| `smoothSteps` | 0.55 / 0.40 / 0.28 / 0.18 | 平滑档：高 / 中 / 低 / 很慢 |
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

## 七、目录结构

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
│   ├── res/values/                  # strings / themes
│   └── AndroidManifest.xml
├── docs/
│   ├── ALGORITHM.md                 # 算法细节与公式推导
│   ├── ARCHITECTURE.md              # 架构与数据流
│   ├── REVERSE_ENGINEERING.md       # 逆向过程与还原方法
│   └── images/
│       └── story.svg                # README 配图（项目初衷）
├── original/
│   ├── README.md                    # APK 说明 + 复核逆向的步骤
│   └── base.apk.sha256              # SHA-256 校验（APK 本体在 Release）
├── tools/
│   └── dex_dump.py                  # dex 提取脚本（逆向工具）
├── REVERSE_NOTES.md                 # 逆向发现 + 已知差异
├── BUILD.md                         # 构建与运行说明
├── LICENSE                          # MIT
└── README.md                        # 本文件
```

---

## 八、构建与运行

### 前置条件

- Android Studio（或 Android SDK 34 + Gradle 8.x）
- JDK 17
- **真机**（模拟器没有可用的摄像头/震动）

### 步骤

```bash
# 1. 克隆
git clone https://github.com/DYQ-CC/gaze-guide.git
cd gaze-guide

# 2. 放入模型文件（3.7 MB）
mkdir -p app/src/main/assets
# 方式 A：从 Release 下载原始 APK 再解出（见 §4.5）
curl -L -o base.apk https://github.com/DYQ-CC/gaze-guide/releases/download/v1.0-original-apk/base.apk
unzip -j base.apk assets/face_landmarker.task -d app/src/main/assets/

# 方式 B：从 MediaPipe 官方下载
# curl -L -o app/src/main/assets/face_landmarker.task \
#   https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task

# 3. 补 Gradle 配置（app/build.gradle、settings.gradle、gradlew）—— 见 BUILD.md
# 4. 连接真机，运行
```

> 本仓库只含 `app/src/main` 源码与文档。首次打开需按 `BUILD.md` 补
> `app/build.gradle` 中的依赖声明（MediaPipe Tasks Vision、CameraX 1.3.4、AppCompat 1.7.0）。
> 核心算法（`GazeCore.kt`、`VibeController.kt`、`HeadFeature.kt`）已按字节码逐条指令还原，
> 参数与公式与原版一致。

### 验证清单

1. 对准脸部 → 预览出现绿框（眼部）+ 橙点（虹膜）
2. 正视镜头 → 底部角度条指针落在绿区 → **不震动**
3. 眼睛往右看 → 指针右移出绿区 → 开始震动，越偏越急
4. 拖动角度条两侧绿色手柄 → 调容差（3°~20°）
5. 点「摆动自检」→ 3 秒内左右转头 → 看 `σ` 是否变小
6. （可选）录像 → 需要按 `REVERSE_NOTES.md` 第 2 条接入 `UseCaseGroup`

---

## 九、已知差异与注意事项

详见 `REVERSE_NOTES.md`。要点：

1. **ML Kit 兜底未启用** — 原版把 ML Kit 作为 MediaPipe 连续失败的后备，
   但本构建的 `switchToMlKit()` 实际只打了个日志（原 APK 的 `MlKitEngine`
   是 `companion object` 里一个未实现的占位）。**我们没有伪造一个不存在的引擎。**
2. **录像组件在重建版中未接入 `UseCaseGroup`** — `VideoRecorder.buildCapture()`
   需要在 `startCamera()` 里加入 `UseCaseGroup` 才生效，当前未接（一行代码，见 BUILD.md）。
3. **`ImageRotation` 只用于绘制坐标还原** — 算法的 `s` 值基于直立坐标系，
   不受旋转影响；绘制叠加层时才需要它。
4. 原版 `debuggable=true`、`allowBackup=true`，重建版已关闭。
5. 原版申请了 `INTERNET` 权限（依赖带入），重建版可按需移除 —— 若移除后
   MediaPipe 报错则保留。

---

## 十、这个项目还可以做什么

- [ ] 补 `app/build.gradle` + `gradlew`，让仓库能直接 `./gradlew assembleDebug`
- [ ] 补 `mipmap` 应用图标（重建版暂用默认）
- [ ] 接入录像的 `UseCaseGroup`（一行）
- [ ] 移植到 iOS / 微信小程序（算法是纯几何计算，可翻译为 JS）
- [ ] 支持**上下偏**的震动编码（当前只看水平偏航角）
- [ ] 增加**多人**场景下的目标锁定（当前假设画面里只有一个人）
- [ ] 用真实盲人用户做可用性测试 —— **这是最重要的一项**

---

## 十一、致谢与许可

- **算法与设计**：源自原应用 `com.lixhere.gaze`（`LIXLINKSHere`）的作者。
  本仓库只做技术还原与无障碍方向的整理；原作者与版权归原开发者所有。
- **MediaPipe**：Google AI Edge，Apache-2.0。
- **CameraX**：AndroidX，Apache-2.0。
- **许可证**：MIT License（见 `LICENSE`）。

---

## 为什么做这个

> **「让每一个人都有尊严地活着。」**

录口播视频时，不敢直视镜头是一个很小但很真实的问题。
对视力障碍者它更严重 —— 他们看不见自己的眼神。

这个应用不炫技、不联网、不需要注册，只做一件事：

**用一下震动，帮你把目光叫回镜头。**
