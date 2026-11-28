package wza.Cover.flow;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RuntimeShader;
import android.graphics.Shader;

import java.util.IdentityHashMap;

/**
 * Android 13（API 33）以上的 AGSL 液态玻璃着色器。
 *
 * 与「模糊 + 半透明遮罩」的普通玻璃拟态不同，这里做的是真实的光学近似：
 * 1. 用圆角矩形的有符号距离场（SDF）求出边缘法线；
 * 2. 在边缘倒角区间内做两件事：按法线向内偏移采样坐标（折射），
 *    同时沿径向轻微放大（边缘透镜）——只有靠近边缘的一圈参与形变，内部保持原样；
 * 3. R / G / B 三个通道用不同强度偏移，产生边缘色散；
 * 4. 用 2D 法线与光向做高光项，只在朝向光源的边缘亮起；
 * 5. 叠加顶部润光与底部压暗，交代玻璃的厚度。
 *
 * 只在本类里引用 API 33 的 RuntimeShader，调用方用 SDK 判断包住静态调用，
 * 与工程里 GlassBlurApi31 的做法一致，低版本不会加载到这些类。
 */
final class LiquidGlassShader {

    /** 边缘径向放大量：只有倒角区间参与，制造透镜感。 */
    private static final float RADIAL_MAG = 0.11f;

    private static final String AGSL =
            "uniform shader uImage;\n"
            + "uniform float2 uSize;\n"
            + "uniform float uRadius;\n"
            + "uniform float uBevel;\n"
            + "uniform float uRefract;\n"
            + "uniform float uDisp;\n"
            + "uniform float2 uLight;\n"
            + "uniform float uSpecular;\n"
            + "uniform float uGloss;\n"
            + "uniform float4 uTint;\n"
            + "\n"
            + "float sdRoundRect(float2 p, float2 b, float r) {\n"
            + "    float2 q = abs(p) - b + r;\n"
            + "    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;\n"
            + "}\n"
            + "\n"
            + "half4 main(float2 fc) {\n"
            + "    float2 hc = uSize * 0.5;\n"
            + "    float2 p = fc - hc;\n"
            + "    float d = sdRoundRect(p, hc, uRadius);\n"
            + "    // 解析法线：中央差分在圆角内侧的对角线上会出现方向突变（画出一道硬线）\n"
            + "    float2 q = abs(p) - hc + uRadius;\n"
            + "    float2 n = float2(0.0, 0.0);\n"
            + "    if (q.x > 0.0 && q.y > 0.0) {\n"
            + "        n = normalize(float2(sign(p.x) * q.x, sign(p.y) * q.y));\n"
            + "    } else if (q.x > 0.0) {\n"
            + "        n = float2(sign(p.x), 0.0);\n"
            + "    } else if (q.y > 0.0) {\n"
            + "        n = float2(0.0, sign(p.y));\n"
            + "    }\n"
            + "    float depth = clamp(-d / max(uBevel, 1.0), 0.0, 1.0);\n"
            + "    float lens = 1.0 - smoothstep(0.0, 1.0, depth);\n"
            + "    float s = lens * lens;\n"
            + "    float2 uvBase = hc + (fc - hc) * (1.0 - " + RADIAL_MAG + " * s) - n * (uRefract * s);\n"
            + "    float2 uvR = hc + (fc - hc) * (1.0 - " + RADIAL_MAG + " * (1.0 + uDisp) * s) - n * (uRefract * (1.0 + uDisp) * s);\n"
            + "    float2 uvB = hc + (fc - hc) * (1.0 - " + RADIAL_MAG + " * (1.0 - uDisp) * s) - n * (uRefract * (1.0 - uDisp) * s);\n"
            + "    float3 col = float3(float(uImage.eval(uvR).r),\n"
            + "                        float(uImage.eval(uvBase).g),\n"
            + "                        float(uImage.eval(uvB).b));\n"
            + "    float ta = uTint.a;\n"
            + "    col = col * (1.0 - ta) + uTint.rgb * ta;\n"
            + "    float2 L = normalize(uLight);\n"
            + "    // 高光只落在倒角带内，否则整条 90px 法线区都会被点亮，出现一条硬边亮带\n"
            + "    float spec = pow(max(dot(n, L), 0.0), 3.0) * lens;\n"
            + "    col = col + float3(spec * uSpecular);\n"
            + "    float gy = 1.0 - clamp(fc.y / max(uSize.y * 0.42, 1.0), 0.0, 1.0);\n"
            + "    col = col + float3(uGloss * gy * gy);\n"
            + "    float shade = clamp((fc.y / max(uSize.y, 1.0) - 0.62) / 0.38, 0.0, 1.0);\n"
            + "    col = col * (1.0 - shade * 0.16);\n"
            + "    float alpha = clamp(0.5 - d, 0.0, 1.0);\n"
            + "    return half4(half(col.r), half(col.g), half(col.b), half(alpha));\n"
            + "}\n";

