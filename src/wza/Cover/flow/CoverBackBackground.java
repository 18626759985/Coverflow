package wza.Cover.flow;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;

/**
 * 集成模式「封面背面」播放控制面板的背景生成器。
 *
 * <ul>
 *     <li>{@link #MODE_SOLID}：纯色底板（默认，不生成位图，由面板自身背景负责）；</li>
 *     <li>{@link #MODE_BLUR}：把封面降采样后做多次箱式模糊，再放大铺满面板；</li>
 *     <li>{@link #MODE_MIRROR}：把封面铺在上半段，下半段画它的上下镜像，形成轴对称。</li>
 * </ul>
 *
 * <p>两种位图背景最后都会叠一层半透明黑（{@link #SCRIM_COLOR}），
 * 保证面板上的歌曲名、歌词与进度条依然清晰可读。所有方法都做了内存兜底：
 * 失败时返回 null，调用方退回纯色底板即可，不会影响面板的可用性。
 */
public final class CoverBackBackground {

    /** 面板背景：纯色底板（默认）。 */
    public static final int MODE_SOLID = 0;
    /** 面板背景：封面高斯模糊。 */
    public static final int MODE_BLUR = 1;
    /** 面板背景：封面上下轴对称（关于水平中轴镜像）。 */
    public static final int MODE_MIRROR = 2;

    /** 模糊前的降采样长边上限（像素）：越小越快，96 已足够铺满方形封面。 */
    private static final int BLUR_SAMPLE_SIZE = 96;
    /** 箱式模糊半径（像素，作用于降采样后的图）。 */
    private static final int BLUR_RADIUS = 6;
    /** 箱式模糊遍数：多遍近似高斯分布。 */
    private static final int BLUR_PASSES = 3;
    /** 叠在背景上的遮罩：约 70% 黑，保证文字可读。 */
    private static final int SCRIM_COLOR = 0xB3000000;

    private CoverBackBackground() {
    }

    /**
     * 生成面板背景位图。
     *
     * @param cover        封面位图（可为 null）
     * @param width        面板宽度（像素）
     * @param height       面板高度（像素）
     * @param mode         背景样式，见 {@link #MODE_BLUR} / {@link #MODE_MIRROR}
     * @param cornerRadius 圆角半径（像素，与面板底板保持一致）
     * @return 背景位图；纯色模式、参数非法或内存不足时返回 null
     */
    public static Bitmap create(Bitmap cover, int width, int height, int mode,
            float cornerRadius) {
        if (cover == null || width <= 0 || height <= 0 || mode == MODE_SOLID) {
            return null;
        }
        Bitmap output = null;
        try {
            output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(output);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            if (mode == MODE_MIRROR) {
                drawMirror(canvas, cover, width, height, paint);
            } else {
                drawBlur(canvas, cover, width, height, paint);
            }
            paint.setShader(null);
            paint.setColor(SCRIM_COLOR);
            canvas.drawRect(0f, 0f, width, height, paint);
            if (cornerRadius > 0f) {
                roundCorners(canvas, width, height, cornerRadius);
            }
            return output;
        } catch (OutOfMemoryError e) {
            recycleQuietly(output);
            return null;
        } catch (RuntimeException e) {
            recycleQuietly(output);
            return null;
        }
    }

    /** 上下轴对称：上半段铺封面，下半段画它的上下镜像（关于水平中轴对称）。 */
    private static void drawMirror(Canvas canvas, Bitmap cover, int width, int height,
            Paint paint) {
        int half = Math.max(1, height / 2);
        int rest = Math.max(1, height - half);
        Rect src = centerCrop(cover, width, half);
        canvas.drawBitmap(cover, src, new Rect(0, 0, width, half), paint);
        canvas.save();
        canvas.translate(0f, half + rest);
        canvas.scale(1f, -1f);
        canvas.drawBitmap(cover, src, new Rect(0, 0, width, rest), paint);
        canvas.restore();
    }

    /** 高斯模糊：降采样 → 多遍箱式模糊 → 放大铺满面板。 */
    private static void drawBlur(Canvas canvas, Bitmap cover, int width, int height,
            Paint paint) {
        int sourceWidth = cover.getWidth();
        int sourceHeight = cover.getHeight();
        float scale = Math.min(1f,
                (float) BLUR_SAMPLE_SIZE / Math.max(sourceWidth, sourceHeight));
        int sampleWidth = Math.max(1, Math.round(sourceWidth * scale));
        int sampleHeight = Math.max(1, Math.round(sourceHeight * scale));
        Bitmap sample = Bitmap.createScaledBitmap(cover, sampleWidth, sampleHeight, true);
        boxBlur(sample, BLUR_RADIUS, BLUR_PASSES);
        Rect src = centerCrop(sample, width, height);
        canvas.drawBitmap(sample, src, new Rect(0, 0, width, height), paint);
        if (sample != cover) {
            recycleQuietly(sample);
        }
    }

