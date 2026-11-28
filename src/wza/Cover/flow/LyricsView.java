package wza.Cover.flow;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.os.Build;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 显示在封面流上方的歌词视图。
 *
 * <ul>
 *     <li>有时间轴（LRC / SYLT）：当前句居中高亮，上下相邻的句子依次变暗，切换时平滑滚动；</li>
 *     <li>纯文本歌词：按播放进度驱动整篇歌词滚动，靠近视线中心的行最亮；</li>
 *     <li>高度只够一行时（横屏顶部的歌词条）自动进入单行模式，只显示当前播放的一句；</li>
 *     <li>没有歌词时显示一句提示文案（{@link #setPlaceholder(String)}）。</li>
 * </ul>
 *
 * <p>默认不处理触摸事件，因此不会影响下方 Cover Flow 的拖动手势；
 * 全屏歌词可调用 {@link #setInteractive(boolean)} 开启上下拖动浏览与点击歌词跳转。</p>
 */
public class LyricsView extends View {

    private static final float DEFAULT_TEXT_SIZE_SP = 15f;
    private static final float LINE_SPACING_DP = 14f;
    /** 双语歌词译文相对原文的字号比例。 */
    private static final float TRANSLATION_TEXT_SCALE = 0.82f;
    /** 译文与原文之间的紧凑行距。 */
    private static final float TRANSLATION_GAP_DP = 3f;
    private static final float SETTLE_FACTOR = 0.2f;
    /** 占位文案相对歌词字号的比例。 */
    private static final float PLACEHOLDER_SCALE = 0.9f;
    /** 单行模式下为塞进一行而允许的最大横向压缩比。 */
    private static final float MIN_TEXT_SCALE_X = 0.7f;
    /** 距离当前行多远后透明度降到最低。 */
    private static final float FADE_SPAN = 3f;
    private static final float MIN_ALPHA = 0.26f;
    private static final float IDLE_ALPHA = 0.70f;
    private static final float SCROLL_EPSILON = 0.5f;
    /** 换行滚动的时长：按时间推进，不再按帧数，避免 120Hz 设备上快一倍。 */
    private static final long SCROLL_DURATION_MS = 520L;
    /** 行状态（淡入/淡出）收敛的时间常数：淡入更快、淡出稍慢，换行才有层次。 */
    private static final float FOCUS_TAU_IN_S = 0.075f;
    private static final float FOCUS_TAU_OUT_S = 0.13f;
    /** 当前行相对其他行的放大比例。 */
    private static final float ACTIVE_SCALE = 1.035f;
    /** AMLL 弹簧滚动：刚度与阻尼。 */
    private static final float SPRING_STIFFNESS = 0.15f;
    private static final float SPRING_DAMPING = 0.75f;
    /** 逐字高亮模式：未唱字符保留多少亮度（与普通行接近，靠亮度差做"擦过"的对比）。 */
    private static final float MIMIC_UNSUNG_ALPHA = 0.46f;
    /** 换行时每远一行多滞后多少（链式跟随的拖尾强度）。 */
    private static final float TRAIL_STEP = 0.085f;
    private static final float TRAIL_MAX = 0.28f;
    /** 逐字歌词里尚未唱到的部分，相比已唱部分保留多少亮度。 */
    private static final float UNSUNG_ALPHA = 0.38f;
    /** 最后一行歌词没有下一行可参照时，按这段时间收尾。 */
    private static final long TAIL_LINE_MS = 5000L;
    /** 用户手动浏览歌词后，多久恢复自动跟随当前播放行。 */
    private static final long BROWSE_RESUME_MS = 4000L;
    /** 高级模式当前行上方的留白占比：上方 2 / 下方 3，约 40% 高度。 */
    private static final float ADVANCED_CENTER_RATIO = 0.4f;
    /** 已唱前景从原位上浮到目标位置的时长。 */
    private static final long SUNG_LIFT_MS = 480L;
    private static final float SUNG_LIFT_DP = 3.0f;

    private final Paint activePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 逐字歌词里尚未唱到的部分。 */
    private final Paint unsungPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint idlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint translationPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emphasisPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint longGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint placeholderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 高级模式：按距离缓存的非焦点行画笔（独立 BlurMaskFilter）。 */
    private final Map<Integer, Paint> advancedPaints = new HashMap<Integer, Paint>();
    private final List<String> rows = new ArrayList<String>();
    private final List<Integer> rowSource = new ArrayList<Integer>();
    /** 该折是否是双语歌词的译文行。 */
    private final List<Boolean> rowTranslation = new ArrayList<Boolean>();
    /** 每一折在整行歌词里的起始字符下标（逐字擦拭需要换算到折内位置）。 */
    private final List<Integer> rowStart = new ArrayList<Integer>();
    private final List<Float> rowTops = new ArrayList<Float>();
    private final AnimationTask animationTask = new AnimationTask();

    private Lyrics lyrics = Lyrics.EMPTY;
    private String placeholder;
    private final float density;
    /** 当前歌词文字大小（sp），由「歌词设置」里的档位决定。 */
    private float textSizeSp = DEFAULT_TEXT_SIZE_SP;
    /** 歌词文字粗细（0 = 系统原始字重）。 */
    private int textWeight;
    /** 全屏歌词字重相对普通模式的百分比。 */
    private int fullScreenWeightPercent = 100;
    /** 全屏歌词使用更大的字号和更克制的边缘模糊。 */
    private boolean fullScreenMode;
    /** 全屏字号相对普通模式的百分比。 */
    private int fullScreenScalePercent = 110;
    /** 模糊模式下边缘歌词的模糊强度。 */
    private float blurStrength = 0.6f;
    /** 歌词靠左显示；默认居中。 */
    private boolean leftAligned;
    /** 逐字歌词是否显示擦拭光标；关闭后只有颜色深浅差异。 */
    private boolean wordAnimationCursor = true;
    /** 歌词延迟校准（毫秒）：正值 = 歌词延后显示，负值 = 歌词提前显示。 */
    private int delayMs;
    /** 歌词边缘模糊与渐隐效果（默认开启）。 */
    private boolean blurEffectEnabled = true;
    /** 普通渐隐：关闭后所有非当前行透明度一致。 */
    private boolean fadeEffectEnabled = true;
    /** 高级歌词动效：当前行入场、逐字上浮与辉光。 */
    private boolean advancedEffectEnabled;
    /**
     * 逐字高亮模式：已唱字符亮白加粗、未唱字符与普通行同色；
     * 普通行只按距离淡出，不模糊、不放大、不拖尾，也没有擦拭光标。
     */
    private boolean karaokeMimic;
    /** 按行距离缓存的模糊滤镜，避免每帧为每行重新分配。 */
    private final Map<Integer, BlurMaskFilter> blurFilters =
            new HashMap<Integer, BlurMaskFilter>();
    /** 默认兼容 / Android 12+ 系统模糊。 */
    private int blurMode = PlayerPreferences.LYRICS_BLUR_MODE_DEFAULT;
    /** Android 12+ 系统模糊使用的逐行文字位图缓存。 */
    private final Map<String, Bitmap> blurBitmapCache = new HashMap<String, Bitmap>();
    private final Paint blurBitmapPaint = new Paint(
            Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    /** 仅全屏歌词启用：允许上下拖动浏览、点击某句跳转。 */
    private boolean interactive;
    private boolean touching;
    private boolean browsing;
    private long browseResumeAt;
    private float downX;
    private float downY;
    private float downScrollY;
    private boolean moved;
    private int touchSlop;
    private OnLyricSeekListener seekListener;
    private final BrowseResumeTask browseResumeTask = new BrowseResumeTask();
    /** 单行模式下是否显示译文（该句没有译文时回退为原文）。 */
    private boolean singleRowTranslation;
    /** 行高与基线偏移随文字大小变化，因此在 setTextSizeSp() 里重算。 */
    private float lineHeight;
    private float textAscent;
    private float translationLineHeight;
    private float translationAscent;
    private final float lineSpacing;
    private float placeholderCenterOffset;

    private float maxScroll;
    private float scrollY;
    /** 本次滚动动画的起点与起始时刻，配合 SCROLL_DURATION_MS 做时间插值。 */
    private float scrollFromY;
    private long scrollStartMs;
    /** 动画正在追赶的目标值，用来识别"目标又变了，重新起跑"。 */
    private float animTarget = Float.NaN;
    private long lastFrameMs;
    /** 每一折的聚焦值 0..1：当前行趋近 1，其余趋近 0，用于淡入淡出与放大。 */
    private float[] rowFocus = new float[0];
    private float targetScrollY;
    /** 高级模式滚动速度（px/帧），由弹簧模型推进。 */
    private float scrollVelocity;
    private int wrapWidth = -1;
    private int activeRow = -1;
    private boolean animating;
    /** 单行模式：只显示当前播放的一句（横屏顶部只有一行高的窄条）。 */
    private boolean singleRow;
    /** 外部显式指定的单行模式；null 表示按视图高度自动判断。 */
    private Boolean singleRowOverride;
    private long durationMs;
    /** 播放锚点：进度回调间隔较久，播放中由视图按系统时钟自行推进逐字擦拭。 */
    private long anchorPositionMs;
    private long anchorUptimeMs;
    private boolean playing;
    /** 高级模式当前句的上浮动画起点；用界面时钟而不是歌词时间，避免首帧已过动画。 */
    private long advancedLiftStartMs;
    private int advancedLiftSource = -1;

    public LyricsView(Context context) {
        this(context, null);
    }

    public LyricsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        placeholder = context.getString(R.string.lyrics_empty);
        lineSpacing = LINE_SPACING_DP * density;

        configure(activePaint, true);
        configure(unsungPaint, true);
        configure(idlePaint, false);
        configure(placeholderPaint, false);
        configureTranslation(translationPaint);
        configureEmphasis(emphasisPaint);
        placeholderPaint.setTextSize(effectiveTextSizeSp() * density * PLACEHOLDER_SCALE);
        placeholderPaint.setColor(0x66FFFFFF);

        updateMetrics();

        setWillNotDraw(false);
        // BlurMaskFilter 需要软件层；Android 12+ 系统模糊需要硬件加速。
        updateLayerType();
    }

    private void configure(Paint paint, boolean active) {
        paint.setAntiAlias(true);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(effectiveTextSizeSp() * density);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));
        paint.setFakeBoldText(active);
        paint.setColor(active ? 0xFFFFFFFF : 0xB3FFFFFF);
        paint.setAlpha(active ? 255 : (int) (255f * IDLE_ALPHA));
        paint.setMaskFilter(null);
        applyTextWeight(paint);
    }

    private void configureTranslation(Paint paint) {
        paint.setAntiAlias(true);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(effectiveTextSizeSp() * TRANSLATION_TEXT_SCALE * density);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));
        paint.setFakeBoldText(false);
        paint.setColor(0xB3FFFFFF);
        paint.setMaskFilter(null);
        applyTextWeight(paint);
    }

    private void configureEmphasis(Paint paint) {
        paint.setAntiAlias(true);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(effectiveTextSizeSp() * density);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));
        paint.setFakeBoldText(true);
        paint.setColor(0xFFFFFFFF);
        paint.setMaskFilter(null);
        paint.setShadowLayer(7f * density, 0f, 0f, 0x99FFFFFF);
        applyTextWeight(paint);
    }

    private void applyTextWeight(Paint paint) {
        float scale = fullScreenMode ? fullScreenWeightPercent / 100f : 1f;
        float stroke = (textWeight / 100f) * 1.2f * density * scale;
        if (stroke <= 0.05f) {
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeWidth(0f);
        } else {
            paint.setStyle(Paint.Style.FILL_AND_STROKE);
            paint.setStrokeWidth(stroke);
        }
    }

    // ------------------------------------------------------------------ 对外接口

    public interface OnLyricSeekListener {
        void onSeekTo(long positionMs);
    }

    /** 仅全屏歌词开启：上下拖动浏览，点击歌词按时间戳跳转。 */
    public void setInteractive(boolean value) {
        if (interactive == value) {
            return;
        }
        interactive = value;
        setClickable(value);
        if (!value) {
            cancelBrowsing();
        }
    }

    public void setOnLyricSeekListener(OnLyricSeekListener listener) {
        seekListener = listener;
    }

    /** 取消手动浏览状态（切歌、字号变化、退出时调用）。 */
    private void cancelBrowsing() {
        touching = false;
        browsing = false;
        browseResumeAt = 0L;
        removeCallbacks(browseResumeTask);
    }

    /** 设置歌词；传 null 或 {@link Lyrics#EMPTY} 时显示占位文案。 */
    public void setLyrics(Lyrics value) {
        Lyrics next = value == null ? Lyrics.EMPTY : value;
        if (next == lyrics) {
            return;
        }
        lyrics = next;
        cancelBrowsing();
        anchorPositionMs = 0L;
        anchorUptimeMs = SystemClock.uptimeMillis();
        playing = false;
        durationMs = 0L;
        scrollY = 0f;
        targetScrollY = 0f;
        scrollVelocity = 0f;
        activeRow = -1;
        rebuild();
        invalidate();
    }

    /** 没有歌词时显示的提示文案。 */
    public void setPlaceholder(String text) {
        String next = text == null ? "" : text;
        if (next.equals(placeholder)) {
            return;
        }
        placeholder = next;
        invalidate();
    }

    /**
     * 播放进度变化时调用，用于滚动、逐句高亮与逐字擦拭。
     *
     * <p>进度回调通常几百毫秒才来一次，这里记下位置与时间锚点，
     * 播放中由视图按系统时钟自行推进，逐字高亮才能逐帧平滑走动。</p>
     */
    public void setPlayback(long position, long duration, boolean isPlaying) {
        anchorPositionMs = position < 0L ? 0L : position;
        anchorUptimeMs = SystemClock.uptimeMillis();
        durationMs = duration;
        playing = isPlaying;
        if (lyrics.isEmpty() || wrapWidth <= 0) {
            return;
        }
        updateTarget();
        startAnimationIfNeeded();
    }

    /** 暂停 / 继续时调用：冻结或恢复逐字擦拭的推进。 */
    public void setPlaying(boolean isPlaying) {
        if (playing == isPlaying) {
            return;
        }
        anchorPositionMs = currentPositionMs();
        anchorUptimeMs = SystemClock.uptimeMillis();
        playing = isPlaying;
        startAnimationIfNeeded();
        invalidate();
    }

    /**
     * 显式指定单行模式：横屏顶部的歌词条只显示当前播放的一句。
     * 传入后不再按视图高度自动判断，横竖屏切换时由 Activity 重新指定。
     */
    public void setSingleRow(boolean value) {
        Boolean next = Boolean.valueOf(value);
        if (next.equals(singleRowOverride) && singleRow == value) {
            return;
        }
        singleRowOverride = next;
        if (singleRow == value) {
            return;
        }
        singleRow = value;
        scrollY = 0f;
        targetScrollY = 0f;
        scrollVelocity = 0f;
        activeRow = -1;
        rebuild();
        updateTarget();
        startAnimationIfNeeded();
        invalidate();
    }

    /**
     * 歌词边缘模糊与渐隐开关。开启时为整个视图使用软件层，
     * 保证 BlurMaskFilter 在硬件加速设备上也能生效。
     */
    public void setBlurEffectEnabled(boolean enabled) {
        if (blurEffectEnabled == enabled) {
            return;
        }
        blurEffectEnabled = enabled;
        updateLayerType();
        advancedPaints.clear();
        if (!enabled) {
            synchronized (blurFilters) {
                blurFilters.clear();
            }
            idlePaint.setMaskFilter(null);
        }
        invalidate();
    }

    /** 切换默认模糊 / Android 12+ 系统模糊；低版本自动回退默认模式。 */
    public void setBlurMode(int mode) {
        int next = mode == PlayerPreferences.LYRICS_BLUR_MODE_SYSTEM
                ? PlayerPreferences.LYRICS_BLUR_MODE_SYSTEM
                : PlayerPreferences.LYRICS_BLUR_MODE_DEFAULT;
        if (blurMode == next) {
            return;
        }
        blurMode = next;
        synchronized (blurFilters) {
            blurFilters.clear();
        }
        updateLayerType();
        invalidate();
    }

    private boolean useSystemBlur() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && blurMode == PlayerPreferences.LYRICS_BLUR_MODE_SYSTEM;
    }

    private void updateLayerType() {
        // 高级动效使用 BlurMaskFilter / setShadowLayer，必须使用软件层。
        boolean needSoftware = advancedEffectEnabled
                || (blurEffectEnabled && !useSystemBlur());
        setLayerType(needSoftware ? View.LAYER_TYPE_SOFTWARE : View.LAYER_TYPE_NONE, null);
    }

    /** 普通渐隐开关：关闭后所有非当前行使用同一透明度。 */
    public void setFadeEffectEnabled(boolean enabled) {
        if (fadeEffectEnabled == enabled) {
            return;
        }
        fadeEffectEnabled = enabled;
        invalidate();
    }

    /** 高级歌词动效开关。 */
    public void setKaraokeMimic(boolean enabled) {
        if (karaokeMimic == enabled) {
            return;
        }
        karaokeMimic = enabled;
        invalidate();
    }

    public void setAdvancedEffectEnabled(boolean enabled) {
        if (advancedEffectEnabled == enabled) {
            return;
        }
        advancedEffectEnabled = enabled;
        advancedPaints.clear();
        scrollVelocity = 0f;
        updateLayerType();
        invalidate();
    }

    /** 距离当前行越远，模糊半径越大；只对非相邻行启用，最大 6dp，避免边缘糊成光斑。 */
    private BlurMaskFilter blurFilterFor(int distance) {
        if (blurStrength <= 0f) {
            return null;
        }
        int capped = Math.min(distance, 6);
        synchronized (blurFilters) {
            BlurMaskFilter filter = blurFilters.get(Integer.valueOf(capped));
            if (filter != null) {
                return filter;
            }
            float radius = blurRadiusPx(capped);
            filter = new BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL);
            blurFilters.put(Integer.valueOf(capped), filter);
            return filter;
        }
    }

    private float blurRadiusPx(int distance) {
        int capped = Math.min(distance, 6);
        return Math.min(fullScreenMode ? 3f : 6f,
                (capped - 1) * (fullScreenMode ? 0.8f : 1.5f)) * density * blurStrength;
    }

    /**
     * 歌词文字大小（sp）；行高随之变化，因此必须重新排版。
     *
     * <p>由「歌词设置」里的文字大小档位驱动，设置改动后由 Activity 重新调用。 </p>
     */
    public void setTextSizeSp(float value) {
        float next = value <= 0f ? DEFAULT_TEXT_SIZE_SP : value;
        if (Math.abs(next - textSizeSp) < 0.01f) {
            return;
        }
        textSizeSp = next;
        cancelBrowsing();
        advancedPaints.clear();
        configure(activePaint, true);
        configure(unsungPaint, true);
        configure(idlePaint, false);
        configure(placeholderPaint, false);
        configureTranslation(translationPaint);
        configureEmphasis(emphasisPaint);
        placeholderPaint.setTextSize(effectiveTextSizeSp() * density * PLACEHOLDER_SCALE);
        placeholderPaint.setColor(0x66FFFFFF);
        updateMetrics();
        applySingleRowIfNarrow(getHeight());
        scrollY = 0f;
        targetScrollY = 0f;
        activeRow = -1;
        rebuild();
        updateTarget();
        startAnimationIfNeeded();
        invalidate();
    }

    /** 全屏歌词模式：字号稍大，边缘模糊进一步收敛。 */
    public void setFullScreenMode(boolean enabled) {
        if (fullScreenMode == enabled) {
            return;
        }
        fullScreenMode = enabled;
        synchronized (blurFilters) {
            blurFilters.clear();
        }
        advancedPaints.clear();
        reapplyTextMetrics();
    }

    /** 歌词文字粗细（0~100），所有歌词视图生效。 */
    public void setTextWeight(int weight) {
        int next = Math.max(0, Math.min(100, weight));
        if (textWeight == next) {
            return;
        }
        textWeight = next;
        reapplyTextMetrics();
    }

    /** 全屏歌词字重相对普通模式的百分比（50% ~ 200%）。 */
    public void setFullScreenWeightPercent(int percent) {
        int next = Math.max(50, Math.min(200, percent));
        if (fullScreenWeightPercent == next) {
            return;
        }
        fullScreenWeightPercent = next;
        if (fullScreenMode) {
            reapplyTextMetrics();
        }
    }

    /** 全屏字号相对普通模式的百分比（80% ~ 180%）。 */
    public void setFullScreenScalePercent(int percent) {
        int next = Math.max(80, Math.min(180, percent));
        if (fullScreenScalePercent == next) {
            return;
        }
        fullScreenScalePercent = next;
        if (fullScreenMode) {
            reapplyTextMetrics();
        }
    }

    /** 模糊模式下边缘歌词的模糊强度（0 ~ 1）。 */
    public void setBlurStrength(float strength) {
        float next = Math.max(0f, Math.min(1f, strength));
        if (Math.abs(blurStrength - next) < 0.001f) {
            return;
        }
        blurStrength = next;
        synchronized (blurFilters) {
            blurFilters.clear();
        }
        advancedPaints.clear();
        invalidate();
    }

    /** 歌词居中或靠左显示。 */
    public void setLeftAligned(boolean aligned) {
        if (leftAligned == aligned) {
            return;
        }
        leftAligned = aligned;
        reapplyTextMetrics();
    }

    /** 逐字歌词擦拭光标开关；关闭后只保留已唱/未唱的颜色差异。 */
    public void setWordAnimationCursor(boolean enabled) {
        if (wordAnimationCursor == enabled) {
            return;
        }
        wordAnimationCursor = enabled;
        invalidate();
    }

    private void reapplyTextMetrics() {
        cancelBrowsing();
        advancedPaints.clear();
        configure(activePaint, true);
        configure(unsungPaint, true);
        configure(idlePaint, false);
        configure(placeholderPaint, false);
        configureTranslation(translationPaint);
        configureEmphasis(emphasisPaint);
        placeholderPaint.setTextSize(effectiveTextSizeSp() * density * PLACEHOLDER_SCALE);
        placeholderPaint.setColor(0x66FFFFFF);
        updateMetrics();
        applySingleRowIfNarrow(getHeight());
        scrollY = 0f;
        targetScrollY = 0f;
        activeRow = -1;
        rebuild();
        updateTarget();
        startAnimationIfNeeded();
        invalidate();
    }

    private float effectiveTextSizeSp() {
        return textSizeSp * (fullScreenMode ? fullScreenScalePercent / 100f : 1f);
    }

    /**
     * 歌词延迟校准（毫秒）：正值 = 歌词延后显示，负值 = 歌词提前显示。
     *
     * <p>只影响查找当前歌词行所用的时间，不改动播放器与进度显示。 </p>
     */
    public void setDelayMs(int value) {
        if (delayMs == value) {
            return;
        }
        delayMs = value;
        updateTarget();
        startAnimationIfNeeded();
        invalidate();
    }

    /** 单行模式显示译文（该句没有译文时自动回退为原文）。 */
    public void setSingleRowTranslation(boolean value) {
        if (singleRowTranslation == value) {
            return;
        }
        singleRowTranslation = value;
        invalidate();
    }

    /** 重新计算行高、基线偏移等与字号相关的度量值。 */
    private void updateMetrics() {
        Paint.FontMetrics metrics = activePaint.getFontMetrics();
        lineHeight = metrics.descent - metrics.ascent;
        textAscent = metrics.ascent;
        Paint.FontMetrics translationMetrics = translationPaint.getFontMetrics();
        translationLineHeight = translationMetrics.descent - translationMetrics.ascent;
        translationAscent = translationMetrics.ascent;
        Paint.FontMetrics placeholderMetrics = placeholderPaint.getFontMetrics();
        placeholderCenterOffset = -(placeholderMetrics.ascent + placeholderMetrics.descent) / 2f;
    }

    /** 查找歌词行所用的播放位置：在估算位置的基础上加上延迟校准。 */
    private long lyricsPositionMs() {
        long value = currentPositionMs() - delayMs;
        return value < 0L ? 0L : value;
    }

    /** 估算的当前播放位置：暂停时就是锚点位置，播放中再加上经过的时间。 */
    private long currentPositionMs() {
        if (!playing) {
            return anchorPositionMs;
        }
        long elapsed = SystemClock.uptimeMillis() - anchorUptimeMs;
        if (elapsed <= 0L) {
            return anchorPositionMs;
        }
        return anchorPositionMs + elapsed;
    }

    // ------------------------------------------------------------------ 触摸：浏览 / 点击跳转

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!interactive || singleRow || lyrics.isEmpty() || rows.isEmpty()) {
            return false;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            touching = true;
            browsing = true;
            browseResumeAt = Long.MAX_VALUE;
            moved = false;
            downX = event.getX();
            downY = event.getY();
            downScrollY = scrollY;
            scrollVelocity = 0f;
            removeCallbacks(browseResumeTask);
            removeCallbacks(animationTask);
            animating = false;
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            if (!touching) {
                return true;
            }
            float dx = event.getX() - downX;
            float dy = event.getY() - downY;
            if (!moved && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                moved = true;
            }
            if (moved && Math.abs(dy) > Math.abs(dx)) {
                scrollY = clampScroll(downScrollY - dy);
                targetScrollY = scrollY;
                invalidate();
            }
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            if (!touching) {
                return true;
            }
            touching = false;
            if (moved) {
                scheduleBrowseResume();
            } else {
                browsing = false;
                removeCallbacks(browseResumeTask);
                performClick();
                handleLyricTap(event.getY());
            }
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            touching = false;
            if (moved) {
                scheduleBrowseResume();
            } else {
                browsing = false;
                updateTarget();
                startAnimationIfNeeded();
                invalidate();
            }
            return true;
        }
        return true;
    }

    /** 点中哪一句，就跳到该句歌词的时间戳；延迟校准一并计入。 */
    private void handleLyricTap(float y) {
        if (!lyrics.isTimed() || seekListener == null || rowTops.isEmpty()) {
            return;
        }
        float contentY = y + scrollY;
        float halfGap = lineSpacing / 2f;
        for (int i = 0; i < rowTops.size(); i++) {
            float top = rowTops.get(i).floatValue();
            if (contentY < top - halfGap) {
                break;
            }
            if (contentY > top + lineHeight + halfGap) {
                continue;
            }
            if (rows.get(i).length() == 0) {
                return;
            }
            int source = rowSource.get(i).intValue();
            long time = lyrics.timeAt(source);
            if (time < 0L) {
                return;
            }
            long target = time + delayMs;
            if (target < 0L) {
                target = 0L;
            }
            seekListener.onSeekTo(target);
            browsing = false;
            removeCallbacks(browseResumeTask);
            updateTarget();
            startAnimationIfNeeded();
            invalidate();
            return;
        }
    }

    private void scheduleBrowseResume() {
        browsing = true;
        browseResumeAt = SystemClock.uptimeMillis() + BROWSE_RESUME_MS;
        removeCallbacks(browseResumeTask);
        postDelayed(browseResumeTask, BROWSE_RESUME_MS);
        invalidate();
    }

    private final class BrowseResumeTask implements Runnable {
        @Override
        public void run() {
            if (!interactive || touching) {
                return;
            }
            browsing = false;
            updateTarget();
            startAnimationIfNeeded();
            invalidate();
        }
    }

    // ------------------------------------------------------------------ 布局

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        cancelBrowsing();
        applySingleRowIfNarrow(height);
        rebuild();
        updateTarget();
        startAnimationIfNeeded();
    }

    /**
     * 高度装不下两行时进入单行模式。
     *
     * <p>横屏顶部的歌词条只留一行高度，此时折行会被裁掉，
     * 因此改为只画当前播放的那一句，过长的句子按 {@link #MIN_TEXT_SCALE_X} 横向压缩。 </p>
     */
    private void applySingleRowIfNarrow(int height) {
        boolean narrow;
        if (singleRowOverride != null) {
            narrow = singleRowOverride.booleanValue();
        } else {
            narrow = height > 0 && height < lineHeight * 2f + lineSpacing;
        }
        if (narrow == singleRow) {
            return;
        }
        singleRow = narrow;
        scrollY = 0f;
        targetScrollY = 0f;
        activeRow = -1;
    }

    private void rebuild() {
        rows.clear();
        rowSource.clear();
        rowTranslation.clear();
        rowStart.clear();
        rowTops.clear();
        blurBitmapCache.clear();
        int available = textAvailableWidth();
        if (available <= 0) {
            wrapWidth = -1;
            return;
        }
        wrapWidth = available;
        for (int i = 0; i < lyrics.size(); i++) {
            String text = lyrics.line(i);
            if (text.length() == 0) {
                rows.add("");
                rowSource.add(Integer.valueOf(i));
                rowTranslation.add(Boolean.FALSE);
                rowStart.add(Integer.valueOf(0));
                continue;
            }
            if (singleRow) {
                // 单行模式不折行：整句占一行，过长时在绘制阶段横向压缩
                rows.add(text);
                rowSource.add(Integer.valueOf(i));
                rowTranslation.add(Boolean.FALSE);
                rowStart.add(Integer.valueOf(0));
                continue;
            }
            wrap(text, i, false);
            String translation = lyrics.translationLine(i);
            if (translation.length() > 0) {
                wrap(translation, i, true);
            }
        }
        computeGeometry();
        activeRow = -1;
    }

    /**
     * 按可用宽度折行；尽量在空格处断开，避免把英文单词劈开。
     * 同时记录每一折在整行里的起始下标，逐字擦拭要靠它换算到折内位置。
     */
    private void wrap(String text, int sourceIndex, boolean translation) {
        Paint measurePaint = translation ? translationPaint : idlePaint;
        int length = text.length();
        int start = 0;
        while (start < length) {
            while (start < length && text.charAt(start) == ' ') {
                start++;
            }
            if (start >= length) {
                break;
            }
            String remaining = text.substring(start);
            int count = measurePaint.breakText(remaining, true, wrapWidth, null);
            if (count <= 0) {
                count = 1;
            }
            int cut;
            if (count >= remaining.length()) {
                cut = length;
            } else {
                cut = start + count;
                for (int i = start + count - 1; i > start + count / 2; i--) {
                    if (text.charAt(i) == ' ') {
                        cut = i;
                        break;
                    }
                }
            }
            rows.add(text.substring(start, cut).trim());
            rowSource.add(Integer.valueOf(sourceIndex));
            rowTranslation.add(Boolean.valueOf(translation));
            rowStart.add(Integer.valueOf(start));
            start = cut;
        }
    }

    private void computeGeometry() {
        rowTops.clear();
        if (singleRow) {
            // 单行模式不滚动：所有行共用同一条基线
            for (int i = 0; i < rows.size(); i++) {
                rowTops.add(Float.valueOf(0f));
            }
            maxScroll = 0f;
            return;
        }
        float top = getPaddingTop();
        float lastGap = 0f;
        for (int i = 0; i < rows.size(); i++) {
            boolean translation = rowTranslation.get(i).booleanValue();
            if (i > 0) {
                if (translation) {
                    boolean previousTranslation = rowTranslation.get(i - 1).booleanValue();
                    lastGap = (previousTranslation ? 2f : TRANSLATION_GAP_DP) * density;
                } else {
                    lastGap = lineSpacing;
                }
                top += lastGap;
            }
            rowTops.add(Float.valueOf(top));
            top += translation ? translationLineHeight : lineHeight;
        }
        float contentHeight = top - lastGap + getPaddingBottom();
        maxScroll = Math.max(0f, contentHeight - getHeight());
    }

    // ------------------------------------------------------------------ 绘制

    @Override
    protected void onDraw(Canvas canvas) {
        if (lyrics.isEmpty() || rows.isEmpty()) {
            drawPlaceholder(canvas);
            return;
        }
        if (singleRow) {
            drawSingleRow(canvas);
            return;
        }
        int reference = browsing ? nearestRowToCenter()
                : (activeRow >= 0 ? activeRow : nearestRowToCenter());
        int referenceSource = reference >= 0 && reference < rowSource.size()
                ? rowSource.get(reference).intValue() : -1;
        boolean mimic = karaokeMimic;
        boolean advanced = advancedEffectEnabled && !mimic;
        // 逐字高亮模式下普通行不模糊：目标效果是"淡出"而不是"磨砂"
        boolean useBlur = advanced || (blurEffectEnabled && !mimic);
        if (!advanced) {
            activePaint.setShadowLayer(0f, 0f, 0f, 0);
            activePaint.setTypeface(Typeface.DEFAULT);
        }
        long position = lyricsPositionMs();
        for (int i = 0; i < rows.size(); i++) {
            boolean translationRow = rowTranslation.get(i).booleanValue();
            float rowHeight = translationRow ? translationLineHeight : lineHeight;
            float top = rowTops.get(i).floatValue() - scrollY;
            if (top > getHeight() || top + rowHeight < 0f) {
                continue;
            }
            String text = rows.get(i);
            if (text.length() == 0) {
                continue;
            }
            float baselineOffset = translationRow ? -translationAscent : -textAscent;
            boolean current = referenceSource >= 0
                    && rowSource.get(i).intValue() == referenceSource;
            int distance = referenceSource >= 0
                    ? Math.abs(rowSource.get(i).intValue() - referenceSource) : 0;
            float alpha;
            if (advanced) {
                alpha = current ? 1f : Math.max(0.15f, 1f - distance * 0.3f);
            } else if (current) {
                alpha = 1f;
            } else if (mimic) {
                alpha = alphaForMimic(distance);
            } else if (!fadeEffectEnabled) {
                alpha = IDLE_ALPHA;
            } else if (useBlur) {
                // Apple Music 风格：当前行清晰，越远越淡；距离大于 1 才加模糊。
                alpha = Math.max(0.1f, 0.6f - distance * 0.15f);
            } else {
                alpha = IDLE_ALPHA * alphaForDistance(distance);
            }
            if (alpha > 1f) {
                alpha = 1f;
            }
            // 行状态平滑：当前行淡入、旧当前行淡出都按时间常数收敛，换行不再是硬切。
            float focus = mimic ? 0f : focusOf(i);
            alpha = alpha + (1f - alpha) * focus;
            if (!mimic && !advanced) {
                // 换行滚动时远处的行滞后一拍再跟上，形成链式跟随的拖尾。
                float remaining = targetScrollY - scrollY;
                top += remaining * trailWeight(distance);
            }
            float scale;
            if (advanced) {
                // 只在成为当前行时放大，整句保持同一字号；切走后由非焦点档位缩小。
                scale = current
                        ? 1.06f
                        : Math.max(0.9f, 1f - 0.04f
                                - Math.min(Math.max(0, distance - 1), 2) * 0.01f);
            } else {
                scale = 1f + (mimic ? 0f : (ACTIVE_SCALE - 1f) * focus);
            }
            if (translationRow) {
                alpha *= 0.86f;
            }
            int value = (int) (alpha * 255f);
            if (value < 8) {
                continue;
            }
            int sourceIndex = rowSource.get(i).intValue();
            boolean scaled = scale > 1.001f || scale < 0.999f;
            if (scaled) {
                canvas.save();
                canvas.scale(scale, scale, leftAligned ? leftInset() : getWidth() / 2f,
                        top + rowHeight / 2f);
            }
            if (advanced) {
                if (current) {
                    activePaint.setTypeface(Typeface.DEFAULT_BOLD);
                    // 辉光由独立的 BlurMaskFilter 文字层绘制，避免 ShadowLayer 被裁剪成矩形。
                    activePaint.setShadowLayer(0f, 0f, 0f, 0);
                } else {
                    activePaint.setShadowLayer(0f, 0f, 0f, 0);
                    activePaint.setTypeface(Typeface.DEFAULT);
                }
            }
            boolean advancedTransform = false;
            float advancedLift = 0f;
            if (advancedTransform) {
                long lineStart = lyrics.timeAt(sourceIndex);
                if (lineStart >= 0L) {
                    float elapsed = Math.max(0f, (float) (position - lineStart));
                    float t = Math.min(1f, elapsed / 320f);
                    float eased = 1f - (1f - t) * (1f - t);
                    advancedLift = (1f - eased) * 2.5f * density;
                    canvas.save();
                    canvas.translate(0f, -advancedLift);
                } else {
                    advancedTransform = false;
                }
            }
            if (!translationRow && current && !browsing
                    && (lyrics.hasWordTiming(sourceIndex) || (mimic && lyrics.isTimed()))) {
                activePaint.setMaskFilter(null);
                unsungPaint.setMaskFilter(null);
                drawKaraokeRow(canvas, i, text, sourceIndex, top, top + baselineOffset, alpha, position);
                if (advancedTransform) {
                    canvas.restore();
                }
                if (scaled) {
                    canvas.restore();
                }
                continue;
            }
            Paint paint;
            if (advanced && !current) {
                paint = advancedPaintFor(distance, translationRow);
                paint.setAlpha(value);
                canvas.drawText(text, lineCenterX(paint, text), top + baselineOffset, paint);
                if (advancedTransform) {
                    canvas.restore();
                }
                if (scaled) {
                    canvas.restore();
                }
                continue;
            }
            if (!current && useBlur && distance > 1 && useSystemBlur() && !advanced) {
                drawSystemBlurredLine(canvas, text, top + baselineOffset, value, distance,
                        translationRow ? translationPaint : idlePaint, rowHeight);
                if (advancedTransform) {
                    canvas.restore();
                }
                if (scaled) {
                    canvas.restore();
                }
                continue;
            }
            if (translationRow) {
                paint = translationPaint;
                if (!current && useBlur && distance > 1) {
                    paint.setMaskFilter(blurFilterFor(distance));
                } else {
                    paint.setMaskFilter(null);
                }
            } else if (current) {
                activePaint.setMaskFilter(null);
                paint = activePaint;
            } else {
                paint = idlePaint;
                if (useBlur && distance > 1) {
                    paint.setMaskFilter(blurFilterFor(distance));
                } else {
                    paint.setMaskFilter(null);
                }
            }
            paint.setAlpha(value);
            canvas.drawText(text, lineCenterX(paint, text), top + baselineOffset, paint);
            if (advancedTransform) {
                canvas.restore();
            }
            if (scaled) {
                canvas.restore();
            }
        }
    }

    /** 高级模式：非焦点行跟随基础模糊开关，使用较克制的景深；不额外叠加粗模糊。 */
    private Paint advancedPaintFor(int distance, boolean translation) {
        int key = Math.max(0, distance) * 2 + (translation ? 1 : 0);
        Paint paint = advancedPaints.get(Integer.valueOf(key));
        if (paint == null) {
            paint = new Paint(translation ? translationPaint : idlePaint);
            paint.setTypeface(Typeface.DEFAULT);
            paint.setFakeBoldText(false);
            advancedPaints.put(Integer.valueOf(key), paint);
        }
        paint.setMaskFilter(blurEffectEnabled && distance > 1
                ? blurFilterFor(distance) : null);
        return paint;
    }

    /** Android 12+：把单行文字画到位图，再用 RenderEffect 做真实高斯模糊。 */
    private void drawSystemBlurredLine(Canvas canvas, String text, float baseline,
                                       int alpha, int distance, Paint sourcePaint,
                                       float rowHeight) {
        if (!canvas.isHardwareAccelerated()) {
            sourcePaint.setMaskFilter(null);
            sourcePaint.setAlpha(alpha);
            canvas.drawText(text, lineCenterX(sourcePaint, text), baseline, sourcePaint);
            return;
        }
        Bitmap bitmap = blurBitmapFor(text, sourcePaint, rowHeight);
        if (bitmap == null) {
            return;
        }
        float textWidth = sourcePaint.measureText(text);
        float left = leftAligned ? leftInset() : getWidth() / 2f - textWidth / 2f;
        float top = baseline + (sourcePaint == translationPaint ? translationAscent : textAscent);
        float padding = Math.round(16f * density);
        blurBitmapPaint.setAlpha(alpha);
        LyricsBlurApi31.draw(canvas, bitmap, left - padding, top - padding,
                blurBitmapPaint, alpha, blurRadiusPx(distance));
    }

    private Bitmap blurBitmapFor(String text, Paint sourcePaint, float rowHeight) {
        String key = (sourcePaint == translationPaint ? "t:" : "o:") + text;
        Bitmap cached = blurBitmapCache.get(key);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        int padding = Math.round(16f * density);
        float textWidth = sourcePaint.measureText(text);
        int width = Math.max(1, (int) Math.ceil(textWidth) + padding * 2);
        int height = Math.max(1, (int) Math.ceil(rowHeight) + padding * 2);
        Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError error) {
            return null;
        }
        Canvas bitmapCanvas = new Canvas(bitmap);
        Paint paint = new Paint(sourcePaint);
        paint.setAlpha(255);
        paint.setColor(0xFFFFFFFF);
        paint.setMaskFilter(null);
        paint.setFakeBoldText(false);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTextScaleX(1f);
        float ascent = sourcePaint == translationPaint ? translationAscent : textAscent;
        bitmapCanvas.drawText(text, padding, padding - ascent, paint);
        blurBitmapCache.put(key, bitmap);
        return bitmap;
    }

    /**
     * 单行模式：只画当前播放的一句，垂直居中，宽度不足时整体横向压缩。
     */
    private void drawSingleRow(Canvas canvas) {
        int source = currentLineIndex();
        int row = source < 0 ? -1 : rowForSource(source);
        if (row < 0) {
            return;
        }
        // 选了译文且该句确实有译文时用译文，否则回退原文
        String translated = singleRowTranslation ? lyrics.translationLine(source) : "";
        boolean usingTranslation = translated.length() > 0;
        String text = usingTranslation ? translated : rows.get(row);
        if (text.length() == 0) {
            return;
        }
        float top = (getHeight() - lineHeight) / 2f;
        float baseline = top - textAscent;
        float scaleX = fitScaleX(text);
        activePaint.setTextScaleX(scaleX);
        unsungPaint.setTextScaleX(scaleX);
        // 译文没有逐字时间戳，只画整句；原文带逐字时间时走卡拉 OK 擦拭
        if (!usingTranslation && lyrics.hasWordTiming(source)) {
            drawKaraokeRow(canvas, row, text, source, top, baseline, 1f, lyricsPositionMs());
        } else {
            activePaint.setAlpha(255);
            canvas.drawText(text, lineCenterX(activePaint, text), baseline, activePaint);
        }
        activePaint.setTextScaleX(1f);
        unsungPaint.setTextScaleX(1f);
    }

    /** 单行模式下整句过长时按可用宽度压缩，最多压到 {@link #MIN_TEXT_SCALE_X}。 */
    private float fitScaleX(String text) {
        float available = textAvailableWidth();
        if (available <= 0f) {
            return 1f;
        }
        float width = activePaint.measureText(text);
        if (width <= 0f || width <= available) {
            return 1f;
        }
        float scale = available / width;
        if (scale < MIN_TEXT_SCALE_X) {
            scale = MIN_TEXT_SCALE_X;
        }
        return scale;
    }

    /**
     * 当前播放位置对应的歌词行号；纯文本歌词没有时间轴，按播放进度比例估算。
     */
    private int currentLineIndex() {
        int count = lyrics.size();
        if (count == 0) {
            return -1;
        }
        if (lyrics.isTimed()) {
            return lyrics.indexAt(lyricsPositionMs());
        }
        if (durationMs <= 0L) {
            return 0;
        }
        float ratio = (float) lyricsPositionMs() / (float) durationMs;
        if (ratio < 0f) {
            ratio = 0f;
        } else if (ratio > 1f) {
            ratio = 1f;
        }
        int index = (int) (ratio * count);
        if (index >= count) {
            index = count - 1;
        }
        return index;
    }

    /**
     * 逐字歌词的当前行：先铺一层暗色整句，再按已唱字符数裁出一层亮色，
     * 擦拭边缘叠一道柔光，形成卡拉 OK 式的推进感。
     */
    private void drawKaraokeRow(Canvas canvas, int row, String text, int sourceIndex,
                                float top, float baseline, float alpha, long position) {
        float centerX = getWidth() / 2f;
        float fullWidth = activePaint.measureText(text);
        if (fullWidth <= 0f) {
            return;
        }
        if (leftAligned) {
            centerX = leftInset() + fullWidth / 2f;
        }
        float left = centerX - fullWidth / 2f;

        float sung = sungCharsFor(row, sourceIndex, position);
        boolean lifted = advancedEffectEnabled && !karaokeMimic && sung > 0f;
        if (lifted) {
            if (advancedLiftSource != sourceIndex) {
                advancedLiftSource = sourceIndex;
                advancedLiftStartMs = 0L;
            }
            if (advancedLiftStartMs == 0L) {
                advancedLiftStartMs = SystemClock.uptimeMillis();
            }
            float lift = Math.min(1f, (SystemClock.uptimeMillis() - advancedLiftStartMs)
                    / (float) SUNG_LIFT_MS);
            float easedLift = 1f - (1f - lift) * (1f - lift) * (1f - lift);
            canvas.save();
            canvas.translate(0f, -SUNG_LIFT_DP * density * easedLift);
        }

        // 逐字高亮模式：未唱字符不发粗，亮度降到与普通行一致，只有"已唱"才算高亮
        unsungPaint.setFakeBoldText(!karaokeMimic);
        float unsungAlpha = karaokeMimic ? MIMIC_UNSUNG_ALPHA : UNSUNG_ALPHA;
        unsungPaint.setAlpha((int) (alpha * unsungAlpha * 255f));
        canvas.drawText(text, centerX, baseline, unsungPaint);

        if (sung <= 0f) {
            if (lifted) canvas.restore();
            return;
        }
        float filled = widthOf(text, sung);
        if (filled > fullWidth) {
            filled = fullWidth;
        }

        canvas.save();
        if (advancedEffectEnabled && !karaokeMimic) {
            drawAdvancedKaraokeLine(canvas, text, row, sourceIndex, position, alpha,
                    left, top, baseline, filled);
        } else {
            canvas.clipRect(left, top, left + filled, top + lineHeight);
            activePaint.setAlpha((int) (alpha * 255f));
            canvas.drawText(text, centerX, baseline, activePaint);
        }
        canvas.restore();

        if (filled >= fullWidth) {
            if (lifted) canvas.restore();
            return;
        }
        if (lifted) canvas.restore();
    }

    /**
     * 高级逐字：背景整行 + 前景整行按时间宽度裁剪；边缘用文字渐变着色器柔化，
     * 不创建遮罩矩形。已唱前景整体轻微上浮，并保持到本句结束。
     */
    private void drawAdvancedKaraokeLine(Canvas canvas, String text, int row, int sourceIndex,
                                         long position, float alpha, float left, float top,
                                         float baseline, float filled) {
        float fullWidth = activePaint.measureText(text);
        if (fullWidth <= 0f || filled <= 0f) return;
        filled = Math.min(fullWidth, filled);

        drawFocusGlow(canvas, text, alpha, left, baseline, filled);
        drawLongToneGlow(canvas, text, row, sourceIndex, position, alpha,
                left, baseline, filled);

        canvas.save();
        canvas.clipRect(left, top, left + fullWidth, top + lineHeight);
        float fadeWidth = Math.max(density * 6f,
                activePaint.measureText(text, 0, Math.min(1, text.length())));
        if (filled < fullWidth - 0.5f && fadeWidth > 0f) {
            float fadeStart = Math.max(left, left + filled - fadeWidth);
            activePaint.setShader(new LinearGradient(fadeStart, 0f, left + filled, 0f,
                    0xFFFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        } else {
            activePaint.setShader(null);
        }
        activePaint.setAlpha((int) (alpha * 255f));
        canvas.drawText(text, left + fullWidth / 2f, baseline, activePaint);
        activePaint.setShader(null);
        canvas.restore();
    }

    /** 焦点行辉光：只绘制已唱前缀，用 BlurMaskFilter 形成文字形状的柔光。 */
    private void drawFocusGlow(Canvas canvas, String text, float alpha,
                               float left, float baseline, float filled) {
        int prefixLength = 0;
        while (prefixLength < text.length()
                && measureRange(text, 0, prefixLength + 1) <= filled + 0.5f) {
            prefixLength++;
        }
        if (prefixLength <= 0) return;
        focusGlowPaint.set(activePaint);
        focusGlowPaint.setTypeface(Typeface.DEFAULT_BOLD);
        focusGlowPaint.setTextAlign(Paint.Align.LEFT);
        focusGlowPaint.setShader(null);
        focusGlowPaint.setShadowLayer(0f, 0f, 0f, 0);
        focusGlowPaint.setMaskFilter(new BlurMaskFilter(20f * density,
                BlurMaskFilter.Blur.NORMAL));
        focusGlowPaint.setColor(0xFFFFFFFF);
        focusGlowPaint.setAlpha((int) (alpha * 0.5f * 255f));
        canvas.drawText(text, 0, prefixLength, left, baseline, focusGlowPaint);
    }

    /** CJK 长音：用独立模糊文字层叠加辉光，不绘制背景矩形。 */
    private void drawLongToneGlow(Canvas canvas, String text, int row, int sourceIndex,
                                  long position, float alpha, float left,
                                  float baseline, float filled) {
        if (!lyrics.hasWordTiming(sourceIndex)) return;
        int count = lyrics.toneCount(sourceIndex);
        long lineStart = lyrics.timeAt(sourceIndex);
        if (count <= 0 || lineStart < 0L) return;
        long segmentStart = lineStart;
        int previousGlobal = 0;
        int rowOffset = rowStart.get(row).intValue();
        int rowEnd = rowOffset + text.length();
        for (int i = 0; i < count; i++) {
            long segmentEnd = lyrics.toneTime(sourceIndex, i);
            int nextGlobal = lyrics.toneOffset(sourceIndex, i);
            if (nextGlobal < previousGlobal) nextGlobal = previousGlobal;
            if (nextGlobal > rowEnd) nextGlobal = rowEnd;
            if (position < segmentEnd) {
                long duration = segmentEnd - segmentStart;
                if (duration <= 1000L || position < segmentStart) return;
                int localStart = Math.max(previousGlobal, rowOffset) - rowOffset;
                int localEnd = Math.max(localStart, nextGlobal - rowOffset);
                if (localEnd <= localStart) return;
                String tone = text.substring(localStart, localEnd);
                if (!containsCjk(tone)) return;
                float progress = (position - segmentStart) / (float) duration;
                float fade = 1f - Math.max(0f, Math.min(1f, progress));
                longGlowPaint.set(activePaint);
                longGlowPaint.setTypeface(Typeface.DEFAULT_BOLD);
                longGlowPaint.setTextAlign(Paint.Align.CENTER);
                longGlowPaint.setShader(null);
                longGlowPaint.setShadowLayer(0f, 0f, 0f, 0);
                longGlowPaint.setMaskFilter(new BlurMaskFilter(30f * density,
                        BlurMaskFilter.Blur.NORMAL));
                longGlowPaint.setColor(0xFFFFFFFF);
                longGlowPaint.setAlpha((int) (alpha * Math.max(0.15f, fade) * 255f));
                float toneWidth = measureRange(text, localStart, localEnd);
                float toneLeft = left + measureRange(text, 0, localStart);
                canvas.drawText(tone, toneLeft + toneWidth / 2f, baseline, longGlowPaint);
                return;
            }
            previousGlobal = nextGlobal;
            segmentStart = segmentEnd;
        }
    }

    private static boolean containsCjk(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3400 && c <= 0x4DBF)
                    || (c >= 0x3040 && c <= 0x30FF) || (c >= 0xAC00 && c <= 0xD7AF)) {
                return true;
            }
        }
        return false;
    }

    private float measureRange(String text, int start, int end) {
        if (start >= end) return 0f;
        return activePaint.measureText(text, start, end);
    }

    /** 逐字高亮模式下的普通行透明度：1/2/3 行分别 0.62 / 0.44 / 0.32，再远 0.24。 */
    private float alphaForMimic(int distance) {
        switch (distance) {
            case 1:
                return 0.52f;
            case 2:
                return 0.36f;
            case 3:
                return 0.26f;
            default:
                return 0.18f;
        }
    }

    /**
     * 没有逐字时间轴时，按整句时长线性推进擦拭位置，
     * 让普通 LRC 也能呈现"逐字高亮"，而不是整句一次性变色。
     */
    private float mimicChars(int sourceIndex, long positionMs, int textLength) {
        long start = lyrics.timeAt(sourceIndex);
        long end = lineEndMs(sourceIndex);
        if (start < 0L || end <= start || textLength <= 0) {
            return 0f;
        }
        float progress = (float) (positionMs - start) / (float) (end - start);
        if (progress < 0f) {
            progress = 0f;
        }
        if (progress > 1f) {
            progress = 1f;
        }
        return progress * textLength;
    }

    /** 该折已经唱到的字符数（换算成折内的相对位置）。 */
    private float sungCharsFor(int row, int sourceIndex, long position) {
        float sung;
        if (lyrics.hasWordTiming(sourceIndex)) {
            sung = lyrics.sungChars(sourceIndex, position, lineEndMs(sourceIndex));
        } else if (karaokeMimic) {
            sung = mimicChars(sourceIndex, position, rows.get(row).length());
        } else {
            sung = 0f;
        }
        float local = sung - rowStart.get(row).intValue();
        if (local < 0f) {
            local = 0f;
        }
        float length = rows.get(row).length();
        if (local > length) {
            local = length;
        }
        return local;
    }

    /** 前 chars 个字符的宽度；末尾带小数时按下一个字符的宽度插值。 */
    private float widthOf(String text, float chars) {
        int length = text.length();
        int whole = (int) chars;
        if (whole > length) {
            whole = length;
        }
        float width = whole <= 0 ? 0f : activePaint.measureText(text, 0, whole);
        if (whole < length) {
            float fraction = chars - whole;
            if (fraction > 0f) {
                width += activePaint.measureText(text, whole, whole + 1) * fraction;
            }
        }
        return width;
    }

    /** 当前行的结束时间：下一行的起始时间；最后一行按固定时长收尾。 */
    private long lineEndMs(int index) {
        long start = lyrics.timeAt(index);
        long explicitEnd = lyrics.endAt(index);
        if (explicitEnd > start) {
            return explicitEnd;
        }
        // 双语歌词的原文与译文共用同一个时间戳：一直往后找到「严格更晚」的时间，
        // 否则本行的结束时间会等于开始时间，逐字擦拭会提前收尾。
        long next = start;
        for (int i = index + 1; next <= start; i++) {
            next = lyrics.timeAt(i);
            if (next < 0L) {
                break;
            }
        }
        if (next > start) {
            return next;
        }
        long tail = start + TAIL_LINE_MS;
        if (durationMs > start && durationMs < tail) {
            return durationMs;
        }
        return tail;
    }

    private void drawPlaceholder(Canvas canvas) {
        if (placeholder == null || placeholder.length() == 0) {
            return;
        }
        placeholderPaint.setAlpha(0x66);
        float x = leftAligned
                ? leftInset() + placeholderPaint.measureText(placeholder) / 2f
                : getWidth() / 2f;
        canvas.drawText(placeholder, x, getHeight() / 2f + placeholderCenterOffset, placeholderPaint);
    }

    /** 靠左模式下的固定左边距：沿用视图 padding，至少留出 8% 宽度。 */
    private float leftInset() {
        return Math.max(getPaddingLeft(), getWidth() * 0.08f);
    }

    private int textAvailableWidth() {
        int available = getWidth() - getPaddingLeft() - getPaddingRight();
        if (leftAligned) {
            available -= 2 * Math.round(leftInset());
        }
        return Math.max(0, available);
    }

    private float lineCenterX(Paint paint, String text) {
        if (!leftAligned) {
            return getWidth() / 2f;
        }
        return leftInset() + paint.measureText(text) / 2f;
    }

    /** 距离当前行越远越暗。 */
    private float alphaForDistance(int distance) {
        float alpha = 1f - distance / FADE_SPAN;
        if (alpha < MIN_ALPHA) {
            alpha = MIN_ALPHA;
        }
        if (alpha > 1f) {
            alpha = 1f;
        }
        return alpha;
    }

    private int nearestRowToCenter() {
        if (rowTops.isEmpty()) {
            return -1;
        }
        float center = scrollY + getHeight() / 2f;
        int best = 0;
        float bestDistance = Float.MAX_VALUE;
        for (int i = 0; i < rowTops.size(); i++) {
            boolean translation = rowTranslation.get(i).booleanValue();
            float rowHeight = translation ? translationLineHeight : lineHeight;
            float distance = Math.abs(rowTops.get(i).floatValue() + rowHeight / 2f - center);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ 滚动

    private void updateTarget() {
        if (browsing) {
            if (touching || SystemClock.uptimeMillis() < browseResumeAt) {
                return;
            }
            browsing = false;
        }
        if (singleRow) {
            // 单行模式不滚动，只跟随当前播放的这一句
            int source = currentLineIndex();
            int row = source < 0 ? -1 : rowForSource(source);
            if (row != activeRow) {
                activeRow = row;
                invalidate();
            }
            targetScrollY = 0f;
            return;
        }
        if (lyrics.isTimed()) {
            int index = lyrics.indexAt(lyricsPositionMs());
            if (index < 0) {
                return;
            }
            int row = rowForSource(index);
            if (row < 0) {
                return;
            }
            if (row != activeRow) {
                activeRow = row;
                advancedLiftSource = rowSource.get(row).intValue();
                advancedLiftStartMs = 0L;
                invalidate();
            }
            int endRow = row;
            while (endRow + 1 < rowSource.size()
                    && rowSource.get(endRow + 1).intValue() == index) {
                endRow++;
            }
            float endHeight = rowTranslation.get(endRow).booleanValue()
                    ? translationLineHeight : lineHeight;
            float center = (rowTops.get(row).floatValue()
                    + rowTops.get(endRow).floatValue() + endHeight) / 2f;
            float anchor = advancedEffectEnabled
                    ? getHeight() * ADVANCED_CENTER_RATIO : getHeight() / 2f;
            targetScrollY = clampScroll(center - anchor);
            return;
        }
        if (durationMs <= 0L) {
            targetScrollY = 0f;
            return;
        }
        float ratio = (float) lyricsPositionMs() / (float) durationMs;
        if (ratio < 0f) {
            ratio = 0f;
        }
        if (ratio > 1f) {
            ratio = 1f;
        }
        targetScrollY = ratio * maxScroll;
    }

    private float clampScroll(float value) {
        if (value < 0f) {
            return 0f;
        }
        if (value > maxScroll) {
            return maxScroll;
        }
        return value;
    }

    private int rowForSource(int sourceIndex) {
        for (int i = 0; i < rowSource.size(); i++) {
            if (rowSource.get(i).intValue() == sourceIndex) {
                return i;
            }
        }
        return -1;
    }

    /** 该折当前的聚焦值；数组还没建好时按"是否当前行"给初值，避免首帧跳变。 */
    private float focusOf(int row) {
        if (row < 0 || row >= rowFocus.length) {
            return 0f;
        }
        return rowFocus[row];
    }

    /** 距离当前行越远，滚动时滞后越多（链式跟随的拖尾）。 */
    private float trailWeight(int distance) {
        if (distance <= 0) {
            return 0f;
        }
        float weight = TRAIL_STEP * Math.min(distance, 4);
        return weight > TRAIL_MAX ? TRAIL_MAX : weight;
    }

    /** 每帧把聚焦值向目标收敛：指数逼近，与刷新率无关。返回是否还有行在动。 */
    private boolean updateRowFocus(float dt) {
        if (rows.isEmpty()) {
            rowFocus = new float[0];
            return false;
        }
        int activeSource = activeRow >= 0 && activeRow < rowSource.size()
                ? rowSource.get(activeRow).intValue() : -1;
        if (rowFocus.length != rows.size()) {
            float[] next = new float[rows.size()];
            for (int i = 0; i < next.length; i++) {
                next[i] = activeSource >= 0 && rowSource.get(i).intValue() == activeSource ? 1f : 0f;
            }
            rowFocus = next;
            return false;
        }
        boolean moving = false;
        for (int i = 0; i < rowFocus.length; i++) {
            float target = activeSource >= 0 && rowSource.get(i).intValue() == activeSource
                    ? 1f : 0f;
            float current = rowFocus[i];
            if (Math.abs(target - current) < 0.002f) {
                rowFocus[i] = target;
                continue;
            }
            float tau = target > current ? FOCUS_TAU_IN_S : FOCUS_TAU_OUT_S;
            float k = 1f - (float) Math.exp(-dt / tau);
            rowFocus[i] = current + (target - current) * k;
            moving = true;
        }
        return moving;
    }

    private void startAnimationIfNeeded() {
        if (browsing && (touching || SystemClock.uptimeMillis() < browseResumeAt)) {
            return;
        }
        if (animating) {
            return;
        }
        if (Math.abs(targetScrollY - scrollY) < SCROLL_EPSILON
                && (!advancedEffectEnabled || Math.abs(scrollVelocity) < SCROLL_EPSILON)
                && !needsKaraokeFrames()) {
            return;
        }
        animating = true;
        postOnAnimation(animationTask);
    }

    /** 正在播放逐字歌词时需要逐帧重绘：擦拭在推进，当前行也可能跟着换。 */
    private boolean needsKaraokeFrames() {
        if (!playing || lyrics.isEmpty()) {
            return false;
        }
        if (singleRow) {
            // 单行模式虽不滚动，但换行与逐字擦拭都依赖逐帧刷新
            return true;
        }
        long position = lyricsPositionMs();
        int index = lyrics.indexAt(position);
        if (index < 0) {
            return false;
        }
        if (advancedEffectEnabled) {
            long lineStart = lyrics.timeAt(index);
            if (lineStart >= 0L && position - lineStart < 420L) {
                return true;
            }
            if (advancedLiftSource == index && lyrics.hasWordTiming(index)
                    && (advancedLiftStartMs == 0L
                            || SystemClock.uptimeMillis() - advancedLiftStartMs < SUNG_LIFT_MS + 80L)) {
                return true;
            }
        }
        if (!lyrics.hasWordTiming(index)) {
            return false;
        }
        return position < lineEndMs(index);
    }

    private final class AnimationTask implements Runnable {
        @Override
        public void run() {
            long now = SystemClock.uptimeMillis();
            if (lastFrameMs == 0L) {
                lastFrameMs = now - 16L;
            }
            float dt = Math.min(0.05f, (now - lastFrameMs) / 1000f);
            lastFrameMs = now;

            updateTarget();
            if (advancedEffectEnabled) {
                // AMLL 风格：弹簧推动 scrollY，目标变化时保留速度，形成轻微回弹。
                float frame = Math.min(3f, dt * 60f);
                float displacement = targetScrollY - scrollY;
                scrollVelocity += displacement * SPRING_STIFFNESS * frame;
                scrollVelocity *= (float) Math.pow(SPRING_DAMPING, frame);
                scrollY = clampScroll(scrollY + scrollVelocity * frame);
                if (Math.abs(targetScrollY - scrollY) < 0.4f
                        && Math.abs(scrollVelocity) < 0.4f) {
                    scrollY = targetScrollY;
                    scrollVelocity = 0f;
                }
            } else {
                // 目标在动画途中又变了（连续换行）：从当前位置重新起跑，不快进也不跳。
                if (Float.isNaN(animTarget) || Math.abs(animTarget - targetScrollY) > 0.5f) {
                    animTarget = targetScrollY;
                    scrollFromY = scrollY;
                    scrollStartMs = now;
                }
                float progress = Math.min(1f, (now - scrollStartMs) / (float) SCROLL_DURATION_MS);
                float eased = 1f - (1f - progress) * (1f - progress) * (1f - progress);
                scrollY = progress >= 1f
                        ? animTarget
                        : scrollFromY + (animTarget - scrollFromY) * eased;
            }

            boolean focusMoving = updateRowFocus(dt);
            boolean moving = advancedEffectEnabled
                    ? Math.abs(targetScrollY - scrollY) >= SCROLL_EPSILON * 0.4f
                            || Math.abs(scrollVelocity) >= SCROLL_EPSILON
                    : Math.abs(animTarget - scrollY) >= SCROLL_EPSILON * 0.4f;
            invalidate();
            if (moving || focusMoving || needsKaraokeFrames()) {
                postOnAnimation(this);
            } else {
                animating = false;
                lastFrameMs = 0L;
                animTarget = Float.NaN;
            }
        }
    }
}
