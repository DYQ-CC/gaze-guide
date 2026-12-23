# 构建与运行

## 环境

- Android Studio（推荐）或 Android SDK 34 + Gradle 8.x
- JDK 17
- 真机（模拟器没有可用的摄像头/震动）

## 步骤

### 1. 准备模型文件

`assets/face_landmarker.task` 不在仓库里（3.7MB 二进制）。
下载后放到：

```
app/src/main/assets/face_landmarker.task
```

来源（任选其一）：

```bash
# 官方
curl -L -o app/src/main/assets/face_landmarker.task \
  https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task

# 或从原 APK 解出（本仓库的逆向来源）
unzip -j base.apk.1 assets/face_landmarker.task -d app/src/main/assets/
```

### 2. 补 Gradle 配置

本仓库只含 `app/src/main` 源码，首次打开需补：

`app/build.gradle`（关键依赖）：

```gradle
android {
    namespace 'com.lixhere.gaze'
    compileSdk 34
    defaultConfig {
        applicationId "com.lixhere.gaze"
        minSdk 24
        targetSdk 34
        versionCode 1
        versionName "3.9-video"
    }
    aaptOptions { noCompress "task" }   // 模型文件不能被压缩
}

dependencies {
    implementation 'androidx.appcompat:appcompat:1.7.0'
    implementation 'androidx.constraintlayout:constraintlayout:2.1.4'
    implementation 'androidx.camera:camera-core:1.3.4'
    implementation 'androidx.camera:camera-camera2:1.3.4'
    implementation 'androidx.camera:camera-lifecycle:1.3.4'
    implementation 'androidx.camera:camera-view:1.3.4'
    implementation 'androidx.camera:camera-video:1.3.4'
    implementation 'com.google.mediapipe:tasks-vision:0.10.14'
}
```

`settings.gradle` 加 `maven { url 'https://jitpack.io' }` 与 `google()`、`mavenCentral()`。

### 3. 运行

连接真机 → Run。首次启动会申请相机权限。

## 验证

1. **对准脸部**：前摄对准自己，预览里出现绿框（眼部）+ 橙点（虹膜）
2. **正视**：看镜头 → 底部角度条指针落在绿色区间内 → 不震动
3. **偏离**：眼睛往右看 → 指针右移出绿区 → 开始震动，越偏越急
4. **容差**：拖动角度条两侧的绿色手柄调容差（3~20°）
5. **头补偿**：点头补偿 → 点「摆动自检」→ 3 秒内左右转头 → 看 σ 变化
6. **录像**（可选）：需要先按 REVERSE_NOTES 第 2 条接入 UseCaseGroup

## 常见问题

| 现象 | 原因 | 处理 |
|---|---|---|
| 一直 "NO FACE" | 光线太暗 / 脸太小 / 模型没放对 | 检查 assets、调亮光线、靠近镜头 |
| 没有虹膜（"无虹膜"） | 模型不是 478 点版本 | 换官方 float16 模型 |
| 不震动 | 容差太大 / 震动被关 | 调小容差、确认「震动 开」 |
| 一偏就误报 | 平滑档太低 / 容差太小 | 调高平滑档、放大容差 |
| 编译报缺 import | 重建源码需补少量依赖 | 按报错补 `androidx.camera.*` 等 |
