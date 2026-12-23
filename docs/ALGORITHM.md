# 算法细节

> 全部公式由 APK 字节码逐条指令还原，变量名与原类字段一致。

## 1. 眼睛特征 s

对每只眼，取外眼角 `outerX`、内眼角 `innerX`、虹膜中心 `irisX`：

```
w    = |outerX - innerX|            // 眼宽（像素）
mid  = (outerX + innerX) / 2        // 眼角中点（"坐标系原点"）
s_i  = -(irisX - mid) / w           // 归一化水平偏移
```

判定有效条件（两道门）：

```
w  >= minEyeWidthNorm          // 眼宽足够大（默认 minEyePx/frameW）
openPx >= minOpenRatio * w     // 睁开程度足够（默认 0.12）
```

不满足则丢弃该眼。两只眼都丢弃 → 进入 `holdOrInvalid`。

### 为什么是负号

`outerX` 是画面左侧眼角，`innerX` 是靠近鼻子的那一侧。
虹膜往画面右偏时 `irisX > mid`，`s_i` 为负。取负号使
`s > 0` 表示「偏画面右」，与直觉一致。

## 2. 双眼融合

```
sx = (Σ s_i / 有效眼数) * gainX       // gainX = 2.5
```

一只眼可用就用一只（`eyeUsed=1`），两只都可用取平均（`eyeUsed=2`）。

## 3. 头补偿

```
nx = (noseX - (aOuterX + bOuterX)/2) / |bOuterX - aOuterX|
sx' = sx + c1 * nx
```

- `nx` 由 `HeadFeature.nx()` 计算，两眼外眼角间距 < 0.01 时返回 0（正侧脸，防除零）
- `c1` 来自摆头自检的最小二乘拟合（见 §6）
- `headComp=false` 时 `c1` 项为 0

## 4. 平滑与限幅

```
v = clamp(sx', -0.95, 0.95)
ema = emaAlpha*v + (1-emaAlpha)*ema        // 首次直接取 v
```

`emaAlpha` 档位：高 0.55 / 中 0.40 / 低 0.28 / 很慢 0.18。
越小越稳但越迟钝；默认「中」。

## 5. 角度映射

### 5.1 无标定（默认路径）

```
yaw = signOut * asin(clamp(ema, -0.95, 0.95)) * 57.29578
```

`asin` 来自针孔近似：`sin(θ) ≈ x / (D·tan(FOV/2))`，
而 `s` 正是 `x / D` 的归一化量，故 `θ ≈ asin(s)`。

### 5.2 有标定（分段线性）

当锚点 ≥ 3 且单调时，用 `anchF → anchD` 做分段线性插值：

```
f ≤ f0          → d0
f ≥ f[n-1]      → d[n-1]
fi < f ≤ f[i+1] → di + (f-fi)/(f[i+1]-fi) * (d[i+1]-di)
```

锚点加入时插入排序保持 `f` 升序；`recomputeMono()` 检查 `d` 是否严格单调
（相邻差全 >1e-6 或全 <-1e-6），不单调则回退到 `asin`。
每个锚点可来自「用户正视 / 左 / 右 / 上 / 下」的采样标定。

## 6. 摆头自检（最小二乘）

采样 `(sx, nx)`，累计：

```
n, Σsx, Σsx², Σnx, Σnx², Σ(sx·nx)
```

结束时（`swN ≥ 20` 且 `swMax - swMin ≥ 0.05`）：

```
meanNx = Σnx/n,  meanSx = Σsx/n
varN   = Σnx²/n - meanNx²
cov    = Σ(sx·nx)/n - meanNx·meanSx
slope  = cov / varN
c1     = clamp(-slope, -1, 2)
```

效果评估：

```
sigmaBefore = sqrt(Σsx²/n - meanSx²) * 57.29578          // 补偿前角度标准差
after       = varS + 2·c1·cov + c1²·varN
sigmaAfter  = sqrt(max(after,0)) * 57.29578              // 补偿后
```

`c1 = 0` 表示本次无效（样本不足 / 头没摆动 / 方差过小）。

## 7. 死区与方向

```
side =  yaw >  deadZoneDeg  → +1（偏右）
        yaw < -deadZoneDeg  → -1（偏左）
        否则               →  0（正视）
```

`deadZoneDeg` 默认 2.5°。

## 8. 丢失保持

```
if hasHeld && ts - lastTs <= blinkHoldMs   // 默认 250ms
    yaw = heldYaw; valid = true; holding = true
else
    yaw = 0; valid = false; holding = false; emaInit = false
```

## 9. 震动调制

```
excess = |yaw| - toleranceDeg        // 超出容差
excess <= 0            → stop()
k    = clamp(excess / 25, 0, 1)
freq = 24·k + 4                       // Hz
amp  = clamp(60 + 195·k, 0, 255)
```

波形：

```
period = clamp(1000 / freq, 20, 400)  ms
on     = clamp(period * 0.30, 8, 200) ms
off    = max(period - on, 8)          ms
VibrationEffect.createWaveform([on, off], repeat=0)
```

降频：`|freq - lastFreq| / max(lastFreq, 0.001) < 0.08` 时不重建波形。

## 10. 角度条映射

```
x(deg) = width/2 + width/2 * clamp(deg / 30, -1, 1)
deg(x) = (x - width/2) / (width/2) * 30
```

量程 ±30°，容差手柄可拖动（3°~20°）。

## 11. 数值表

| 常量 | 值 | 来源 |
|---|---|---|
| gainX | 2.5 | `1075838976` |
| emaAlpha(默认) | 0.35 | `1051931443` |
| deadZoneDeg | 2.5 | 同 gainX |
| minOpenRatio | 0.12 | `1039516303` |
| minEyePx | 14.0 | `1096810496` |
| blinkHoldMs | 250 | `const-wide/16 250` |
| clamp 范围 | ±0.95 | `1064514355` / `-1082969293` |
| RAD2DEG | 57.29578 | `1113927393` |
| 满幅偏离 | 25.0 | `1103626240` |
| 基准频率 | 4.0 | `1082130432` |
| 频率斜率 | 24.0 | `1103101952` |
| 基准振幅 | 60 | `const/16 60` |
| 振幅斜率 | 195 | `const/16 195` |
| 占空比 | 0.30 | `1050253722` |
| 容差默认 | 8.0 | `1090519040` |
| 缩放上限(° ) | 30.0 | `1106247680` |
