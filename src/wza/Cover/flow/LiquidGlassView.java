package wza.Cover.flow;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.LinearLayout;

/**
 * 液态玻璃面板。
 *
 * 渲染分两层：
 * - 背景层：Android 13+ 走 {@link LiquidGlassShader}，做边缘折射、RGB 色散与方向性高光；
 *   更低版本退化为「柔化底图 + 半透明遮罩 + 顶部润光」，保证观感接近且不掉帧。
 * - 描边层：左上强、右下弱的渐变高光描边，再叠一条顶部 1dp 内高光，交代玻璃的厚度。
 *
 * 交互层：按下时整个面板轻微收缩、圆角略增、折射增强；抬起回弹，模拟玻璃被按压后的形变。
 */
public class LiquidGlassView extends LinearLayout {

    /** 边缘倒角宽度（dp）：折射只发生在这一圈，内部保持清晰。 */
    private static final float BEVEL_DP = 16f;
    /** 折射位移（dp）。 */
    private static final float REFRACT_DP = 9f;
    /** RGB 通道折射差，制造边缘色散。 */
    private static final float DISPERSION = 0.26f;
    /** 边缘高光强度。 */
    private static final float SPECULAR = 0.42f;
    /** 顶部润光强度。 */
    private static final float GLOSS = 0.10f;
    /** 光向：左上。 */
    private static final float LIGHT_X = -0.62f;
    private static final float LIGHT_Y = -0.78f;

    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint backdropPaint = new Paint(Paint.ANTI_ALIAS_FLAG
            | Paint.FILTER_BITMAP_FLAG);
    private final Paint fallbackOverlayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerLightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final RectF panelRect = new RectF();

    private Bitmap backdrop;
    private Bitmap blurredBackdrop;

    private boolean glassEnabled;
    private float baseCornerRadius;
    private float cornerRadius;

    /** 按压形变量：1 = 完全按下，负值 = 回弹过冲。 */
    private float pressAmount;
    private ValueAnimator pressAnimator;

    public LiquidGlassView(Context context) {
        this(context, null);
    }