    /** 计算「按目标宽高比填满」时应当从源图裁出的矩形（居中裁剪）。 */
    private static Rect centerCrop(Bitmap source, int targetWidth, int targetHeight) {
        int width = source.getWidth();
        int height = source.getHeight();
        float scale = Math.max((float) targetWidth / width, (float) targetHeight / height);
        int cropWidth = Math.min(width, Math.max(1, Math.round(targetWidth / scale)));
        int cropHeight = Math.min(height, Math.max(1, Math.round(targetHeight / scale)));
        int left = (width - cropWidth) / 2;
        int top = (height - cropHeight) / 2;
        return new Rect(left, top, left + cropWidth, top + cropHeight);
    }

    /** 把位图的四角切成圆角（与面板底板的 4dp 圆角一致）。 */
    private static void roundCorners(Canvas canvas, int width, int height, float radius) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        canvas.drawRoundRect(new RectF(0f, 0f, width, height), radius, radius, paint);
    }

    private static void recycleQuietly(Bitmap bitmap) {
        if (bitmap != null && !bitmap.isRecycled()) {
            bitmap.recycle();
        }
    }

    /** 可分离的箱式模糊：先横向再纵向，逐遍逼近高斯分布。 */
    static void boxBlur(Bitmap bitmap, int radius, int passes) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        if (width < 2 || height < 2 || radius < 1) {
            return;
        }
        int[] pixels = new int[width * height];
        int[] temp = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        for (int pass = 0; pass < passes; pass++) {
            blurHorizontal(pixels, temp, width, height, radius);
            blurVertical(temp, pixels, width, height, radius);
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
    }

    private static void blurHorizontal(int[] src, int[] dst, int width, int height,
            int radius) {
        int span = radius * 2 + 1;
        for (int y = 0; y < height; y++) {
            int row = y * width;
            long alpha = 0L;
            long red = 0L;
            long green = 0L;
            long blue = 0L;
            for (int i = -radius; i <= radius; i++) {
                int pixel = src[row + clampIndex(i, width)];
                alpha += (pixel >>> 24) & 0xFF;
                red += (pixel >> 16) & 0xFF;
                green += (pixel >> 8) & 0xFF;
                blue += pixel & 0xFF;
            }
            for (int x = 0; x < width; x++) {
                dst[row + x] = ((int) (alpha / span) << 24) | ((int) (red / span) << 16)
                        | ((int) (green / span) << 8) | (int) (blue / span);
                int out = src[row + clampIndex(x - radius, width)];
                int in = src[row + clampIndex(x + radius + 1, width)];
                alpha += ((in >>> 24) & 0xFF) - ((out >>> 24) & 0xFF);
                red += ((in >> 16) & 0xFF) - ((out >> 16) & 0xFF);
                green += ((in >> 8) & 0xFF) - ((out >> 8) & 0xFF);
                blue += (in & 0xFF) - (out & 0xFF);
            }
        }
    }

    private static void blurVertical(int[] src, int[] dst, int width, int height,
            int radius) {
        int span = radius * 2 + 1;
        for (int x = 0; x < width; x++) {
            long alpha = 0L;
            long red = 0L;
            long green = 0L;
            long blue = 0L;
            for (int i = -radius; i <= radius; i++) {
                int pixel = src[clampIndex(i, height) * width + x];
                alpha += (pixel >>> 24) & 0xFF;
                red += (pixel >> 16) & 0xFF;
                green += (pixel >> 8) & 0xFF;
                blue += pixel & 0xFF;
            }
            for (int y = 0; y < height; y++) {
                dst[y * width + x] = ((int) (alpha / span) << 24) | ((int) (red / span) << 16)
                        | ((int) (green / span) << 8) | (int) (blue / span);
                int out = src[clampIndex(y - radius, height) * width + x];
                int in = src[clampIndex(y + radius + 1, height) * width + x];
                alpha += ((in >>> 24) & 0xFF) - ((out >>> 24) & 0xFF);
                red += ((in >> 16) & 0xFF) - ((out >> 16) & 0xFF);
                green += ((in >> 8) & 0xFF) - ((out >> 8) & 0xFF);
                blue += (in & 0xFF) - (out & 0xFF);
            }
        }
    }

    /** 把下标夹到 [0, limit) 之间（模糊的边界按边缘像素延展处理）。 */
    private static int clampIndex(int index, int limit) {
        if (index < 0) {
            return 0;
        }
        return index >= limit ? limit - 1 : index;
    }
}
