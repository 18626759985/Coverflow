package wza.Cover.flow;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.SeekBar;

/**
 * 纵向 SeekBar：测量时交换宽高、绘制时旋转 90°，从而在窄高的右栏里铺满可用高度。
 *
 * <p>普通 SeekBar 加 {@code rotation="270"} 只能固定长度，无法跟随 weight 填满；
 * 这里用自定义 View 让纵向长度直接等于布局分配的高度。</p>
 */
public class VerticalSeekBar extends SeekBar {

    /** 用户拖动回调：把竖向触摸换算出的进度交给宿主执行 seek。 */
    public interface OnUserChangeListener {
        void onStartTracking();
        void onProgressChanged(int progress);
        void onStopTracking();
    }

    private OnUserChangeListener userChangeListener;

    public void setOnUserChangeListener(OnUserChangeListener listener) {
        userChangeListener = listener;
    }

    public VerticalSeekBar(Context context) {
        super(context);
    }

    public VerticalSeekBar(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public VerticalSeekBar(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected synchronized void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(heightMeasureSpec, widthMeasureSpec);
        setMeasuredDimension(getMeasuredHeight(), getMeasuredWidth());
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(height, width, oldHeight, oldWidth);
    }

    @Override
    protected synchronized void onDraw(Canvas canvas) {
        canvas.rotate(-90f);
        canvas.translate(-getHeight(), 0f);
        super.onDraw(canvas);
    }

    @Override
    public synchronized void setProgress(int progress) {
        super.setProgress(progress);
        onSizeChanged(getWidth(), getHeight(), 0, 0);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled() || getHeight() <= 0) {
            return false;
        }
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                if (userChangeListener != null) {
                    userChangeListener.onStartTracking();
                }
                applyTouchProgress(event.getY());
                return true;
            case MotionEvent.ACTION_MOVE:
                applyTouchProgress(event.getY());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                applyTouchProgress(event.getY());
                if (userChangeListener != null) {
                    userChangeListener.onStopTracking();
                }
                return true;
            default:
                return false;
        }
    }

    private void applyTouchProgress(float y) {
        int progress = getMax() - (int) (getMax() * y / getHeight());
        if (progress < 0) {
            progress = 0;
        } else if (progress > getMax()) {
            progress = getMax();
        }
        setProgress(progress);
        if (userChangeListener != null) {
            userChangeListener.onProgressChanged(progress);
        }
    }
}