    public LiquidGlassView(Context context, AttributeSet attrs) {
        super(context, attrs);
        baseCornerRadius = dp(32);
        cornerRadius = baseCornerRadius;
        setWillNotDraw(false);
        tintPaint.setColor(0x59000000);
        fallbackOverlayPaint.setColor(0x33000000);
        edgePaint.setStyle(Paint.Style.STROKE);
        innerLightPaint.setStyle(Paint.Style.STROKE);
        setElevation(dp(10));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                int width = view.getWidth();
                int height = view.getHeight();
                if (width > 0 && height > 0) {
                    outline.setRoundRect(0, 0, width, height, cornerRadius);
                }
            }
        });
    }

    public void setGlassEnabled(boolean enabled) {
        if (glassEnabled == enabled) {
            return;
        }
        glassEnabled = enabled;
        setClipToOutline(enabled);
        if (enabled) {
            setWillNotDraw(false);
        }
        invalidate();
    }

    public boolean isGlassEnabled() {
        return glassEnabled;
    }

    public void setBackdrop(Bitmap bitmap) {
        if (backdrop == bitmap) {
            return;
        }
        backdrop = bitmap;
        rebuildBlurredBackdrop();
        invalidate();
    }

    public void setCornerRadiusDp(float radiusDp) {
        baseCornerRadius = dp(Math.max(0f, radiusDp));
        cornerRadius = baseCornerRadius;
        invalidateOutline();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        panelRect.set(0f, 0f, w, h);
        setPivotX(w * 0.5f);
        setPivotY(h * 0.5f);
        clipPath.reset();
        clipPath.addRoundRect(panelRect, cornerRadius, cornerRadius, Path.Direction.CW);
        rebuildBlurredBackdrop();
        invalidateOutline();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!glassEnabled) {
            super.onDraw(canvas);
            return;
        }
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            super.onDraw(canvas);
            return;
        }
        panelRect.set(0f, 0f, width, height);
        if (!drawShaderGlass(canvas, width, height)) {
            drawFallbackGlass(canvas, width, height);
        }
        drawEdgeHighlight(canvas, width, height);
        super.onDraw(canvas);
    }

    /** Android 13+ 的真实折射路径；任何异常都由着色器侧兜底返回 false，退回软件路径。 */
    private boolean drawShaderGlass(Canvas canvas, int width, int height) {
        if (Build.VERSION.SDK_INT < 33
                || blurredBackdrop == null || blurredBackdrop.isRecycled()
                || !canvas.isHardwareAccelerated()) {
            return false;
        }
        float boost = 1f + 0.45f * Math.max(0f, pressAmount);
        return LiquidGlassShader.draw(canvas, blurredBackdrop, width, height, cornerRadius,
                dp(BEVEL_DP), dp(REFRACT_DP) * boost, DISPERSION,
                SPECULAR * boost, GLOSS, tintPaint.getColor(), LIGHT_X, LIGHT_Y);
    }

    /** API 33 以下 / 软渲染：柔化底图 + 遮罩 + 顶部润光。 */
    private void drawFallbackGlass(Canvas canvas, int width, int height) {
        canvas.save();
        canvas.clipPath(clipPath);
        if (blurredBackdrop != null && !blurredBackdrop.isRecycled()) {
            // 低版本没有折射：轻微放大底图并在边缘压一条亮边，近似玻璃厚度。
            canvas.save();
            canvas.scale(1.045f, 1.045f, width * 0.5f, height * 0.5f);
            canvas.drawBitmap(blurredBackdrop, null, panelRect, backdropPaint);
            canvas.restore();
        }
        canvas.drawRect(panelRect, tintPaint);
        if (Build.VERSION.SDK_INT < 31 && blurredBackdrop != null) {
            // 低版本没有实时模糊，额外压暗掩盖降采样痕迹。
            canvas.drawRect(panelRect, fallbackOverlayPaint);
        }
        paintGloss(height);
        canvas.drawRect(panelRect, glossPaint);
        canvas.restore();
    }

    private void paintGloss(int height) {
        glossPaint.setShader(new LinearGradient(0f, 0f, 0f,
                Math.min(dp(72), height * 0.25f),
                new int[]{0x2EFFFFFF, 0x0AFFFFFF, 0x00000000},
                new float[]{0f, 0.38f, 1f}, Shader.TileMode.CLAMP));
    }

    /** 渐变描边 + 顶部内高光：左上受光最强，右下只剩很淡的反射。 */
    private void drawEdgeHighlight(Canvas canvas, int width, int height) {
        float inset = dp(0.9f);
        edgePaint.setStrokeWidth(dp(1.3f));
        edgePaint.setShader(new LinearGradient(0f, 0f, width * 0.82f, height,
                new int[]{0xB3FFFFFF, 0x3DFFFFFF, 0x14FFFFFF, 0x2EFFFFFF},
                new float[]{0f, 0.34f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        RectF strokeRect = new RectF(inset, inset, width - inset, height - inset);
        canvas.drawRoundRect(strokeRect, cornerRadius - inset, cornerRadius - inset, edgePaint);

        float lightHeight = Math.max(dp(2.4f), cornerRadius * 0.22f);
        innerLightPaint.setStrokeWidth(dp(1f));
        innerLightPaint.setShader(new LinearGradient(0f, inset, 0f, inset + lightHeight,
                new int[]{0x73FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
        RectF lightRect = new RectF(inset + dp(1f), inset + dp(1f),
                width - inset - dp(1f), inset + lightHeight);
        canvas.drawRoundRect(lightRect, cornerRadius, cornerRadius, innerLightPaint);
    }

    /**
     * 把封面压成半分辨率的柔化位图：先缩到 1/10 再放大到 1/2，
     * 两次双线性缩放近似高斯模糊，只在封面或尺寸变化时执行一次。
     * 保留一定结构细节，边缘折射才看得出来（糊过头会变成纯色块）。
     */
    private void rebuildBlurredBackdrop() {
        if (blurredBackdrop != null && !blurredBackdrop.isRecycled()) {
            blurredBackdrop.recycle();
        }
        blurredBackdrop = null;
        int width = getWidth();
        int height = getHeight();
        if (backdrop == null || backdrop.isRecycled() || width <= 0 || height <= 0) {
            updateContentAwareTint();
            return;
        }
        Bitmap low = null;
        Bitmap mid = null;
        try {
            low = Bitmap.createScaledBitmap(backdrop,
                    Math.max(1, width / 10), Math.max(1, height / 10), true);
            mid = Bitmap.createScaledBitmap(low,
                    Math.max(1, width / 2), Math.max(1, height / 2), true);
            blurredBackdrop = mid;
            mid = null;
        } catch (Throwable t) {
            blurredBackdrop = null;
        } finally {
            if (low != null && !low.isRecycled()) {
                low.recycle();
            }
            if (mid != null && mid != blurredBackdrop && !mid.isRecycled()) {
                mid.recycle();
            }
        }
        updateContentAwareTint();
    }

    /** 根据背后画面的亮度选择遮罩浓度，保证纯白 / 纯黑封面上的文字都读得清。 */
    private void updateContentAwareTint() {
        if (blurredBackdrop == null || blurredBackdrop.isRecycled()) {
            tintPaint.setColor(0x59000000);
            return;
        }
        double sum = 0.0;
        int samples = 0;
        int width = blurredBackdrop.getWidth();
        int height = blurredBackdrop.getHeight();
        for (int y = 0; y < height; y += 3) {
            for (int x = 0; x < width; x += 3) {
                int color = blurredBackdrop.getPixel(x, y);
                sum += (0.2126 * Color.red(color)
                        + 0.7152 * Color.green(color)
                        + 0.0722 * Color.blue(color)) / 255.0;
                samples++;
            }
        }
        double luminance = samples == 0 ? 0.5 : sum / samples;
        tintPaint.setColor(luminance > 0.58 ? 0x73000000 : 0x4D000000);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (glassEnabled) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                animatePress(true);
            } else if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                animatePress(false);
            }
        }
        return super.dispatchTouchEvent(event);
    }

    private void animatePress(boolean down) {
        float target = down ? 1f : 0f;
        if (pressAnimator != null) {
            pressAnimator.cancel();
        }
        ValueAnimator animator = ValueAnimator.ofFloat(pressAmount, target);
        animator.setDuration(down ? 150L : 320L);
        animator.setInterpolator(down
                ? new DecelerateInterpolator() : new OvershootInterpolator(1.5f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                pressAmount = (Float) animation.getAnimatedValue();
                applyPressTransform();
                invalidate();
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (pressAnimator == animation) {
                    pressAnimator = null;
                }
            }
        });
        pressAnimator = animator;
        animator.start();
    }

    /** 按下收缩 3%，圆角略增；回弹时轻微过冲，形成液态的弹性。 */
    private void applyPressTransform() {
        float clamped = Math.max(-0.2f, pressAmount);
        float scale = 1f - 0.032f * clamped;
        setScaleX(scale);
        setScaleY(scale);
        cornerRadius = baseCornerRadius + dp(3f) * Math.max(0f, clamped);
        invalidateOutline();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // 视图被摘下再挂回时尺寸可能没变，不会触发 onSizeChanged，这里补一次底图。
        if (blurredBackdrop == null || blurredBackdrop.isRecycled()) {
            rebuildBlurredBackdrop();
        }
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (pressAnimator != null) {
            pressAnimator.cancel();
            pressAnimator = null;
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