    private static LiquidGlassShader instance;
    /** 编译/绘制失败后置位，避免每帧重试刷日志、掉帧。 */
    private static boolean disabled;

    private final RuntimeShader shader;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    private final IdentityHashMap<Bitmap, BitmapShader> shaderCache =
            new IdentityHashMap<Bitmap, BitmapShader>();

    private LiquidGlassShader() {
        shader = new RuntimeShader(AGSL);
        paint.setShader(shader);
    }

    /**
     * 画一块液态玻璃。backdrop 是已柔化的底图（按整幅拉伸映射到控件），
     * 失败返回 false，由调用方退回软件路径。
     */
    static boolean draw(Canvas canvas, Bitmap backdrop, int width, int height, float radius,
                        float bevel, float refract, float dispersion, float specular,
                        float gloss, int tintColor, float lightX, float lightY) {
        if (disabled || backdrop == null || backdrop.isRecycled()
                || width <= 0 || height <= 0) {
            return false;
        }
        try {
            if (instance == null) {
                instance = new LiquidGlassShader();
            }
            instance.configure(backdrop, width, height, radius, bevel, refract, dispersion,
                    specular, gloss, tintColor, lightX, lightY);
            canvas.drawRect(0f, 0f, width, height, instance.paint);
            return true;
        } catch (Throwable t) {
            // 机型不支持 / 着色器编译失败：丢掉实例、关掉这条路径，避免整块面板消失。
            instance = null;
            disabled = true;
            return false;
        }
    }

    private void configure(Bitmap backdrop, int width, int height, float radius, float bevel,
                           float refract, float dispersion, float specular, float gloss,
                           int tintColor, float lightX, float lightY) {
        BitmapShader image = shaderCache.get(backdrop);
        if (image == null) {
            if (shaderCache.size() >= 4) {
                shaderCache.clear();
            }
            image = new BitmapShader(backdrop, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            shaderCache.put(backdrop, image);
        }
        matrix.setScale(backdrop.getWidth() / (float) width,
                backdrop.getHeight() / (float) height);
        image.setLocalMatrix(matrix);
        shader.setInputShader("uImage", image);

        shader.setFloatUniform("uSize", width, height);
        shader.setFloatUniform("uRadius", Math.max(0f, radius));
        shader.setFloatUniform("uBevel", Math.max(1f, bevel));
        shader.setFloatUniform("uRefract", Math.max(0f, refract));
        shader.setFloatUniform("uDisp", Math.max(0f, dispersion));
        shader.setFloatUniform("uLight", lightX, lightY);
        shader.setFloatUniform("uSpecular", Math.max(0f, specular));
        shader.setFloatUniform("uGloss", Math.max(0f, gloss));
        shader.setFloatUniform("uTint",
                Color.red(tintColor) / 255f,
                Color.green(tintColor) / 255f,
                Color.blue(tintColor) / 255f,
                Color.alpha(tintColor) / 255f);
    }
}
