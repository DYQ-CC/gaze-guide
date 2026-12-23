# 原始 APK（逆向来源）

这里存放**被逆向的原始安装包**的说明与校验，供任何人复核、复现本仓库的还原过程。

## 下载

APK 本体（54 MB）作为 **GitHub Release 附件**分发，不在 git 仓库里
（避免每次 `git clone` 都拖 54 MB）：

> **https://github.com/DYQ-CC/gaze-guide/releases/download/v1.0-original-apk/base.apk**
>
> Release 页：https://github.com/DYQ-CC/gaze-guide/releases

## 文件

| 文件 | 说明 |
|---|---|
| `base.apk.sha256` | SHA-256 校验值（下载后用） |
| `README.md` | 本说明 |

下载的 `base.apk` 放到这个目录后校验：

```bash
cd original
sha256sum -c base.apk.sha256
# 期望输出：base.apk: OK
# SHA-256: ba3ec34d8b08e33811069f4d8f116710e98b4e59ff8dc338da6421b250e37c3a
# MD5    : 16602df1cfd0ec5d3f26a52ab7ff8e06
```

> 原名 `base.apk.1` —— 通过微信接收时被系统加了 `.1` 后缀，改回 `base.apk` 即可安装。
> 下载到的原始字节未做任何修改。

## 基本信息

| 项 | 值 |
|---|---|
| 包名 | `com.lixhere.gaze` |
| 应用名 | `LIXLINKSHere` |
| 版本名 / 版本号 | `3.9-video` / `1` |
| 文件大小 | 56,797,344 字节 |
| minSdk / targetSdk / compileSdk | 24 / 34 / 34 |
| 入口 Activity | `com.lixhere.gaze.MainActivity` |
| 模型 | `assets/face_landmarker.task`（3,758,596 字节） |
| dex 数量 | 9 个 |
| 原生库 | `arm64-v8a` / `armeabi-v7a` / `x86` / `x86_64` |

## 权限

| 权限 | 用途 |
|---|---|
| `CAMERA` | 前置摄像头实时分析 |
| `VIBRATE` | 核心反馈通道（变频震动） |
| `RECORD_AUDIO` | 可选录像功能录制声音 |
| `INTERNET` | MediaPipe/Play 服务依赖带入（应用自身不发网络请求） |
| `ACCESS_NETWORK_STATE` | 同上 |

## 想自己复核逆向过程？

按 `docs/REVERSE_ENGINEERING.md` 里的步骤走一遍即可，主要步骤：

```bash
# 1. 解包
unzip base.apk -d apk_extracted

# 2. 看包结构（业务代码集中在 classes2~8，约 140KB）
ls -la apk_extracted/classes*.dex

# 3. 用 androguard 读字节码（比 jadx 省内存）
pip install androguard
python tools/dex_dump.py apk_extracted/classes6.dex --methods
python tools/dex_dump.py apk_extracted/classes6.dex --consts
python tools/dex_dump.py apk_extracted/classes6.dex --class Lcom/lixhere/gaze/core/GazeCore;

# 4. 解码 AndroidManifest / 布局
python -c "
from androguard.core.axml import AXMLPrinter
print(AXMLPrinter(open('apk_extracted/AndroidManifest.xml','rb').read()).get_xml().decode('utf-8','replace'))
"
```

## 版权说明

这个 APK 是**原作者的作品**，不是本仓库的产物。

把它放进仓库，是为了让「逆向还原」这件事可被复核 —— 任何人都可以拿原始
二进制和还原出来的源码对照，确认我们没有凭空编造算法。
若原作者认为不妥，可以随时要求移除。
