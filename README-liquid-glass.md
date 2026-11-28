# CoverFlazw 4.0.4 · 液态玻璃改造说明

本次只改了「液态玻璃」这一层的渲染与交互，播放、歌词、在线源、封面流等逻辑未动。

## 改了什么

### 1. 新增 `LiquidGlassShader.java`（Android 13+ 真实折射）
普通玻璃拟态是「模糊 + 半透明遮罩」，看起来像磨砂塑料；液态玻璃的关键在于**边缘的光学形变**。这个类用 AGSL（RuntimeShader）做了一次物理近似：

| 效果 | 实现 |
| --- | --- |
| 边缘折射 | 用圆角矩形 SDF 求边缘法线，在倒角区间内沿法线向内偏移采样坐标 |
| 径向透镜 | 在倒角区间内沿径向轻微放大（`RADIAL_MAG = 0.11`），边缘内容被"折"进来 |
| RGB 色散 | R/G/B 三通道用不同偏移强度采样，边缘出现彩虹色边 |
| 方向性高光 | 法线与光向（左上）做高光项，只有朝向光源的边缘亮起 |
| 厚度感 | 顶部润光 + 底部压暗 + 圆角抗锯齿（由 SDF 直接输出 alpha） |

### 2. `LiquidGlassView` 重写渲染与交互
- 底图从「1/10 直接拉伸」改为「1/10 缩小 → 1/2 回放大」两次双线性缩放，近似高斯模糊，**只在封面/尺寸变化时算一次**，绘制期零分配。
- 按下时：整体收缩 3%、圆角 +3dp、折射强度 ×1.45；抬起回弹（Overshoot 过冲），模拟玻璃被按压的弹性。
- 描边改成左上强、右下弱的渐变 + 顶部 1dp 内高光，交代玻璃厚度。
- 遮罩仍按封面亮度自适应（亮封面 45% 暗遮罩 / 暗封面 30%），保证文字可读性不倒退。

### 3. 三档兼容（关键）
| 系统 | 表现 |
| --- | --- |
| Android 13+（API 33） | 完整折射 + 色散 + 高光（硬件加速画布才启用） |
| Android 12（API 31–32） | 柔化底图 + 轻微放大 + 遮罩 + 润光 + 描边 |
| Android 9–11（API 28–30） | 同上，额外压暗一层掩盖降采样痕迹 |

着色器放在独立类里、只被静态调用，并用 `try/catch` + `disabled` 标志兜底：机型不支持或编译失败时**自动退回软件路径**，不会出现整块面板消失或每帧重试掉帧。

## 想调参数的话
改 `LiquidGlassView` 顶部常量即可，不用碰着色器：

```java
private static final float BEVEL_DP = 16f;   // 折射发生的那圈宽度
private static final float REFRACT_DP = 9f;  // 折射位移，越大越"弯"
private static final float DISPERSION = 0.26f; // 色散强度
private static final float SPECULAR = 0.42f;   // 边缘高光
private static final float GLOSS = 0.10f;      // 顶部润光
```

模糊强度在 `rebuildBlurredBackdrop()` 里的 `width / 10`：数字越大越糊（1/14 接近原来的磨砂，1/5 接近原图的通透）。

## 构建
```
./build.sh
```
无 Gradle，链路是 aapt2 → javac → d8 → zipalign → apksigner，产物为本目录下的 `CoverFlazw-4.0.4-liquidglass.apk`。

## 签名（重要）
原 `CoverFlazw-4.0.3.apk` 用的是 `CN=Android Debug` 的调试证书，本机没有对应私钥，**新包签名与旧包不一致**，覆盖安装会报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，需要先卸载旧版再装。

本次签名用的 keystore 已放在 `signing/coverflazw.jks`（别名 `coverflazw`，口令 `coverflazw`）。以后每次迭代都用它签名，就能直接覆盖升级，不必再卸载。
