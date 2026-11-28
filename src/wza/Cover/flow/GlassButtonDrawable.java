package wza.Cover.flow;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 液态玻璃胶囊按钮：表层渐变、内部顶部亮带与斜向玻璃边缘高光。
 */
final class GlassButtonDrawable extends Drawable {

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;

    GlassButtonDrawable(Context context) {
        density = context.getResources().getDisplayMetrics().density;
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Math.max(1f, 1.4f * density));
    }

    @Override
    public void draw(Canvas canvas) {
        RectF bounds = rect;
        bounds.set(getBounds());
        float radius = bounds.height() / 2f;
        fillPaint.setShader(new LinearGradient(0f, bounds.top, 0f, bounds.bottom,
                new int[]{0xF2FFFFFF, 0xB8FFFFFF, 0x66E8E5EE},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(bounds, radius, radius, fillPaint);

        glossPaint.setShader(new LinearGradient(0f, bounds.top, 0f,
                bounds.top + bounds.height() * 0.55f,
                new int[]{0x66FFFFFF, 0x14FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(bounds, radius, radius, glossPaint);

        shadePaint.setShader(new LinearGradient(0f, bounds.top + bounds.height() * 0.55f,
                0f, bounds.bottom,
                new int[]{0x00151518, 0x1F151518},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(bounds, radius, radius, shadePaint);

        rimPaint.setShader(new LinearGradient(bounds.left, bounds.top,
                bounds.right, bounds.bottom,
                new int[]{0xCCFFFFFF, 0x4DFFFFFF, 0x1AFFFFFF},
                new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP));
        float inset = Math.max(1f, 0.7f * density);
        RectF rim = new RectF(bounds.left + inset, bounds.top + inset,
                bounds.right - inset, bounds.bottom - inset);
        canvas.drawRoundRect(rim, radius - inset, radius - inset, rimPaint);
    }

    @Override
    public void setAlpha(int alpha) {
        fillPaint.setAlpha(alpha);
        glossPaint.setAlpha(alpha);
        rimPaint.setAlpha(alpha);
        shadePaint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        fillPaint.setColorFilter(colorFilter);
        glossPaint.setColorFilter(colorFilter);
        rimPaint.setColorFilter(colorFilter);
        shadePaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
