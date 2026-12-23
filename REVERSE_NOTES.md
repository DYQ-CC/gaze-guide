# 逆向发现与原版行为对照

## 原版行为要点（从字节码确认）

### 界面元素（`activity_main.xml`）

- 顶栏：状态点 + 状态文字（"正在启动"）+ 引擎名
- 中部：`tvYaw` 大号角度 + `tvDir` 方向（"偏右"/"偏左"/"范围内"）
- 底部：`GazeBarView` 角度条
- 按钮行：震动开/关、平滑档、容差档、头补偿、GPU、摆动自检
- 更多面板：录像按钮 + 录制状态

### 按钮行为

| 按钮 | 行为 |
|---|---|
| 震动 | 开关震动；关闭时立即 `stop()` |
| 平滑 | 循环切换 高→中→低→很慢（emaAlpha 0.55→0.40→0.28→0.18） |
| 容差 | 循环切换 3→5→8→12→16→20 度 |
| 头补偿 | 开关 `headComp` |
| GPU | 切换 MediaPipe delegate（GPU/CPU） |
| 摆动自检 | 点一次开始 3 秒采样，再点一次结算 `c1` 并提示 σ 变化 |
| 录像 | 开始/停止录制，保存到相册 |

### 持久化

`SharedPreferences` 文件名 `lix_prefs_v3`，保存：
`c1`、`headComp`、`emaAlpha`、`tolerance`、`vibeEnabled`、`smoothIdx`、`tolIdx`。

### 诊断 HUD

格式串（原版）：
```
"eye %+.1f  eyes %d  %s"          // 眼球角、有效眼数、是否虹膜
"成功 %d · 无脸 %d · 异常 %d · %.0fms · %s"
```
重建版保持一致。

---

## 重建时的已知差异

### 1. ML Kit 兜底未实现

原 APK 的 `MlKitEngine`：

```kotlin
// 反编译结果：REAL$delegate 指向一个空 lambda
MlKitEngine.REAL = { ... }  // 无实际内容
```

`GazeAnalyzer.switchToMlKit()` 只做 `mpFailStreak=0; status="未启用ML Kit"`。
重建版如实保留这一行为 —— **没有伪造一个不存在的兜底引擎**。

### 2. 录像未接入 UseCaseGroup

原版 `VideoRecorder.buildCapture()` 返回 `VideoCapture`，但
`startCamera()` 的 `UseCaseGroup` 只加了 `preview` 和 `analysis`
（重建版按此还原）。若要启用录像，需要：

```kotlin
val group = UseCaseGroup.Builder()
    .addUseCase(preview)
    .addUseCase(analysis)
    .addUseCase(recorder.buildCapture())   // ← 补这一行
    .build()
```

并处理 `RECORD_AUDIO` 权限（原版有 `permAudio` 申请）。

### 3. 镜像方向

前置摄像头预览默认镜像。重建版 `GazeOverlay.mirrored = true`，
坐标按 `1 - x` 翻转。若用后置摄像头需改为 `false`。

### 4. 旋转策略

原版 `MediaPipeEngine` 有 `rotStrategy`（0=按 CameraX 角度转正，1=不旋转），
连续 15 帧无人脸时自动翻转。重建版保留该逻辑。

### 5. 未复制的资源

- `mipmap-*` 里的应用图标（用默认图标代替）
- `custom_dialog.xml`（原版有一个自定义对话框，重建版未使用）
- 主题 `@style` 与颜色资源（重建版直接内联颜色值）

---

## 未修改但值得注意的原版设计

1. **`debuggable=true`、`allowBackup=true`** —— 发布版应关闭。
2. **`INTERNET` 权限** —— 应用本身不联网，是 MediaPipe/Play 服务依赖带入的。
   重建版可按需移除（若移除后 MediaPipe 报错则保留）。
3. **`CrashReporter` 写私有目录** —— 不涉及外传，隐私友好。
4. **录像默认不启动** —— 只有用户点录像按钮才录，符合"不默认留存"的原则。
