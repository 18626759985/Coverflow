package wza.Cover.flow;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * 底部导航点，对应 HTML 中的 .dots / .dot.active。
 * 曲目较多时只显示活动点附近的窗口，避免圆点溢出屏幕。
 */
public class DotsView extends View {

    public interface OnDotSelectedListener {
        void onDotSelected(int index);
    }

    private static final int MAX_VISIBLE_DOTS = 9;

    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float dotRadius;
    private float dotSpacing;
    private int count;
    private int activeIndex = -1;
    private float lastStartX;
    private float lastStep;
    private int lastWindowStart;
    private OnDotSelectedListener listener;

    public DotsView(Context context) {
        this(context, null);
    }

    public DotsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        float density = getResources().getDisplayMetrics().density;
        dotRadius = 3f * density;
        dotSpacing = 7f * density;
    }

    public void setListener(OnDotSelectedListener listener) {
        this.listener = listener;
    }

    public void setCount(int count) {
        this.count = Math.max(count, 0);
        if (activeIndex >= this.count) {
            activeIndex = this.count - 1;
        }
        requestLayout();
        invalidate();
    }

    public void setActiveIndex(int index) {
        if (index == activeIndex) {
            return;
        }
        activeIndex = index;
        invalidate();
    }

    private int visibleCount() {
        return Math.min(count, MAX_VISIBLE_DOTS);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int visible = visibleCount();
        int width = getPaddingLeft() + getPaddingRight();
        if (visible > 0) {
            width += (int) (visible * dotRadius * 2f + (visible - 1) * dotSpacing);
        }
        int height = getPaddingTop() + getPaddingBottom() + (int) (dotRadius * 3f);
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (count <= 0) {
            return;
        }
        computeGeometry();
        float centerY = getHeight() / 2f;
        int visible = visibleCount();
        for (int i = 0; i < visible; i++) {
            boolean active = lastWindowStart + i == activeIndex;
            float radius = active ? dotRadius * 1.5f : dotRadius;
            dotPaint.setColor(active ? 0xFFFFFFFF : 0x2EFFFFFF);
            canvas.drawCircle(lastStartX + i * lastStep, centerY, radius, dotPaint);
        }
    }

    private void computeGeometry() {
        int visible = visibleCount();
        float available = getWidth() - getPaddingLeft() - getPaddingRight();
        lastStep = dotRadius * 2f + dotSpacing;
        if (visible > 1) {
            float needed = (visible - 1) * lastStep + dotRadius * 2f;
            if (needed > available) {
                lastStep = (available - dotRadius * 2f) / (visible - 1);
                if (lastStep < dotRadius * 1.2f) {
                    lastStep = dotRadius * 1.2f;
                }
            }
        }
        float totalWidth = (visible - 1) * lastStep + dotRadius * 2f;
        lastStartX = getPaddingLeft() + (available - totalWidth) / 2f + dotRadius;
        lastWindowStart = computeWindowStart();
    }

    private int computeWindowStart() {
        if (count <= MAX_VISIBLE_DOTS) {
            return 0;
        }
        int index = Math.max(activeIndex, 0);
        int start = index - MAX_VISIBLE_DOTS / 2;
        if (start < 0) {
            start = 0;
        }
        int maxStart = count - MAX_VISIBLE_DOTS;
        if (start > maxStart) {
            start = maxStart;
        }
        return start;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (count <= 0 || lastStep <= 0f) {
            return super.onTouchEvent(event);
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            computeGeometry();
            int local = Math.round((event.getX() - lastStartX) / lastStep);
            int index = lastWindowStart + local;
            if (index < 0) {
                index = 0;
            }
            if (index >= count) {
                index = count - 1;
            }
            performClick();
            if (listener != null) {
                listener.onDotSelected(index);
            }
            return true;
        }
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
