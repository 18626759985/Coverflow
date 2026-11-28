package wza.Cover.flow;

import android.graphics.Bitmap;
import android.graphics.Color;

/**
 * 从封面位图里取一个适合做封面流背景的主题色。
 *
 * <p>做法是稀疏采样后按饱和度加权求平均，再把结果压暗到「深色背景」的亮度区间：
 * 浅色封面（白底专辑）不会把背景染成刺眼的亮色，深色封面也不会让背景与纯黑
 * 难以区分。全部计算在一次遍历里完成，只在切歌时调用一次。</p>
 *
 * <p>由设置里的「封面流背景 → 动态跟随当前播放歌曲的封面主题色」使用，
 * 见 {@link PlayerPreferences#getCoverFlowBackground}。</p>
 */
public final class CoverFlowPalette {

    /** 采样步长（像素）：640px 的封面约取 1600 个样本，足够稳定又几乎不耗时。 */
    private static final int SAMPLE_STEP = 16;
    /** 平均色向黑色混合的比例：越大越暗。 */
    private static final float DARKEN = 0.58f;
    /** 背景色亮度上限（0 ~ 255）：再亮就会压过封面。 */
    private static final float MAX_LUMA = 64f;
    /** 亮度下限：太暗时与纯黑没区别，动态效果看不出来。 */
    private static final float MIN_LUMA = 18f;
    /** 几乎全透明的像素不参与统计。 */
    private static final int ALPHA_FLOOR = 0x40;

    private CoverFlowPalette() {
    }

    /**
     * 取封面主题色。
     *
     * @param bitmap 封面位图（可为 null）
     * @return 不透明的深色 ARGB；无法计算时返回 0（调用方应按纯黑处理）
     */
    public static int themeColorFrom(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) {
            return 0;
        }
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        if (width <= 0 || height <= 0) {
            return 0;
        }
        double weightSum = 0d;
        double redSum = 0d;
        double greenSum = 0d;
        double blueSum = 0d;
        for (int y = SAMPLE_STEP / 2; y < height; y += SAMPLE_STEP) {
            for (int x = SAMPLE_STEP / 2; x < width; x += SAMPLE_STEP) {
                int color;
                try {
                    color = bitmap.getPixel(x, y);
                } catch (RuntimeException e) {
                    // 位图被回收 / 硬件位图无法逐像素读取：按无法计算处理
                    return 0;
                }
                if ((color >>> 24) < ALPHA_FLOOR) {
                    continue;
                }
                int red = (color >> 16) & 0xFF;
                int green = (color >> 8) & 0xFF;
                int blue = color & 0xFF;
                int max = Math.max(red, Math.max(green, blue));
                int min = Math.min(red, Math.min(green, blue));
                // 饱和度高的像素更能代表封面的「颜色」；纯白 / 纯灰像素只保留很小的权重
                float saturation = max <= 0 ? 0f : (max - min) / (float) max;
                double weight = 0.25d + saturation * 1.75d;
                weightSum += weight;
                redSum += red * weight;
                greenSum += green * weight;
                blueSum += blue * weight;
            }
        }
        if (weightSum <= 0d) {
            return 0;
        }
        int red = (int) Math.round(redSum / weightSum * DARKEN);
        int green = (int) Math.round(greenSum / weightSum * DARKEN);
        int blue = (int) Math.round(blueSum / weightSum * DARKEN);
        float luma = 0.299f * red + 0.587f * green + 0.114f * blue;
        float scale = 1f;
        if (luma > MAX_LUMA) {
            scale = MAX_LUMA / luma;
        } else if (luma > 0f && luma < MIN_LUMA) {
            scale = MIN_LUMA / luma;
        }
        if (scale != 1f) {
            red = Math.min(255, Math.round(red * scale));
            green = Math.min(255, Math.round(green * scale));
            blue = Math.min(255, Math.round(blue * scale));
        }
        return Color.rgb(red, green, blue);
    }
}
