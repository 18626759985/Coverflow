package wza.Cover.flow;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.SearchManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Rect;
import android.net.Uri;
import android.provider.MediaStore;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Environment;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewAnimationUtils;
import android.view.ViewTreeObserver;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends BaseActivity implements
        CoverFlowView.OnItemSelectedListener,
        CoverFlowView.OnItemClickListener,
        CoverFlowView.OnItemLongClickListener,
        MusicPlayer.Callback,
        PlaybackLink.Handler,
        View.OnClickListener,
        View.OnLongClickListener,
        View.OnTouchListener,
        SeekBar.OnSeekBarChangeListener {

    private static final int REQUEST_AUDIO_PERMISSION = 1001;
    /** 日志标签：{@code adb logcat -s CoverFlow} 可看到导入歌单的解析信息。 */
    private static final String TAG = "CoverFlow";

    /** 简洁界面手势：触发左右滑切歌的最小横向位移（dp）。 */
    private static final float SWIPE_MIN_DISTANCE_DP = 48f;
    /** 简洁界面手势：触发左右滑切歌的最小横向速度（dp/秒）。 */
    private static final float SWIPE_MIN_VELOCITY_DP = 180f;
    /** 横向位移要达到竖向位移的这个倍数，才算「左右滑」而不是竖向拖动。 */
    private static final float SWIPE_HORIZONTAL_BIAS = 1.5f;
    /** 简洁界面浮出的进度条在停手多久后自动收起。 */
    private static final long SIMPLE_PROGRESS_TIMEOUT_MS = 6000L;
    /** 朝向切换过渡时，上下的歌词条与控制栏淡入的时长（与封面墙的旋转过渡配合）。 */
    private static final long CHROME_FADE_MS = 460L;
    /**
     * 集成模式：封面翻转与背面控制面板转正的时长。直接引用封面流的常量，
     * 保证两个面的时长与缓动曲线完全一致（硬写两份容易漂移）。
     */
    private static final long COVER_FLIP_MS = CoverFlowView.FLIP_DURATION_MS;
    /** 背面板跟着选中封面移动前的等待：封面流是缓动滚动的，要等它落定再取位置。 */
    private static final long COVER_BACK_REPOSITION_MS = 480L;
    /** 背面板生成背景位图（模糊 / 轴对称）前的等待：连续切歌时只烘焙最后一张。 */
    private static final long COVER_BACK_BG_DELAY_MS = 160L;
    /** 背面板背景位图的圆角半径（与 bg_cover_back 的 4dp 底板一致）。 */
    private static final float COVER_BACK_BG_RADIUS_DP = 4f;
    /** 歌单曲目直连平台接口取封面 / 歌词的最小重试间隔：失败后冷却，避免反复打接口。 */
    /** 记录的重试键上限，超过就整体清空（简单的内存保护）。 */
    /** 歌词手势：不接管触摸（没有曲目时）。 */
    private static final int LYRICS_GESTURE_NONE = 0;
    /** 普通模式：双击歌词定位到正在播放的歌曲，长按歌词打开「搜索歌曲」界面。 */
    private static final int LYRICS_GESTURE_NORMAL = 1;
    /** 简洁界面：单击播放/暂停、双击浮出进度条、长按进设置、左滑下一曲、右滑上一曲。 */
    private static final int LYRICS_GESTURE_SIMPLE = 2;
    /** 「上一曲」时若已播放这么久，就重新从头播放当前曲目（与 MusicPlayer 内部阈值一致）。 */
    private static final long RESTART_THRESHOLD_MS = 3000L;
    /** 自动续播连续失败曲目的上限：避免整张歌单都不可用时无限请求网络。 */
    private static final int MAX_ADVANCE_FAILURES = 20;
    /** 朝向切换的截图遮罩：淡入模式的时长（毫秒）。 */
    private static final long OVERLAY_FADE_MS = 320L;
    /** 朝向切换的截图遮罩：旋转模式的时长（毫秒）。 */
    private static final long OVERLAY_ROTATE_MS = 420L;
    /** 旋转过渡结束时遮罩缩到的比例，配合旋转做出「镜头后退」的观感。 */
    private static final float OVERLAY_END_SCALE = 0.86f;
    /** 旋转过渡的角度：竖屏转横屏为 -90°，横屏转竖屏为 +90°。 */
    private static final float OVERLAY_ROTATE_DEGREES = 90f;
    /** 在线评论（长按播放键）的超时时间：搜索与评论请求都必须在这个时间内结束。 */
    private static final int COMMENTS_TIMEOUT_MS = 8000;
    /** 网易云评论接口一次返回的条数。 */
    private static final int COMMENTS_LIMIT = 100;
    /** 网易云站点地址：评论接口要求带上它的 Referer。 */
    private static final String NETEASE_BASE_URL = "https://music.163.com";
    private static final String NETEASE_REFERER = "https://music.163.com/";
    /** QQ 音乐评论接口要求的来源与 PC 版 UA。 */
    private static final String QQ_REFERER = "https://y.qq.com/";
    private static final String QQ_PC_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    /** 短暂提示的显示时长（毫秒）：到点后自动隐藏状态文字，避免提示一直挂在屏幕上。 */
    private static final long TRANSIENT_STATUS_MS = 2200L;
    /** 全屏浮层 / 评论浮层从点击位置展开的时长（毫秒）。 */
    private static final long OVERLAY_EXPAND_MS = 300L;
    /** 全屏歌词展开/关闭的独立节奏。 */
    private static final long FULL_PLAYER_EXPAND_MS = 520L;
    private static final long FULL_PLAYER_COLLAPSE_MS = 300L;
    private static final float FULL_PLAYER_INITIAL_SCALE = 0.94f;
    /** 关闭浮层时反向缩小的时长（毫秒）。 */
    private static final long OVERLAY_COLLAPSE_MS = 250L;
    /** 展开动画起始缩放比例。 */
    private static final float OVERLAY_INITIAL_SCALE = 0.2f;
    private final Runnable hideStatusTask = new HideStatusTask();
    /** 正在等待自动隐藏的提示文字；为空表示当前是常驻状态（扫描中、无权限等）。 */
    private String transientStatusText;
    /**
     * 歌词读取的单线程执行器：只允许一个任务在跑，排队期间已过期的任务会立即返回，
     * 因此连续切歌（尤其整库都打不开时的自动跳过）不会瞬间起出几十上百个线程。
     */
    private final java.util.concurrent.ExecutorService lyricsExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    /** 在线评论的请求线程：同一时间只处理一次长按。 */
    private final java.util.concurrent.ExecutorService commentsExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    /** 歌单封面预取单独用一个后台线程，避免在主线程读取歌单信息。 */
    private final java.util.concurrent.ExecutorService mediaPrefetchExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private int pendingPrefetchIndex = -1;
    private final Runnable prefetchScheduleTask = new PrefetchScheduleTask();
    /** 直链试听校验线程：HEAD / Range 请求不能占用主线程。 */
    private final java.util.concurrent.ExecutorService audioCheckExecutor =
            java.util.concurrent.Executors.newFixedThreadPool(2);
    /** 小于这个大小视为试听片段（约 2.5MB）。 */
    private static final long PREVIEW_MAX_BYTES = 2500000L;
    private static final int AUDIO_CHECK_TIMEOUT_MS = 4000;
    private static final int KUGOU_CHECK_TIMEOUT_MS = 1500;
    /** 已经尝试过 128k / 320k / 跨平台兜底的曲目，防止试听 URL 造成死循环。 */
    private final Set<Long> preview128Tried = new HashSet<Long>();
    private final Set<Long> preview320Tried = new HashSet<Long>();
    private final Set<Long> previewCrossTried = new HashSet<Long>();
    /** 每次解析 / 试听兜底都换一个 token，迟到的校验结果自动作废。 */
    private int resolveValidationToken;
    /** 评论头像的下载线程：两张并发足够，避免一次打开列表就飞出几十个请求。 */
    private static final java.util.concurrent.ExecutorService AVATAR_EXECUTOR =
            java.util.concurrent.Executors.newFixedThreadPool(2);
    /** 已经用酷狗优先方式成功解析过的曲目：本次运行期内直接复用直链。 */
    private final Set<Long> kugouFastResolved = new HashSet<Long>();

    /** 当前打开的评论浮层；重复长按时先关掉旧的。 */
    private View commentsPanel;
    /** 评论加载期间的播放键变形动画。 */
    private ValueAnimator commentLoadingAnimator;
    private ValueAnimator commentMoreBounceAnimator;
    private View commentLoadingButton;
    private android.graphics.drawable.Drawable commentLoadingOriginalDrawable;
    private CharSequence commentLoadingOriginalDescription;
    private Track commentLoadingTrack;
    private boolean commentMorphDone;
    private float commentBounceLastPhase = -1f;
    /** 评论浮层的缩放内容与背景遮罩（关闭动画用）。 */
    private View commentsContent;
    private View commentsScrim;
    /** 评论加载中的占位浮层。 */
    private View commentsLoadingPanel;
    private TextView commentsLoadingText;
    private ValueAnimator commentsLoadingAnimator;
    private static MainActivity currentInstance;
    private static Track currentTrackSnapshot;
    private final List<Track> tracks = new ArrayList<Track>();
    /** 曲库的原始顺序（扫描结果）；随机模式下由它派生 {@link #tracks} 的排列。 */
    private final List<Track> libraryOrder = new ArrayList<Track>();
    private final Random random = new Random();
    /** 已合并进曲库的 LX 歌单曲目数量：导入或清空歌单后据此重新合并。 */
    private int appliedLxPlaylistCount = -1;
    /** 已合并的歌单内容版本：下载后条目改成本地路径时也要重新合并。 */
    private int appliedLxPlaylistVersion = -1;
    /** 是否把导入的 LX 歌单曲目一起显示在封面流里（对应设置里「扫描的文件夹」二级界面的开关）。 */
    private boolean appliedIncludePlaylist = true;
    /**
     * 在线歌单勾选状态的指纹（含「在线歌单」总开关与每一份歌单的勾选）。
     *
     * <p>只看曲目总数会漏掉「取消勾选 A、同时勾选 B，总数恰好不变」的情形。</p>
     */
    private String appliedPlaylistSelection = "";
    /**
     * 本次运行期通过「在线搜索」加入的曲目（不含歌单导入的）。
     *
     * <p>「搜索歌曲」二级界面（长按歌词打开）运行在另一个 Activity 里，拿不到本类的实例，
     * 因此这里额外保留一份静态快照，供它把在线歌曲一起列出来。</p>
     */
    private static final List<Track> sessionOnlineTracks = new ArrayList<Track>();
    /** 解析导入曲目播放地址用的 LX 引擎（第一次真正需要时才创建隐藏的 WebView）。 */
    private LxEngine resolveEngine;
    private final java.util.List<LxEngine> parallelResolveEngines =
            new java.util.ArrayList<LxEngine>();
    private final java.util.List<android.webkit.WebView> parallelResolveViews =
            new java.util.ArrayList<android.webkit.WebView>();
    private int parallelResolveToken;
    private boolean parallelResolving;
    private int parallelFailures;
    private String parallelLastError;
    /** 解析引擎的隐藏 WebView：销毁前要先从视图树里摘下来，才能安全 destroy。 */
    private android.webkit.WebView resolveView;
    /** 正在等待解析播放地址的导入曲目，以及它在播放列表里的下标。 */
    private Track pendingResolveTrack;
    private int pendingResolveIndex = -1;
    /** 当前这次解析真正要交给 LX 音源的 musicInfo（酷狗优先时是酷狗搜索结果，不是歌单原条目）。 */
    private org.json.JSONObject pendingResolveInfo;
    /** 与 pendingResolveInfo 对应的音质。 */
    private String pendingResolveQuality = "320k";
    /** 当前正在播放歌曲实际请求/解析使用的音质（可能是一次性覆盖，不写回设置）。 */
    private String currentSongQuality;
    /** 当前 musicInfo 是否来自酷狗优先搜索。 */
    private boolean pendingResolveFromKugou;
    /** 为自然交叉淡化提前解析的下一首；成功时不立即播放。 */
    private Track crossfadePreloadTrack;
    private int crossfadePreloadIndex = -1;
    /** 酷狗 LX 失败后，是否已经用歌单原平台信息重试过 LX。 */
    private final Set<Long> lxOriginalTried = new HashSet<Long>();
    /** 酷狗 128k 报错后是否已经重试 320k。 */
    private final Set<Long> lxKugou320Tried = new HashSet<Long>();
    /** 是否已经用 QQ 精确原曲重试过 LX。 */
    private final Set<Long> lxQqTried = new HashSet<Long>();
    /** QQ 128k 报错后是否已经重试 320k。 */
    private final Set<Long> lxQq320Tried = new HashSet<Long>();
    /** 320k 等高质量失败后是否已经降级到 128k。 */
    private final Set<String> qualityFallbackTried = new HashSet<String>();
    /** 这次解析是不是「自动续播」触发的：失败时要继续往后一首，而不是停在这里。 */
    private boolean pendingAutoAdvance;
    /** 本轮自动续播中已经失败过的曲目下标：避免同一首被反复重试，并跨曲目累计失败。 */
    private final Set<Integer> failedAdvanceIndices = new HashSet<Integer>();
    /** 已经做过跨平台搜索兜底的曲目 id：直链失败后最多换平台重试一次。 */
    private final Set<Long> crossPlatformTried = new HashSet<Long>();
    /** 在线搜索曲目失败重开一次，避免直接跳到下一首。 */
    private final Set<Long> onlineFailureRetried = new HashSet<Long>();
    // 开始旋转动画时背面的播放控制面板是否展开着（集成模式）。
    // 封面翻到背面后 CoverFlowView 直接跳过正面绘制，旋转会被面板完全挡住，
    // 因此开始前先把面板无动画地收起，动画结束后再按这个标记翻回来。
    private boolean loadingPanelWasOpen;
    /** 加载动画的最短显示时长（毫秒）：解析太快时也让中心封面转够这么久，避免一闪而过。 */
    private static final long MIN_LOADING_ANIM_MS = 800L;
    /** 加载动画开始时刻（发解析请求时记录）。 */
    private long loadingStartTime;
    /** 是否还在计时：false 表示尚未开始，或已经安排了停止。 */
    private boolean loadingAnimPending;
    /** 最短显示时间到点后真正停止动画（命名内部类，避免匿名表达式）。 */
    private final Runnable stopLoadingTask = new StopLoadingTask();
    /** 朝向切换过渡的截图遮罩：铺在新旧界面之间，动画结束后移除并回收位图。 */
    private ImageView transitionOverlay;
    /** 截图遮罩使用的位图（与 transitionOverlay 同生命周期）。 */
    private Bitmap transitionBitmap;
    /** 过渡是否正在播放：用于防抖，避免连续旋转请求叠加出多层遮罩。 */
    private boolean transitionRunning;

    private CoverFlowView coverFlow;
    /** 竖屏的顶部条带（设置按钮 + 歌词面板），wrap_content，布局完成后才知道高度。 */
    private View topBar;
    private View hud;
    private TextView statusText;
    private TextView titleText;
    private TextView subtitleText;
    private TextView positionText;
    private TextView durationText;
    private SeekBar seekBar;
    private ImageButton playButton;
    private ImageButton quickPlayButton;
    /** 右上角设置按钮：简洁界面下隐藏（长按歌词即可进设置，无曲目时仍保留）。 */
    private ImageButton settingsButton;
    private MusicPlayer player;
    private boolean userSeeking;
    private View lyricsPanel;
    private LyricsView lyricsView;
    private volatile int lyricsGeneration;
    private Lyrics currentLyrics = Lyrics.EMPTY;
    /** 当前歌词翻译任务标识，避免同一首歌重复请求 AI 翻译。 */
    private String lyricsTranslationKey;
    /** 当前歌词对应的曲目 id；用于判断背面板显示的是不是正在播放的那一首。 */
    private long currentLyricsTrackId = Long.MIN_VALUE;
    /** 最近一次已完成的歌词读取所对应的曲目 id（即使结果为空也记下，避免反复重读）。 */
    private long lyricsSettledTrackId = Long.MIN_VALUE;
    /** 是否有一轮歌词读取正在进行：用于避免翻转/选中回调反复重启同一个读取任务。 */
    private boolean lyricsLoading;
    private boolean onlineLyricsLoading;
    private long onlineLyricsLoadingTrackId = Long.MIN_VALUE;
    private String currentPlaceholder;
    /** 歌词文字大小（sp），见 {@link PlayerPreferences#getLyricsTextSizeSp}。 */
    private int lyricsTextSizeSp;
    /** 歌词延迟校准（毫秒），见 {@link PlayerPreferences#getLyricsDelayMs}。 */
    private int lyricsDelayMs;
    /** 单行歌词显示原文还是译文，见 {@link PlayerPreferences#getSingleRowTextMode}。 */
    private int singleRowTextMode;
    /** 歌词边缘模糊与渐隐，见 {@link PlayerPreferences#isLyricsBlurEffectEnabled}。 */
    private boolean lyricsBlurEffect;
    private boolean lyricsFadeEffect;
    private boolean lyricsAdvancedEffect;
    private int lyricsFullScreenScalePercent;
    private int lyricsTextWeight;
    private int lyricsFullScreenWeightPercent;
    private int lyricsBlurStrength;
    private int lyricsBlurMode;
    private int lyricsAlignment;
    private int lyricsWordAnimation;
    private boolean appliedLyricsTranslation;
    private boolean cleanMode;
    /** 简洁界面：只显示封面流与歌词，见 {@link PlayerPreferences#isSimpleUi}。 */
    private boolean simpleMode;
    /** 歌词手势识别器：普通模式（双击定位、长按搜索）与简洁界面（单击/双击/长按/左右滑）共用。 */
    private GestureDetector lyricsGestureDetector;
    /** 当前生效的歌词手势模式，见 LYRICS_GESTURE_*。 */
    private int lyricsGestureMode = LYRICS_GESTURE_NONE;
    /** 简洁界面双击歌词浮出的进度条容器（内部是 simpleSeekBar 与两个时间标签）。 */
    private View simpleProgressPanel;
    private SeekBar simpleSeekBar;
    private TextView simplePositionText;
    private TextView simpleDurationText;
    /** 浮出的进度条当前是否可见。 */
    private boolean simpleProgressVisible;
    private final SimpleProgressHideTask simpleProgressHideTask = new SimpleProgressHideTask();
    /** 横屏布局模式，见 {@link PlayerPreferences#getLandscapeMode}。 */
    private int landscapeMode;
    /** 竖屏布局模式，见 {@link PlayerPreferences#getPortraitMode}。 */
    private int portraitMode;
    /** 横屏分栏舞台一次展示的封面数（7 或 5），见 {@link PlayerPreferences#getSplitCovers}。 */
    private int splitCovers;
    /** 封面间距档位，见 {@link PlayerPreferences#getSpacingLevel}。 */
    private int spacingLevel;
    /** 封面间距倍率（由 {@link #spacingLevel} 换算），写入封面流后立即生效。 */
    private float cardGapScale = 1f;
    /** 封面大小档位，见 {@link PlayerPreferences#getCardSizeLevel}。 */
    private int cardSizeLevel;
    /** 封面大小倍率（由 {@link #cardSizeLevel} 换算），写入封面流后立即生效。 */
    private float cardSizeScale = 1f;
    /** 卡片透明度百分比（0 = 完全不透明，100 = 最透明），见 {@link PlayerPreferences#getCardTransparency}。 */
    private int cardTransparency;
    /** 动画速率倍率（由 {@link PlayerPreferences#getAnimationSpeedFactor} 换算），1.0 = 原本速度。 */
    private float appliedAnimationSpeed = 1f;
    /** 封面信息：把歌曲名 / 作者 / 专辑名画在封面上，见 {@link PlayerPreferences#isCoverInfo}。 */
    private boolean coverInfoEnabled;
    /** 渲染模式：true = 播放时渲染（拖动与浏览时不加载封面与歌词，只在开始播放时加载）。 */
    private boolean renderOnPlay;
    /** 封面流背景样式，见 {@link PlayerPreferences#getCoverFlowBackground}。 */
    private int coverFlowBackground;
    /** 「自定义」封面流背景的颜色（ARGB）。 */
    private int coverFlowCustomColor;
    /** 由当前播放歌曲的封面算出的主题色（0 = 尚未算出，按纯黑处理）。 */
    private int coverFlowThemeColor;
    /** 已生效的样式与颜色，用于判断设置是否变化。 */
    private int appliedCoverFlowBackground;
    private int appliedCoverFlowCustomColor;
    /** 播放顺序，见 {@link PlayerPreferences#getPlayOrder}。 */
    private int playOrder;
    /** Cover Flow 卡片动画样式：当前 / iOS6。 */
    private int coverFlowStyle;
    private int ios6CardShape;
    private int appliedResolveSourceIndex = -1;
    /** 当前解析引擎使用的音源列表版本，用于设置返回后立即生效。 */
    private int appliedSourceVersion = -1;
    private int appliedOnlineWordLyricsVersion = -1;
    private int appliedLocalWordLyricsVersion = -1;
    private long routedSearchTrackId = Long.MIN_VALUE;
    private boolean routingSearchInProgress;
    /** 歌曲筛选，见 {@link PlayerPreferences#getSongFilter}。 */
    private int songFilter;
    private int songFilterVersion;
    /** 已生效的睡眠计时分钟数（0 = 未开启）。 */
    private int appliedSleepMinutes;
    /** 睡眠计时是否正在倒计时。 */
    private boolean sleepTimerArmed;
    private final SleepTimerTask sleepTimerTask = new SleepTimerTask();
    /** 当前实际 inflate 的布局资源，用于判断切换设置后是否需要重建界面。 */
    private int appliedLayout;
    private List<String> appliedFolders = new ArrayList<String>();
    /** 文件夹单曲显示规则版本：保存歌曲管理后触发重新扫描。 */
    private int appliedFolderSongVersion;
    /** 已生效的「只扫描选定文件夹」开关；false = 扫描全部。 */
    private boolean appliedFolderFilter;
    /** 已生效的屏幕方向，见 {@link PlayerPreferences#getOrientation}。 */
    private int appliedOrientation;
    private int appliedGlobalBackgroundMode;
    private int designStyle;
    /** 当前已生效的进度条模式（用于 onResume 检测设置变化）。 */
    private int appliedProgressStyle;
    /** 当前已生效的细线粗细档位（只调粗细不改模式时也要触发重建）。 */
    private int appliedLineThickness;
    /** 横竖屏切换动画，见 {@link PlayerPreferences#getOrientationAnimation}。 */
    private int orientationAnimation;
    /** 已生效的横竖屏切换动画，用于判断设置是否变化。 */
    private int appliedOrientationAnimation;
    /** 上一次布局对应的真实屏幕朝向；标准竖屏与横屏分栏共用同一布局资源。 */
    private int appliedConfigurationOrientation = Configuration.ORIENTATION_UNDEFINED;
    /** 集成模式：屏幕上只留下封面流，见 {@link PlayerPreferences#isIntegratedMode}。 */
    private boolean integratedMode;
    /** 集成模式翻转出来的「封面背面」控制面板；未展开时为 null。 */
    private View coverBackPanel;
    /** 正在播放收起动画的背面板（此时 {@link #coverBackPanel} 已置空）。 */
    private View closingCoverBack;
    /** 长按卡片进入设置时，先翻到背面的缩小设置预览。 */
    private View settingsFlipPanel;
    private boolean settingsFlipLaunchPending;
    private boolean settingsFlipActive;
    private int settingsCardLeft;
    private int settingsCardTop;
    private int settingsCardWidth;
    private int settingsCardHeight;
    /** 集成模式翻转动画的唯一驱动源：同时更新封面与背面板（两个面共用一条时钟）。 */
    private android.animation.ValueAnimator flipAnimator;
    private TextView backTitle;
    private TextView backSubtitle;
    private SeekBar backSeekBar;
    private TextView backPositionText;
    private TextView backDurationText;
    private ImageButton backPlayButton;
    /** 背面板上的歌词视图：内容与主歌词视图同步，手势沿用普通模式那一套。 */
    private LyricsView backLyricsView;
    /** 背面板歌词的手势识别器（双击定位、长按搜索、左右滑定位）。 */
    private GestureDetector backGestureDetector;
    /** 纯歌词模式标题上的手势：左滑下一曲、右滑上一曲、双击播放/暂停。 */
    private GestureDetector backTitleGestureDetector;
    /** 定位手势把选中项移走后，等封面流过场再重新摆放背面板。 */
    private final CoverBackRepositionTask coverBackRepositionTask = new CoverBackRepositionTask();
    /** 背面板背景样式，见 {@link PlayerPreferences#getCoverBackBackground}。 */
    private int coverBackBackground;
    /** 已生效的背景样式，用于判断设置是否变化。 */
    private int appliedCoverBackBackground;
    /** 背面板布局，见 {@link PlayerPreferences#getCoverBackLayout}。 */
    private int coverBackLayout;
    /** 已生效的背面板布局，用于判断设置是否变化。 */
    private int appliedCoverBackLayout;
    /** 背面板背景位图的延迟烘焙任务（连续切歌时只烘焙最后一张）。 */
    /** 滑动翻转手势期间：面板创建后不要自动播放 380ms 开合动画。 */
    private boolean slideFlipGestureActive;
    /** 本次松手吸附使用 200ms。 */
    private long slideFlipDurationOverride;
    private final CoverBackBackgroundTask coverBackBackgroundTask =
            new CoverBackBackgroundTask();
    // ------------------------------------------------------------------ 全屏歌词/控制浮层

    /** 全屏浮层（长按顶部歌名/歌手弹出）：非 null 表示当前显示中。 */
    private View fullPlayerPanel;
    /** 浮层内部纵向容器：顶部/底部内边距按系统栏高度动态叠加。 */
    private View fullBody;
    private TextView fullTitle;
    private TextView fullSubtitle;
    private ImageView fullCoverView;
    private LyricsView fullLyricsView;
    /** 全屏浮层的封面高斯模糊背景（切歌时重建，关闭浮层时回收）。 */
    private ImageView fullBackgroundView;
    /** 全屏浮层最底层的纯黑背景层（随展开/收起淡入淡出）。 */
    private View fullBackdrop;
    /** 当前正在使用的模糊背景位图（hideFullPlayer 时回收，避免内存泄漏）。 */
    private Bitmap blurredBackground;
    /** 当前全屏歌词背景样式与纯色值，用于设置变化后重建。 */
    private int fullBackgroundMode = -1;
    private int fullBackgroundColor;
    /** 模糊背景对应的歌曲 id：同一首歌不重复重建背景位图。 */
    private long lastBlurredTrackId = -1L;
    private SeekBar fullProgressBar;
    private TextView fullTimePos;
    private TextView fullTimeDur;
    private ImageButton fullPlayButton;
    /** 由系统「用其他应用打开」传入的音频文件（ACTION_VIEW），曲库扫描完成后播放。 */
    private Uri pendingOpenUri;
    /** 由语音搜索传入的关键词（MEDIA_PLAY_FROM_SEARCH）。 */
    private String pendingQuery;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        currentInstance = this;
        pendingOpenUri = openUriFromIntent(getIntent());
        pendingQuery = queryFromIntent(getIntent());
        appliedFolders = new ArrayList<String>(PlayerPreferences.getFolders(this));
        appliedFolderFilter = PlayerPreferences.isFolderFilterEnabled(this);
        appliedFolderSongVersion = PlayerPreferences.getFolderSongVersion(this);
        appliedIncludePlaylist = PlayerPreferences.isPlaylistIncluded(this);
        currentSongQuality = PlayerPreferences.getLxQuality(this);
        appliedPlaylistSelection = PlayerPreferences.getPlaylistSelectionSignature(this);
        cleanMode = PlayerPreferences.isCleanMode(this);
        simpleMode = PlayerPreferences.isSimpleUi(this);
        integratedMode = PlayerPreferences.isIntegratedMode(this);
        landscapeMode = PlayerPreferences.getLandscapeMode(this);
        portraitMode = PlayerPreferences.getPortraitMode(this);
        splitCovers = PlayerPreferences.getSplitCovers(this);
        spacingLevel = PlayerPreferences.getSpacingLevel(this);
        cardGapScale = PlayerPreferences.spacingFactor(spacingLevel);
        cardSizeLevel = PlayerPreferences.getCardSizeLevel(this);
        cardSizeScale = PlayerPreferences.cardSizeFactor(cardSizeLevel);
        cardTransparency = PlayerPreferences.getCardTransparency(this);
        coverInfoEnabled = PlayerPreferences.isCoverInfo(this);
        renderOnPlay = PlayerPreferences.getRenderMode(this) == PlayerPreferences.RENDER_MODE_ON_PLAY;
        coverFlowBackground = PlayerPreferences.getCoverFlowBackground(this);
        coverFlowCustomColor = PlayerPreferences.getCoverFlowCustomColor(this);
        appliedCoverFlowBackground = coverFlowBackground;
        appliedCoverFlowCustomColor = coverFlowCustomColor;
        playOrder = PlayerPreferences.getPlayOrder(this);
        coverFlowStyle = PlayerPreferences.getCoverFlowStyle(this);
        ios6CardShape = PlayerPreferences.getIos6CardShape(this);
        songFilter = PlayerPreferences.getSongFilter(this);
        songFilterVersion = PlayerPreferences.getSongFilterVersion(this);
        appliedOnlineWordLyricsVersion =
                PlayerPreferences.getOnlineWordLyricsVersion(this);
        appliedLocalWordLyricsVersion =
                PlayerPreferences.getLocalWordLyricsVersion(this);
        appliedOrientation = PlayerPreferences.getOrientation(this);
        appliedGlobalBackgroundMode = PlayerPreferences.getGlobalBackgroundMode(this);
        designStyle = PlayerPreferences.getDesignStyle(this);
        appliedProgressStyle = PlayerPreferences.getProgressStyle(this);
        appliedLineThickness = PlayerPreferences.getLineThicknessLevel(this);
        orientationAnimation = PlayerPreferences.getOrientationAnimation(this);
        appliedOrientationAnimation = orientationAnimation;
        lyricsTextSizeSp = PlayerPreferences.getLyricsTextSizeSp(this);
        lyricsDelayMs = PlayerPreferences.getLyricsDelayMs(this);
        singleRowTextMode = PlayerPreferences.getSingleRowTextMode(this);
        lyricsBlurEffect = PlayerPreferences.isLyricsBlurEffectEnabled(this);
        lyricsFadeEffect = PlayerPreferences.isLyricsFadeEffectEnabled(this);
        lyricsAdvancedEffect = PlayerPreferences.isLyricsAdvancedEffectEnabled(this);
        lyricsFullScreenScalePercent = PlayerPreferences.getLyricsFullScreenScalePercent(this);
        lyricsTextWeight = PlayerPreferences.getLyricsTextWeight(this);
        lyricsFullScreenWeightPercent =
                PlayerPreferences.getLyricsFullScreenWeightPercent(this);
        lyricsBlurStrength = PlayerPreferences.getLyricsBlurStrength(this);
        lyricsBlurMode = PlayerPreferences.getLyricsBlurMode(this);
        lyricsAlignment = PlayerPreferences.getLyricsAlignment(this);
        lyricsWordAnimation = PlayerPreferences.getLyricsWordAnimation(this);
        appliedLyricsTranslation = PlayerPreferences.isLyricsTranslationEnabled(this);
        coverBackBackground = PlayerPreferences.getCoverBackBackground(this);
        appliedCoverBackBackground = coverBackBackground;
        coverBackLayout = PlayerPreferences.getCoverBackLayout(this);
        appliedCoverBackLayout = coverBackLayout;
        // 在线歌的封面/歌词可能在播放途中才下载完：回调里重绘封面、重新读取歌词
        OnlineMedia.setListener(new OnlineMediaListener());
        appliedLayout = desiredContentLayout();
        // 先 inflate 布局，否则下面的 findViewById 全部返回 null，启动即闪退
        setContentView(appliedLayout);
        appliedConfigurationOrientation = getResources().getConfiguration().orientation;
        bindViews();
        wireListeners();
        applyCleanMode();
        player = new MusicPlayer(this, this);
        PlaybackLink.attach(this);
        requestStartPermissions();
        prewarmResolveEngine();
        appliedSourceVersion = LxSource.version();
        UpdateChecker.autoCheck(this);
    }

    /** 提前加载 LX 解析引擎，避免第一次点播在线歌单歌曲时才初始化 WebView 和音源脚本。 */
    private void prewarmResolveEngine() {
        if (!appliedIncludePlaylist || !LxSource.hasSource(this)) {
            return;
        }
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!isFinishing() && !isDestroyed()) ensureResolveEngine();
            }
        }, 350L);
    }

    /**
     * 首次启动时申请权限：读取音频（必需）与发送通知（API 33+，媒体控制通知需要）。
     * 两者合并为一次请求，避免连续弹窗被系统丢弃。
     */
    private void requestStartPermissions() {
        List<String> needed = new ArrayList<String>();
        if (!hasAudioPermission()) {
            needed.add(requiredAudioPermission());
        }
        if (needsNotificationPermission()) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (needed.isEmpty()) {
            startLibraryScan();
        } else {
            requestPermissions(needed.toArray(new String[needed.size()]), REQUEST_AUDIO_PERMISSION);
        }
    }

    /** 音源启用/禁用、排序或导入后，立即重建解析引擎。 */
    private void resetResolveEngineForSourceChange() {
        pendingResolveInfo = null;
        if (resolveEngine != null) {
            resolveEngine.cancelPendingResolve();
            if (resolveView != null && resolveView.getParent() instanceof ViewGroup) {
                ((ViewGroup) resolveView.getParent()).removeView(resolveView);
            }
            resolveView = null;
            resolveEngine.release();
            resolveEngine = null;
        }
        appliedResolveSourceIndex = -1;
        if (pendingResolveTrack != null || LxSource.hasSource(this)) {
            ensureResolveEngine();
        }
    }

    private boolean needsNotificationPermission() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED;
    }

    /** 从设置界面返回后同步设置：清屏开关与横屏布局立即生效，文件夹过滤变化则重新扫描。 */
    @Override
    protected void onResume() {
        super.onResume();
        if (settingsFlipActive) {
            closeSettingsFlipPreview();
        }
        if (player == null) {
            return;
        }
        int sourceVersion = LxSource.version();
        if (sourceVersion != appliedSourceVersion) {
            appliedSourceVersion = sourceVersion;
            resetResolveEngineForSourceChange();
        }
        int globalBackgroundMode = PlayerPreferences.getGlobalBackgroundMode(this);
        if (globalBackgroundMode != appliedGlobalBackgroundMode) {
            appliedGlobalBackgroundMode = globalBackgroundMode;
            recreate();
            return;
        }
        int designStyleValue = PlayerPreferences.getDesignStyle(this);
        if (designStyleValue != designStyle) {
            designStyle = designStyleValue;
            applyDesignStyle();
        }
        // 屏幕方向：设置变化时立即应用。固定横竖屏时系统不会再触发 onConfigurationChanged，
        // 因此这里手动重建界面，让封面流与面板切到对应朝向的形态（播放不中断）
        int orientation = PlayerPreferences.getOrientation(this);
        if (orientation != appliedOrientation) {
            appliedOrientation = orientation;
            applyOrientation(orientation);
            rebuildWithOrientationTransition();
        }
        // 进度条模式：设置变化时重建界面并统一套用新样式（圆点 / 细线）
        int progressStyle = PlayerPreferences.getProgressStyle(this);
        if (progressStyle != appliedProgressStyle) {
            appliedProgressStyle = progressStyle;
            appliedLineThickness = PlayerPreferences.getLineThicknessLevel(this);
            rebuildContent();
        } else {
            // 只调整了细线粗细（模式没变）：同样需要重建界面让新粗细生效
            int lineThickness = PlayerPreferences.getLineThicknessLevel(this);
            if (lineThickness != appliedLineThickness) {
                appliedLineThickness = lineThickness;
                rebuildContent();
            }
        }
        // 横竖屏切换动画：设置变化时立即套用（选「旋转」会马上播一次过渡便于看到效果）
        int animation = PlayerPreferences.getOrientationAnimation(this);
        if (animation != appliedOrientationAnimation) {
            appliedOrientationAnimation = animation;
            orientationAnimation = animation;
            applyOrientationAnimationChange();
        }
        boolean clean = PlayerPreferences.isCleanMode(this);
        // 三个设置一次性读出：重建界面时 bindViews 要用到最新的分栏卡片数
        int mode = PlayerPreferences.getLandscapeMode(this);
        int portrait = PlayerPreferences.getPortraitMode(this);
        int covers = PlayerPreferences.getSplitCovers(this);
        boolean coversChanged = covers != splitCovers;
        splitCovers = covers;
        if (clean != cleanMode) {
            cleanMode = clean;
            applyCleanMode();
        }
        // 简洁界面：只显示封面流与歌词，切换后立即套用（不需要重建布局）
        boolean simple = PlayerPreferences.isSimpleUi(this);
        if (simple != simpleMode) {
            simpleMode = simple;
            applyCleanMode();
            if (simple) {
                // 刚开启时提示一次手势用法：界面上已经没有设置按钮，长按歌词才能进设置
                Toast.makeText(this, R.string.simple_ui_hint, Toast.LENGTH_LONG).show();
            }
        }
        // 集成模式：只留下封面流，切换后立即套用（界面元素只在可见性上变化，不必重建布局）
        boolean integrated = PlayerPreferences.isIntegratedMode(this);
        if (integrated != integratedMode) {
            integratedMode = integrated;
            applyCleanMode();
            if (integrated) {
                Toast.makeText(this, R.string.integrated_hint, Toast.LENGTH_LONG).show();
            }
        }
        // 切换横屏 / 竖屏布局模式后立刻重建界面（两种朝向各有两套布局资源）
        boolean layoutChanged = mode != landscapeMode || portrait != portraitMode;
        landscapeMode = mode;
        portraitMode = portrait;
        // 设置值可能已在别处同步到字段，最终以当前配置实际解析出的布局为准。
        if (appliedLayout != desiredContentLayout()) {
            layoutChanged = true;
        }
        if (layoutChanged) {
            rebuildWithOrientationTransition();
        } else if (coversChanged && coverFlow != null) {
            // 只改了卡片数量：不必重建界面，直接让封面流重算几何
            coverFlow.setSplitCoverCount(covers);
        }
        // 播放顺序变化：封面流的排列与播放列表一起重排，正在播放的曲目不中断
        int order = PlayerPreferences.getPlayOrder(this);
        if (order != playOrder) {
            playOrder = order;
            rebuildTrackOrder(true);
        }
        // 歌曲筛选：只影响封面流与播放列表里出现哪些曲目，重新过滤一遍即可
        int filter = PlayerPreferences.getSongFilter(this);
        int filterVersion = PlayerPreferences.getSongFilterVersion(this);
        if (filter != songFilter || filterVersion != songFilterVersion) {
            songFilter = filter;
            songFilterVersion = filterVersion;
            applySongFilterChange();
        }
        // 封面间距：只影响卡片之间的距离，不需要重建界面，交回封面流重算几何即可
        int spacing = PlayerPreferences.getSpacingLevel(this);
        if (spacing != spacingLevel) {
            spacingLevel = spacing;
            cardGapScale = PlayerPreferences.spacingFactor(spacing);
            if (coverFlow != null) {
                coverFlow.setGapScale(cardGapScale);
            }
        }
        // 封面大小：同样只让封面流重算几何（卡片、间距与倒影一起等比变化）
        int cardSize = PlayerPreferences.getCardSizeLevel(this);
        if (cardSize != cardSizeLevel) {
            cardSizeLevel = cardSize;
            cardSizeScale = PlayerPreferences.cardSizeFactor(cardSize);
            if (coverFlow != null) {
                coverFlow.setCardSizeScale(cardSizeScale);
            }
        }
        // Cover Flow 卡片动画：切换后立即重算几何
        int style = PlayerPreferences.getCoverFlowStyle(this);
        if (style != coverFlowStyle) {
            coverFlowStyle = style;
            if (coverFlow != null) {
                coverFlow.setIos6Style(style == PlayerPreferences.COVERFLOW_STYLE_IOS6);
            }
        }
        int shape = PlayerPreferences.getIos6CardShape(this);
        if (shape != ios6CardShape) {
            ios6CardShape = shape;
            if (coverFlow != null) {
                coverFlow.setIos6CardShape(shape == PlayerPreferences.IOS6_CARD_SHAPE_SQUARE);
            }
        }
        // 卡片透明度：只影响卡片 alpha，不需要重建或重算几何
        int transparency = PlayerPreferences.getCardTransparency(this);
        if (transparency != cardTransparency) {
            cardTransparency = transparency;
            if (coverFlow != null) {
                coverFlow.setCardTransparency(cardTransparency);
            }
        }
        // 动画速率：变化后立即应用到封面流（从设置界面返回、不重建界面的情况下即时生效）
        float animSpeed = PlayerPreferences.getAnimationSpeedFactor(this);
        if (animSpeed != appliedAnimationSpeed) {
            appliedAnimationSpeed = animSpeed;
            if (coverFlow != null) {
                coverFlow.setAnimationSpeedScale(animSpeed);
            }
        }
        // 封面信息：歌曲名 / 作者 / 专辑名画到封面上，并隐藏面板上重复的那两行
        boolean coverInfo = PlayerPreferences.isCoverInfo(this);
        if (coverInfo != coverInfoEnabled) {
            coverInfoEnabled = coverInfo;
            if (coverFlow != null) {
                coverFlow.setCoverInfoEnabled(coverInfo);
            }
            applyCoverInfoVisibility();
        }
        // 渲染模式：切换后不需要重建界面，只让封面流改变「绘制时是否请求封面」；
        // 从「播放时渲染」切回「即时渲染」时顺手把可见卡片的真实封面补齐。
        boolean onPlayRender = PlayerPreferences.getRenderMode(this)
                == PlayerPreferences.RENDER_MODE_ON_PLAY;
        if (onPlayRender != renderOnPlay) {
            renderOnPlay = onPlayRender;
            if (coverFlow != null) {
                coverFlow.setLiveCoverLoading(!onPlayRender);
                if (!onPlayRender) {
                    coverFlow.refreshCovers();
                }
            }
        }
        // 集成模式背面板背景：设置变化后立即重绘背面板
        int backBg = PlayerPreferences.getCoverBackBackground(this);
        // 封面流背景：样式或自定义颜色变化后立即重绘背景（不需要重建界面）
        int stageMode = PlayerPreferences.getCoverFlowBackground(this);
        int stageColor = PlayerPreferences.getCoverFlowCustomColor(this);
        if (stageMode != appliedCoverFlowBackground || stageColor != appliedCoverFlowCustomColor) {
            appliedCoverFlowBackground = stageMode;
            appliedCoverFlowCustomColor = stageColor;
            coverFlowBackground = stageMode;
            coverFlowCustomColor = stageColor;
            applyCoverFlowBackground();
        }
        if (backBg != appliedCoverBackBackground) {
            appliedCoverBackBackground = backBg;
            coverBackBackground = backBg;
            applyCoverBackBackground();
        }
        // 背面板布局：设置变化后立即生效；面板正展开时直接按新布局重建一次
        int backLayout = PlayerPreferences.getCoverBackLayout(this);
        if (backLayout != appliedCoverBackLayout) {
            appliedCoverBackLayout = backLayout;
            coverBackLayout = backLayout;
            if (coverBackPanel != null) {
                rebuildCoverBackPanel();
            }
        }
        // 歌词设置（文字大小 / 延迟校准 / 单行显示原文或译文）：只更新歌词视图，不必重建界面
        int textSizeSp = PlayerPreferences.getLyricsTextSizeSp(this);
        int delayMs = PlayerPreferences.getLyricsDelayMs(this);
        int rowText = PlayerPreferences.getSingleRowTextMode(this);
        boolean blurEffect = PlayerPreferences.isLyricsBlurEffectEnabled(this);
        boolean fadeEffect = PlayerPreferences.isLyricsFadeEffectEnabled(this);
        boolean advancedEffect = PlayerPreferences.isLyricsAdvancedEffectEnabled(this);
        int fullScreenScale = PlayerPreferences.getLyricsFullScreenScalePercent(this);
        int textWeight = PlayerPreferences.getLyricsTextWeight(this);
        int fullScreenWeight = PlayerPreferences.getLyricsFullScreenWeightPercent(this);
        int blurStrength = PlayerPreferences.getLyricsBlurStrength(this);
        int blurMode = PlayerPreferences.getLyricsBlurMode(this);
        int alignment = PlayerPreferences.getLyricsAlignment(this);
        int wordAnimation = PlayerPreferences.getLyricsWordAnimation(this);
        if (textSizeSp != lyricsTextSizeSp || delayMs != lyricsDelayMs
                || rowText != singleRowTextMode || blurEffect != lyricsBlurEffect
                || fadeEffect != lyricsFadeEffect
                || advancedEffect != lyricsAdvancedEffect
                || fullScreenScale != lyricsFullScreenScalePercent
                || textWeight != lyricsTextWeight
                || fullScreenWeight != lyricsFullScreenWeightPercent
                || blurStrength != lyricsBlurStrength
                || blurMode != lyricsBlurMode
                || alignment != lyricsAlignment
                || wordAnimation != lyricsWordAnimation) {
            lyricsTextSizeSp = textSizeSp;
            lyricsDelayMs = delayMs;
            singleRowTextMode = rowText;
            lyricsBlurEffect = blurEffect;
            lyricsFadeEffect = fadeEffect;
            lyricsAdvancedEffect = advancedEffect;
            lyricsFullScreenScalePercent = fullScreenScale;
            lyricsTextWeight = textWeight;
            lyricsFullScreenWeightPercent = fullScreenWeight;
            lyricsBlurStrength = blurStrength;
            lyricsBlurMode = blurMode;
            lyricsAlignment = alignment;
            lyricsWordAnimation = wordAnimation;
            applyLyricsPreferences();
        }
        boolean translationEnabled = PlayerPreferences.isLyricsTranslationEnabled(this);
        if (translationEnabled != appliedLyricsTranslation) {
            appliedLyricsTranslation = translationEnabled;
            Track current = player == null ? null : player.getCurrentTrack();
            if (current != null) {
                loadLyrics(current);
            }
        }
        // 睡眠计时：0 表示关闭，非 0 表示重新开始计时
        int sleepMinutes = PlayerPreferences.getSleepMinutes(this);
        if (sleepMinutes != appliedSleepMinutes) {
            appliedSleepMinutes = sleepMinutes;
            armSleepTimer(sleepMinutes);
        }
        List<String> folders = PlayerPreferences.getFolders(this);
        boolean folderFilter = PlayerPreferences.isFolderFilterEnabled(this);
        boolean needLibraryScan = false;
        if (!folders.equals(appliedFolders) || folderFilter != appliedFolderFilter) {
            appliedFolders = folders;
            appliedFolderFilter = folderFilter;
            needLibraryScan = true;
        }
        int folderSongVersion = PlayerPreferences.getFolderSongVersion(this);
        if (folderSongVersion != appliedFolderSongVersion) {
            appliedFolderSongVersion = folderSongVersion;
            needLibraryScan = true;
        }
        if (needLibraryScan && hasAudioPermission()) {
            startLibraryScan();
        }
        // 「扫描的文件夹」二级界面里对每一份在线歌单的勾选：任何一份变化都重新合并。
        // 这里比较指纹而不是曲目总数 —— 只看总数会漏掉「取消勾选 A、同时勾选 B，总数不变」的情形。
        String playlistSelection = PlayerPreferences.getPlaylistSelectionSignature(this);
        if (!playlistSelection.equals(appliedPlaylistSelection)) {
            appliedPlaylistSelection = playlistSelection;
            appliedIncludePlaylist = PlayerPreferences.isPlaylistIncluded(this);
            applyLxPlaylistTracks(LxPlaylist.count(this));
        }
        // 「搜索歌曲」界面选中的曲目：先记下，等播放列表合并完成后再定位
        // （歌单导入的曲目会在下面被重新合并，提前定位会被那次重建覆盖）
        long pickedTrackId = SearchActivity.consumePendingTrackId();
        // 「在线搜索（LX 音源）」里解析成功的歌曲：并入播放列表（负数 id + http(s) 地址）
        addOnlineTracks(LxSearchActivity.consumePendingTracks());
        // 「在线搜索」里下载完成的歌曲：新文件已进媒体库，重扫一次让它成为正式的本地曲目
        if (LxSearchActivity.consumeRescanRequest() && hasAudioPermission()) {
            startLibraryScan();
        }
        // 「导入 LX 歌单」变化：重新合并导入的曲目（清空后它们会从封面流里消失）
        int importedCount = LxPlaylist.count(this);
        int importedVersion = LxPlaylist.contentVersion();
        if (importedCount != appliedLxPlaylistCount
                || importedVersion != appliedLxPlaylistVersion) {
            applyLxPlaylistTracks(importedCount);
            appliedLxPlaylistVersion = importedVersion;
        }
        Set<String> changedCoverKeys = LxPlaylistSongsActivity.consumeCoverKeys();
        if (!changedCoverKeys.isEmpty() && coverFlow != null) {
            coverFlow.reloadCovers(changedCoverKeys);
        }
        // 设置页返回时，如果全屏歌词还开着，立即套用新的背景样式。
        if (fullPlayerPanel != null && player != null && player.hasTrack()) {
            fullBackgroundMode = -1;
            updateFullPlayerBackground(player.getCurrentTrack());
        }
        // 列表已稳定：定位到「搜索歌曲」界面选中的曲目。
        // 这里不能用 >= 0 判断 —— 歌单导入与在线曲目的 id 都是负数。
        if (pickedTrackId != SearchActivity.NO_TRACK) {
            locateTrackById(pickedTrackId);
        }
        if (player != null) {
            player.refreshVolume();
        }
        if (coverFlow != null) {
            coverFlow.setSlideFlipEnabled(
                    PlayerPreferences.isIntegratedSlideFlipEnabled(this));
        }
        int wordLyricsVersion = PlayerPreferences.getOnlineWordLyricsVersion(this);
        int localWordLyricsVersion = PlayerPreferences.getLocalWordLyricsVersion(this);
        if (wordLyricsVersion != appliedOnlineWordLyricsVersion
                || localWordLyricsVersion != appliedLocalWordLyricsVersion) {
            appliedOnlineWordLyricsVersion = wordLyricsVersion;
            appliedLocalWordLyricsVersion = localWordLyricsVersion;
            reloadLyricsForWordSetting();
        }
        clearStaleLibraryStatus();
    }

    /** 供 MV 搜索页获取最近播放的歌曲。 */
    public static Track currentTrackSnapshot() {
        return currentTrackSnapshot;
    }

    /** 播放 MV 前暂停主界面音乐，避免两路声音叠加。 */
    public static void pauseMusicForMv() {
        MainActivity activity = currentInstance;
        if (activity != null && activity.player != null && activity.player.isPlaying()) {
            activity.player.toggle();
        }
    }

    /** 打开设置界面。 */
    private void openSettings() {
        startActivity(new Intent(this, SettingsActivity.class));
    }

    /** 集成模式长按卡片：先翻到背面的缩小设置预览，再展开设置页。 */
    private void openIntegratedSettings() {
        if (coverFlow == null || settingsFlipPanel != null || settingsFlipLaunchPending
                || settingsFlipActive) {
            return;
        }
        if (coverBackPanel != null) {
            collapseCoverBackImmediately();
        }
        Rect rect = new Rect();
        if (!resolveCoverBackFrame(rect)) {
            openSettings();
            return;
        }
        int[] location = new int[2];
        coverFlow.getLocationOnScreen(location);
        settingsCardLeft = rect.left + location[0];
        settingsCardTop = rect.top + location[1];
        settingsCardWidth = rect.width();
        settingsCardHeight = rect.height();
        if (PlayerPreferences.getIntegratedSettingsAnimation(this)
                == PlayerPreferences.INTEGRATED_SETTINGS_ANIMATION_ROTATE) {
            launchCardSettings(false);
            return;
        }

        ViewGroup group = (ViewGroup) findViewById(android.R.id.content);
        int screenWidth = group.getWidth() > 0 ? group.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        int screenHeight = group.getHeight() > 0 ? group.getHeight()
                : getResources().getDisplayMetrics().heightPixels;
        FrameLayout preview = new FrameLayout(this);
        preview.setBackgroundResource(R.drawable.bg_cover_back);
        preview.setClipToOutline(true);
        View settingsContent = LayoutInflater.from(new android.view.ContextThemeWrapper(
                this, R.style.SettingsTheme))
                .inflate(R.layout.activity_settings, preview, false);
        settingsContent.setPivotX(0f);
        settingsContent.setPivotY(0f);
        settingsContent.setScaleX((float) rect.width() / Math.max(1, screenWidth));
        settingsContent.setScaleY((float) rect.height() / Math.max(1, screenHeight));
        preview.addView(settingsContent, new FrameLayout.LayoutParams(screenWidth, screenHeight));
        preview.setCameraDistance(flipCameraDistance());
        group.addView(preview, coverBackParams(rect, group));
        settingsFlipPanel = preview;
        coverBackPanel = preview;
        settingsFlipLaunchPending = true;
        applyCoverFlipProgress(0f);
        slideFlipDurationOverride = 300L;
        preview.post(new Runnable() {
            @Override
            public void run() {
                startCoverFlip(true);
            }
        });
    }

    /** 封面翻到设置预览背面后，再启动半透明设置页。 */
    private void launchCardSettingsAfterFlip() {
        if (!settingsFlipLaunchPending) return;
        settingsFlipLaunchPending = false;
        settingsFlipActive = true;
        launchCardSettings(true);
    }

    private void launchCardSettings(boolean alreadyFlipped) {
        Intent intent = new Intent(this, CardSettingsActivity.class);
        intent.putExtra(SettingsActivity.EXTRA_FROM_CARD, true);
        intent.putExtra(SettingsActivity.EXTRA_CARD_ALREADY_FLIPPED, alreadyFlipped);
        intent.putExtra(SettingsActivity.EXTRA_CARD_LEFT, settingsCardLeft);
        intent.putExtra(SettingsActivity.EXTRA_CARD_TOP, settingsCardTop);
        intent.putExtra(SettingsActivity.EXTRA_CARD_WIDTH, settingsCardWidth);
        intent.putExtra(SettingsActivity.EXTRA_CARD_HEIGHT, settingsCardHeight);
        startActivity(intent);
        overridePendingTransition(0, 0);
    }

    /** 设置页返回后，把设置预览翻回封面。 */
    private void closeSettingsFlipPreview() {
        View preview = settingsFlipPanel;
        settingsFlipPanel = null;
        settingsFlipActive = false;
        if (preview == null) return;
        if (coverBackPanel == preview) {
            hideCoverBack();
        } else {
            new PanelRemoveTask(preview).run();
        }
    }

    /**
     * 面板可见性：清屏播放隐藏全部面板，简洁界面只留封面流与歌词，
     * 集成模式只留封面流（背面板在点击封面时才翻转出来），三者都关闭时是完整界面。
     * <ul>
     *     <li>清屏播放：隐藏控制面板与歌词，只留下封面流、播放/暂停键与设置按钮；</li>
     *     <li>简洁界面：隐藏控制面板，只留下封面流与歌词（点歌词播放/暂停、长按歌词进设置）；</li>
     *     <li>集成模式：隐藏全部面板与按钮，只留下封面流（点击封面翻转出背面控制面板，
     *         长按封面进设置）；</li>
     *     <li>无曲目时始终保留设置按钮，避免权限被拒或曲库为空时进不去设置。</li>
     * </ul>
     */
    private void applyCleanMode() {
        boolean hasTracks = !tracks.isEmpty();
        boolean simple = simpleMode && hasTracks;
        boolean integrated = integratedMode && hasTracks;
        boolean showPlayer = hasTracks && !cleanMode && !simple && !integrated;
        boolean showLyrics = hasTracks && (simple || !cleanMode) && !integrated;
        if (hud != null) {
            // 横屏分栏模式的歌词长在右侧控制面板里：简洁界面下只隐藏面板内除歌词以外的控件
            boolean lyricsInHud = lyricsPanel != null && lyricsPanel.getParent() == hud;
            if (simple && lyricsInHud) {
                hud.setVisibility(View.VISIBLE);
                setHudLyricsOnly(true);
            } else {
                setHudLyricsOnly(false);
                hud.setVisibility(showPlayer ? View.VISIBLE : View.GONE);
            }
        }
        if (lyricsPanel != null) {
            lyricsPanel.setVisibility(showLyrics ? View.VISIBLE : View.GONE);
        }
        if (quickPlayButton != null) {
            quickPlayButton.setVisibility(hasTracks && cleanMode && !simple && !integrated
                    ? View.VISIBLE : View.GONE);
        }
        if (settingsButton != null) {
            // 简洁界面与集成模式都用「长按」代替设置按钮；没有曲目时（碰不到歌词与封面）
            // 仍然保留按钮，避免进不去设置
            settingsButton.setVisibility((!simple && !integrated) || !hasTracks
                    ? View.VISIBLE : View.GONE);
        }
        // 歌词手势：没有曲目时不接管触摸，其它情况按简洁界面/普通模式分别装配
        applyLyricsInteraction(!hasTracks || integrated
                ? LYRICS_GESTURE_NONE
                : (simple ? LYRICS_GESTURE_SIMPLE : LYRICS_GESTURE_NORMAL));
        if (!simple && !integrated) {
            // 退出简洁界面/集成模式时顺手收起浮出的进度条
            hideSimpleProgress();
        }
        if (!integrated) {
            // 退出集成模式时收起翻转出来的背面板
            hideCoverBack();
        }
        // 封面信息开启后，歌曲名 / 作者 / 专辑名已经画在封面上了，面板上不再重复显示
        applyCoverInfoVisibility();
        applyStageInsets();
    }

    /**
     * 把「可视区间」交给封面流：给视图设置对应高度的内边距，卡片与倒影正好排在这段区间里。
     * <ul>
     *     <li>横屏浮层模式：歌词条与控制栏是半透明浮层，按 dimens 的固定高度预留；</li>
     *     <li>竖屏：歌词面板与底部控制面板都是覆盖层，用它们的实测高度（wrap_content）；</li>
     *     <li>面板隐藏时（清屏播放 / 简洁界面）对应方向的内边距清零 → 卡片真正铺满。</li>
     * </ul>
     * 横屏分栏模式的封面流独占一列，不需要预留。
     */
    private void applyStageInsets() {
        if (coverFlow == null) {
            return;
        }
        int top = 0;
        int bottom = 0;
        if (integratedMode) {
            // 集成模式：面板全部隐藏，卡片真正铺满整个舞台
            top = 0;
            bottom = 0;
        } else if (isOverlayLayout()) {
            // 浮层模式：歌词条是唯一硬边界，按 dimens 预留；隐藏时对应方向不预留
            top = isVisible(lyricsPanel)
                    ? getResources().getDimensionPixelSize(R.dimen.overlay_lyrics_band) : 0;
            // 底部控制栏是渐隐浮层：横屏浮层模式按固定高度预留，竖屏浮层模式不预留 ——
            // 卡片与预留的倒影整块排在「歌词条下沿 ~ 屏幕底部」，倒影自然沉进控制栏的渐隐里
            bottom = isVisible(hud) && isLandscape()
                    ? getResources().getDimensionPixelSize(R.dimen.overlay_hud_band) : 0;
        } else if (!isLandscape()) {
            // 竖屏：两个面板都是 wrap_content 的覆盖层，只有可见时才需要让出空间
            top = isVisible(lyricsPanel) ? measuredHeight(topBar) : 0;
            bottom = isVisible(hud) ? measuredHeight(hud) : 0;
        }
        if (coverFlow.getPaddingTop() != top || coverFlow.getPaddingBottom() != bottom) {
            coverFlow.setPadding(coverFlow.getPaddingLeft(), top,
                    coverFlow.getPaddingRight(), bottom);
            // 内边距变化不改变视图尺寸，onSizeChanged 不会回调，需显式重算几何
            coverFlow.refreshGeometry();
        }
    }

    private static boolean isVisible(View view) {
        return view != null && view.getVisibility() == View.VISIBLE;
    }

    private static int measuredHeight(View view) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return 0;
        }
        return view.getHeight();
    }

    /** 当前是否竖屏（竖屏的面板是覆盖层，要用实测高度作为封面流的可视区间）。 */
    private boolean isLandscape() {
        return getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
    }

    /**
     * 横屏分栏模式的简洁界面：隐藏右侧控制面板里除歌词以外的所有控件，并去掉面板底色，
     * 右侧只留下歌词。
     */
    private void setHudLyricsOnly(boolean lyricsOnly) {
        if (!(hud instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) hud;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == lyricsPanel) {
                continue;
            }
            child.setVisibility(lyricsOnly ? View.GONE : View.VISIBLE);
        }
        if (lyricsOnly) {
            hud.setBackground(null);
        } else {
            // 只有横屏分栏模式的歌词长在面板里，面板自带的是分栏渐变底
            boolean lyricsInHud = lyricsPanel != null && lyricsPanel.getParent() == hud;
            hud.setBackgroundResource(lyricsInHud
                    ? R.drawable.bg_panel_scrim : R.drawable.bg_hud_scrim);
        }
    }

    /**
     * 歌词手势按模式装配：
     * <ul>
     *     <li>{@link #LYRICS_GESTURE_NORMAL}（普通模式）：双击歌词把封面流定位到正在播放的歌曲，
     *         长按歌词打开「搜索歌曲」界面，左滑定位到最后一首、右滑定位到第一首；单击不做事；</li>
     *     <li>{@link #LYRICS_GESTURE_SIMPLE}（简洁界面）：单击播放/暂停、双击浮出进度条、
     *         长按开启设置、左滑下一曲、右滑上一曲；</li>
     *     <li>{@link #LYRICS_GESTURE_NONE}（没有曲目）：不接管触摸，避免挡住封面流的拖动与甩动。</li>
     * </ul>
     */
    private void applyLyricsInteraction(int mode) {
        lyricsGestureMode = mode;
        if (lyricsPanel == null) {
            return;
        }
        boolean interactive = mode != LYRICS_GESTURE_NONE;
        lyricsPanel.setClickable(interactive);
        lyricsPanel.setLongClickable(interactive);
        if (interactive) {
            if (lyricsGestureDetector == null) {
                lyricsGestureDetector = new GestureDetector(this, new LyricsGestureListener());
            }
            // 手势识别器接管全部触摸（onTouch 返回 true），因此不再注册点击/长按监听
            lyricsPanel.setOnTouchListener(this);
        } else {
            lyricsPanel.setOnTouchListener(null);
        }
    }

    /**
     * 面板高度是 wrap_content，布局完成后才知道；监听全局布局把可视区间同步给封面流，
     * 这样旋转屏幕、切换清屏播放或简洁界面后，卡片与倒影都跟着面板走。
     */
    private final class StageInsetsLayoutListener implements ViewTreeObserver.OnGlobalLayoutListener {
        @Override
        public void onGlobalLayout() {
            applyStageInsets();
        }
    }

    /** 应用 MD3 / 液态玻璃设计风格到 HUD 与全屏歌词浮层。 */
    private void applyDesignStyle() {
        applyHudDesignStyle();
        applyFullBodyDesignStyle();
        refreshGlassBackdrops();
    }

    private void applyHudDesignStyle() {
        if (!(hud instanceof LiquidGlassView)) {
            return;
        }
        LiquidGlassView glass = (LiquidGlassView) hud;
        boolean enabled = designStyle == PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS;
        glass.setCornerRadiusDp(30f);
        glass.setGlassEnabled(enabled);
        ViewGroup.LayoutParams params = glass.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            int margin = enabled ? Math.round(dp(12)) : 0;
            ((ViewGroup.MarginLayoutParams) params).setMargins(margin, margin, margin, margin);
            glass.setLayoutParams(params);
        }
        if (enabled) {
            glass.setBackground(null);
        } else {
            glass.setBackgroundResource(R.drawable.bg_hud_scrim);
            glass.setBackdrop(null);
        }
    }

    private void applyFullBodyDesignStyle() {
        if (!(fullBody instanceof LiquidGlassView)) {
            return;
        }
        LiquidGlassView glass = (LiquidGlassView) fullBody;
        boolean enabled = designStyle == PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS;
        glass.setCornerRadiusDp(32f);
        glass.setGlassEnabled(enabled);
        ViewGroup.LayoutParams params = glass.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            int margin = enabled ? Math.round(dp(14)) : 0;
            ((ViewGroup.MarginLayoutParams) params).setMargins(margin, margin, margin, margin);
            glass.setLayoutParams(params);
        }
        glass.setBackground(null);
        glass.setElevation(enabled ? dp(10) : 0f);
        glass.setClipToOutline(enabled);
        if (!enabled) {
            glass.setBackdrop(null);
        }
    }

    /** 更新玻璃面板背后的封面模糊素材。 */
    private void refreshGlassBackdrops() {
        if (designStyle != PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS) {
            return;
        }
        if (hud instanceof LiquidGlassView) {
            Track track = selectedTrack();
            Bitmap cover = coverFlow == null || track == null
                    ? null : coverFlow.getCoverBitmap(track);
            ((LiquidGlassView) hud).setBackdrop(cover);
        }
        if (fullBody instanceof LiquidGlassView) {
            ((LiquidGlassView) fullBody).setBackdrop(blurredBackground);
        }
    }

    private void bindViews() {
        coverFlow = (CoverFlowView) findViewById(R.id.cover_flow);
        topBar = findViewById(R.id.top_bar);
        hud = findViewById(R.id.hud);
        statusText = (TextView) findViewById(R.id.status_text);
        titleText = (TextView) findViewById(R.id.track_title);
        subtitleText = (TextView) findViewById(R.id.track_subtitle);
        positionText = (TextView) findViewById(R.id.time_position);
        durationText = (TextView) findViewById(R.id.time_duration);
        seekBar = (SeekBar) findViewById(R.id.seek_bar);
        playButton = (ImageButton) findViewById(R.id.btn_play);
        quickPlayButton = (ImageButton) findViewById(R.id.btn_quick_play);
        settingsButton = (ImageButton) findViewById(R.id.btn_settings);
        lyricsPanel = findViewById(R.id.lyrics_panel);
        lyricsView = (LyricsView) findViewById(R.id.lyrics_view);
        simpleProgressPanel = findViewById(R.id.simple_progress_panel);
        simpleSeekBar = (SeekBar) findViewById(R.id.simple_seek_bar);
        simplePositionText = (TextView) findViewById(R.id.simple_time_position);
        simpleDurationText = (TextView) findViewById(R.id.simple_time_duration);
        // 集成模式的背面板是点击封面时才动态添加的：重新 inflate 后旧面板随旧布局一起废弃
        coverBackPanel = null;
        backTitle = null;
        backSubtitle = null;
        backSeekBar = null;
        backPositionText = null;
        backDurationText = null;
        backPlayButton = null;
        mainHandler.removeCallbacks(coverBackRepositionTask);
        backLyricsView = null;
        // 翻转动画与「收起中」的旧面板一并清掉：重建布局后它们对应的视图已经废弃
        cancelCoverFlip(false);
        discardClosingCoverBack();
        simpleSeekBar.setOnSeekBarChangeListener(this);
        // 每次 inflate 都从「收起」状态开始：换朝向 / 换横屏模式后不会残留上一条进度条
        mainHandler.removeCallbacks(simpleProgressHideTask);
        simpleProgressVisible = false;
        simpleProgressPanel.setVisibility(View.GONE);
        // 歌词区随布局变化：竖屏在底部面板内、横屏分栏模式在右侧面板内、横屏浮层模式是顶部一行。
        // 高度由布局决定：LyricsView 会按实际高度自动在单行 / 多行之间切换
        coverFlow.setOverlayStage(isOverlayLayout());
        // 竖屏第二种模式：把封面流整体旋转 90° 竖过来（卡片纵向排布，上下滑动切换歌曲）
        coverFlow.setVerticalStage(isVerticalLayout());
        // 横屏分栏舞台一次展示 7 张或 5 张封面（由设置决定，切换后立即重算几何）
        coverFlow.setSplitCoverCount(splitCovers);
        // Cover Flow 卡片动画：当前效果 / iOS6 纵深递进
        coverFlow.setIos6Style(coverFlowStyle == PlayerPreferences.COVERFLOW_STYLE_IOS6);
        coverFlow.setIos6CardShape(
                ios6CardShape == PlayerPreferences.IOS6_CARD_SHAPE_SQUARE);
        // 封面间距倍率（设置里的「封面间距」档位），只影响卡片之间的距离
        coverFlow.setGapScale(cardGapScale);
        // 封面大小倍率（设置里的「封面大小」档位）：卡片与倒影一起等比放大/缩小
        coverFlow.setCardSizeScale(cardSizeScale);
        // 卡片透明度（设置里的「卡片透明度」）：0% 时所有卡片不透明
        coverFlow.setCardTransparency(cardTransparency);
        // 动画速率（设置里的「动画速率」档位）：全局缩放封面流动画的快慢。
        // 每次 inflate 后重新套用一次（旋转屏幕、切换布局模式会重建界面，
        // onConfigurationChanged 不触发 onResume，必须在这里保证倍率不丢失）
        appliedAnimationSpeed = PlayerPreferences.getAnimationSpeedFactor(this);
        coverFlow.setAnimationSpeedScale(appliedAnimationSpeed);
        // 封面信息（歌曲名 / 作者 / 专辑名画到封面上）：旋转屏幕、切换布局模式后会重新
        // inflate 出新的封面流，这里必须重新套用一次，否则信息会在切换横竖屏后消失
        // （onConfigurationChanged 不会触发 onResume，onResume 里的检测分支不参与）
        coverFlow.setCoverInfoEnabled(coverInfoEnabled);
        applyDesignStyle();
        // 渲染模式（播放时渲染）：绘制过程不请求真实封面，拖动时只画占位封面
        coverFlow.setLiveCoverLoading(!renderOnPlay);
        // 封面流背景（纯黑 / 自定义颜色 / 跟随封面主题色）：每次 inflate 后重新套用
        applyCoverFlowBackground();
        // 封面解码完成后重算主题色：占位封面算出来的颜色并不是真实的封面主色
        coverFlow.setOnCoverUpdatedListener(new CoverUpdateHandler());
        // 集成模式：点击封面翻转出背面的控制面板（收起时由 Activity 同步转回封面）
        coverFlow.setIntegratedMode(integratedMode);
        coverFlow.setSlideFlipEnabled(
                PlayerPreferences.isIntegratedSlideFlipEnabled(this));
        coverFlow.collapseFlip();
        // 横竖屏切换动画：选「淡入」时封面流不做旋转过渡，交给布局重排的淡入
        coverFlow.setRollAnimationEnabled(
                orientationAnimation != PlayerPreferences.ORIENTATION_ANIMATION_FADE);
        // 歌词设置（文字大小 / 延迟校准 / 单行显示原文或译文）：每次 inflate 后重新套用
        applyLyricsPreferences();
        // 进度条模式（圆点 / 细线）：每次重建布局后统一套用（XML 默认是圆点样式）
        applyProgressBarStyle();
        // 竖屏的面板都是 wrap_content，只有布局完成后才知道高度，
        // 因此监听全局布局，把可视区间（歌词下沿 ~ 控制栏上沿）同步给封面流
        coverFlow.getViewTreeObserver().addOnGlobalLayoutListener(new StageInsetsLayoutListener());
    }

    /** 进度条模式：细线模式去掉拖动手柄并换成细轨道，圆点模式保持布局默认。 */
    private void styleSeekBar(final SeekBar bar) {
        if (bar == null) {
            return;
        }
        if (PlayerPreferences.getProgressStyle(this) != PlayerPreferences.PROGRESS_STYLE_LINE) {
            return; // 圆点样式：保持布局 XML 默认外观
        }
        // 透明 thumb：细线模式任何情况下（含拖动中）都不显示圆点手柄
        bar.setThumb(new ColorDrawable(0x00000000));
        Drawable line = getDrawable(R.drawable.progress_bar_line);
        if (line != null) {
            bar.setProgressDrawable(line);
            bar.setProgressTintList(null);
            bar.setProgressBackgroundTintList(null);
        }
        if (bar instanceof VerticalSeekBar) {
            return; // 竖向分栏条是旋转绘制，挤压方向不同，只去掉手柄
        }
        // 增大触摸区域：细线模式下整条进度条的触摸高度放大，避免拖动时误触上方歌词
        bar.setMinimumHeight(Math.round(dp(48)));
        // 用垂直 padding 把轨道压到目标粗细：SeekBar 会把 progressDrawable 拉伸到
        // 视图高度（默认 20+dp），不挤压就会变成粗条 + 末端圆头。布局完成回调里
        // 上下各让出 (视图高 - 目标粗细) / 2 的 padding，并重设 drawable bounds
        final int thickness = Math.round(
                PlayerPreferences.lineThicknessDp(
                        PlayerPreferences.getLineThicknessLevel(this))
                * getResources().getDisplayMetrics().density);
        bar.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b,
                                       int ol, int ot, int or, int ob) {
                applyLineThicknessPadding(bar, thickness);
            }
        });
    }

    /** 布局完成后按目标粗细挤压进度条上下 padding，并重设轨道 bounds 保证真实渲染为细线。 */
    private void applyLineThicknessPadding(SeekBar bar, int thickness) {
        int height = bar.getHeight();
        if (height <= 0) {
            return; // 还没完成布局，onLayoutChange 会在布局完成后再次回调
        }
        int inner = height - bar.getPaddingTop() - bar.getPaddingBottom();
        if (inner <= thickness) {
            return;
        }
        int extra = (inner - thickness) / 2;
        bar.setPadding(bar.getPaddingLeft(), bar.getPaddingTop() + extra,
                bar.getPaddingRight(), bar.getPaddingBottom() + extra);
        // 关键：setPadding 不改变视图总尺寸，ProgressBar 不会自动重算 progressDrawable
        // 的 bounds（onSizeChanged 只在尺寸变化时触发），必须手动按新 padding 重设，
        // 否则轨道仍按旧 bounds 拉满整个高度——这就是之前粗细档位看起来都一样的原因
        Drawable line = getDrawable(R.drawable.progress_bar_line);
        if (line != null) {
            int width = bar.getWidth() - bar.getPaddingLeft() - bar.getPaddingRight();
            int top = bar.getPaddingTop();
            line.setBounds(bar.getPaddingLeft(), top,
                    bar.getPaddingLeft() + width, top + thickness);
            bar.setProgressDrawable(line);
        }
    }

    /** 把进度条模式应用到当前界面上所有进度条（含动态创建的背面面板与全屏浮层）。 */
    private void applyProgressBarStyle() {
        styleSeekBar(seekBar);
        styleSeekBar(simpleSeekBar);
        if (backSeekBar != null) {
            styleSeekBar(backSeekBar);
        }
        if (fullProgressBar != null) {
            styleSeekBar(fullProgressBar);
        }
    }

    private void wireListeners() {
        coverFlow.setOnItemSelectedListener(this);
        coverFlow.setOnItemClickListener(this);
        coverFlow.setOnItemLongClickListener(this);
        coverFlow.setOnFlipGestureListener(new FlipGestureListener());
        playButton.setOnClickListener(this);
        quickPlayButton.setOnClickListener(this);
        // 长按播放键：查看当前播放歌曲的网易云在线评论
        playButton.setOnLongClickListener(this);
        quickPlayButton.setOnLongClickListener(this);
        settingsButton.setOnClickListener(this);
        findViewById(R.id.btn_previous).setOnClickListener(this);
        findViewById(R.id.btn_next).setOnClickListener(this);
        seekBar.setOnSeekBarChangeListener(this);
        // 长按顶部歌名 / 歌手名：弹出全屏歌词/控制浮层（所有界面模式通用，返回键关闭）
        titleText.setOnLongClickListener(this);
        subtitleText.setOnLongClickListener(this);
        // 集成模式背面板上的歌词用「普通模式」那套手势，与主歌词视图共用同一组阈值
        backGestureDetector = new GestureDetector(this, new CoverBackGestureListener());
        // 纯歌词模式的标题手势
        backTitleGestureDetector = new GestureDetector(this, new BackTitleGestureListener());
    }

    /**
     * 旋转屏幕时 Activity 不会重建（manifest 声明了 configChanges），布局不会自动切换。
     * 这里手动重新 inflate，随后恢复播放状态、歌词与可见性。
     */
    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 不在这里直接 rebuildContent：先用「截图覆盖法」把旧界面盖住，
        // 再在遮罩后面完成换版，最后让遮罩淡出 / 旋出，避免瞬间闪切
        rebuildWithOrientationTransition();
    }

    /** 当前朝向 + 布局模式对应的布局资源。 */
    private int desiredContentLayout() {
        boolean landscape = getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        if (landscape) {
            return landscapeMode == PlayerPreferences.LANDSCAPE_MODE_OVERLAY
                    ? R.layout.activity_main_overlay : R.layout.activity_main;
        }
        // 竖屏浮层模式：把横屏浮层布局竖过来（封面流占满全屏，歌词在上、透明控制栏在下）
        return portraitMode == PlayerPreferences.PORTRAIT_MODE_OVERLAY
                ? R.layout.activity_main_portrait_overlay : R.layout.activity_main;
    }

    /** 是否处于「封面流占满全屏、歌词与控制栏浮在其上下」的浮层模式（横屏或竖屏）。 */
    private boolean isOverlayLayout() {
        return appliedLayout == R.layout.activity_main_overlay
                || appliedLayout == R.layout.activity_main_portrait_overlay;
    }

    /**
     * 朝向切换过渡：横竖屏互换时按设置里的「屏幕切换动画」衔接两块布局，避免换版时画面突兀。
     *
     * <p>只要布局真的换了（例如竖屏浮层 → 横屏分栏、竖屏浮层 → 横屏浮层）就播放：
     * 「旋转」让每张封面从上一朝向的 90° 姿态转回归位；「淡入」不旋转，
     * 只把新布局上下的歌词条与控制栏柔和浮现出来。两种模式都会淡入控制栏。
     */
    private void playOrientationTransition(int previousLayout, float previousCardSize,
            boolean fromPortrait) {
        if (coverFlow == null) {
            return;
        }
        if (orientationAnimation == PlayerPreferences.ORIENTATION_ANIMATION_FADE) {
            // 「淡入」：不做旋转，只让上下的歌词条与控制栏柔和浮现
            fadeInChrome(lyricsPanel);
            fadeInChrome(hud);
            fadeInChrome(settingsButton);
            return;
        }
        // 参数是“是否来自竖屏”：由 rebuildWithOrientationTransition 记录的真实旧朝向传入
        coverFlow.playOrientationRoll(fromPortrait, previousCardSize);
        fadeInChrome(lyricsPanel);
        fadeInChrome(hud);
        fadeInChrome(settingsButton);
    }

    // 朝向切换过渡：先用旧界面的截图盖住，再在遮罩后面换版，最后淡出 / 旋出遮罩。
    // 直接 setContentView 会把旧视图瞬间销毁、窗口尺寸也已经改变，只对内部 View 做属性
    // 动画是无效的，因此用这一层截图遮罩承担「过渡中的那一帧」。
    private void rebuildWithOrientationTransition() {
        if (player == null || isFinishing()) {
            return;
        }
        int previousLayout = appliedLayout;
        // 先记下上一朝向的卡片边长：重建后用它算整面封面墙的起手缩放
        float previousCardSize = coverFlow == null ? 0f : coverFlow.getCardSize();
        // 标准竖屏与横屏分栏共用 activity_main，必须用真实配置朝向判断来源。
        boolean fromPortrait = appliedConfigurationOrientation == Configuration.ORIENTATION_PORTRAIT;
        boolean overlayReady = prepareOrientationOverlay();
        rebuildContent();
        appliedConfigurationOrientation = getResources().getConfiguration().orientation;
        playOrientationTransition(previousLayout, previousCardSize, fromPortrait);
        if (overlayReady) {
            startOrientationOverlayAnimation(fromPortrait);
        }
    }

    // 截一张当前界面的图并铺成全屏遮罩；截图失败时返回 false，调用方直接换版。
    private boolean prepareOrientationOverlay() {
        if (transitionRunning || isFinishing()) {
            return false;
        }
        Bitmap bitmap = captureScreen();
        if (bitmap == null) {
            return false;
        }
        View decor = getWindow() == null ? null : getWindow().getDecorView();
        if (!(decor instanceof ViewGroup)) {
            bitmap.recycle();
            return false;
        }
        ImageView overlay = new ImageView(this);
        overlay.setImageBitmap(bitmap);
        overlay.setScaleType(ImageView.ScaleType.CENTER_CROP);
        overlay.setBackgroundColor(0xFF000000);
        overlay.setClickable(false);
        overlay.setFocusable(false);
        try {
            ((ViewGroup) decor).addView(overlay, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        } catch (RuntimeException e) {
            Log.w(TAG, "添加朝向过渡遮罩失败", e);
            bitmap.recycle();
            return false;
        }
        transitionOverlay = overlay;
        transitionBitmap = bitmap;
        transitionRunning = true;
        return true;
    }

    // 把当前界面（DecorView）画进一张位图；失败（含硬件加速视图绘制异常）返回 null。
    private Bitmap captureScreen() {
        View root = getWindow() == null ? null : getWindow().getDecorView();
        if (root == null) {
            return null;
        }
        int width = root.getWidth();
        int height = root.getHeight();
        if (width <= 0 || height <= 0) {
            return null;
        }
        try {
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            root.draw(canvas);
            return bitmap;
        } catch (Throwable e) {
            Log.w(TAG, "截取朝向过渡截图失败", e);
            return null;
        }
    }

    // 按设置播放遮罩动画：淡入模式只渐隐；旋转模式按方向转 ±90° 并轻微缩小。
    private void startOrientationOverlayAnimation(boolean fromPortrait) {
        ImageView overlay = transitionOverlay;
        if (overlay == null) {
            transitionRunning = false;
            return;
        }
        if (orientationAnimation == PlayerPreferences.ORIENTATION_ANIMATION_FADE) {
            overlay.animate().alpha(0f)
                    .setDuration(Math.max(40L, Math.round(OVERLAY_FADE_MS / animationSpeedScale())))
                    .setInterpolator(new DecelerateInterpolator())
                    .withEndAction(new OverlayRemoveTask())
                    .start();
            return;
        }
        overlay.animate()
                .rotation(fromPortrait ? -OVERLAY_ROTATE_DEGREES : OVERLAY_ROTATE_DEGREES)
                .scaleX(OVERLAY_END_SCALE)
                .scaleY(OVERLAY_END_SCALE)
                .alpha(0f)
                .setDuration(Math.max(40L, Math.round(OVERLAY_ROTATE_MS / animationSpeedScale())))
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(new OverlayRemoveTask())
                .start();
    }

    // 移除遮罩并回收位图：动画结束、界面销毁都走这里，避免内存泄漏。
    private void removeOrientationOverlay() {
        ImageView overlay = transitionOverlay;
        Bitmap bitmap = transitionBitmap;
        transitionOverlay = null;
        transitionBitmap = null;
        transitionRunning = false;
        if (overlay != null) {
            overlay.animate().cancel();
            overlay.setImageDrawable(null);
            if (overlay.getParent() instanceof ViewGroup) {
                ((ViewGroup) overlay.getParent()).removeView(overlay);
            }
        }
        if (bitmap != null && !bitmap.isRecycled()) {
            bitmap.recycle();
        }
    }

    // 遮罩动画结束后移除遮罩（命名内部类，符合 Java 8 环境不使用匿名表达式的要求）。
    private final class OverlayRemoveTask implements Runnable {
        @Override
        public void run() {
            removeOrientationOverlay();
        }
    }

    /** 浮层面板淡入：过渡期间背景已经换新，让上下的歌词条与控制栏柔和地浮现出来。 */
    private void fadeInChrome(View view) {
        if (view == null) {
            return;
        }
        view.setAlpha(0f);
        view.animate().alpha(1f)
                .setDuration(Math.max(40L, Math.round(CHROME_FADE_MS / animationSpeedScale())))
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /**
     * 应用「屏幕切换动画」设置：立即生效，不必重建界面。
     *
     * <p>选「旋转」时先同步封面流的开关并播一次旋转过渡（便于马上看到效果）；
     * 选「淡入」时把上下的歌词条与控制栏恢复为不透明 —— 上一次过渡可能已经
     * 把它们设为透明。
     */
    private void applyOrientationAnimationChange() {
        if (coverFlow == null) {
            return;
        }
        coverFlow.setRollAnimationEnabled(
                orientationAnimation != PlayerPreferences.ORIENTATION_ANIMATION_FADE);
        if (orientationAnimation == PlayerPreferences.ORIENTATION_ANIMATION_FADE) {
            restoreChromeAlpha(lyricsPanel);
            restoreChromeAlpha(hud);
            restoreChromeAlpha(settingsButton);
            return;
        }
        // 当前是横屏说明上一朝向是竖屏（playOrientationRoll 的参数即「来自竖屏」）
        // 这里没有「上一朝向的卡片边长」，传 0 表示未知：起手缩放按等比（1.0）处理
        coverFlow.playOrientationRoll(getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE, 0f);
    }

    /** 取消淡入动画并把视图恢复为完全不透明。 */
    private void restoreChromeAlpha(View view) {
        if (view == null) {
            return;
        }
        view.animate().cancel();
        view.setAlpha(1f);
    }

    /**
     * 是否处于竖屏第二种模式（「封面流占满全屏、歌词在上方、透明控制栏在下方」的竖屏版）：
     * 该模式下封面流是竖向的 —— 交互与横屏非分栏模式一致，只是整体旋转 90° 竖了过来。
     */
    private boolean isVerticalLayout() {

        return appliedLayout == R.layout.activity_main_portrait_overlay;
    }

    /**
     * 重新 inflate 应当使用的布局（换朝向、或切换横屏布局模式），并逐项恢复界面状态：
     * 选中曲目、状态文字、歌词、播放进度与播放/暂停图标；MusicPlayer 不受影响，播放不中断。
     */
    private void rebuildContent() {
        if (player == null || isFinishing()) {
            return;
        }
        // setContentView 会销毁整个视图树：先摘掉全屏浮层与评论层，避免回调继续写废弃视图
        hideFullPlayer(false);
        dismissCommentsDialog();
        int selected = coverFlow == null ? -1 : coverFlow.getSelectedIndex();
        boolean hasTracks = !tracks.isEmpty();
        boolean statusVisible = statusText != null && statusText.getVisibility() == View.VISIBLE;
        String status = statusText == null ? null : statusText.getText().toString();
        boolean playing = player.isPlaying();
        long position = player.getPositionMs();
        long duration = player.getDurationMs();

        appliedLayout = desiredContentLayout();
        setContentView(appliedLayout);
        bindViews();
        wireListeners();
        quickPlayButton.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        quickPlayButton.setContentDescription(getString(playing ? R.string.cd_pause : R.string.cd_play));

        playButton.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        playButton.setContentDescription(getString(playing ? R.string.cd_pause : R.string.cd_play));
        applyCleanMode();
        if (statusVisible && status != null) {
            showStatus(status);
        } else {
            hideStatus();
        }

        lyricsView.setPlaceholder(currentPlaceholder == null
                ? getString(R.string.lyrics_empty) : currentPlaceholder);
        lyricsView.setLyrics(currentLyrics);

        if (hasTracks) {
            coverFlow.setTracks(tracks);
            if (selected >= 0) {
                coverFlow.setSelectedIndex(selected);
                updateNowPlaying(selected);
            }
        }
        pushLyricsPlayback(position, duration);
    }

    private boolean hasAudioPermission() {
        return checkSelfPermission(requiredAudioPermission()) == PackageManager.PERMISSION_GRANTED;
    }

    private String requiredAudioPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return Manifest.permission.READ_MEDIA_AUDIO;
        }
        return Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_AUDIO_PERMISSION) {
            return;
        }
        // 音频与通知权限合并成一次请求，grantResults 的顺序不固定，这里直接复查音频权限
        if (hasAudioPermission()) {
            startLibraryScan();
        } else {
            applyCleanMode();
            if (pendingOpenUri == null) {
                showStatus(getString(R.string.status_permission_denied));
            } else {
                // 由「用其他应用打开」启动时，没有曲库权限也能播放这一个文件
                onLibraryLoaded(new ArrayList<Track>());
            }
        }
    }

    private void startLibraryScan() {
        showStatus(getString(R.string.status_scanning));
        // null = 扫描全部；空集合 = 显式不选任何文件夹、不扫描本地歌曲
        List<String> filter = appliedFolderFilter
                ? new ArrayList<String>(appliedFolders) : null;
        new Thread(new LibraryScanTask(filter)).start();
    }

    private void onLibraryLoaded(List<Track> found) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        // 保留本次运行期加入的在线曲目：下载完成后的重扫不该把它们冲掉
        List<Track> online = new ArrayList<Track>();
        for (int i = 0; i < libraryOrder.size(); i++) {
            Track candidate = libraryOrder.get(i);
            // 导入的 LX 歌单曲目由下面的 LxPlaylist.tracks() 统一重建，这里不再保留，避免重复
            if (candidate.online && !candidate.imported) {
                online.add(candidate);
            }
        }
        // 同步静态快照：「搜索歌曲」界面靠它把在线歌曲一起列出来
        sessionOnlineTracks.clear();
        sessionOnlineTracks.addAll(online);
        libraryOrder.clear();
        libraryOrder.addAll(found);
        libraryOrder.addAll(online);
        // 导入的 LX 歌单曲目：扫描完成后重新合并一遍，保证重启应用后它们仍在封面流里
        List<Track> imported = LxPlaylist.tracks(this);
        appliedLxPlaylistCount = imported.size();
        appliedLxPlaylistVersion = LxPlaylist.contentVersion();
        // 「在线歌单」开关关闭时，它们不出现在封面流里（数量仍记录，开关切换时好重算）
        if (appliedIncludePlaylist) {
            libraryOrder.addAll(imported);
        }
        // 按当前播放顺序填充 tracks：默认 = 扫描顺序，随机 = 打乱
        rebuildTrackOrder(false);
        if (tracks.isEmpty() && pendingOpenUri == null) {
            coverFlow.setTracks(null);
            applyCleanMode();
            // 曲库本身有歌、却被筛选条件全部挡掉时给出针对性提示
            showStatus(getString(libraryOrder.isEmpty()
                    ? R.string.status_empty : R.string.status_filter_empty));
            return;
        }
        applyCleanMode();
        showIdleLyrics();
        hideStatus();
        coverFlow.setTracks(tracks);
        player.setPlaylist(tracks);
        if (playPendingExternalTrack()) {
            return;
        }
        int index = coverFlow.getSelectedIndex();
        if (index < 0) {
            index = 0;
        }
        updateNowPlaying(index);
    }

    /**
     * 按当前播放顺序重建封面流与播放列表的顺序。
     * <p>
     * 封面流与 {@link MusicPlayer} 始终共用同一个列表对象，因此封面流的排列顺序
     * 与「上一首 / 下一首 / 自动播完」的播放顺序天然一致：默认模式为扫描顺序，
     * 随机模式则把同一份列表打乱一次。
     *
     * @param keepCurrent true 表示保留正在播放的曲目（切换设置时使用，不打断播放）
     */
    private void rebuildTrackOrder(boolean keepCurrent) {
        // 列表顺序可能变化，失败下标不再可靠：清空本轮自动续播的失败记录
        failedAdvanceIndices.clear();
        Track current = keepCurrent && player != null ? player.getCurrentTrack() : null;
        Track selected = keepCurrent ? selectedTrack() : null;
        tracks.clear();
        // 先按「歌曲筛选」过滤，再决定播放顺序：封面流与播放列表始终是同一份
        for (int i = 0; i < libraryOrder.size(); i++) {
            Track candidate = libraryOrder.get(i);
            if (candidate.matchesSongFilter(this, songFilter)) {
                tracks.add(candidate);
            }
        }
        if (playOrder == PlayerPreferences.PLAY_ORDER_SHUFFLE && tracks.size() > 1) {
            Collections.shuffle(tracks, random);
        }
        int index = current == null ? -1 : tracks.indexOf(current);
        int selectedIndex = selected == null ? -1 : tracks.indexOf(selected);
        if (coverFlow != null) {
            coverFlow.setTracks(tracks);
        }
        if (player == null) {
            return;
        }
        player.setPlaylist(tracks);
        if (current != null && index < 0) {
            // 正在播放的曲目被筛选条件排除了：列表里已经没有它，
            // 必须停下来并清空当前曲目，否则「下一首」会跳到不相干的歌曲
            player.dropCurrentTrack();
        }
        if (index >= 0) {
            // 列表顺序变了：把当前曲目的下标同步过去，播放不中断
            player.syncIndex(index);
        }
        // 播放中的曲目优先；没有在播放时保留封面流原先居中的那首
        int shown = index >= 0 ? index : selectedIndex;
        if (shown < 0) {
            return;
        }
        if (coverFlow != null) {
            coverFlow.setSelectedIndex(shown);
        }
        updateNowPlaying(shown);
        if (index >= 0) {
            publishPlaybackState();
        }
    }

    /** 封面流当前居中的曲目；没有曲目或下标无效时返回 null。 */
    private Track selectedTrack() {
        if (coverFlow == null) {
            return null;
        }
        int index = coverFlow.getSelectedIndex();
        if (index < 0 || index >= tracks.size()) {
            return null;
        }
        return tracks.get(index);
    }

    /**
     * 「歌曲筛选」变化后重新过滤曲目：正在播放的那一首若被筛掉，播放器会停下来；
     * 筛选后还有歌时，把封面流居中那一首的信息刷新出来。
     */
    private void applySongFilterChange() {
        rebuildTrackOrder(true);
        if (tracks.isEmpty()) {
            coverFlow.setTracks(null);
            applyCleanMode();
            showStatus(getString(libraryOrder.isEmpty()
                    ? R.string.status_empty : R.string.status_filter_empty));
            return;
        }
        hideStatus();
        int index = coverFlow.getSelectedIndex();
        updateNowPlaying(index < 0 ? 0 : index);
    }

    /**
     * 开启或取消睡眠计时：minutes &lt;= 0 表示取消。
     * 计时到达后暂停播放并清除设置，下次启动不会自动计时。
     */
    private void armSleepTimer(int minutes) {
        boolean wasArmed = sleepTimerArmed;
        mainHandler.removeCallbacks(sleepTimerTask);
        sleepTimerArmed = minutes > 0;
        if (minutes <= 0) {
            if (wasArmed) {
                Toast.makeText(this, getString(R.string.sleep_timer_cancelled),
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }
        mainHandler.postDelayed(sleepTimerTask, minutes * 60L * 1000L);
        Toast.makeText(this, getString(R.string.sleep_timer_armed, minutes),
                Toast.LENGTH_SHORT).show();
    }

    private final class SleepTimerTask implements Runnable {
        @Override
        public void run() {
            sleepTimerArmed = false;
            appliedSleepMinutes = 0;
            PlayerPreferences.setSleepMinutes(MainActivity.this, 0);
            if (player != null && player.isPlaying()) {
                player.toggle();
            }
            Toast.makeText(MainActivity.this, getString(R.string.sleep_timer_finished),
                    Toast.LENGTH_LONG).show();
        }
    }

    /** 读取「用其他应用打开」传入的音频地址；不是音频则返回 null。 */
    private Uri openUriFromIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) {
            return null;
        }
        String type = intent.getType();
        if (type != null && !type.startsWith("audio/")) {
            return null;
        }
        return intent.getData();
    }

    /** 读取语音搜索关键词（MEDIA_PLAY_FROM_SEARCH）；没有关键词则返回 null。 */
    private String queryFromIntent(Intent intent) {
        if (intent == null || !"android.media.action.MEDIA_PLAY_FROM_SEARCH".equals(intent.getAction())) {
            return null;
        }
        String query = intent.getStringExtra(SearchManager.QUERY);
        if (query == null || query.trim().length() == 0) {
            return null;
        }
        return query.trim();
    }

    /**
     * 处理外部请求：优先在曲库中定位；「用其他应用打开」的文件若不在曲库中，临时插入一首。
     *
     * @return true 表示已开始播放对应曲目
     */
    private boolean playPendingExternalTrack() {
        Uri uri = pendingOpenUri;
        String query = pendingQuery;
        pendingOpenUri = null;
        pendingQuery = null;
        if (uri != null) {
            int index = indexOfUri(uri);
            if (index < 0) {
                Track external = buildExternalTrack(uri);
                if (external == null) {
                    showStatus(getString(R.string.status_open_failed));
                    return false;
                }
                tracks.add(0, external);
                coverFlow.setTracks(tracks);
                player.setPlaylist(tracks);
                index = 0;
            }
            coverFlow.setSelectedIndex(index);
            playAtIndex(index);
            return true;
        }
        if (query != null) {
            int index = indexOfQuery(query);
            if (index < 0) {
                return false;
            }
            coverFlow.setSelectedIndex(index);
            playAtIndex(index);
            return true;
        }
        return false;
    }

    private int indexOfUri(Uri uri) {
        if (uri == null) {
            return -1;
        }
        for (int i = 0; i < tracks.size(); i++) {
            if (uri.equals(tracks.get(i).uri)) {
                return i;
            }
        }
        return -1;
    }

    private int indexOfQuery(String query) {
        String needle = query.toLowerCase(Locale.getDefault());
        for (int i = 0; i < tracks.size(); i++) {
            Track track = tracks.get(i);
            String title = track.title == null ? "" : track.title.toLowerCase(Locale.getDefault());
            String artist = track.artist == null ? "" : track.artist.toLowerCase(Locale.getDefault());
            if (title.contains(needle) || artist.contains(needle)) {
                return i;
            }
        }
        return -1;
    }

    /** 为外部传入的音频文件构造一首临时曲目（标题等尽量从 URI 推断）。 */
    private Track buildExternalTrack(Uri uri) {
        if (uri == null) {
            return null;
        }
        String name = uri.getLastPathSegment();
        if (name == null || name.length() == 0) {
            name = uri.toString();
        }
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        return new Track(-1L, name, getString(R.string.unknown_artist),
                getString(R.string.unknown_album), 0L, 0L, uri, null);
    }

    private void showStatus(String text) {
        // 常驻状态（扫描中、无权限、空曲库等）不自动消失，顺手取消挂着的短暂提示
        mainHandler.removeCallbacks(hideStatusTask);
        transientStatusText = null;
        statusText.setText(text);
        statusText.setVisibility(View.VISIBLE);
    }

    /**
     * 短暂提示：写入文字后 TRANSIENT_STATUS_MS 毫秒自动隐藏。
     *
     * <p>只隐藏「这一次」写入的文字：期间若又显示了别的状态（新的提示或常驻状态），
     * 到点发现文字不同就不动它，避免把后来者一起抹掉。
     */
    private void showTransientStatus(String text) {
        showStatus(text);
        transientStatusText = text;
        mainHandler.removeCallbacks(hideStatusTask);
        mainHandler.postDelayed(hideStatusTask, TRANSIENT_STATUS_MS);
    }

    private void hideStatus() {
        mainHandler.removeCallbacks(hideStatusTask);
        transientStatusText = null;
        statusText.setVisibility(View.GONE);
    }

    /**
     * 列表已有曲目时，清掉可能残留的「空曲库 / 筛选后为空」常驻提示。
     *
     * <p>只处理这两条状态：扫描中、下载提示等其它状态保持不动，避免误吞正在进行的反馈。</p>
     */
    private void clearStaleLibraryStatus() {
        if (tracks.isEmpty() || statusText == null
                || statusText.getVisibility() != View.VISIBLE) {
            return;
        }
        CharSequence current = statusText.getText();
        if (current == null) {
            return;
        }
        if (getString(R.string.status_empty).contentEquals(current)
                || getString(R.string.status_filter_empty).contentEquals(current)) {
            hideStatus();
        }
    }

    /** 短暂提示到点后自动隐藏。 */
    private final class HideStatusTask implements Runnable {
        @Override
        public void run() {
            String pending = transientStatusText;
            if (pending == null) {
                return;
            }
            CharSequence current = statusText.getText();
            if (current == null || !pending.contentEquals(current)) {
                return;
            }
            transientStatusText = null;
            statusText.setVisibility(View.GONE);
        }
    }

    private final class LibraryScanTask implements Runnable {
        private final List<String> folders;

        LibraryScanTask(List<String> folders) {
            this.folders = folders;
        }

        @Override
        public void run() {
            final List<Track> found = MusicLibrary.scan(MainActivity.this, folders);
            mainHandler.post(new LibraryResultTask(found));
        }
    }

    private final class LibraryResultTask implements Runnable {
        private final List<Track> result;

        LibraryResultTask(List<Track> result) {
            this.result = result;
        }

        @Override
        public void run() {
            onLibraryLoaded(result);
        }
    }

    // ------------------------------------------------------------------ 封面流交互

    @Override
    public void onItemSelected(int index) {
        if (index < 0 || index >= tracks.size()) {
            return;
        }
        updateNowPlaying(index);
        Track track = tracks.get(index);
        // 集成模式的背面板歌词始终跟随正在播放的歌曲：翻到别的封面只是浏览，
        // 不能把歌词换成这张封面的歌。播放期间选中回调只补封面 / 媒体，
        // 歌词为空时也只补读当前播放曲目。
        if (integratedMode && player != null && player.hasTrack()) {
            ensurePlayingLyrics(player.getCurrentTrack());
            // 播放时渲染模式下，浏览封面时不主动为这张封面拉取网络媒体；
            // 等真正播放它时再由 onTrackChanged 统一加载。
            if (!deferMediaFor(track)) {
                requestMedia(track);
            }
            return;
        }
        // 渲染模式：播放时渲染 —— 只对需要联网的曲目（在线搜索加入 / 歌单导入）延迟，
        // 浏览（含拖动）时不加载歌词与封面、也不发网络请求，只更新标题文字；
        // 本地曲目不受渲染模式影响，行为与「即时渲染」完全一致。
        // 非集成模式下，选中的就是当前正在播放的歌时也不能清：
        // 重新选中当前曲目或重新展开相关视图时，清掉会让歌词停在空白。
        boolean playingThis = player != null && player.hasTrack()
                && player.getCurrentTrack() != null
                && player.getCurrentTrack().id == track.id;
        if (playingThis) {
            // 回到正在播放的曲目：如果之前浏览别的卡片把歌词清空了，这里重新读一次；
            // 否则翻转封面 / 重新展开背面板后会一直停在空白歌词。
            ensurePlayingLyrics(track);
            requestMedia(track);
            return;
        }
        if (deferMediaFor(track)) {
            currentPlaceholder = getString(R.string.lyrics_on_play);
            currentLyrics = Lyrics.EMPTY;
            pushLyricsState();
            return;
        }
        // 浏览到哪首就顺手取哪首的封面/歌词：歌单曲目走后台预取，避免主线程解析与查盘；
        // 普通在线歌曲直接走平台媒体接口。
        if (LxPlaylist.isPlaylistTrack(track)) {
            prefetchNearbyPlaylistMedia(index);
        } else {
            requestMedia(track);
        }
    }

    /** 延迟后在后台预取当前选中项前后各 2 首歌单曲目的封面与歌词。 */
    private void prefetchNearbyPlaylistMedia(int index) {
        pendingPrefetchIndex = index;
        mainHandler.removeCallbacks(prefetchScheduleTask);
        mainHandler.postDelayed(prefetchScheduleTask, 120L);
    }

    private final class PrefetchScheduleTask implements Runnable {
        @Override
        public void run() {
            int index = pendingPrefetchIndex;
            if (index < 0 || index >= tracks.size()) {
                return;
            }
            List<Track> snapshot = new ArrayList<Track>(tracks);
            mediaPrefetchExecutor.execute(new NearbyMediaPrefetchTask(snapshot, index));
        }
    }

    private final class NearbyMediaPrefetchTask implements Runnable {
        private final List<Track> snapshot;
        private final int index;

        NearbyMediaPrefetchTask(List<Track> snapshot, int index) {
            this.snapshot = snapshot;
            this.index = index;
        }

        @Override
        public void run() {
            for (int offset = -2; offset <= 2; offset++) {
                int nearby = index + offset;
                if (nearby < 0 || nearby >= snapshot.size()) {
                    continue;
                }
                Track track = snapshot.get(nearby);
                if (!LxPlaylist.isPlaylistTrack(track)) {
                    continue;
                }
                requestMedia(track, LxPlaylist.infoFor(MainActivity.this, track));
            }
        }
    }

    /**
     * 「渲染模式：播放时渲染」对这首曲目是否生效。
     *
     * <p>只有在线搜索加入与 LX 歌单导入的曲目需要联网解析，才延迟到播放时加载；
     * 本地曲目的封面与歌词都在本地，不受渲染模式影响。</p>
     */
    private boolean deferMediaFor(Track track) {
        return renderOnPlay && track != null && (track.online || track.imported);
    }

    @Override
    public void onItemClick(int index) {
        if (index < 0 || index >= tracks.size()) {
            return;
        }
        if (integratedMode) {
            // 集成模式：点击封面翻转出背面的播放控制面板（不直接开始播放）
            toggleCoverBack();
            return;
        }
        playAtIndex(index);
    }

    // 长按封面打开设置界面（集成模式下屏幕上没有设置按钮，标准竖屏也一并支持）
    @Override
    public boolean onItemLongClick(int index) {
        if (integratedMode) {
            openIntegratedSettings();
        } else {
            openSettings();
        }
        return true;
    }

    private void updateNowPlaying(int index) {
        if (index < 0 || index >= tracks.size()) {
            return;
        }
        Track track = tracks.get(index);
        titleText.setText(track.title);
        subtitleText.setText(buildSubtitle(track));
        if (player.getCurrentIndex() == index && player.hasTrack()) {
            updateProgress(player.getPositionMs(), player.getDurationMs());
        } else {
            seekBar.setProgress(0);
            positionText.setText(R.string.time_zero);
            durationText.setText(formatTime(track.durationMs));
        }
        refreshGlassBackdrops();
    }

    // ------------------------------------------------------------------ 集成模式的「封面背面」

    private final class FlipGestureListener implements CoverFlowView.OnFlipGestureListener {
        @Override
        public void onFlipProgress(float progress) {
            if (!integratedMode) return;
            slideFlipGestureActive = true;
            if (coverBackPanel == null && progress > 0.001f) {
                showCoverBack();
            }
            applyCoverFlipProgress(progress);
        }

        @Override
        public void onFlipSettled(float target, float current) {
            if (!integratedMode) {
                slideFlipGestureActive = false;
                return;
            }
            slideFlipDurationOverride = 200L;
            if (target >= 0.5f) {
                if (coverBackPanel == null) {
                    showCoverBack();
                }
                float before = currentFlipProgress();
                startCoverFlip(true);
                if (Math.abs(before - 1f) < 0.001f) {
                    slideFlipGestureActive = false;
                }
            } else {
                if (coverBackPanel != null) {
                    hideCoverBack();
                } else {
                    applyCoverFlipProgress(0f);
                    slideFlipGestureActive = false;
                }
            }
        }
    }

    /** 背面板空白、标题和歌词区域：左右滑翻转，同时保留点击和长按语义。 */
    private final class BackFlipTouchListener implements View.OnTouchListener {
        private static final int KIND_PANEL = 0;
        private static final int KIND_TITLE = 1;
        private static final int KIND_LYRICS = 2;

        private final int kind;
        private float downX;
        private float downY;
        private float startProgress;
        private boolean moved;
        private boolean longPressed;
        private boolean verticalGesture;
        private final Runnable longPressTask;

        BackFlipTouchListener(int kind) {
            this.kind = kind;
            longPressTask = new Runnable() {
                @Override
                public void run() {
                    longPressed = true;
                    if (BackFlipTouchListener.this.kind == KIND_TITLE && backTitle != null) {
                        VibrationFeedback.longPress(backTitle);
                        showFullPlayer(backTitle);
                    } else if (BackFlipTouchListener.this.kind == KIND_LYRICS) {
                        if (backLyricsView != null) VibrationFeedback.longPress(backLyricsView);
                        openSearch();
                    } else {
                        openIntegratedSettings();
                    }
                }
            };
        }

        @Override
        public boolean onTouch(View view, MotionEvent event) {
            if (!integratedMode || !PlayerPreferences.isIntegratedSlideFlipEnabled(
                    MainActivity.this)) {
                return false;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = event.getX();
                    downY = event.getY();
                    startProgress = currentFlipProgress();
                    moved = false;
                    longPressed = false;
                    verticalGesture = false;
                    mainHandler.removeCallbacks(longPressTask);
                    mainHandler.postDelayed(longPressTask,
                            android.view.ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getX() - downX;
                    float dy = event.getY() - downY;
                    if (!moved && Math.abs(dy) > Math.abs(dx) && Math.abs(dy) > dp(8)) {
                        verticalGesture = true;
                        mainHandler.removeCallbacks(longPressTask);
                    }
                    if (!moved && Math.abs(dx) > dp(8)) {
                        moved = true;
                        mainHandler.removeCallbacks(longPressTask);
                        if (kind != KIND_TITLE) {
                            slideFlipGestureActive = true;
                        }
                    }
                    if (moved && kind != KIND_TITLE) {
                        float travel = Math.abs(dx) / Math.max(1f,
                                coverFlow == null ? 1f : coverFlow.getCardSize());
                        float progress = startProgress <= 0.5f
                                ? startProgress + travel : startProgress - travel;
                        applyCoverFlipProgress(Math.max(0f, Math.min(1f, progress)));
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    mainHandler.removeCallbacks(longPressTask);
                    if (longPressed || verticalGesture) {
                        return true;
                    }
                    if (!moved) {
                        if (kind == KIND_TITLE) {
                            playSelectedTrack();
                        } else {
                            if (coverBackPanel != null) hideCoverBack();
                        }
                        return true;
                    }
                    if (kind == KIND_TITLE) {
                        float titleDx = event.getX() - downX;
                        if (titleDx < 0f) skipNext(); else skipPrevious();
                        return true;
                    }
                    float current = currentFlipProgress();
                    float target = current >= 0.5f ? 1f : 0f;
                    new FlipGestureListener().onFlipSettled(target, current);
                    return true;
                default:
                    return true;
            }
        }
    }

    /** 集成模式：展开 / 收起选中封面背面的播放控制面板（点击面板空白处收起）。 */
    private void toggleCoverBack() {
        if (fullPlayerPanel != null || commentsPanel != null) {
            return;
        }
        if (coverBackPanel != null) {
            hideCoverBack();
        } else {
            showCoverBack();
        }
    }

    /** 把 view_cover_back 精确铺在选中封面上，并与封面的翻转互补地展开。 */
    private void showCoverBack() {
        if (coverFlow == null || !integratedMode || tracks.isEmpty()
                || fullPlayerPanel != null || commentsPanel != null) {
            return;
        }
        Rect rect = new Rect();
        if (!resolveCoverBackFrame(rect)) {
            return;
        }
        View container = findViewById(android.R.id.content);
        if (!(container instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) container;
        // 背面板布局（设置里的「背面板布局」）：上下 / 左右分栏 / 纯歌词。
        // 三种布局的控件 ID 基本一致，绑定逻辑复用；纯歌词模式没有进度条与按钮，
        // 下面统一做判空保护。
        int layoutMode = PlayerPreferences.getCoverBackLayout(this);
        coverBackLayout = layoutMode;
        int layout;
        if (layoutMode == PlayerPreferences.COVER_BACK_LAYOUT_SPLIT) {
            layout = R.layout.view_cover_back_split;
        } else if (layoutMode == PlayerPreferences.COVER_BACK_LAYOUT_SPLIT_MINIMAL) {
            layout = R.layout.view_cover_back_split_minimal;
        } else if (layoutMode == PlayerPreferences.COVER_BACK_LAYOUT_LYRICS_ONLY) {
            layout = R.layout.view_cover_back_lyrics;
        } else {
            layout = R.layout.view_cover_back;
        }
        View panel = LayoutInflater.from(this).inflate(layout, group, false);
        if (panel instanceof LiquidGlassView) {
            LiquidGlassView glass = (LiquidGlassView) panel;
            boolean glassEnabled =
                    designStyle == PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS;
            glass.setCornerRadiusDp(28f);
            glass.setGlassEnabled(glassEnabled);
            glass.setElevation(glassEnabled ? dp(10) : 0f);
            if (glassEnabled) {
                glass.setBackground(null);
                Track selected = selectedTrack();
                glass.setBackdrop(coverFlow == null || selected == null
                        ? null : coverFlow.getCoverBitmap(selected));
            } else {
                glass.setBackgroundResource(R.drawable.bg_cover_back);
            }
        }
        group.addView(panel, coverBackParams(rect, group));
        panel.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View view) {
                VibrationFeedback.longPress(view);
                openIntegratedSettings();
                return true;
            }
        });

        coverBackPanel = panel;
        backTitle = (TextView) panel.findViewById(R.id.back_title);
        backSubtitle = (TextView) panel.findViewById(R.id.back_subtitle);
        backLyricsView = (LyricsView) panel.findViewById(R.id.back_lyrics_view);
        backSeekBar = (SeekBar) panel.findViewById(R.id.back_seek_bar);
        backPositionText = (TextView) panel.findViewById(R.id.back_time_position);
        backDurationText = (TextView) panel.findViewById(R.id.back_time_duration);
        backPlayButton = (ImageButton) panel.findViewById(R.id.back_btn_play);
        if (backSeekBar != null) {
            backSeekBar.setOnSeekBarChangeListener(this);
            // 进度条模式：细线样式去掉手柄并换成细轨道
            styleSeekBar(backSeekBar);
            if (backSeekBar instanceof VerticalSeekBar) {
                ((VerticalSeekBar) backSeekBar)
                        .setOnUserChangeListener(new BackVerticalSeekListener());
            }
            if (layoutMode == PlayerPreferences.COVER_BACK_LAYOUT_SPLIT_MINIMAL) {
                // 极简分栏：长按竖向进度条查看评论
                backSeekBar.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View view) {
                        Track track = player == null ? null : player.getCurrentTrack();
                        if (track != null) {
                            VibrationFeedback.longPress(view);
                            startCommentLoadingAnimation(view);
                            fetchComments(track);
                        }
                        return true;
                    }
                });
            }
        }
        // 集成模式的界面上没有歌名/歌手文本（hud 已隐藏），
        // 长按背面板里的歌名 / 歌手同样可以唤出全屏歌词/控制浮层
        boolean slideFlip = PlayerPreferences.isIntegratedSlideFlipEnabled(this);
        if (backTitle != null) {
            backTitle.setOnLongClickListener(this);
            // 点击歌曲名：播放「当前选中封面」的那一首（播放键仍是播放／暂停正在播放的那一首）
            backTitle.setOnClickListener(this);
            if (slideFlip) {
                // 开启跟手翻转后，标题区域左右滑改为翻转，不再执行歌词的左右切歌。
                backTitle.setOnTouchListener(new BackFlipTouchListener(
                        BackFlipTouchListener.KIND_TITLE));
            } else if (layoutMode == PlayerPreferences.COVER_BACK_LAYOUT_LYRICS_ONLY
                    || layoutMode == PlayerPreferences.COVER_BACK_LAYOUT_SPLIT_MINIMAL) {
                // 纯歌词 / 极简分栏：标题上拦截手势，左滑下一曲 / 右滑上一曲 / 双击播放暂停
                backTitle.setOnTouchListener(this);
            }
        }
        if (backSubtitle != null) {
            backSubtitle.setOnLongClickListener(this);
            backSubtitle.setOnClickListener(this);
        }
        panel.setOnClickListener(this);
        panel.setOnTouchListener(new BackFlipTouchListener(
                BackFlipTouchListener.KIND_PANEL));
        if (backPlayButton != null) {
            backPlayButton.setOnClickListener(this);
            // 集成模式的主界面播放键是隐藏的：长按背面板上的播放键同样查看在线评论
            backPlayButton.setOnLongClickListener(this);
        }
        View previousButton = panel.findViewById(R.id.back_btn_previous);
        if (previousButton != null) {
            previousButton.setOnClickListener(this);
        }
        View nextButton = panel.findViewById(R.id.back_btn_next);
        if (nextButton != null) {
            nextButton.setOnClickListener(this);
        }
        // 背面板上的歌词：内容与设置跟随主歌词视图，手势用普通模式那一套
        applyLyricsPreferences();
        if (backLyricsView != null) {
            if (slideFlip) {
                // 背面板歌词区域也改为翻转封面，移除左右滑歌词手势。
                backLyricsView.setOnTouchListener(new BackFlipTouchListener(
                        BackFlipTouchListener.KIND_LYRICS));
            } else {
                backLyricsView.setOnTouchListener(this);
            }
        }
        syncCoverBack();
        syncBackLyrics();
        // 展开时自愈：歌词视图读的是「正在播放」而不是选中的封面，
        // 播放期间歌词为空时补读当前播放曲目，避免翻回来只剩空白。
        ensurePlayingLyrics(player == null ? null : player.getCurrentTrack());
        // 面板刚加入时歌词视图尚未完成测量：布局后再同步一次，
        // 保证重新展开时能按当前播放进度滚动到正确的歌词行。
        panel.post(new BackLyricsRefreshTask());
        // 相机距离与封面流一致：两个面的焦距相同，旋转过程中的宽度变化才同步
        panel.setCameraDistance(flipCameraDistance());
        // 先摆到初始姿态（此刻面板还没绘制），再交给同一条动画驱动两个面
        applyCoverFlipProgress(0f);
        // 延后一帧起步：刚 inflate 的面板尚未布局，若立刻启动，首帧的时间会被
        // 一次性补偿进来（进度瞬间跳掉几十个百分点），翻转看起来非常生硬
        if (!slideFlipGestureActive) {
            panel.postOnAnimation(new CoverFlipOpenTask(panel));
        }
    }

    /**
     * 背面板布局设置变化时重建面板：取消进行中的翻转、摘掉旧面板（无收起动画），
     * 再按最新设置重新展开。字段在 showCoverBack() 里统一重新绑定。
     */
    private void rebuildCoverBackPanel() {
        cancelCoverFlip(false);
        discardClosingCoverBack();
        View oldPanel = coverBackPanel;
        coverBackPanel = null;
        backTitle = null;
        backSubtitle = null;
        backLyricsView = null;
        backSeekBar = null;
        backPositionText = null;
        backDurationText = null;
        backPlayButton = null;
        mainHandler.removeCallbacks(coverBackRepositionTask);
        if (oldPanel != null) {
            View container = findViewById(android.R.id.content);
            if (container instanceof ViewGroup) {
                ((ViewGroup) container).removeView(oldPanel);
            }
        }
        showCoverBack();
    }

    /** 选中封面在封面流里的位置与大小（不可用时返回 false）。 */
    private boolean resolveCoverBackFrame(Rect rect) {
        if (coverFlow == null || tracks.isEmpty() || coverFlow.getSelectedIndex() < 0) {
            return false;
        }
        coverFlow.getSelectedCardRect(rect);
        return rect.width() > 0 && rect.height() > 0;
    }

    /** 背面板的布局参数：与选中封面逐像素对齐（换算到内容区的坐标系）。 */
    private FrameLayout.LayoutParams coverBackParams(Rect rect, ViewGroup group) {
        FrameLayout.LayoutParams params =
                new FrameLayout.LayoutParams(rect.width(), rect.height());
        int[] coverLocation = new int[2];
        int[] containerLocation = new int[2];
        coverFlow.getLocationInWindow(coverLocation);
        group.getLocationInWindow(containerLocation);
        params.leftMargin = rect.left + coverLocation[0] - containerLocation[0];
        params.topMargin = rect.top + coverLocation[1] - containerLocation[1];
        return params;
    }

    /**
     * 定位手势把选中项移走后，把背面板重新摆到新的选中封面上。
     *
     * <p>封面流是缓动滚动的，选中封面的位置要等动画落定后才稳定，
     * 因此由 {@link CoverBackRepositionTask} 延迟调用。
     */
    private void refreshCoverBackPlacement() {
        View panel = coverBackPanel;
        if (panel == null) {
            return;
        }
        Rect rect = new Rect();
        if (!resolveCoverBackFrame(rect)) {
            return;
        }
        View container = findViewById(android.R.id.content);
        if (!(container instanceof ViewGroup)) {
            return;
        }
        panel.setLayoutParams(coverBackParams(rect, (ViewGroup) container));
    }

    /**
     * 背面板展开时，安排一次「跟着选中封面走」的重新摆放。
     *
     * <p>封面流是缓动滚动的：现在取到的位置还在半路上，因此延迟
     * {@link #COVER_BACK_REPOSITION_MS} 毫秒，等它落定后再重新摆放（面板未展开时不做任何事）。
     */
    private void scheduleCoverBackReposition() {
        if (coverBackPanel == null) {
            return;
        }
        mainHandler.removeCallbacks(coverBackRepositionTask);
        mainHandler.postDelayed(coverBackRepositionTask, COVER_BACK_REPOSITION_MS);
    }

    /** 延迟重新摆放背面板（定位手势触发）。 */
    private final class CoverBackRepositionTask implements Runnable {
        @Override
        public void run() {
            refreshCoverBackPlacement();
        }
    }

    /** 收起背面板：反向播放同一套翻转动画，结束后把面板从视图树里移除。 */
    private void hideCoverBack() {
        final View panel = coverBackPanel;
        if (panel == null) {
            return;
        }
        coverBackPanel = null;
        backTitle = null;
        backSubtitle = null;
        backSeekBar = null;
        backPositionText = null;
        backDurationText = null;
        backPlayButton = null;
        mainHandler.removeCallbacks(coverBackRepositionTask);
        backLyricsView = null;
        panel.setCameraDistance(flipCameraDistance());
        // 上一次收起的动画若被打断过，旧面板可能还挂在视图树上，先清掉再记新的
        discardClosingCoverBack();
        // 收起动画期间面板仍需参与姿态更新，动画结束时由 FlipEndListener 移除
        closingCoverBack = panel;
        startCoverFlip(false);
    }

    /**
     * 集成模式：用一条动画同时驱动封面的翻转与背面控制面板的姿态。
     *
     * <p>两个面共用同一个时钟与同一条缓动曲线，每一帧写下去的进度完全相同，
     * 因此它们始终处于同一张卡片的正反面：转到侧面时两张面同时消失、同时出现。
     */
    private void startCoverFlip(boolean open) {
        if (fullPlayerPanel != null || commentsPanel != null) {
            return;
        }
        cancelCoverFlip(open);
        float from = currentFlipProgress();
        float to = open ? 1f : 0f;
        if (Math.abs(from - to) < 0.001f) {
            // 已经停在该在的位置：直接定位；收起时顺手把面板摘掉，避免残留一个隐形面板
            applyCoverFlipProgress(to);
            if (!open) {
                discardClosingCoverBack();
            }
            return;
        }
        android.animation.ValueAnimator animator =
                android.animation.ValueAnimator.ofFloat(from, to);
        // 动画时长随倍率缩放：倍率越大时长越短（2.0x 时翻牌只需一半时间）
        long duration = slideFlipDurationOverride > 0L
                ? slideFlipDurationOverride : COVER_FLIP_MS;
        slideFlipDurationOverride = 0L;
        animator.setDuration(Math.max(1L,
                Math.round(duration / animationSpeedScale() * Math.abs(to - from))));
        animator.setInterpolator(new FlipInterpolator());
        animator.addUpdateListener(new FlipUpdateListener());
        animator.addListener(new FlipEndListener(open));
        flipAnimator = animator;
        // 起手先把两个面摆到当前进度，避免第一帧之前出现一次「跳变」
        applyCoverFlipProgress(from);
        animator.start();
    }

    /**
     * 翻面动画的缓动：把「中段最快」压低、两端保留轻微缓入缓出。
     *
     * <p>标准 AccelerateDecelerate 的中点速度最高（约平均速度的 1.57 倍），
     * 而正反面恰好在中点 90° 处交接，于是翻转看起来会「一下跳过中间」。
     * 这里把中段速度压到约 1.25 倍，交接因此平顺得多。</p>
     */
    private static final class FlipInterpolator implements android.view.animation.Interpolator {
        /** 余弦缓动的权重：0 = 纯线性，1 = 标准 AccelerateDecelerate。 */
        private static final float BLEND = 0.45f;

        @Override
        public float getInterpolation(float input) {
            float cosine = 0.5f - 0.5f * (float) Math.cos(Math.PI * input);
            return (1f - BLEND) * input + BLEND * cosine;
        }
    }
    /** 当前翻转进度：0 = 封面，1 = 控制面板（没有封面流时按 0 处理）。 */
    private float currentFlipProgress() {
        return coverFlow == null ? 0f : coverFlow.getFlipProgress();
    }

    /**
     * 当前动画速率倍率（0.5x ~ 2.0x，1.0 = 原本速度）。
     *
     * <p>给本 Activity 里的 ValueAnimator / ViewPropertyAnimator 用：
     * 时长 = 原本时长 / 倍率。倍率被约束在档位范围内（0.5 ~ 2.0），
     * 不会出现 0 或负数导致时长计算失效。</p>
     */
    private float animationSpeedScale() {
        float scale = appliedAnimationSpeed;
        if (scale <= 0f) {
            scale = 1f;
        }
        if (scale > 4f) {
            scale = 4f;
        }
        return scale;
    }

    /**
     * 取消正在进行的翻转动画（重复点击封面或收起面板时调用）。
     *
     * @param opening 紧接着是否要展开新面板：是的话顺手把可能停在半途的旧面板摘掉，
     *                否则它会残留成一张「冻住的卡片」，并吃掉后续的点击
     */
    private void cancelCoverFlip(boolean opening) {
        android.animation.ValueAnimator animator = flipAnimator;
        flipAnimator = null;
        if (animator != null) {
            // 先摘掉监听再 cancel：cancel 本身会回调 onAnimationEnd，避免重复清理
            animator.removeAllUpdateListeners();
            animator.removeAllListeners();
            animator.cancel();
        }
        if (opening) {
            discardClosingCoverBack();
        }
    }

    /**
     * 把「正在收起」的旧面板立刻从视图树里摘掉。
     *
     * <p>翻转被打断时（连续翻转，或收起后马上又展开）{@link FlipEndListener} 收不到结束回调，
     * 旧面板会停在半途的姿态上残留，因此这里主动清理。
     */
    private void discardClosingCoverBack() {
        View stale = closingCoverBack;
        closingCoverBack = null;
        if (stale != null) {
            new PanelRemoveTask(stale).run();
        }
    }

    /**
     * 展开背面板的起步任务：等面板完成一次布局后再启动翻转动画。
     *
     * <p>记住自己是替哪一张面板起步：期间若已换成别的面板（快速连点），本任务直接作废，
     * 不会把新面板的翻转提前或重复启动。
     */
    private final class CoverFlipOpenTask implements Runnable {
        private final View panel;

        CoverFlipOpenTask(View panel) {
            this.panel = panel;
        }

        @Override
        public void run() {
            if (coverBackPanel != panel || !integratedMode || slideFlipGestureActive) {
                return;
            }
            startCoverFlip(true);
        }
    }

    /**
     * 把同一个翻转进度写到两个面上。
     *
     * @param progress 0 = 只看到封面，0.5 = 卡片侧对观众，1 = 只看到控制面板
     */
    private void applyCoverFlipProgress(float progress) {
        if (coverFlow != null) {
            coverFlow.setFlipProgress(progress);
        }
        View panel = (coverBackPanel != null) ? coverBackPanel : closingCoverBack;
        if (panel == null) {
            return;
        }
        // 封面绕中轴转 -180°×progress，背面正好是「封面再多转 180°」（180° - 180°×progress）：
        // 两者永远是同一张卡片的正反面。progress = 0.5 时都恰好侧对观众（宽度为 0），
        // 正反面就在那一瞬间交替，因此看不到任何切换痕迹。
        panel.setRotationY(180f - 180f * progress);
        // 中段轻微后退：与封面侧同一节奏，两面始终像同一张有厚度的卡片
        float zoom = 1f - CoverFlowView.FLIP_DEPTH_ZOOM
                * (float) Math.sin(Math.PI * progress);
        panel.setScaleX(zoom);
        panel.setScaleY(zoom);
        // 交接窗口内淡入：卡片转到有宽度之后才逐渐显现，
        // 不要在 90° 处「啪」地整块出现（这是翻转生硬的主要来源）
        float visible = (progress - (0.5f - CoverFlowView.FLIP_FADE * 0.5f))
                / CoverFlowView.FLIP_FADE;
        if (visible < 0f) {
            visible = 0f;
        } else if (visible > 1f) {
            visible = 1f;
        }
        panel.setAlpha(visible);
    }

    /** 每帧把同一个进度值同时写给封面与背面板。 */
    private final class FlipUpdateListener implements android.animation.ValueAnimator.AnimatorUpdateListener {
        @Override
        public void onAnimationUpdate(android.animation.ValueAnimator animation) {
            applyCoverFlipProgress((Float) animation.getAnimatedValue());
        }
    }

    /** 翻转结束：收起的动画结束后把背面板从视图树里移除。 */
    private final class FlipEndListener extends android.animation.AnimatorListenerAdapter {
        private final boolean open;

        FlipEndListener(boolean open) {
            this.open = open;
        }

        @Override
        public void onAnimationEnd(android.animation.Animator animation) {
            applyCoverFlipProgress(open ? 1f : 0f);
            slideFlipGestureActive = false;
            if (open) {
                if (settingsFlipLaunchPending) {
                    launchCardSettingsAfterFlip();
                }
                return;
            }
            discardClosingCoverBack();
        }
    }

    /** 竖向 SeekBar 的用户拖动回调，复用 Activity 原本的 fromUser 逻辑。 */
    private final class BackVerticalSeekListener implements VerticalSeekBar.OnUserChangeListener {
        @Override
        public void onStartTracking() {
            if (backSeekBar != null) {
                MainActivity.this.onStartTrackingTouch(backSeekBar);
            }
        }

        @Override
        public void onProgressChanged(int progress) {
            if (backSeekBar != null) {
                MainActivity.this.onProgressChanged(backSeekBar, progress, true);
            }
        }

        @Override
        public void onStopTracking() {
            if (backSeekBar != null) {
                MainActivity.this.onStopTrackingTouch(backSeekBar);
            }
        }
    }

    /** 把当前曲目与播放进度同步到背面的控制面板上。 */
    private void syncCoverBack() {
        if (coverBackPanel == null) {
            return;
        }
        int index = coverFlow.getSelectedIndex();
        if (index < 0 || index >= tracks.size()) {
            return;
        }
        Track track = tracks.get(index);
        if (coverBackPanel instanceof LiquidGlassView
                && ((LiquidGlassView) coverBackPanel).isGlassEnabled()) {
            ((LiquidGlassView) coverBackPanel).setBackdrop(
                    coverFlow.getCoverBitmap(track));
        }
        boolean playing = player.isPlaying();
        if (backTitle != null) {
            backTitle.setText(track.title);
        }
        if (backSubtitle != null) {
            backSubtitle.setText(buildSubtitle(track));
        }
        if (backPlayButton != null) {
            backPlayButton.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            backPlayButton.setContentDescription(
                    getString(playing ? R.string.cd_pause : R.string.cd_play));
        }
        if (backDurationText != null) {
            backDurationText.setText(formatTime(track.durationMs));
        }
        if (backPositionText != null) {
            backPositionText.setText(R.string.time_zero);
        }
        if (backSeekBar != null) {
            backSeekBar.setProgress(0);
        }
        if (player.getCurrentIndex() == index && player.hasTrack()) {
            long duration = player.getDurationMs();
            long position = player.getPositionMs();
            if (backDurationText != null) {
                backDurationText.setText(formatTime(duration));
            }
            if (backPositionText != null) {
                backPositionText.setText(formatTime(position));
            }
            if (backSeekBar != null && duration > 0L) {
                backSeekBar.setProgress((int) (position * backSeekBar.getMax() / duration));
            }
        }
        // 曲目变了：背景也换成这一首的封面（延迟烘焙，连续切歌只做最后一张）
        scheduleCoverBackBackground();
    }

    /**
     * 集成模式：点击背面板上的歌曲名，播放「当前选中封面」的那一首。
     *
     * <p>与背面板上的播放键不同：播放键是播放／暂停<i>正在播放</i>的那一首，
     * 点击歌曲名则把选中封面的那一首切换为播放对象。
     */
    private void playSelectedTrack() {
        if (coverFlow == null) {
            return;
        }
        int index = coverFlow.getSelectedIndex();
        if (index < 0 || index >= tracks.size()) {
            return;
        }
        playAtIndex(index);
    }

    /** 把歌词内容与播放进度同步到背面板上的歌词视图（面板未展开时不做任何事）。 */
    private void syncBackLyrics() {
        if (backLyricsView == null) {
            return;
        }
        backLyricsView.setPlaceholder(currentPlaceholder == null
                ? getString(R.string.lyrics_empty) : currentPlaceholder);
        backLyricsView.setLyrics(currentLyrics);
        backLyricsView.setPlayback(player.getPositionMs(), player.getDurationMs(), player.isPlaying());
    }

    /** 背面板布局完成后再同步一次歌词（歌词视图刚 inflate 时宽高还不知道）。 */
    private final class BackLyricsRefreshTask implements Runnable {
        @Override
        public void run() {
            syncBackLyrics();
        }
    }

    /** 翻转收起后把背面板从内容区里移除（动画结束时回调）。 */
    private final class PanelRemoveTask implements Runnable {
        private final View panel;

        PanelRemoveTask(View panel) {
            this.panel = panel;
        }

        @Override
        public void run() {
            View container = findViewById(android.R.id.content);
            if (container instanceof ViewGroup) {
                ((ViewGroup) container).removeView(panel);
            }
        }
    }

    /** 把当前背景样式套到已经展开的背面板上（未展开时只记下值，展开时自然生效）。 */
    private void applyCoverBackBackground() {
        if (coverBackPanel == null) {
            return;
        }
        if (coverBackBackground == PlayerPreferences.COVER_BACK_BG_SOLID) {
            // 切回纯色底板：恢复 XML 里的背景，并取消尚未完成的烘焙
            mainHandler.removeCallbacks(coverBackBackgroundTask);
            coverBackPanel.setBackgroundResource(R.drawable.bg_cover_back);
            return;
        }
        scheduleCoverBackBackground();
    }

    /** 背面板背景：等封面流稳定后再烘焙（连续切歌时只烘焙最后一张）。 */
    private void scheduleCoverBackBackground() {
        if (coverBackPanel == null
                || coverBackBackground == PlayerPreferences.COVER_BACK_BG_SOLID) {
            return;
        }
        mainHandler.removeCallbacks(coverBackBackgroundTask);
        mainHandler.postDelayed(coverBackBackgroundTask, COVER_BACK_BG_DELAY_MS);
    }

    /** 延迟烘焙背面板背景。 */
    private final class CoverBackBackgroundTask implements Runnable {
        @Override
        public void run() {
            refreshCoverBackBackground();
        }
    }

    /**
     * 按当前设置生成背面板背景：纯色底板 / 封面高斯模糊 / 封面上下轴对称。
     *
     * <p>位图在后台线程烘焙，完成后回主线程设置（面板已收起或被换掉就丢弃结果），
     * 因此展开面板的动画不会被解码与模糊拖慢。
     */
    private void refreshCoverBackBackground() {
        final View panel = coverBackPanel;
        if (panel == null) {
            return;
        }
        final int mode = coverBackBackground;
        if (mode == PlayerPreferences.COVER_BACK_BG_SOLID) {
            panel.setBackgroundResource(R.drawable.bg_cover_back);
            return;
        }
        final Bitmap cover = (coverFlow == null) ? null : coverFlow.getSelectedCover();
        final int width = panel.getWidth();
        final int height = panel.getHeight();
        if (cover == null || width <= 0 || height <= 0) {
            return;
        }
        final float radius = COVER_BACK_BG_RADIUS_DP * getResources().getDisplayMetrics().density;
        new Thread(new CoverBackBackgroundWorker(panel, cover, width, height, mode, radius))
                .start();
    }

    /**
     * 后台烘焙背面板背景位图：模糊 / 轴对称都在这里完成，避免拖慢展开动画。
     * 完成后回主线程把位图设成面板背景（面板已被换掉就丢弃）。
     */
    private final class CoverBackBackgroundWorker implements Runnable {
        private final View panel;
        private final Bitmap cover;
        private final int width;
        private final int height;
        private final int mode;
        private final float radius;

        CoverBackBackgroundWorker(View panel, Bitmap cover, int width, int height, int mode,
                float radius) {
            this.panel = panel;
            this.cover = cover;
            this.width = width;
            this.height = height;
            this.mode = mode;
            this.radius = radius;
        }

        @Override
        public void run() {
            final Bitmap bitmap = CoverBackBackground.create(cover, width, height, mode, radius);
            if (bitmap == null) {
                return;
            }
            mainHandler.post(new CoverBackBackgroundApplyTask(panel, bitmap));
        }
    }

    /** 把烘焙好的背景位图设到背面板上（面板已收起或被换掉时回收位图并丢弃结果）。 */
    private final class CoverBackBackgroundApplyTask implements Runnable {
        private final View panel;
        private final Bitmap bitmap;

        CoverBackBackgroundApplyTask(View panel, Bitmap bitmap) {
            this.panel = panel;
            this.bitmap = bitmap;
        }

        @Override
        public void run() {
            if (panel != coverBackPanel) {
                if (!bitmap.isRecycled()) {
                    bitmap.recycle();
                }
                return;
            }
            panel.setBackground(new BitmapDrawable(getResources(), bitmap));
        }
    }

    private String buildSubtitle(Track track) {
        String artist = (track.artist == null || track.artist.length() == 0)
                ? getString(R.string.unknown_artist) : track.artist;
        String album = (track.album == null || track.album.length() == 0)
                ? getString(R.string.unknown_album) : track.album;
        return artist + " · " + album;
    }

    @Override
    public void onClick(View view) {
        VibrationFeedback.tap(view);
        int id = view.getId();
        if (id == R.id.btn_play || id == R.id.btn_quick_play) {
            togglePlayback();
        } else if (id == R.id.lyrics_panel) {
            // 简洁界面：点击歌词切换播放/暂停
            togglePlayback();
        } else if (id == R.id.btn_settings) {
            openSettings();
        } else if (id == R.id.btn_previous) {
            skipPrevious();
        } else if (id == R.id.btn_next) {
            skipNext();
        } else if (id == R.id.cover_back_panel) {
            // 集成模式：点击背面板空白处翻转回封面
            hideCoverBack();
        } else if (id == R.id.back_title || id == R.id.back_subtitle) {
            // 集成模式：点击歌曲名播放「当前选中封面」的那一首，而不是正在播放的那一首
            playSelectedTrack();
        } else if (id == R.id.back_btn_play) {
            togglePlayback();
        } else if (id == R.id.back_btn_previous) {
            skipPrevious();
        } else if (id == R.id.back_btn_next) {
            skipNext();
        } else if (id == R.id.full_btn_play) {
            togglePlayback();
        } else if (id == R.id.full_btn_prev) {
            skipPrevious();
        } else if (id == R.id.full_btn_next) {
            skipNext();
        }
    }

    /** 简洁界面：长按歌词打开设置界面（此时界面上没有设置按钮）。 */
    @Override
    public boolean onLongClick(View view) {
        VibrationFeedback.longPress(view);
        if (view.getId() == R.id.btn_play || view.getId() == R.id.btn_quick_play
                || view.getId() == R.id.back_btn_play || view.getId() == R.id.full_btn_play) {
            Track track = player == null ? null : player.getCurrentTrack();
            if (track != null) {
                startCommentLoadingAnimation(view);
                fetchComments(track);
            }
            return true;
        }
        if (view.getId() == R.id.lyrics_panel) {
            openSettings();
            return true;
        }
        if (view.getId() == R.id.track_title || view.getId() == R.id.track_subtitle) {
            // 长按顶部歌名 / 歌手名：弹出全屏歌词/控制浮层（所有界面模式通用）
            showFullPlayer(view);
            return true;
        }
        if (view.getId() == R.id.back_title || view.getId() == R.id.back_subtitle) {
            // 集成模式：界面上没有歌名文本（hud 隐藏），长按背面板里的歌名/歌手同样唤出
            showFullPlayer(view);
            return true;
        }
        return false;
    }

    /**
     * 歌词的触摸入口（普通模式、简洁界面与集成模式背面板都走这里）。返回手势识别器的
     * 结果（true）后，事件不再交给 View 自身，因此单击、双击、长按与左右滑全部由对应
     * 的识别器统一处理。
     *
     * <p>集成模式背面板上的歌词用 {@link CoverBackGestureListener}（普通模式那一套手势）。
     */
    @Override
    public boolean onTouch(View view, MotionEvent event) {
        if (view.getId() == R.id.back_title
                && (coverBackLayout == PlayerPreferences.COVER_BACK_LAYOUT_LYRICS_ONLY
                || coverBackLayout == PlayerPreferences.COVER_BACK_LAYOUT_SPLIT_MINIMAL)) {
            return backTitleGestureDetector != null
                    && backTitleGestureDetector.onTouchEvent(event);
        }
        if (view.getId() == R.id.back_lyrics_view) {
            return backGestureDetector != null && backGestureDetector.onTouchEvent(event);
        }
        return lyricsGestureDetector != null && lyricsGestureDetector.onTouchEvent(event);
    }

    /**
     * 歌词手势，按 {@link #lyricsGestureMode} 分派：
     * <ul>
     *     <li>普通模式：双击 → 定位到正在播放的歌曲；长按 → 打开「搜索歌曲」界面；
     *         左滑 → 定位到最后一首；右滑 → 定位到第一首（单击不做事）；</li>
     *     <li>简洁界面：单击 → 播放 / 暂停；双击 → 浮出 / 收起进度条；长按 → 打开设置界面；</li>
     *     <li>简洁界面：左滑 → 下一曲，右滑 → 上一曲（切歌，不是定位）。</li>
     * </ul>
     */
    private final class LyricsGestureListener extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(MotionEvent event) {
            // 必须消费 DOWN，否则后续的单击 / 双击 / 长按 / 滑动事件不会送达本识别器
            return true;
        }

        @Override
        public boolean onSingleTapConfirmed(MotionEvent event) {
            if (lyricsGestureMode == LYRICS_GESTURE_SIMPLE) {
                togglePlayback();
            }
            // 普通模式下单击不做事：避免误触改变播放状态
            return true;
        }

        @Override
        public boolean onDoubleTap(MotionEvent event) {
            if (lyricsGestureMode == LYRICS_GESTURE_SIMPLE) {
                toggleSimpleProgress();
            } else {
                locateCurrentTrack();
            }
            return true;
        }

        @Override
        public void onLongPress(MotionEvent event) {
            if (lyricsGestureMode == LYRICS_GESTURE_SIMPLE) {
                openSettings();
            } else {
                openSearch();
            }
        }

        @Override
        public boolean onFling(MotionEvent first, MotionEvent second,
                               float velocityX, float velocityY) {
            if (lyricsGestureMode == LYRICS_GESTURE_NONE || first == null || second == null) {
                return false;                        // 没有曲目时不接管手势
            }
            float dx = second.getX() - first.getX();
            float dy = second.getY() - first.getY();
            if (Math.abs(dx) < dp(SWIPE_MIN_DISTANCE_DP)) {
                return false;                        // 位移太小，按点击处理
            }
            if (Math.abs(dx) < Math.abs(dy) * SWIPE_HORIZONTAL_BIAS) {
                return false;                        // 以竖向为主，不算左右滑
            }
            if (Math.abs(velocityX) < dp(SWIPE_MIN_VELOCITY_DP)) {
                return false;                        // 速度不够，避免慢速拖动误触
            }
            boolean simple = lyricsGestureMode == LYRICS_GESTURE_SIMPLE;
            if (dx < 0f) {
                // 左滑：简洁界面切到下一曲；普通模式定位到最后一首
                if (simple) {
                    skipNext();
                } else {
                    locateTrackAt(tracks.size() - 1);
                }
            } else {
                // 右滑：简洁界面切到上一曲；普通模式定位到第一首
                if (simple) {
                    skipPrevious();
                } else {
                    locateTrackAt(0);
                }
            }
            return true;
        }
    }

    /**
     * 集成模式背面板歌词的手势：与普通模式的歌词手势基本一致，差别是单击会翻转封面。
     * <ul>
     *     <li>单击 → 翻转封面：把背面的控制面板转回封面正面（等价于点封面旁的空白处）；</li>
     *     <li>双击 → 定位到正在播放的歌曲；</li>
     *     <li>长按 → 打开「搜索歌曲」界面；</li>
     *     <li>左滑 → 定位到最后一首，右滑 → 定位到第一首。</li>
     * </ul>
     * 定位之后背面板会跟着选中封面移动，见 {@link #refreshCoverBackPlacement()}。
     */
    private final class CoverBackGestureListener extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(MotionEvent event) {
            // 必须消费 DOWN，否则后续的单击／双击／长按／滑动事件不会送达本识别器
            return true;
        }

        @Override
        public boolean onSingleTapConfirmed(MotionEvent event) {
            // 集成模式：单击歌词翻转封面 —— 把背面的播放控制面板转回去，回到封面正面
            hideCoverBack();
            return true;
        }

        @Override
        public boolean onDoubleTap(MotionEvent event) {
            locateCurrentTrack();
            return true;
        }

        @Override
        public void onLongPress(MotionEvent event) {
            openSearch();
        }

        @Override
        public boolean onFling(MotionEvent first, MotionEvent second,
                               float velocityX, float velocityY) {
            if (first == null || second == null || tracks.isEmpty()) {
                return false;
            }
            float dx = second.getX() - first.getX();
            float dy = second.getY() - first.getY();
            if (Math.abs(dx) < dp(SWIPE_MIN_DISTANCE_DP)) {
                return false;                        // 位移太小，按点击处理
            }
            if (Math.abs(dx) < Math.abs(dy) * SWIPE_HORIZONTAL_BIAS) {
                return false;                        // 以竖向为主，不算左右滑
            }
            if (Math.abs(velocityX) < dp(SWIPE_MIN_VELOCITY_DP)) {
                return false;                        // 速度不够，避免慢速拖动误触
            }
            // 与普通模式一致：左滑定位到最后一首，右滑定位到第一首
            locateTrackAt(dx < 0f ? tracks.size() - 1 : 0);
            return true;
        }
    }

    /**
     * 纯歌词模式标题手势：
     * 左滑 → 下一曲，右滑 → 上一曲，双击 → 播放 / 暂停；
     * 单击保留「播放当前选中封面」的原有行为，长按仍可打开全屏歌词。
     */
    private final class BackTitleGestureListener extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(MotionEvent event) {
            return true;
        }

        @Override
        public boolean onSingleTapConfirmed(MotionEvent event) {
            playSelectedTrack();
            return true;
        }

        @Override
        public boolean onDoubleTap(MotionEvent event) {
            // 极简分栏已提供独立播放键，歌名双击不再切换播放
            if (coverBackLayout != PlayerPreferences.COVER_BACK_LAYOUT_SPLIT_MINIMAL) {
                togglePlayback();
            }
            return true;
        }

        @Override
        public void onLongPress(MotionEvent event) {
            if (backTitle != null) {
                showFullPlayer(backTitle);
            }
        }

        @Override
        public boolean onFling(MotionEvent first, MotionEvent second,
                float velocityX, float velocityY) {
            if (first == null || second == null) {
                return false;
            }
            float dx = second.getX() - first.getX();
            float dy = second.getY() - first.getY();
            if (Math.abs(dx) < dp(SWIPE_MIN_DISTANCE_DP)) {
                return false;
            }
            if (Math.abs(dx) < Math.abs(dy) * SWIPE_HORIZONTAL_BIAS) {
                return false;
            }
            if (Math.abs(velocityX) < dp(SWIPE_MIN_VELOCITY_DP)) {
                return false;
            }
            if (dx < 0f) {
                skipNext();
            } else {
                skipPrevious();
            }
            return true;
        }
    }

    /** 上一曲：面板按钮、通知栏与简洁界面「左滑歌词」共用。 */
    private void skipPrevious() {
        if (tracks.isEmpty()) {
            return;
        }
        if (!player.hasTrack()) {
            playSelected();
            return;
        }
        // 已播放一段时间的「上一曲」= 回到本曲开头，交给播放器判断
        if (player.getPositionMs() > RESTART_THRESHOLD_MS) {
            player.previous();
            return;
        }
        int index = previousIndex();
        if (LxPlaylist.isPlaylistTrack(tracks.get(index))) {
            playAtIndex(index);      // 导入曲目：先解析地址再播放
        } else {
            player.previous();
        }
    }

    /** 下一曲：面板按钮、通知栏与简洁界面「右滑歌词」共用。 */
    private void skipNext() {
        if (tracks.isEmpty()) {
            return;
        }
        if (!player.hasTrack()) {
            playSelected();
            return;
        }
        int index = nextIndex();
        if (LxPlaylist.isPlaylistTrack(tracks.get(index))) {
            playAtIndex(index);      // 导入曲目：先解析地址再播放
        } else {
            player.next();
        }
    }
    /** 下一首的下标（末尾回绕到第一首，与 MusicPlayer 的 next() 一致）。 */
    private int nextIndex() {
        int index = player.getCurrentIndex() + 1;
        if (index >= tracks.size() || index < 0) {
            index = 0;
        }
        return index;
    }
    /** 上一首的下标（开头回绕到最后一首，与 MusicPlayer 的 previous() 一致）。 */
    private int previousIndex() {
        int index = player.getCurrentIndex() - 1;
        if (index < 0) {
            index = tracks.size() - 1;
        }
        return index;
    }

    /** 普通模式：双击歌词，把封面流定位到正在播放的歌曲。 */
    private void locateCurrentTrack() {
        if (player == null || !player.hasTrack()) {
            Toast.makeText(this, R.string.search_no_playing, Toast.LENGTH_SHORT).show();
            return;
        }
        locateTrackAt(player.getCurrentIndex());
    }

    /**
     * 普通模式：把封面流与「当前曲目」显示定位到指定下标的歌曲。
     *
     * <p>只移动选中的封面与标题、副标题、时长显示，<b>不改变播放状态</b>：
     * 简洁界面的左右滑是切歌（真的换歌），普通模式的左右滑只是定位。
     *
     * <p>集成模式背面板展开时，定位之后面板跟着新的选中封面走：先同步面板内容，
     * 等封面流的缓动滚动落定后再重新摆放面板。
     */
    private void locateTrackAt(int index) {
        if (index < 0 || index >= tracks.size()) {
            return;
        }
        // 瞬间切到目标封面：逐帧缓动在大跨度下会让中间卡片连续闪过（闪烁）
        coverFlow.jumpToIndex(index);
        updateNowPlaying(index);
        if (coverBackPanel != null) {
            syncCoverBack();
            scheduleCoverBackReposition();
        }
    }

    /**
     * 普通模式：长按歌词打开「搜索歌曲」界面。
     *
     * <p>搜索结果由 {@link SearchActivity} 记下曲目 id，回到本界面后由
     * {@link #locateTrackById(long)} 定位。
     */
    private void openSearch() {
        startActivity(new Intent(this, SearchActivity.class));
    }

    /**
     * 把封面流定位到指定 id 的曲目。
     *
     * <p>按 id 而不是下标查找：随机模式下播放列表的顺序与扫描顺序不同，
     * 搜索界面看到的下标在这里并不通用。
     */
    private void locateTrackById(long trackId) {
        for (int i = 0; i < tracks.size(); i++) {
            if (tracks.get(i).id == trackId) {
                locateTrackAt(i);
                return;
            }
        }
    }

    /**
     * 把在线搜索添加的曲目并入播放列表，并把封面流定位到用户最后点击的那一首。
     *
     * <p>在线曲目用负数 id 与 http(s) 地址，追加在列表末尾；同一地址只加一次。
     * {@code rebuildTrackOrder(true)} 会保留正在播放的曲目与它在新列表里的下标，
     * 因此添加在线歌曲不会打断当前播放。</p>
     *
     * <p>随机模式下新曲目会被排到任意位置，所以定位一律按 id 反查下标；
     * 即使这首歌已经在列表里（没有新增），也会把它定位出来。</p>
     */
    private void addOnlineTracks(java.util.List<Track> added) {
        if (added == null || added.isEmpty() || player == null) {
            return;
        }
        boolean wasEmpty = tracks.isEmpty();
        int count = 0;
        Track focus = null;
        List<Track> incoming = new ArrayList<Track>();
        for (int i = 0; i < added.size(); i++) {
            Track track = added.get(i);
            if (track.uri == null) {
                continue;
            }
            // 最后一条待处理曲目就是用户最后点击的那一首：即使已在列表里也要定位过去
            focus = track;
            incoming.add(track);
            if (hasTrackUri(track.uri.toString())) {
                continue;
            }
            libraryOrder.add(track);
            // 同步静态快照，供「搜索歌曲」界面一起列出新加入的在线歌曲
            sessionOnlineTracks.add(track);
            count++;
        }
        if (focus == null) {
            return;
        }
        rebuildTrackOrder(true);
        if (coverFlow != null) {
            // 按 id 定位：随机播放会打乱顺序，不能用添加前的线性下标
            locateTrackById(focus.id);
        }
        if (wasEmpty && !tracks.isEmpty()) {
            // 原来是空曲库（面板被隐藏）：加入第一首后要恢复面板
            hideStatus();
            applyCleanMode();
        }
        if (count <= 0) {
            showTransientStatus(getString(R.string.lx_added_located, focus.title));
        } else {
            showTransientStatus(getString(R.string.lx_added_count, count));
        }
    }

    /** 播放列表里是否已有同一个地址的曲目（在线曲目按地址去重）。 */
    private boolean hasTrackUri(String uri) {
        if (uri == null) {
            return false;
        }
        for (int i = 0; i < libraryOrder.size(); i++) {
            Uri existing = libraryOrder.get(i).uri;
            if (existing != null && uri.equals(existing.toString())) {
                return true;
            }
        }
        return false;
    }
    /**
     * 把「导入的 LX 歌单」重新合并进播放列表。
     *
     * <p>先移掉上一批导入曲目（本地曲目与在线搜索加入的歌曲不受影响），
     * 再把最新的歌单追加在末尾；随机模式会重新洗牌，但正在播放的曲目不会中断。</p>
     */
    private void applyLxPlaylistTracks(int count) {
        appliedLxPlaylistCount = count;
        appliedLxPlaylistVersion = LxPlaylist.contentVersion();
        for (int i = libraryOrder.size() - 1; i >= 0; i--) {
            if (LxPlaylist.isPlaylistTrack(libraryOrder.get(i))) {
                libraryOrder.remove(i);
            }
        }
        // 「在线歌单」开关关闭时不再追加，开关切回开启后这里会把它们补回来
        if (appliedIncludePlaylist) {
            libraryOrder.addAll(LxPlaylist.tracks(this));
        }
        rebuildTrackOrder(true);
        prewarmResolveEngine();
        // 歌单合并后列表可能从空变为有歌（只选歌单、不选本地文件夹时常见）：
        // 必须把之前残留的「未在设备上找到本地音乐」状态收起来。
        if (!tracks.isEmpty()) {
            clearStaleLibraryStatus();
            applyCleanMode();
            int index = coverFlow == null ? -1 : coverFlow.getSelectedIndex();
            updateNowPlaying(index < 0 ? 0 : index);
        }
    }

    /**
     * 播放列表里第 index 首。
     *
     * <p>本地曲目与已经解析过地址的在线曲目直接播放；从 LX 歌单导入的曲目只有歌曲标识，
     * 先由音源解析出 http(s) 地址、替换列表里的这一首，再开始播放。</p>
     */
    private void playAtIndex(int index) {
        playAtIndex(index, false);
    }
    /**
     * 播放入口（带来源标记）：界面点击、上一首/下一首、自动续播都走这里。
     *
     * @param index       播放列表下标
     * @param autoAdvance 是否由「自动续播」触发：解析失败时继续往下一首，而不是停住
     */
    /** 命中 30 分钟内直链缓存：直接替换曲目并起播，跳过音源解析。 */
    private boolean playFromLinkCache(Track track, int index, org.json.JSONObject info) {
        String quality = PlayerPreferences.getLxQuality(this);
        String url = LinkCache.get(this, info, quality);
        if (url.length() == 0) {
            return false;
        }
        // 周杰伦/王力宏的酷狗优先规则：非本地旧直链不能直接信任。
        if (prefersKugouTitleSearch(track) && !isLocalAudioUrl(url)
                && !kugouFastResolved.contains(track.id)) {
            return false;
        }
        Track resolved = LxPlaylist.resolvedTrack(track, url);
        int target = tracks.indexOf(track);
        if (target >= 0) {
            tracks.set(target, resolved);
        }
        int libraryIndex = libraryOrder.indexOf(track);
        if (libraryIndex >= 0) {
            libraryOrder.set(libraryIndex, resolved);
        }
        // 缓存命中后，之前为该曲目发起的预解析已经没有必要，取消以免迟到回调重启播放。
        clearCrossfadePreload();
        resolveValidationToken++;
        pendingResolveTrack = null;
        pendingResolveIndex = -1;
        pendingAutoAdvance = false;
        if (resolveEngine != null) resolveEngine.cancelPendingResolve();
        stopLoadingAnimation();
        requestMedia(resolved, info);
        currentSongQuality = quality;
        player.play(tracks, target >= 0 ? target : index);
        return true;
    }

    private void playAtIndex(int index, boolean autoAdvance) {
        if (player == null || index < 0 || index >= tracks.size()) {
            return;
        }
        Track playTrack = tracks.get(index);
        boolean reusePreload = autoAdvance && crossfadePreloadTrack == playTrack
                && crossfadePreloadIndex == index
                && pendingResolveTrack == playTrack && pendingResolveIndex == index;
        // 新的播放请求作废上一条直链的试听校验回调；复用预解析结果时不能作废
        if (!reusePreload) {
            resolveValidationToken++;
        }
        // 手动切歌立即把封面瞬间对齐；自动续播等地址真正就绪后再跳，
        // 避免下一首还在解析时卡片先跳走、界面看起来卡住。
        if (!autoAdvance && coverFlow != null) {
            coverFlow.jumpToIndex(index);
        }
        if (!autoAdvance) {
            clearCrossfadePreload();
            onlineFailureRetried.clear();
            failedAdvanceIndices.clear();
            crossPlatformTried.clear();
            preview128Tried.clear();
            preview320Tried.clear();
            previewCrossTried.clear();
            lxOriginalTried.clear();
            lxKugou320Tried.clear();
            lxQqTried.clear();
            lxQq320Tried.clear();
            qualityFallbackTried.clear();
            stopLoadingAnimation();
            // 手动播另一首：之前那次解析的结果不再需要（迟到的结果会指向别的曲目）
            pendingResolveTrack = null;
            pendingResolveIndex = -1;
            pendingAutoAdvance = false;
        }
        if (crossfadePreloadIndex == index) {
            clearCrossfadePreload();
        }
        if (reusePreload) {
            pendingAutoAdvance = autoAdvance;
            showTransientStatus(getString(R.string.lx_playlist_resolving));
            startLoadingAnimation();
            return;
        }
        Track track = tracks.get(index);
        if (!LxPlaylist.isPlaylistTrack(track)) {
            player.play(tracks, index);
            return;
        }
        // 周杰伦 / 王力宏：本地下载或本次运行期已成功解析的酷狗直链可以直接复用；
        // 其它旧缓存仍重新解析，避免继续使用错版/试听。
        boolean kugouFirst = prefersKugouTitleSearch(track);
        boolean cachedUsable = track.resolvedUrl != null && track.resolvedUrl.length() > 0
                && (!kugouFirst || isLocalAudioUrl(track.resolvedUrl)
                        || kugouFastResolved.contains(track.id));
        if (cachedUsable) {
            org.json.JSONObject cached = LxPlaylist.infoFor(this, track);
            if (cached != null) {
                // 顺手取一次封面与歌词（有 OnlineMedia 缓存，重复调用无副作用）
                requestMedia(track, cached);
            }
            player.play(tracks, index);
            return;
        }
        org.json.JSONObject info = LxPlaylist.infoFor(this, track);
        if (info == null) {
            showTransientStatus(getString(R.string.lx_playlist_missing));
            if (autoAdvance) {
                advanceAfterFailure(index);
            }
            return;
        }
        if (playFromLinkCache(track, index, info)) {
            return;
        }
        pendingResolveTrack = track;
        pendingResolveIndex = index;
        pendingAutoAdvance = autoAdvance;
        showTransientStatus(getString(R.string.lx_playlist_resolving));
        // 取封面与歌词和「解析播放地址」互不依赖：解析失败时封面 / 歌词照样能有
        requestMedia(track, info);
        // 中心封面转起来，直到解析完成（且至少转够 MIN_LOADING_ANIM_MS）
        startLoadingAnimation();
        if (prefersKugouTitleSearch(track)) {
            // 默认优先使用歌曲自身平台的歌曲 ID；只有网易云来源才需要改搜
            // QQ 原版，避免周杰伦拿到网易云 DJ / 翻唱。
            String ownSource = info.optString("source", "").toLowerCase(Locale.US);
            if (!"wy".equals(ownSource) && !"netease".equals(ownSource)) {
                pendingResolveFromKugou = false;
                startNativeDirectResolve(track, index, autoAdvance);
                ensureResolveEngine();
                requestResolve(info);
            } else {
                // 两条路径都基于内置在线搜索：平台=QQ，关键词=歌名+歌手。
                pendingResolveInfo = null;
                pendingResolveFromKugou = false;
                startKugouParallelResolve(track, index, autoAdvance, info);
            }
        } else {
            pendingResolveFromKugou = false;
            startNativeDirectResolve(track, index, autoAdvance);
            ensureResolveEngine();
            requestResolve(info);
        }
    }

    /**
     * 原生接口与 LX 脚本并行解析：原生接口通常能更快返回直链，
     * 结果仍要经过同一套试听/长度校验；失败不影响 LX 继续解析。
     */
    private void startNativeDirectResolve(final Track track, final int index,
            final boolean autoAdvance) {
        final org.json.JSONObject info = LxPlaylist.infoFor(this, track);
        if (info == null) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String[] own = ownPlatformId(track);
                if (own == null) return;
                String url = nativeResolveUrl(own[0], own[1],
                        PlayerPreferences.getLxQuality(MainActivity.this));
                if (url != null && url.length() > 0) {
                    postNativeResolved(track, index, autoAdvance, url);
                }
            }
        }).start();
    }

    /** 这两位歌手的曲目优先用酷狗按歌名搜索，避免先等慢平台。 */
    private static boolean prefersKugouTitleSearch(Track track) {
        if (track == null) {
            return false;
        }
        String artist = normalizeMatch(track.artist);
        return artist.contains("周杰伦") || artist.contains("周杰倫")
                || artist.contains("jaychou") || artist.contains("王力宏")
                || artist.contains("leehom");
    }

    /**
     * 周杰伦 / 王力宏：在线搜索（平台酷狗、关键词歌名）命中后，
     * 酷狗直链与酷狗 LX 解析同时进行；搜索失败才回退歌单原解析。
     */
    private void startKugouParallelResolve(final Track track, final int index,
            final boolean autoAdvance, final JSONObject fallbackInfo) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                String title = track.title == null ? "" : track.title.trim();
                String artist = track.artist == null ? "" : track.artist.trim();
                LxSong source = null;
                if (title.length() > 0) {
                    try {
                        // QQ search_for_qq_cp 可返回周杰伦原版；咪咕直链不稳定，
                        // 因此默认先走 QQ，失败后再由其他平台兜底。
                        String keyword = artist.length() > 0
                                ? title + " " + artist : title;
                        JSONArray list = LxOnlineSearch.search(MainActivity.this,
                                LxOnlineSearch.PLATFORM_TX, keyword, 1);
                        source = pickExactSong(list, title, artist);
                    } catch (Exception e) {
                        Log.d(TAG, "QQ 并行搜索失败 title=" + title + " error=" + e);
                    }
                }

                if (source != null) {
                    final LxSong song = source;
                    // 方式一：酷狗 LX 解析（与在线搜索界面选中酷狗结果一致）
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (pendingResolveTrack != track || pendingResolveIndex != index) {
                                return;
                            }
                            pendingResolveInfo = song.musicInfo;
                            pendingResolveFromKugou = true;
                            ensureResolveEngine();
                            requestResolve(song.musicInfo,
                                    PlayerPreferences.getLxQuality(MainActivity.this));
                        }
                    });
                    // 方式二：原生直链，和上面的 LX 解析并行
                    String hash = song.hash == null ? "" : song.hash.trim();
                    if (hash.length() == 0) {
                        hash = song.musicInfo.optString("hash", "").trim();
                    }
                    String direct = null;
                    if (hash.length() > 0) {
                        direct = nativeResolveKugouDirect(hash);
                    } else if ("mg".equals(song.source)) {
                        direct = nativeResolveUrl("mg", song.songId,
                                PlayerPreferences.getLxQuality(MainActivity.this));
                    } else if ("tx".equals(song.source)) {
                        direct = nativeResolveUrl("tx", song.songId,
                                PlayerPreferences.getLxQuality(MainActivity.this));
                    }
                    if (direct != null && direct.length() > 0) {
                        final String directUrl = direct;
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (pendingResolveTrack != track || pendingResolveIndex != index) {
                                    return;
                                }
                                pendingResolveInfo = song.musicInfo;
                                pendingResolveFromKugou = true;
                                postNativeResolved(track, index, autoAdvance, directUrl);
                            }
                        });
                    }
                    return;
                }

                // 歌名没搜到：如果歌单本身是酷狗音源，再用原 hash 试一次直链。
                String[] own = ownPlatformId(track);
                if (own != null && "kg".equals(own[0])) {
                    final JSONObject original = LxPlaylist.infoFor(MainActivity.this, track);
                    final String direct = nativeResolveKugouDirect(own[1]);
                    if (direct != null && direct.length() > 0) {
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (pendingResolveTrack != track || pendingResolveIndex != index) {
                                    return;
                                }
                                pendingResolveInfo = original;
                                pendingResolveFromKugou = true;
                                postNativeResolved(track, index, autoAdvance, direct);
                            }
                        });
                        return;
                    }
                }

                // 搜索完全失败：回退歌单原平台 LX。
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (pendingResolveTrack != track || pendingResolveIndex != index) {
                            return;
                        }
                        String fallbackSource = fallbackInfo == null ? ""
                                : fallbackInfo.optString("source", "").toLowerCase(Locale.US);
                        if (prefersKugouTitleSearch(track)
                                && ("wy".equals(fallbackSource)
                                        || "netease".equals(fallbackSource))) {
                            // 周杰伦 / 王力宏：宁可不播，也不回退到网易云 DJ / 翻唱。
                            searchAlternativePlatform(track, index, autoAdvance, true);
                            return;
                        }
                        pendingResolveInfo = fallbackInfo;
                        pendingResolveFromKugou = fallbackInfo != null
                                && "kg".equals(fallbackInfo.optString("source", ""));
                        ensureResolveEngine();
                        requestResolve(fallbackInfo,
                                PlayerPreferences.getLxQuality(MainActivity.this));
                    }
                });
            }
        }).start();
    }

    /** 从某个平台的搜索结果里选第一首标题完全一致、歌手也严格匹配的原曲。 */
    private static LxSong pickExactSong(JSONArray list, String title, String artist) {
        if (list == null) {
            return null;
        }
        String targetTitle = normalizeMatch(title);
        String targetArtist = normalizeMatch(artist);
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) {
                continue;
            }
            LxSong song = new LxSong(item);
            if (LxSong.isSuspiciousVersion(song.title, song.album)) {
                continue;
            }
            if (!targetTitle.equals(normalizeMatch(song.title))) {
                continue;
            }
            if (targetArtist.length() > 0
                    && !artistMatchesStrictly(song.artist, targetArtist)) {
                continue;
            }
            return song;
        }
        return null;
    }

    /** 歌手严格匹配：整体一致，或 “周杰伦/杨瑞代” 这种用分隔符列出的其中一位。 */
    private static boolean artistMatchesStrictly(String itemArtist, String targetArtist) {
        String target = normalizeMatch(targetArtist);
        if (target.length() == 0) {
            return true;
        }
        String item = normalizeMatch(itemArtist);
        if (target.equals(item)) {
            return true;
        }
        // 歌单标签常写成「周杰伦 Jay Chou」，酷狗结果只写「周杰伦」：允许目标名后面的英文别名
        if (item.length() > 0 && target.startsWith(item)
                && isAsciiAlias(target.substring(item.length()))) {
            return true;
        }
        if (itemArtist == null) {
            return false;
        }
        String[] parts = itemArtist.split("[/、&,;；]");
        for (int i = 0; i < parts.length; i++) {
            String part = normalizeMatch(parts[i]);
            if (target.equals(part)) {
                return true;
            }
            if (part.length() > 0 && target.startsWith(part)
                    && isAsciiAlias(target.substring(part.length()))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAsciiAlias(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= 128 || !(Character.isLetterOrDigit(c) || c == '&')) {
                return false;
            }
        }
        return value.length() > 0;
    }
    /**
     * 自动续播时这一首解析 / 播放失败：继续往后找下一首。
     *
     * <p>用「已经失败过的下标集合」而不是简单的连续计数：同一首不会被反复重试，
     * 也不会因为中间成功打开过一首就清零；一首真正开始播放后由
     * {@link #onPlayStateChanged(boolean)} 清空。达到上限或整个歌单都试过才停止。</p>
     */
    private void advanceAfterFailure(int failedIndex) {
        if (tracks.size() <= 1 || failedIndex < 0 || failedIndex >= tracks.size()) {
            return;
        }
        failedAdvanceIndices.add(failedIndex);
        if (failedAdvanceIndices.size() >= MAX_ADVANCE_FAILURES) {
            failedAdvanceIndices.clear();
            showTransientStatus(getString(R.string.lx_playlist_resolve_skip));
            return;
        }
        int next = indexAfter(failedIndex);
        int checked = 1;
        while (checked < tracks.size() && failedAdvanceIndices.contains(next)) {
            next = indexAfter(next);
            checked++;
        }
        if (checked >= tracks.size()) {
            failedAdvanceIndices.clear();
            showTransientStatus(getString(R.string.lx_playlist_resolve_skip));
            return;
        }
        playAtIndex(next, true);
    }

    /** 指定下标的后一首（末尾回绕到第一首）。 */
    private int indexAfter(int index) {
        int next = index + 1;
        return next >= tracks.size() || next < 0 ? 0 : next;
    }

    /** 规则要求按歌名搜索（或规则平台与歌曲平台不一致）：先用内置搜索找目标平台的样本。 */
    private void searchRoutedTitle(final Track track, final org.json.JSONObject original,
            final String platform, final String quality) {
        routingSearchInProgress = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                org.json.JSONObject found = null;
                try {
                    org.json.JSONArray list = LxOnlineSearch.search(
                            MainActivity.this, platform, track.title, 1);
                    if (list != null && list.length() > 0) {
                        found = list.optJSONObject(0);
                    }
                } catch (Exception ignored) {
                }
                final org.json.JSONObject result = found;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        routingSearchInProgress = false;
                        routedSearchTrackId = track.id;
                        org.json.JSONObject chosen = original;
                        if (result != null) {
                            chosen = new LxSong(result).musicInfo;
                        } else {
                            showTransientStatus(getString(
                                    R.string.lx_routing_search_fallback));
                        }
                        if (pendingResolveTrack == track) {
                            requestResolve(chosen, quality);
                        }
                    }
                });
            }
        }).start();
    }

    /** 多音源并行解析：每个音源一个隐藏引擎，先成功的地址胜出。 */
    private boolean startParallelResolve(org.json.JSONObject info, String quality,
            int wantedSource) {
        if (info == null) return false;
        int total = LxSource.count(this);
        java.util.List<Integer> indexes = new java.util.ArrayList<Integer>();
        if (wantedSource >= 0 && wantedSource < total
                && LxSource.isEnabled(this, wantedSource)
                && !LxSource.isCooling(this, wantedSource)) {
            indexes.add(wantedSource);
        }
        for (int i = 0; i < total; i++) {
            if (indexes.size() >= PlayerPreferences.getMultiSourceResolveCount(this)) break;
            if (i == wantedSource || !LxSource.isEnabled(this, i)
                    || LxSource.isCooling(this, i)) continue;
            indexes.add(i);
        }
        if (indexes.size() < 2) return false;
        cancelParallelResolve();
        final int token = ++parallelResolveToken;
        parallelResolving = true;
        parallelFailures = 0;
        parallelLastError = null;
        ViewGroup root = (ViewGroup) findViewById(android.R.id.content);
        for (int i = 0; i < indexes.size(); i++) {
            final int sourceIndex = indexes.get(i);
            ParallelResolveListener listener = new ParallelResolveListener(
                    token, sourceIndex, info, quality);
            LxEngine engine = new LxEngine(this, listener);
            listener.engine = engine;
            android.webkit.WebView view = engine.createView();
            if (view != null && root != null) {
                root.addView(view, new FrameLayout.LayoutParams(1, 1));
                parallelResolveViews.add(view);
            }
            parallelResolveEngines.add(engine);
            engine.startAt(sourceIndex, false);
        }
        return true;
    }

    private void cancelParallelResolve() {
        parallelResolveToken++;
        parallelResolving = false;
        parallelFailures = 0;
        parallelLastError = null;
        for (int i = 0; i < parallelResolveEngines.size(); i++) {
            parallelResolveEngines.get(i).release();
        }
        parallelResolveEngines.clear();
        ViewGroup root = (ViewGroup) findViewById(android.R.id.content);
        for (int i = 0; i < parallelResolveViews.size(); i++) {
            android.webkit.WebView view = parallelResolveViews.get(i);
            if (root != null && view.getParent() == root) root.removeView(view);
            view.destroy();
        }
        parallelResolveViews.clear();
    }

    private void finishParallelResolve(int token, String url, String error) {
        if (token != parallelResolveToken || !parallelResolving) return;
        if (url != null && url.length() > 0) {
            parallelResolveToken++;
            parallelResolving = false;
            for (int i = 0; i < parallelResolveEngines.size(); i++) {
                parallelResolveEngines.get(i).release();
            }
            parallelResolveEngines.clear();
            ViewGroup root = (ViewGroup) findViewById(android.R.id.content);
            for (int i = 0; i < parallelResolveViews.size(); i++) {
                android.webkit.WebView view = parallelResolveViews.get(i);
                if (root != null && view.getParent() == root) root.removeView(view);
                view.destroy();
            }
            parallelResolveViews.clear();
            onResolved(url, null);
            return;
        }
        parallelFailures++;
        if (error != null && error.length() > 0) parallelLastError = error;
        if (parallelFailures >= parallelResolveEngines.size()) {
            String message = parallelLastError == null ? "" : parallelLastError;
            parallelResolveToken++;
            cancelParallelResolve();
            onResolved("", message);
        }
    }

    private final class ParallelResolveListener implements LxEngine.Listener {
        private final int token;
        private final int sourceIndex;
        private final org.json.JSONObject info;
        private final String quality;
        LxEngine engine;

        ParallelResolveListener(int token, int sourceIndex, org.json.JSONObject info,
                String quality) {
            this.token = token;
            this.sourceIndex = sourceIndex;
            this.info = info;
            this.quality = quality;
        }

        @Override
        public void onEngineReady(boolean success, String message) {
            if (token != parallelResolveToken || !parallelResolving) return;
            if (!success) {
                finishParallelResolve(token, "", message);
                return;
            }
            if (engine != null) engine.resolve(info, quality);
        }

        @Override
        public void onSearchResult(String json) {
        }

        @Override
        public void onResolveResult(String url, String error) {
            if (token != parallelResolveToken || !parallelResolving) return;
            finishParallelResolve(token, url, error);
        }

        @Override
        public void onPicResult(String url, String error) {
        }

        @Override
        public void onLyricResult(String text, String error) {
        }
    }

    /** 确保解析用的 LX 引擎已经创建并开始加载音源（隐藏的 1×1 WebView）。 */
    private void ensureResolveEngine() {
        if (resolveEngine == null) {
            resolveEngine = new LxEngine(this, new ResolveListener());
            appliedResolveSourceIndex = 0;
            resolveView = resolveEngine.createView();
            android.webkit.WebView view = resolveView;
            View root = findViewById(android.R.id.content);
            if (view != null && root instanceof ViewGroup) {
                // 1×1 的隐藏容器：WebView 需要挂进视图树，脚本才能稳定执行
                ((ViewGroup) root).addView(view, new FrameLayout.LayoutParams(1, 1));
            }
        }
        if (!resolveEngine.isReady()) {
            resolveEngine.start();
        }
    }

    /** 引擎就绪后才真正发解析请求；未就绪时先留着待解析曲目，等 onEngineReady 再发。 */
    private void requestResolve(org.json.JSONObject info) {
        requestResolve(info, PlayerPreferences.getLxQuality(this));
    }

    private void requestResolve(org.json.JSONObject info, String quality) {
        pendingResolveInfo = info;
        pendingResolveQuality = quality == null || quality.length() == 0 ? "320k" : quality;
        if (resolveEngine == null || info == null) {
            return;
        }
        Track routeTrack = pendingResolveTrack;
        String originalPlatform = info.optString("source", "");
        if (prefersKugouTitleSearch(routeTrack) && isNeteaseInfo(info)) {
            pendingResolveInfo = null;
            searchAlternativePlatform(routeTrack, pendingResolveIndex,
                    pendingAutoAdvance, true);
            return;
        }
        LxRouting.Route route = routeTrack == null ? null
                : LxRouting.find(this, routeTrack.artist, routeTrack.title, originalPlatform);
        if (route != null && route.shouldSearchTitle(originalPlatform)
                && routeTrack.id != routedSearchTrackId
                && !routingSearchInProgress) {
            searchRoutedTitle(routeTrack, info,
                    route.targetPlatform(originalPlatform), pendingResolveQuality);
            return;
        }
        int wantedSource = route == null ? 0 : route.sourceIndex;
        if (PlayerPreferences.isMultiSourceResolveEnabled(this)
                && startParallelResolve(info, pendingResolveQuality, wantedSource)) {
            return;
        }
        if (wantedSource != appliedResolveSourceIndex) {
            appliedResolveSourceIndex = wantedSource;
            resolveEngine.startAt(wantedSource, true);
            return;
        }
        if (!resolveEngine.isReady()) {
            return;
        }
        Log.d(TAG, "解析播放地址：musicInfo=" + info + " quality=" + pendingResolveQuality);
        resolveEngine.resolve(info, pendingResolveQuality);
    }

    /** 解析成功：先校验直链不是试听片段，通过后才换成 http 地址播放。 */
    private void onResolved(String url, String error) {
        Track track = pendingResolveTrack;
        int index = pendingResolveIndex;
        boolean auto = pendingAutoAdvance;
        if (track == null) {
            // 解析结束（成功或失败）：停止加载动画，不足最短时长时由任务延后停止
            stopLoadingAnimation();
            return;
        }
        if (error != null && error.length() > 0) {
            if (tryLxFallbacks(track, index, auto)) {
                return;
            }
            pendingResolveTrack = track;
            pendingResolveIndex = index;
            pendingAutoAdvance = auto;
            if (tryQualityFallback(track, auto)) {
                return;
            }
            searchAlternativePlatform(track, index, auto);
            return;
        }
        if (url == null || url.length() == 0) {
            // 有的音源脚本失败时只返回空地址、不带 error，也要走同一套重试
            if (tryLxFallbacks(track, index, auto)) {
                return;
            }
            pendingResolveTrack = track;
            pendingResolveIndex = index;
            pendingAutoAdvance = auto;
            if (tryQualityFallback(track, auto)) {
                return;
            }
            searchAlternativePlatform(track, index, auto);
            return;
        }
        // 不要直接 player.play()：先在后台检查 Content-Length / preview 关键字
        validateResolvedUrl(track, index, auto, url);
    }

    /** 高质量失败后按档位逐级降级：master → Hi-Res → FLAC → 320k → 128k。 */
    private boolean tryQualityFallback(Track track, boolean auto) {
        String lower = lowerQuality(pendingResolveQuality);
        if (lower == null || pendingResolveInfo == null) {
            return false;
        }
        if (!qualityFallbackTried.add(track.id + "|" + pendingResolveQuality)) {
            return false;
        }
        requestResolve(pendingResolveInfo, lower);
        return true;
    }

    private static String lowerQuality(String quality) {
        if ("master".equals(quality)) return "flac24bit";
        if ("flac24bit".equals(quality)) return "flac";
        if ("flac".equals(quality)) return "320k";
        if ("320k".equals(quality)) return "128k";
        return null;
    }

    /** LX 失败（带 error 或空地址）时的统一重试链。 */
    private boolean tryLxFallbacks(final Track track, final int index,
            final boolean auto) {
        boolean target = prefersKugouTitleSearch(track);
        // 1) 酷狗 128k 失败：重试同一首酷狗原曲 320k
        if (pendingResolveFromKugou && pendingResolveInfo != null
                && lxKugou320Tried.add(track.id)) {
            preview320Tried.add(track.id);
            requestResolve(pendingResolveInfo, "320k");
            return true;
        }
        // 1.1) QQ 128k 失败：重试同一首 QQ 原曲 320k
        if (target && !pendingResolveFromKugou && isPendingResolveQq()
                && lxQq320Tried.add(track.id)) {
            preview320Tried.add(track.id);
            requestResolve(pendingResolveInfo, "320k");
            return true;
        }
        // 2) 歌单原平台信息重试 LX
        if (tryOriginalLxFallback(track, "128k")) {
            return true;
        }
        // 3) QQ 精确原曲信息重试 LX
        if (target && tryQqLxFallback(track, index, auto)) {
            return true;
        }
        return false;
    }

    private boolean isPendingResolveQq() {
        org.json.JSONObject info = pendingResolveInfo;
        if (info == null) {
            return false;
        }
        String source = info.optString("source", "").toLowerCase(Locale.US);
        return "tx".equals(source) || "qq".equals(source) || "tencent".equals(source);
    }

    private static boolean isNeteaseInfo(org.json.JSONObject info) {
        if (info == null) return false;
        String source = info.optString("source", "").toLowerCase(Locale.US);
        return "wy".equals(source) || "netease".equals(source)
                || "163".equals(source);
    }

    /** 酷狗 LX 失败/试听后，用歌单原平台 musicInfo 再试一次 LX；每家只试一次。 */
    private boolean tryOriginalLxFallback(Track track, String quality) {
        if (track == null || !pendingResolveFromKugou) {
            return false;
        }
        if (!lxOriginalTried.add(track.id)) {
            return false;
        }
        org.json.JSONObject original = LxPlaylist.infoFor(this, track);
        if (original == null) {
            return false;
        }
        if (prefersKugouTitleSearch(track) && isNeteaseInfo(original)) {
            return false;
        }
        pendingResolveFromKugou = false;
        pendingResolveInfo = original;
        ensureResolveEngine();
        requestResolve(original, quality);
        return true;
    }

    /** QQ 精确原曲再试一次 LX；搜索在后台线程完成。 */
    private boolean tryQqLxFallback(final Track track, final int index,
            final boolean auto) {
        if (track == null || !lxQqTried.add(track.id)) {
            return false;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String title = track.title == null ? "" : track.title.trim();
                final String artist = track.artist == null ? "" : track.artist.trim();
                LxSong source = null;
                if (title.length() > 0) {
                    String keyword = artist.length() > 0 ? title + " " + artist : title;
                    try {
                        JSONArray list = LxOnlineSearch.search(MainActivity.this,
                                LxOnlineSearch.PLATFORM_TX, keyword, 1);
                        source = pickExactSong(list, title, artist);
                    } catch (Exception e) {
                        Log.d(TAG, "QQ 精确原曲搜索失败 title=" + title + " error=" + e);
                    }
                }
                final LxSong song = source;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (pendingResolveTrack != track || pendingResolveIndex != index) {
                            return;
                        }
                        if (song == null) {
                            searchAlternativePlatform(track, index, auto);
                            return;
                        }
                        pendingResolveFromKugou = false;
                        pendingResolveInfo = song.musicInfo;
                        ensureResolveEngine();
                        requestResolve(song.musicInfo, "128k");
                    }
                });
            }
        }).start();
        return true;
    }

    /**
     * 后台校验直链是否只是试听片段，通过后才回主线程播放。
     *
     * <p>判定条件：URL 带 preview / try 等字段，或响应 Content-Length 小于 2.5MB。
     * HEAD 被拒绝时退回 Range: bytes=0-0 读取 Content-Range 总长度。</p>
     */
    private void validateResolvedUrl(final Track track, final int index,
            final boolean auto, final String url) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        final int token = ++resolveValidationToken;
        pendingResolveTrack = track;
        pendingResolveIndex = index;
        pendingAutoAdvance = auto;
        audioCheckExecutor.execute(new Runnable() {
            @Override
            public void run() {
                boolean previewHint = isPreviewUrl(url);
                final boolean blockedSource = prefersKugouTitleSearch(track)
                        && isNeteaseAudioUrl(url);
                boolean kugouSource = pendingResolveFromKugou || isKugouResolveInfo()
                        || isKugouAudioUrl(url);
                long length;
                if (previewHint || blockedSource) {
                    length = -1L;
                } else if (kugouSource) {
                    // 酷狗 CDN 的 HEAD 可能很慢：只快速探一次，拿不到就当未知，
                    // 不再做 Range 回退，避免播放入口多等好几秒。
                    length = probeAudioLength(url, true, KUGOU_CHECK_TIMEOUT_MS);
                } else {
                    length = probeAudioLength(url);
                }
                final boolean preview = previewHint
                        || (length > 0L && length < PREVIEW_MAX_BYTES);
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (token != resolveValidationToken
                                || pendingResolveTrack != track
                                || pendingResolveIndex != index) {
                            return;
                        }
                        if (blockedSource) {
                            handleNeteaseBlocked(track, index, auto);
                            return;
                        }
                        if (preview) {
                            handlePreviewResolved(track, index, auto, url, token);
                            return;
                        }
                        pendingResolveTrack = null;
                        pendingResolveIndex = -1;
                        pendingAutoAdvance = false;
                        if (pendingResolveFromKugou) {
                            kugouFastResolved.add(track.id);
                        } else if (isKugouResolveInfo()) {
                            kugouFastResolved.add(track.id);
                        }
                        stopLoadingAnimation();
                        applyResolvedTrack(track, index, url);
                    }
                });
            }
        });
    }

    /** 周杰伦 / 王力宏拿到网易云直链：直接丢弃，改用其它平台。 */
    private void handleNeteaseBlocked(final Track track, final int index,
            final boolean auto) {
        Toast.makeText(this, R.string.lx_netease_skipped, Toast.LENGTH_SHORT).show();
        if (tryOriginalLxFallback(track, "128k")) {
            return;
        }
        if (tryQqLxFallback(track, index, auto)) {
            return;
        }
        if (previewCrossTried.add(track.id)) {
            startPreviewCrossFallback(track, index, auto);
            return;
        }
        handleFinalResolveFailure(track, index, auto, getString(R.string.lx_fallback_failed));
    }

    /** 试听片段：周杰伦/王力宏已用酷狗 128k，直接换平台；其他歌手先试 128k 再跨平台。 */
    private void handlePreviewResolved(final Track track, final int index,
            final boolean auto, final String previewUrl, final int token) {
        if (prefersKugouTitleSearch(track)) {
            if (preview320Tried.add(track.id) && pendingResolveInfo != null) {
                Toast.makeText(this, R.string.lx_preview_switching, Toast.LENGTH_SHORT).show();
                requestResolve(pendingResolveInfo, "320k");
                return;
            }
            if (tryOriginalLxFallback(track, "128k")) {
                return;
            }
            if (tryQqLxFallback(track, index, auto)) {
                return;
            }
            if (previewCrossTried.add(track.id)) {
                Toast.makeText(this, R.string.lx_preview_switching, Toast.LENGTH_SHORT).show();
                startPreviewCrossFallback(track, index, auto);
                return;
            }
            Toast.makeText(this, R.string.lx_preview_only, Toast.LENGTH_SHORT).show();
            handleFinalResolveFailure(track, index, auto, getString(R.string.lx_preview_only));
            return;
        }
        if (preview128Tried.add(track.id)) {
            Toast.makeText(this, R.string.lx_preview_switching, Toast.LENGTH_SHORT).show();
            audioCheckExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    final String lowerQuality = resolvePreview128(track);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            if (token != resolveValidationToken
                                    || pendingResolveTrack != track
                                    || pendingResolveIndex != index) {
                                return;
                            }
                            if (lowerQuality != null && lowerQuality.length() > 0
                                    && !lowerQuality.equals(previewUrl)) {
                                validateResolvedUrl(track, index, auto, lowerQuality);
                                return;
                            }
                            startPreviewCrossFallback(track, index, auto);
                        }
                    });
                }
            });
            return;
        }
        if (previewCrossTried.add(track.id)) {
            startPreviewCrossFallback(track, index, auto);
            return;
        }
        Toast.makeText(this, R.string.lx_preview_only, Toast.LENGTH_SHORT).show();
        handleFinalResolveFailure(track, index, auto, getString(R.string.lx_preview_only));
    }

    /** 同平台 128k 重试：拿不到或仍是试听时由调用方继续跨平台。 */
    private String resolvePreview128(Track track) {
        String[] own = ownPlatformId(track);
        if (own == null) {
            return null;
        }
        return nativeResolveUrl(own[0], own[1], "128k");
    }

    /** 试听兜底第二层：跳过原平台，到其它平台搜索完整版本。 */
    private void startPreviewCrossFallback(final Track track, final int index,
            final boolean auto) {
        pendingResolveTrack = track;
        pendingResolveIndex = index;
        pendingAutoAdvance = auto;
        searchAlternativePlatform(track, index, auto, true);
    }

    /** HEAD（失败后退回 Range GET）读取音频总大小；无法判断时返回 -1。 */
    private static long probeAudioLength(String url) {
        long length = probeAudioLength(url, true, AUDIO_CHECK_TIMEOUT_MS);
        if (length > 0L) {
            return length;
        }
        return probeAudioLength(url, false, AUDIO_CHECK_TIMEOUT_MS);
    }

    private static long probeAudioLength(String url, boolean head, int timeoutMs) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                            + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
            connection.setRequestProperty("Accept", "audio/*,*/*");
            if (head) {
                connection.setRequestMethod("HEAD");
            } else {
                connection.setRequestProperty("Range", "bytes=0-0");
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 400) {
                return -1L;
            }
            long total = parseContentRangeTotal(connection.getHeaderField("Content-Range"));
            if (total > 0L) {
                return total;
            }
            return parseLong(connection.getHeaderField("Content-Length"));
        } catch (Exception e) {
            return -1L;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** 酷狗音频直链 / CDN 域名。 */
    private static boolean isKugouAudioUrl(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase(Locale.US);
        return lower.contains("kugou.com") || lower.contains("kugou.net")
                || lower.contains("kglink");
    }

    /** Content-Range: bytes 0-0/1234567 → 1234567。 */
    private static long parseContentRangeTotal(String value) {
        if (value == null) {
            return -1L;
        }
        int slash = value.lastIndexOf('/');
        if (slash < 0 || slash + 1 >= value.length()) {
            return -1L;
        }
        return parseLong(value.substring(slash + 1).trim());
    }

    private static long parseLong(String value) {
        if (value == null || value.length() == 0) {
            return -1L;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (Exception e) {
            return -1L;
        }
    }

    /** URL 显式带试听标记时，即使拿不到长度也判定为试听。 */
    private static boolean isPreviewUrl(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase(Locale.US);
        return lower.contains("preview") || lower.contains("audition")
                || lower.contains("trial=") || lower.contains("&trial")
                || lower.contains("/try/") || lower.contains("try=")
                || lower.contains("&try");
    }

    /** 当前交给音源的 musicInfo 是否来自酷狗。 */
    private boolean isKugouResolveInfo() {
        return pendingResolveInfo != null
                && "kg".equals(pendingResolveInfo.optString("source", ""));
    }

    /** 本地文件 URI / 绝对路径：已下载歌曲不再走在线解析。 */
    private static boolean isLocalAudioUrl(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase(Locale.US);
        return lower.startsWith("content://") || lower.startsWith("file://")
                || lower.startsWith("/");
    }

    /** 网易云音频直链 / CDN 域名。 */
    private static boolean isNeteaseAudioUrl(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase(Locale.US);
        return lower.contains("music.163.com") || lower.contains("163.com")
                || lower.contains("126.net") || lower.contains("127.net")
                || lower.contains("netease.com");
    }

    /**
     * 解析成功后的公共收尾：换曲目、刷新封面、跳转并播放。
     *
     * <p>列表在原地换掉这一首（长度与顺序都没变），这里绝不重建：
     * setTracks 会重置动画状态并整表重绘，是「闪烁 + 越靠后越久」的来源；
     * 重排序（rebuildTrackOrder）更会打乱随机顺序，导致下标错位。</p>
     */
    private void applyResolvedTrack(Track track, int index, String url) {
        boolean preload = crossfadePreloadTrack == track
                && crossfadePreloadIndex == index;
        org.json.JSONObject cacheInfo = LxPlaylist.infoFor(this, track);
        if (cacheInfo != null) {
            LinkCache.put(this, cacheInfo, pendingResolveQuality, url);
        }
        currentSongQuality = pendingResolveQuality;
        Track resolved = LxPlaylist.resolvedTrack(track, url);
        int target = tracks.indexOf(track);
        if (target >= 0) {
            tracks.set(target, resolved);
        }
        int libraryIndex = libraryOrder.indexOf(track);
        if (libraryIndex >= 0) {
            libraryOrder.set(libraryIndex, resolved);
        }
        if (coverFlow == null) {
            return;
        }
        if (target < 0) {
            target = index;
        }
        if (target < 0 || target >= tracks.size()) {
            return;
        }
        coverFlow.refreshCovers();
        if (preload) {
            clearCrossfadePreload();
            player.setPlaylist(tracks);
            return;
        }
        coverFlow.jumpToIndex(target);
        player.play(tracks, target);
    }

    /**
     * 绕过音源脚本的「Java 原生兜底解析」入口。
     *
     * <p>有的音源脚本只支持单一平台（例如只写网易云的脚本），遇到版权严格被风控的
     * 歌曲（网易云官方接口不给直链）会一直解析失败。这里改走另一条路：先用歌曲自己的
     * 平台标识（wy / tx / kg / kw / mg）直接请求第三方接口；拿不到时再用内置搜索在
     * 网易云 / QQ / 酷狗 / 酷我 / 咪咕上找同一首歌，换一个平台的标识再试。
     * 全程不经过音源脚本。</p>
     *
     * <p>所有第三方接口都失败才走
     * {@link #handleFinalResolveFailure(Track, int, boolean, String)}。</p>
     */
    private void searchAlternativePlatform(final Track track, final int index,
            final boolean autoAdvance) {
        searchAlternativePlatform(track, index, autoAdvance, false);
    }

    /**
     * 原生兜底入口。
     *
     * @param searchOnly {@code true} 时跳过歌曲自己的平台 ID，直接跨平台搜索。
     *                   用于「直链已经播放失败」：同一平台再取一次多半还是坏链接。
     */
    private void searchAlternativePlatform(final Track track, final int index,
            final boolean autoAdvance, final boolean searchOnly) {
        if (track == null) {
            stopLoadingAnimation();
            return;
        }
        final String failureReason = getString(R.string.lx_fallback_failed);
        new Thread(new Runnable() {
            @Override
            public void run() {
                // 1) 先看这首歌曲自己的平台标识：各平台用各自的强 id，
                //    能拿到就直接用，不必再搜索。直链已经失败时跳过这一步。
                //    周杰伦 / 王力宏：跳过原平台，强制先走酷狗歌名搜索。
                if (!searchOnly && !prefersKugouTitleSearch(track)) {
                    String[] own = ownPlatformId(track);
                    if (own != null) {
                        String url = nativeResolveUrl(own[0], own[1]);
                        if (url != null && url.length() > 0) {
                            postNativeResolved(track, index, autoAdvance, url);
                            return;
                        }
                    }
                }
                // 2) 自己的标识拿不到直链：用内置搜索在其它平台找同一首歌，
                //    拿到标识后再试。关键词带上歌手，避免同名歌曲搜到别人的版本。
                String title = track.title == null ? "" : track.title.trim();
                String artist = track.artist == null ? "" : track.artist.trim();
                String keyword = title;
                if (artist.length() > 0) {
                    keyword = title.length() > 0 ? title + " " + artist : artist;
                }
                if (keyword.length() > 0) {
                    String found = searchAndResolveAlternative(track, keyword, title, artist,
                            searchOnly);
                    if (found != null && found.length() > 0) {
                        postNativeResolved(track, index, autoAdvance, found);
                        return;
                    }
                }
                // 3) 所有第三方接口都拿不到：走最终失败处理（提示 + 自动续播切下一首）。
                handleFinalResolveFailure(track, index, autoAdvance, failureReason);
            }
        }).start();
    }

    /**
     * 取出这首歌自己的「平台 + 标识」：wy / tx / kw 取歌曲 id，kg 取 hash，mg 取版权 id。
     * 拿不到返回 null。
     *
     * <p>标识可能带平台前缀（例如 {@code kg_327856}），先用 {@link LxSong#stripPrefix}
     * 剥掉，避免第三方接口认不出。</p>
     */
    private String[] ownPlatformId(Track track) {
        JSONObject info = LxPlaylist.infoFor(this, track);
        if (info == null) {
            return null;
        }
        String source = LxSong.stripPrefix(info.optString("source", ""));
        if (source.length() == 0) {
            source = LxPlaylist.platformOf(track);
        }
        String id;
        if ("kg".equals(source)) {
            id = infoId(info, "hash", "songmid", "id");
        } else if ("tx".equals(source)) {
            id = infoId(info, "songmid", "id");
        } else if ("wy".equals(source)) {
            id = infoId(info, "songmid", "id", "hash");
        } else if ("kw".equals(source)) {
            id = infoId(info, "rid", "songmid", "id", "hash");
        } else if ("mg".equals(source)) {
            id = infoId(info, "copyrightId", "songmid", "id");
        } else {
            id = "";
        }
        return id.length() > 0 ? new String[] {source, id} : null;
    }

    /** 按顺序取第一个非空、且剥离了平台前缀的歌曲标识。 */
    private static String infoId(JSONObject info, String... keys) {
        for (int i = 0; i < keys.length; i++) {
            String value = LxSong.stripPrefix(info.optString(keys[i], ""));
            if (value.length() > 0) {
                return value;
            }
        }
        return "";
    }

    /**
     * 用内置搜索在多个平台找同一首歌，拿到标识后用第三方接口换直链；失败返回 null。
     *
     * <p>普通歌手顺序：原平台 → 酷狗 → QQ → 网易云 → 酷我 → 咪咕。
     * 周杰伦 / 王力宏固定从酷狗歌名搜索开始，再试 QQ / 酷我 / 咪咕，
     * 不试原平台，也不使用网易云。</p>
     */
    private String searchAndResolveAlternative(Track track, String keyword, String title,
            String artist, boolean skipOriginalPlatform) {
        if (track != null) {
            crossPlatformTried.add(track.id);
        }
        List<String> platforms = new ArrayList<String>();
        boolean kugouPriority = prefersKugouTitleSearch(track);
        // 周杰伦 / 王力宏不先试原平台，固定从酷狗歌名搜索开始。
        if (!skipOriginalPlatform && !kugouPriority) {
            addPlatform(platforms, track == null ? "" : LxPlaylist.platformOf(track));
        }
        addPlatform(platforms, kugouPriority
                ? LxOnlineSearch.PLATFORM_TX : LxOnlineSearch.PLATFORM_KG);
        if (kugouPriority) {
            addPlatform(platforms, LxOnlineSearch.PLATFORM_KG);
            addPlatform(platforms, LxOnlineSearch.PLATFORM_KW);
            addPlatform(platforms, LxOnlineSearch.PLATFORM_MG);
        }
        addPlatform(platforms, LxOnlineSearch.PLATFORM_TX);
        addPlatform(platforms, LxOnlineSearch.PLATFORM_WY);
        addPlatform(platforms, LxOnlineSearch.PLATFORM_KW);
        addPlatform(platforms, LxOnlineSearch.PLATFORM_MG);
        if (skipOriginalPlatform) {
            // 会员试听 / 直链失效时不再回网易云，避免又拿到 30 秒试听。
            platforms.remove(LxOnlineSearch.PLATFORM_WY);
        }
        // 周杰伦 / 王力宏：网易云多为用户上传的翻唱，播放音源彻底跳过。
        if (kugouPriority) {
            platforms.remove(LxOnlineSearch.PLATFORM_WY);
        }
        long deadline = SystemClock.elapsedRealtime() + 25000L;
        for (int i = 0; i < platforms.size(); i++) {
            if (SystemClock.elapsedRealtime() > deadline) {
                break;
            }
            String platform = platforms.get(i);
            try {
                // 周杰伦 / 王力宏：酷狗这一路只按歌名搜，避免「歌名+歌手」
                // 在酷狗搜索里匹配不到原始条目；结果仍由 pickBestId 过滤歌手。
                String platformKeyword = keyword;
                if (LxOnlineSearch.PLATFORM_KG.equals(platform)
                        && prefersKugouTitleSearch(track) && title.length() > 0) {
                    platformKeyword = title;
                }
                JSONArray list = LxOnlineSearch.search(this, platform, platformKeyword, 1);
                if (LxOnlineSearch.PLATFORM_KG.equals(platform)
                        && prefersKugouTitleSearch(track)) {
                    // 原版可能是付费资源：按匹配度依次尝试同名的可播放版本
                    String url = resolveKugouCandidates(
                            pickKugouCandidateIds(list, title, artist, 6));
                    if (url != null && url.length() > 0) {
                        return url;
                    }
                    continue;
                }
                String id = pickBestId(list, platform, title, artist, kugouPriority);
                if (id != null && id.length() > 0) {
                    String url = nativeResolveUrl(platform, id);
                    if (url != null && url.length() > 0) {
                        return url;
                    }
                }
            } catch (Exception e) {
                Log.d(TAG, "备用平台搜索失败 platform=" + platform + " error=" + e);
            }
        }
        return null;
    }

    private static void addPlatform(List<String> platforms, String platform) {
        if (platform == null || platform.length() == 0 || platforms.contains(platform)) {
            return;
        }
        platforms.add(platform);
    }

    /**
     * 从搜索结果里挑最像这一首的条目并取出对应平台的标识：
     * tx 取 {@code songmid}，kg 取 {@code hash}；一个能用的标识都没有时返回 null。
     */
    private String pickBestId(JSONArray list, String platform, String title, String artist,
            boolean strictArtist) {
        if (list == null) {
            return null;
        }
        String targetArtist = normalizeMatch(artist);
        String bestId = null;
        int bestScore = -1;
        boolean bestArtistMatched = false;
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) {
                continue;
            }
            String id = "kg".equals(platform)
                    ? LxSong.stripPrefix(item.optString("hash", ""))
                    : LxSong.stripPrefix(item.optString("songmid", ""));
            if (id.length() == 0) {
                id = LxSong.stripPrefix(item.optString("id", ""));
            }
            if (id.length() == 0) {
                continue;
            }
            String itemArtist = normalizeMatch(item.optString("singer", ""));
            String itemTitle = item.optString("name", "");
            if (strictArtist) {
                // 周杰伦 / 王力宏：只接受标题完全一致、且不是 DJ / Live / 翻唱的原曲。
                if (!normalizeMatch(title).equals(normalizeMatch(itemTitle))) {
                    continue;
                }
                if (LxSong.isSuspiciousVersion(itemTitle,
                        item.optString("albumName", ""))) {
                    continue;
                }
            }
            boolean artistMatched = targetArtist.length() > 0 && itemArtist.length() > 0
                    && (strictArtist
                            ? artistMatchesStrictly(item.optString("singer", ""), targetArtist)
                            : (itemArtist.indexOf(targetArtist) >= 0
                                    || targetArtist.indexOf(itemArtist) >= 0));
            int score = matchScore(title, artist,
                    item.optString("name", ""), item.optString("singer", ""));
            if (score > bestScore
                    || (score == bestScore && artistMatched && !bestArtistMatched)) {
                bestScore = score;
                bestId = id;
                bestArtistMatched = artistMatched;
            }
        }
        // 有歌手信息时必须命中歌手：网易云搜索前排常是同名翻唱，
        // 宁可不用这个平台，也不能把别人的版本当成王力宏原唱播放。
        if (targetArtist.length() > 0) {
            if (bestScore < 4 || !bestArtistMatched) {
                return null;
            }
        } else if (bestScore < 2) {
            return null;
        }
        return bestId;
    }

    /**
     * 酷狗原生兜底候选：只保留标题完全一致、歌手严格匹配的原曲，
     * 不再用 Live / DJ / 翻唱等同名版本顶替。
     */
    private static List<String> pickKugouCandidateIds(JSONArray list, String title,
            String artist, int max) {
        List<String> result = new ArrayList<String>();
        if (list == null) {
            return result;
        }
        String targetTitle = normalizeMatch(title);
        String targetArtist = normalizeMatch(artist);
        for (int i = 0; i < list.length() && result.size() < max; i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) {
                continue;
            }
            String id = LxSong.stripPrefix(item.optString("hash", ""));
            if (id.length() == 0 || result.contains(id)) {
                continue;
            }
            if (!targetTitle.equals(normalizeMatch(item.optString("name", "")))) {
                continue;
            }
            if (LxSong.isSuspiciousVersion(item.optString("name", ""),
                    item.optString("albumName", ""))) {
                continue;
            }
            if (targetArtist.length() > 0
                    && !artistMatchesStrictly(item.optString("singer", ""), targetArtist)) {
                continue;
            }
            result.add(id);
        }
        return result;
    }

    /** 逐个尝试酷狗 hash 的直接播放接口；付费/下架版本会快速返回空。 */
    private String resolveKugouCandidates(List<String> ids) {
        if (ids == null) {
            return null;
        }
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            String url = nativeResolveKugouDirect(id);
            if (url != null && url.length() > 0) {
                return url;
            }
        }
        return null;
    }

    /** 粗略匹配得分：歌名完全一致最优先，歌名包含其次，歌手一致再加分。 */
    private static int matchScore(String title, String artist,
            String itemTitle, String itemArtist) {
        String t = normalizeMatch(title);
        String a = normalizeMatch(artist);
        String it = normalizeMatch(itemTitle);
        String ia = normalizeMatch(itemArtist);
        int score = 0;
        if (t.length() > 0 && it.length() > 0) {
            if (t.equals(it)) {
                score += 4;
            } else if (it.indexOf(t) >= 0 || t.indexOf(it) >= 0) {
                score += 2;
            }
        }
        if (a.length() > 0 && ia.length() > 0
                && (ia.indexOf(a) >= 0 || a.indexOf(ia) >= 0)) {
            score += 2;
        }
        return score;
    }

    /** 匹配用归一：小写，去掉括号、空格与常见标点。 */
    private static String normalizeMatch(String text) {
        String value = text == null ? "" : text;
        StringBuilder builder = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '(' || c == ')' || c == '（' || c == '）'
                    || c == '[' || c == ']' || c == '【' || c == '】') {
                continue;
            }
            if (c == ' ' || c == '-' || c == '_' || c == '·' || c == ',' || c == '.') {
                continue;
            }
            builder.append(Character.toLowerCase(c));
        }
        return builder.toString();
    }

    /**
     * 用第三方公开接口把「平台 + 标识」换成直链：先 GD Studio，拿不到再 Meting。
     *
     * <p>全部请求与解析都包在 try-catch 里：任何一步失败都只返回 null，由调用方
     * 决定是否继续兜底，绝不会让异常冒泡到 UI 线程。</p>
     *
     * @param platform 平台代号（wy / tx / kg / kw / mg）
     * @param id       对应平台的歌曲标识
     * @return 可播放的 http(s) 直链；全部接口失败返回 null
     */
    private String nativeResolveUrl(String platform, String id) {
        return nativeResolveUrl(platform, id, "320k");
    }

    /** 同平台解析，可指定 320k / 128k；试听兜底会降级到 128k 再试。 */
    private String nativeResolveUrl(String platform, String id, String quality) {
        // 周杰伦 / 王力宏：任何入口都不允许再解析网易云音频
        if ("wy".equals(platform) && prefersKugouTitleSearch(pendingResolveTrack)) {
            return null;
        }
        // 星海后端对华语曲目的直链覆盖最好，优先尝试；失败再走 GD Studio / Meting。
        String xh = nativeResolveXhBackend(platform, id, quality);
        if (xh != null && xh.length() > 0) {
            return xh;
        }
        // 星海不可用时，酷狗免费曲目还能从移动端接口拿 128k 直链。
        if ("kg".equals(platform)) {
            String kg = nativeResolveKugouDirect(id);
            if (kg != null && kg.length() > 0) {
                return kg;
            }
        }
        String gd = nativeResolveGdStudio(platform, id, quality);
        if (gd != null && gd.length() > 0) {
            return gd;
        }
        String meting = nativeResolveMeting(platform, id, quality);
        if (meting != null && meting.length() > 0) {
            return meting;
        }
        // 网易云外链（无需鉴权）：前三个接口都失败时仍可能拿到 128k 直链。
        // 返回 URL 而不要在这里请求，交给 MediaPlayer 自己跟随重定向。
        if ("wy".equals(platform)) {
            try {
                return "https://music.163.com/song/media/outer/url?id="
                        + URLEncoder.encode(id, "UTF-8") + ".mp3";
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /** 酷狗移动端 playInfo：免费歌曲返回 url / backup_url，付费歌曲 url 为空。 */
    private String nativeResolveKugouDirect(String hash) {
        try {
            String url = "https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash="
                    + URLEncoder.encode(hash, "UTF-8");
            String body = nativeHttpGet(url);
            if (body == null || body.length() == 0) {
                return null;
            }
            JSONObject root = new JSONObject(body);
            String direct = root.optString("url", "").trim();
            if (direct.startsWith("http")) {
                return direct;
            }
            JSONArray backups = root.optJSONArray("backup_url");
            if (backups != null) {
                for (int i = 0; i < backups.length(); i++) {
                    String backup = backups.optString(i, "").trim();
                    if (backup.startsWith("http")) {
                        return backup;
                    }
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "酷狗直接播放接口失败 hash=" + hash + " error=" + e);
        }
        return null;
    }

    /** GD Studio 公开接口：{@code ?types=url&source=...&id=...&br=320} 直接返回 {@code {"url":"http://..."}}。 */
    private String nativeResolveGdStudio(String platform, String id, String quality) {
        try {
            String br = quality != null && quality.indexOf("128") >= 0 ? "128" : "320";
            String url = "https://music-api.gdstudio.xyz/api.php?types=url&source="
                    + nativeSource(platform)
                    + "&id=" + URLEncoder.encode(id, "UTF-8") + "&br=" + br;
            String text = nativeHttpGet(url);
            if (text == null || text.length() == 0) {
                return null;
            }
            JSONObject root = new JSONObject(text);
            String direct = root.optString("url", "");
            if (direct != null && direct.startsWith("http")) {
                return direct;
            }
            // 个别返回结构把 url 包在 data 里，一并兼容
            JSONObject data = root.optJSONObject("data");
            if (data != null) {
                direct = data.optString("url", "");
                if (direct != null && direct.startsWith("http")) {
                    return direct;
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "GD Studio 解析失败 platform=" + platform + " error=" + e);
        }
        return null;
    }

    /**
     * Meting 兜底接口：返回 {@code {"url":"..."}}（低音质时也可能直接返回纯文本直链）。
     *
     * <p>Meting 的 {@code server} 参数是必需的（缺了会 400），这里按平台映射
     * netease / tencent / kugou / kuwo / migu，否则兜底接口永远拿不到结果。</p>
     */
    private String nativeResolveMeting(String platform, String id, String quality) {
        try {
            String br = quality != null && quality.indexOf("128") >= 0 ? "128" : "320";
            String url = "https://api.injahow.cn/meting/?type=url&server="
                    + nativeSource(platform)
                    + "&id=" + URLEncoder.encode(id, "UTF-8") + "&r=" + br;
            String text = nativeHttpGet(url);
            if (text == null || text.length() == 0) {
                return null;
            }
            String trimmed = text.trim();
            if (trimmed.startsWith("http")) {
                return trimmed;
            }
            JSONObject root = new JSONObject(text);
            String direct = root.optString("url", "");
            if (direct != null && direct.startsWith("http")) {
                return direct;
            }
        } catch (Exception e) {
            Log.d(TAG, "Meting 解析失败 platform=" + platform + " error=" + e);
        }
        return null;
    }

    /**
     * 平台代号 → 星海后端使用的 source 名称（tx 在星海后端里叫 qq）。
     */
    private static String xhSource(String platform) {
        if ("tx".equals(platform)) {
            return "qq";
        }
        if ("wy".equals(platform)) {
            return "netease";
        }
        if ("mg".equals(platform)) {
            return "migu";
        }
        return platform;
    }

    /**
     * 星海后端：酷狗 / 网易云 / QQ / 酷我 / 咪咕通用的公开直链接口。
     *
     * <p>参数与内置音源脚本里的 {@code resolveXhBackend} 一致；酷狗需要同时带
     * {@code mainHash}。该接口对王力宏等版权较严格的曲目比 GD Studio / Meting 稳定。</p>
     */
    private String nativeResolveXhBackend(String platform, String id, String quality) {
        String[] bases = {
                "https://yy.zddyr.top/lx/api/",
                "https://zrcdy.dpdns.org/lx/api/"
        };
        for (int i = 0; i < bases.length; i++) {
            try {
                String url = bases[i] + "?source=" + xhSource(platform)
                        + "&quality=" + URLEncoder.encode(quality == null ? "320k" : quality, "UTF-8")
                        + "&songmid=" + URLEncoder.encode(id, "UTF-8")
                        + ("kg".equals(platform)
                                ? "&mainHash=" + URLEncoder.encode(id, "UTF-8") : "");
                String text = nativeHttpGet(url);
                if (text == null || text.length() == 0) {
                    continue;
                }
                String direct = new JSONObject(text).optString("url", "");
                if (direct != null && direct.startsWith("http")) {
                    return direct;
                }
            } catch (Exception e) {
                Log.d(TAG, "星海后端解析失败 platform=" + platform + " error=" + e);
            }
        }
        return null;
    }

    /** 平台代号 → GD Studio / Meting 使用的 source 名称。 */
    private static String nativeSource(String platform) {
        if ("tx".equals(platform)) {
            return "tencent";
        }
        if ("kg".equals(platform)) {
            return "kugou";
        }
        if ("wy".equals(platform)) {
            return "netease";
        }
        if ("kw".equals(platform)) {
            return "kuwo";
        }
        if ("mg".equals(platform)) {
            return "migu";
        }
        return platform;
    }

    /** 简单的 GET 请求：带超时与 UA，任何失败都返回空串（绝不抛异常）。 */
    private static String nativeHttpGet(String url) {
        HttpURLConnection connection = null;
        InputStream stream = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(12000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                            + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
            connection.setRequestProperty("Accept", "application/json, text/plain, */*");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                return "";
            }
            stream = connection.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            while (true) {
                int read = stream.read(chunk);
                if (read <= 0) {
                    break;
                }
                buffer.write(chunk, 0, read);
            }
            return new String(buffer.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return "";
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (Exception ignored) {
                }
            }
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** 原生兜底解析成功：先校验直链，通过后再回主线程播放。 */
    private void postNativeResolved(final Track track, final int index,
            final boolean autoAdvance, final String url) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                // 用户若已手动切到别的歌，pending 会被 playAtIndex 清空：迟到的结果作废
                if (pendingResolveTrack != track || pendingResolveIndex != index) {
                    return;
                }
                validateResolvedUrl(track, index, autoAdvance, url);
            }
        });
    }

    /**
     * 原生兜底也全部失败：提示原因；自动续播时继续往下一首。
     *
     * <p>与 onResolved 的失败分支用同一套文案（lx_playlist_resolve_failed），
     * 只是原因换成第三方接口的失败说明。</p>
     */
    private void handleFinalResolveFailure(final Track track, final int index,
            final boolean autoAdvance, final String reason) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (pendingResolveTrack != track || pendingResolveIndex != index) {
                    return;
                }
                clearCrossfadePreload();
                pendingResolveTrack = null;
                pendingResolveIndex = -1;
                pendingAutoAdvance = false;
                stopLoadingAnimation();
                showTransientStatus(getString(R.string.lx_playlist_resolve_failed,
                        reason == null ? getString(R.string.lx_fallback_failed) : reason));
                if (autoAdvance) {
                    advanceAfterFailure(index);
                }
            }
        });
    }

    /** 解析用的音源回调：只有「就绪」与「取到地址」两件事需要处理。 */
    private final class ResolveListener implements LxEngine.Listener {
        @Override
        public void onEngineReady(boolean success, String message) {
            if (!success) {
                if (pendingResolveTrack == null && pendingResolveInfo == null) {
                    return;
                }
                stopLoadingAnimation();
                int index = pendingResolveIndex;
                boolean auto = pendingAutoAdvance;
                clearCrossfadePreload();
                pendingResolveTrack = null;
                pendingResolveIndex = -1;
                pendingAutoAdvance = false;
                showTransientStatus(getString(R.string.lx_playlist_resolve_failed, message));
                if (auto) {
                    advanceAfterFailure(index);
                }
                return;
            }
            Track track = pendingResolveTrack;
            if (track != null) {
                org.json.JSONObject info = pendingResolveInfo;
                if (info == null && prefersKugouTitleSearch(track)) {
                    // 还在等酷狗搜索结果：不要先用歌单原平台（可能是网易云）解析
                    return;
                }
                if (info == null) {
                    info = LxPlaylist.infoFor(MainActivity.this, track);
                }
                requestResolve(info, pendingResolveQuality);
            }
        }

        @Override
        public void onSearchResult(String json) {
        }

        @Override
        public void onResolveResult(String url, String error) {
            onResolved(url, error);
        }

        @Override
        public void onPicResult(String url, String error) {
        }

        @Override
        public void onLyricResult(String text, String error) {
        }
    }
    /** 简洁界面：双击歌词浮出 / 收起浮出的进度条。 */
    private void toggleSimpleProgress() {
        if (!simpleMode) {
            return;
        }
        setSimpleProgressVisible(!simpleProgressVisible);
    }

    /** 显示或收起浮出的进度条：显示时同步当前进度，并在停手一段时间后自动收起。 */
    private void setSimpleProgressVisible(boolean visible) {
        mainHandler.removeCallbacks(simpleProgressHideTask);
        if (simpleProgressPanel == null) {
            return;
        }
        boolean show = visible && simpleMode && player != null && player.hasTrack();
        simpleProgressVisible = show;
        simpleProgressPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            updateProgress(player.getPositionMs(), player.getDurationMs());
            mainHandler.postDelayed(simpleProgressHideTask, SIMPLE_PROGRESS_TIMEOUT_MS);
        }
    }

    /** 收起浮出的进度条（退出简洁界面、重建界面时调用，不重新排定定时器）。 */
    private void hideSimpleProgress() {
        mainHandler.removeCallbacks(simpleProgressHideTask);
        simpleProgressVisible = false;
        if (simpleProgressPanel != null) {
            simpleProgressPanel.setVisibility(View.GONE);
        }
    }

    /** 拖动浮出的进度条期间不自动收起，停手后重新计时。 */
    private void keepSimpleProgressAlive() {
        mainHandler.removeCallbacks(simpleProgressHideTask);
        if (simpleProgressVisible) {
            mainHandler.postDelayed(simpleProgressHideTask, SIMPLE_PROGRESS_TIMEOUT_MS);
        }
    }

    /** dp → px（手势阈值换算用）。 */
    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private final class SimpleProgressHideTask implements Runnable {
        @Override
        public void run() {
            hideSimpleProgress();
        }
    }

    private void togglePlayback() {
        if (tracks.isEmpty()) {
            return;
        }
        if (player.hasTrack()) {
            player.toggle();
        } else {
            playSelected();
        }
    }

    private void playSelected() {
        int index = coverFlow.getSelectedIndex();
        if (index < 0) {
            index = 0;
        }
        playAtIndex(index);
    }

    // ------------------------------------------------------------------ 全屏歌词/控制浮层

    /**
     * 弹出全屏歌词/控制浮层：长按顶部歌名或歌手名时调用（所有界面模式通用）。
     * 无正在播放的曲目、界面正在销毁、或浮层已显示时不重复弹出。
     */
    private void showFullPlayer(View sourceView) {
        if (player == null || !player.hasTrack() || isFinishing() || isDestroyed()) {
            return;
        }
        // 防止设置页刚切换风格后 MainActivity 字段尚未刷新。
        designStyle = PlayerPreferences.getDesignStyle(this);
        View container = findViewById(android.R.id.content);
        if (!(container instanceof ViewGroup)) {
            return;
        }
        if (fullPlayerPanel != null) {
            return;
        }
        ViewGroup group = (ViewGroup) container;
        View panel = LayoutInflater.from(this).inflate(R.layout.view_full_player, group, false);
        // 面板本体不再直接画纯黑底：单独加一层 backdrop，让背景能独立淡入淡出，
        // 内容层则从长按位置缩放展开。
        panel.setBackgroundColor(Color.TRANSPARENT);
        View backdrop = new View(this);
        backdrop.setBackgroundColor(0xF2000000);
        ((ViewGroup) panel).addView(backdrop, 0, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        group.addView(panel, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        panel.setElevation(dp(24));
        panel.setTranslationZ(dp(24));

        fullPlayerPanel = panel;
        fullBackdrop = backdrop;
        fullBody = panel.findViewById(R.id.full_body);
        applyFullBodyDesignStyle();
        fullTitle = (TextView) panel.findViewById(R.id.full_title);
        fullSubtitle = (TextView) panel.findViewById(R.id.full_subtitle);
        fullCoverView = (ImageView) panel.findViewById(R.id.full_album_cover);
        fullCoverView.setClipToOutline(true);
        fullLyricsView = (LyricsView) panel.findViewById(R.id.full_lyrics_view);
        fullLyricsView.setBackgroundColor(Color.TRANSPARENT);
        fullBackgroundView = (ImageView) panel.findViewById(R.id.full_background);
        fullProgressBar = (SeekBar) panel.findViewById(R.id.full_progress_bar);
        fullTimePos = (TextView) panel.findViewById(R.id.full_time_pos);
        fullTimeDur = (TextView) panel.findViewById(R.id.full_time_dur);
        fullPlayButton = (ImageButton) panel.findViewById(R.id.full_btn_play);

        fullProgressBar.setOnSeekBarChangeListener(this);
        // 进度条模式：细线样式去掉手柄并换成细轨道
        styleSeekBar(fullProgressBar);
        fullPlayButton.setOnClickListener(this);
        // 全屏歌词浮层里的播放键也支持长按看评论（本地歌曲同样适用）
        fullPlayButton.setOnLongClickListener(this);
        panel.findViewById(R.id.full_btn_prev).setOnClickListener(this);
        panel.findViewById(R.id.full_btn_next).setOnClickListener(this);

        // 全屏歌词：上下拖动浏览；点击某句跳到该句时间戳。
        fullLyricsView.setInteractive(true);
        fullLyricsView.setOnLyricSeekListener(new LyricsView.OnLyricSeekListener() {
            @Override
            public void onSeekTo(long positionMs) {
                if (player == null || !player.hasTrack()) {
                    return;
                }
                int target = positionMs > Integer.MAX_VALUE
                        ? Integer.MAX_VALUE : (int) positionMs;
                player.seekTo(target);
                updateProgress(target, player.getDurationMs());
                if (fullLyricsView != null) {
                    fullLyricsView.setPlayback(target, player.getDurationMs(), player.isPlaying());
                }
            }
        });

        // 全屏歌词使用单独的字号百分比与更克制的边缘模糊
        fullLyricsView.setFullScreenScalePercent(lyricsFullScreenScalePercent);
        fullLyricsView.setFullScreenMode(true);
        // 歌词设置与主界面一致：文字大小 / 延迟校准 / 单行显示原文或译文
        fullLyricsView.setTextSizeSp(lyricsTextSizeSp);
        fullLyricsView.setTextWeight(lyricsTextWeight);
        fullLyricsView.setFullScreenWeightPercent(lyricsFullScreenWeightPercent);
        fullLyricsView.setDelayMs(lyricsDelayMs);
        fullLyricsView.setSingleRowTranslation(
                singleRowTextMode == PlayerPreferences.LYRICS_ROW_TRANSLATION);
        fullLyricsView.setBlurEffectEnabled(lyricsBlurEffect);
        fullLyricsView.setFadeEffectEnabled(lyricsFadeEffect);
        fullLyricsView.setAdvancedEffectEnabled(lyricsAdvancedEffect);
        fullLyricsView.setKaraokeMimic(karaokeMimicAllowed());
        fullLyricsView.setBlurStrength(lyricsBlurStrength / 100f);
        fullLyricsView.setBlurMode(lyricsBlurMode);
        fullLyricsView.setLeftAligned(lyricsAlignment == PlayerPreferences.LYRICS_ALIGN_LEFT);
        fullLyricsView.setWordAnimationCursor(
                lyricsWordAnimation == PlayerPreferences.LYRICS_WORD_ANIMATION_CURSOR);

        // 边缘到边缘：顶部避开状态栏、底部避开导航栏（左/右内边距由 XML 指定）
        if (fullBody != null) {
            fullBody.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View view, WindowInsets insets) {
                    int top = insets.getSystemWindowInsetTop();
                    int bottom = insets.getSystemWindowInsetBottom();
                    view.setPadding(view.getPaddingLeft(), top + 12,
                            view.getPaddingRight(), bottom + 12);
                    return insets;
                }
            });
            fullBody.requestApplyInsets();
        }

        float[] pivot = sourceCenterInContent(sourceView);
        View scrim = panel.findViewById(R.id.full_background_scrim);
        if (fullBody != null) {
            fullBody.setPivotX(pivot[0]);
            fullBody.setPivotY(pivot[1]);
            fullBody.setScaleX(FULL_PLAYER_INITIAL_SCALE);
            fullBody.setScaleY(FULL_PLAYER_INITIAL_SCALE);
            fullBody.setTranslationY(dp(18));
            fullBody.setAlpha(0f);
        }
        // 底层负责圆形揭示；内容层再分层进入。
        backdrop.setAlpha(1f);
        if (fullBackgroundView != null) {
            fullBackgroundView.setAlpha(0f);
        }
        if (scrim != null) {
            scrim.setAlpha(0f);
        }
        if (fullCoverView != null) {
            fullCoverView.setScaleX(0.78f);
            fullCoverView.setScaleY(0.78f);
            fullCoverView.setAlpha(0f);
        }
        if (fullTitle != null) {
            fullTitle.setAlpha(0f);
            fullTitle.setTranslationY(dp(10));
        }
        if (fullSubtitle != null) {
            fullSubtitle.setAlpha(0f);
            fullSubtitle.setTranslationY(dp(10));
        }
        if (fullLyricsView != null) fullLyricsView.setAlpha(0f);
        if (fullProgressBar != null) fullProgressBar.setAlpha(0f);
        if (fullTimePos != null) fullTimePos.setAlpha(0f);
        if (fullTimeDur != null) fullTimeDur.setAlpha(0f);
        if (fullPlayButton != null) fullPlayButton.setAlpha(0f);
        final View fullPrev = panel.findViewById(R.id.full_btn_prev);
        final View fullNext = panel.findViewById(R.id.full_btn_next);
        if (fullPrev != null) fullPrev.setAlpha(0f);
        if (fullNext != null) fullNext.setAlpha(0f);

        refreshFullPlayerTrack();

        final View animationPanel = panel;
        final View animationBackdrop = backdrop;
        final View animationBackground = fullBackgroundView;
        final View animationScrim = scrim;
        final View animationBody = fullBody;
        animationPanel.post(new Runnable() {
            @Override
            public void run() {
                int width = animationPanel.getWidth();
                int height = animationPanel.getHeight();
                float maxRadius = (float) Math.hypot(
                        Math.max(pivot[0], width - pivot[0]),
                        Math.max(pivot[1], height - pivot[1]));
                if (width > 0 && height > 0 && maxRadius > 0f) {
                    android.animation.Animator reveal = ViewAnimationUtils.createCircularReveal(
                            animationPanel, Math.round(pivot[0]), Math.round(pivot[1]),
                            0f, maxRadius);
                    reveal.setDuration(FULL_PLAYER_EXPAND_MS);
                    reveal.setInterpolator(new DecelerateInterpolator(1.2f));
                    reveal.start();
                } else {
                    animationPanel.setAlpha(0f);
                    animationPanel.animate().alpha(1f)
                            .setDuration(FULL_PLAYER_EXPAND_MS).start();
                }
                if (animationBody != null) {
                    animationBody.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .translationY(0f)
                            .alpha(1f)
                            .setDuration(FULL_PLAYER_EXPAND_MS)
                            .setInterpolator(new DecelerateInterpolator(1.35f))
                            .start();
                }
                if (animationBackground != null) {
                    animationBackground.animate().alpha(1f)
                            .setDuration(460L)
                            .setInterpolator(new DecelerateInterpolator(1.2f)).start();
                }
                if (animationScrim != null) {
                    animationScrim.animate().alpha(1f)
                            .setDuration(420L)
                            .setInterpolator(new DecelerateInterpolator(1.2f)).start();
                }
                animateFullPlayerChild(fullCoverView, 40L, 1f, 0f);
                if (fullCoverView != null) {
                    fullCoverView.animate().scaleX(1f).scaleY(1f)
                            .setStartDelay(40L)
                            .setDuration(420L)
                            .setInterpolator(new DecelerateInterpolator(1.2f))
                            .start();
                }
                animateFullPlayerChild(fullTitle, 70L, 1f, 0f);
                animateFullPlayerChild(fullSubtitle, 100L, 1f, 0f);
                animateFullPlayerChild(fullLyricsView, 140L, 1f, 0f);
                animateFullPlayerChild(fullProgressBar, 180L, 1f, 0f);
                animateFullPlayerChild(fullTimePos, 200L, 1f, 0f);
                animateFullPlayerChild(fullTimeDur, 200L, 1f, 0f);
                animateFullPlayerChild(fullPlayButton, 220L, 1f, 0f);
                animateFullPlayerChild(fullPrev, 240L, 1f, 0f);
                animateFullPlayerChild(fullNext, 240L, 1f, 0f);
            }
        });
    }

    private void animateFullPlayerChild(View view, long delayMs, float alpha, float translationY) {
        if (view == null) return;
        view.animate()
                .alpha(alpha)
                .translationY(translationY)
                .setStartDelay(delayMs)
                .setDuration(360L)
                .setInterpolator(new DecelerateInterpolator(1.2f))
                .start();
    }

    /**
     * 收起全屏浮层（返回键 / 界面重建时调用）：从视图树移除并清空全部引用，
     * 避免后续回调继续写已废弃的视图。
     */
    private void hideFullPlayer() {
        hideFullPlayer(true);
    }

    /**
     * 收起全屏浮层。
     *
     * @param animate true = 从当前点击位置反向缩小并淡出，动画结束后再移除；
     *                false = 立即移除（界面重建 / 销毁时用，避免动画操作废弃视图树）
     */
    private void hideFullPlayer(boolean animate) {
        if (fullPlayerPanel == null) {
            return;
        }
        View panel = fullPlayerPanel;
        View content = fullBody;
        View background = fullBackgroundView;
        View scrim = panel.findViewById(R.id.full_background_scrim);
        View backdrop = fullBackdrop;
        Bitmap oldBlurred = blurredBackground;
        fullPlayerPanel = null;
        fullBackdrop = null;
        fullBody = null;
        fullTitle = null;
        fullSubtitle = null;
        fullCoverView = null;
        if (fullLyricsView != null) {
            fullLyricsView.setInteractive(false);
            fullLyricsView.setOnLyricSeekListener(null);
        }
        fullLyricsView = null;
        fullBackgroundView = null;
        fullProgressBar = null;
        fullTimePos = null;
        fullTimeDur = null;
        fullPlayButton = null;
        blurredBackground = null;
        fullBackgroundMode = -1;
        lastBlurredTrackId = -1L;

        if (!animate || content == null) {
            new PopupRemoveTask(panel, oldBlurred).run();
            return;
        }
        content.animate()
                .scaleX(FULL_PLAYER_INITIAL_SCALE)
                .scaleY(FULL_PLAYER_INITIAL_SCALE)
                .translationY(dp(14))
                .alpha(0f)
                .setDuration(FULL_PLAYER_COLLAPSE_MS)
                .setInterpolator(new DecelerateInterpolator(1.2f))
                .withEndAction(new PopupRemoveTask(panel, oldBlurred))
                .start();
        if (background != null) {
            background.animate().alpha(0f).setDuration(FULL_PLAYER_COLLAPSE_MS)
                    .setInterpolator(new DecelerateInterpolator(1.2f)).start();
        }
        if (scrim != null) {
            scrim.animate().alpha(0f).setDuration(FULL_PLAYER_COLLAPSE_MS)
                    .setInterpolator(new DecelerateInterpolator(1.2f)).start();
        }
        if (backdrop != null) {
            backdrop.animate().alpha(0f).setDuration(FULL_PLAYER_COLLAPSE_MS)
                    .setInterpolator(new DecelerateInterpolator(1.2f)).start();
        }
    }

    /**
     * 把被长按的 View 中心换算到 {@code android.R.id.content} 坐标系。
     * 弹窗 / 浮层都直接加在这个内容区里，因此它的坐标可以直接作为 pivot。
     */
    private float[] sourceCenterInContent(View sourceView) {
        View container = findViewById(android.R.id.content);
        float[] result = new float[2];
        if (container == null) {
            return result;
        }
        if (sourceView != null && sourceView.isAttachedToWindow()
                && sourceView.getWidth() > 0 && sourceView.getHeight() > 0) {
            int[] source = new int[2];
            int[] base = new int[2];
            sourceView.getLocationOnScreen(source);
            container.getLocationOnScreen(base);
            result[0] = source[0] - base[0] + sourceView.getWidth() / 2f;
            result[1] = source[1] - base[1] + sourceView.getHeight() / 2f;
        } else {
            result[0] = container.getWidth() / 2f;
            result[1] = container.getHeight() / 2f;
        }
        return result;
    }

    /** 动画结束后移除浮层；全屏歌词的模糊背景位图一并回收。 */
    private final class PopupRemoveTask implements Runnable {
        private final View panel;
        private final Bitmap bitmap;

        PopupRemoveTask(View panel, Bitmap bitmap) {
            this.panel = panel;
            this.bitmap = bitmap;
        }

        @Override
        public void run() {
            if (panel.getParent() instanceof ViewGroup) {
                ((ViewGroup) panel.getParent()).removeView(panel);
            }
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
        }
    }

    /**
     * 返回键：全屏浮层显示时优先关闭浮层（不退出应用）；否则走系统默认行为
     * （退出界面 / 回到桌面）。
     */
    @Override
    public void onBackPressed() {
        if (commentsPanel != null) {
            hideCommentsDialog();
            return;
        }
        if (commentsLoadingPanel != null) {
            hideCommentsLoading();
            return;
        }
        if (fullPlayerPanel != null) {
            hideFullPlayer();
            return;
        }
        super.onBackPressed();
    }

    /** 全屏浮层：按设置生成普通模糊 / 高斯模糊 / 纯色背景。 */
    private void updateFullPlayerBackground(Track track) {
        if (fullPlayerPanel == null || fullBackgroundView == null || track == null) {
            return;
        }
        int mode = PlayerPreferences.getFullLyricsBackground(this);
        int color = PlayerPreferences.getFullLyricsBackgroundColor(this);
        View scrim = fullPlayerPanel.findViewById(R.id.full_background_scrim);
        if (mode == PlayerPreferences.FULL_LYRICS_BG_SOLID) {
            fullBackgroundView.setImageDrawable(null);
            if (blurredBackground != null && !blurredBackground.isRecycled()) {
                blurredBackground.recycle();
            }
            blurredBackground = null;
            lastBlurredTrackId = -1L;
            fullBackgroundView.setBackgroundColor(color);
            if (scrim != null) {
                scrim.setVisibility(View.GONE);
            }
            fullBackgroundMode = mode;
            fullBackgroundColor = color;
            return;
        }
        fullBackgroundView.setBackgroundColor(Color.TRANSPARENT);
        if (scrim != null) {
            boolean wasHidden = scrim.getVisibility() != View.VISIBLE;
            scrim.setVisibility(View.VISIBLE);
            if (wasHidden) {
                scrim.setAlpha(1f);
            }
        }
        if (track.id == lastBlurredTrackId
                && mode == fullBackgroundMode && color == fullBackgroundColor) {
            return;
        }
        Bitmap cover = coverFlow == null ? null : coverFlow.getCoverBitmap(track);
        if (cover == null || cover.isRecycled()) {
            return;
        }
        Bitmap blurred = buildBlurredBackground(cover,
                mode == PlayerPreferences.FULL_LYRICS_BG_BLUR_GAUSSIAN);
        if (blurred == null) {
            return;
        }
        Bitmap oldBlurred = blurredBackground;
        blurredBackground = blurred;
        fullBackgroundView.setImageBitmap(blurred);
        if (fullBody instanceof LiquidGlassView) {
            ((LiquidGlassView) fullBody).setBackdrop(blurred);
        }
        if (oldBlurred != null && !oldBlurred.isRecycled()) {
            oldBlurred.recycle();
        }
        lastBlurredTrackId = track.id;
        fullBackgroundMode = mode;
        fullBackgroundColor = color;
    }

    /**
     * 把封面生成满屏背景：先按屏幕比例中心裁剪，再缩到 1/24；
     * 普通模糊直接放大，高斯模糊在缩略图上做多遍箱式模糊后再放大。
     * 调用方负责回收返回的位图。
     */
    private Bitmap buildBlurredBackground(Bitmap cover, boolean gaussian) {
        if (cover == null || cover.isRecycled()) {
            return null;
        }
        try {
            DisplayMetrics metrics = getResources().getDisplayMetrics();
            int screenW = metrics.widthPixels;
            int screenH = metrics.heightPixels;
            if (screenW <= 0 || screenH <= 0) {
                return null;
            }
            int cw = cover.getWidth();
            int ch = cover.getHeight();
            if (cw <= 0 || ch <= 0) {
                return null;
            }
            float targetRatio = (float) screenW / (float) screenH;
            float coverRatio = (float) cw / (float) ch;
            Bitmap cropped;
            if (coverRatio > targetRatio) {
                // 封面更宽：裁掉左右两侧，保留中间
                int newW = Math.round(ch * targetRatio);
                if (newW <= 0 || newW > cw) return null;
                cropped = Bitmap.createBitmap(cover, (cw - newW) / 2, 0, newW, ch);
            } else {
                // 封面更高：裁掉上下两侧，保留中间
                int newH = Math.round(cw / targetRatio);
                if (newH <= 0 || newH > ch) return null;
                cropped = Bitmap.createBitmap(cover, 0, (ch - newH) / 2, cw, newH);
            }
            int smallW = Math.max(1, screenW / 24);
            int smallH = Math.max(1, screenH / 24);
            Bitmap small = Bitmap.createScaledBitmap(cropped, smallW, smallH, true);
            if (small != cropped) {
                cropped.recycle();
            }
            if (gaussian) {
                Bitmap mutable = small.copy(Bitmap.Config.ARGB_8888, true);
                if (mutable != null) {
                    if (mutable != small) {
                        small.recycle();
                    }
                    small = mutable;
                }
                CoverBackBackground.boxBlur(small, 6, 3);
            }
            Bitmap blurred = Bitmap.createScaledBitmap(small, screenW, screenH, true);
            if (blurred != small) {
                small.recycle();
            }
            return blurred;
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    /** 全屏浮层：按当前播放曲目刷新歌名 / 歌手 / 封面，并同步歌词、进度与播放状态。 */
    private void refreshFullPlayerTrack() {
        if (fullPlayerPanel == null) {
            return;
        }
        Track track = player.getCurrentTrack();
        if (track == null) {
            return;
        }
        fullTitle.setText(track.title == null || track.title.length() == 0
                ? getString(R.string.app_name) : track.title);
        fullSubtitle.setText(buildSubtitle(track));
        // 背景：当前歌曲封面的高斯模糊（自适应比例填满全屏）；同一首歌不重复重建
        updateFullPlayerBackground(track);
        // 封面：与封面流完全一致（真实封面或渐变占位图）；还没加载出来时
        // 保留 XML 里的深色圆角底板，不设置任何图片
        Bitmap cover = coverFlow == null ? null : coverFlow.getCoverBitmap(track);
        if (cover != null && !cover.isRecycled()) {
            fullCoverView.setImageBitmap(cover);
        } else {
            fullCoverView.setImageDrawable(null);
        }
        fullLyricsView.setPlaceholder(currentPlaceholder == null
                ? getString(R.string.lyrics_empty) : currentPlaceholder);
        fullLyricsView.setLyrics(currentLyrics);
        boolean playing = player.isPlaying();
        fullLyricsView.setPlaying(playing);
        fullLyricsView.setPlayback(player.getPositionMs(), player.getDurationMs(), playing);
        syncFullPlayerProgress(player.getPositionMs(), player.getDurationMs());
        syncFullPlayerPlayButton(playing);
    }

    /** 全屏浮层：同步进度条与时间文字（onProgress 与切歌时都会走到）。 */
    private void syncFullPlayerProgress(long positionMs, long durationMs) {
        if (fullPlayerPanel == null || fullProgressBar == null || fullTimePos == null
                || fullTimeDur == null) {
            return;
        }
        String positionLabel = formatTime(positionMs);
        String durationLabel = formatTime(durationMs);
        fullTimePos.setText(positionLabel);
        fullTimeDur.setText(durationLabel);
        int progress = 0;
        if (durationMs > 0L) {
            progress = (int) (positionMs * fullProgressBar.getMax() / durationMs);
            if (progress < 0) {
                progress = 0;
            }
            if (progress > fullProgressBar.getMax()) {
                progress = fullProgressBar.getMax();
            }
            fullProgressBar.setProgress(progress);
        }
    }

    /** 全屏浮层：同步播放/暂停图标与歌词滚动状态（onPlayStateChanged 与切歌时都会走到）。 */
    /** 交叉淡化开启时，提前解析下一首歌单歌曲，解析成功后交给播放器预开。 */
    private void maybePreloadNextForCrossfade(long positionMs, long durationMs) {
        if (player == null || durationMs <= 1000L || tracks.size() <= 1
                || pendingResolveTrack != null || crossfadePreloadTrack != null) {
            return;
        }
        boolean crossfade = PlayerPreferences.isCrossfadeEnabled(this)
                && PlayerPreferences.getCrossfadeSeconds(this) > 0;
        long remaining = durationMs - positionMs;
        boolean nearEnd = positionMs * 100L >= durationMs * 90L;
        // 不依赖交叉淡化也提前预解析下一首：原先只在 90% 才做，手动切歌时经常还要等解析。
        if (!crossfade && !nearEnd && positionMs < 8000L) {
            return;
        }
        int seconds = PlayerPreferences.getCrossfadeSeconds(this);
        if (crossfade && !nearEnd && remaining > seconds * 1000L + 12000L) {
            return;
        }
        if (remaining < 1200L) {
            return;
        }
        int current = player.getCurrentIndex();
        int next = current + 1;
        if (next >= tracks.size() || next < 0) next = 0;
        if (next == current) return;
        Track nextTrack = tracks.get(next);
        if (!LxPlaylist.isPlaylistTrack(nextTrack)) return;
        if (nextTrack.resolvedUrl != null && nextTrack.resolvedUrl.length() > 0) return;
        org.json.JSONObject info = LxPlaylist.infoFor(this, nextTrack);
        if (info == null) return;
        crossfadePreloadTrack = nextTrack;
        crossfadePreloadIndex = next;
        pendingResolveTrack = nextTrack;
        pendingResolveIndex = next;
        pendingAutoAdvance = false;
        pendingResolveInfo = info;
        pendingResolveQuality = PlayerPreferences.getLxQuality(this);
        pendingResolveFromKugou = false;
        ensureResolveEngine();
        requestResolve(info);
    }

    private void clearCrossfadePreload() {
        crossfadePreloadTrack = null;
        crossfadePreloadIndex = -1;
    }

    private void syncFullPlayerPlayButton(boolean playing) {
        if (fullPlayerPanel == null) {
            return;
        }
        if (fullPlayButton != null) {
            fullPlayButton.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            fullPlayButton.setContentDescription(getString(playing ? R.string.cd_pause : R.string.cd_play));
        }
        if (fullLyricsView != null) {
            fullLyricsView.setPlaying(playing);
        }
    }

    // ------------------------------------------------------------------ 播放回调

    @Override
    public void onTrackChanged(Track track, int index) {
        currentTrackSnapshot = track;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // 先更新歌词状态再移动封面：setSelectedIndex() 可能同步触发 onItemSelected，
        // 提前把 lyricsLoading / 曲目 id 写好，避免同一次切歌重复读两遍歌词。
        loadLyrics(track);
        coverFlow.setSelectedIndex(index);
        updateNowPlaying(index);
        syncCoverBack();
        scheduleCoverBackReposition();
        refreshFullPlayerTrack();
        requestMedia(track);
        // 播放时渲染：绘制过程不主动请求封面，开始播放时在这里统一补一次
        if (renderOnPlay && coverFlow != null) {
            coverFlow.refreshCovers();
        }
        updateCoverFlowThemeColor(track);
        publishPlaybackState();
    }

    @Override
    public void onPlayStateChanged(boolean playing) {
        playButton.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        playButton.setContentDescription(getString(playing ? R.string.cd_pause : R.string.cd_play));
        quickPlayButton.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        quickPlayButton.setContentDescription(getString(playing ? R.string.cd_pause : R.string.cd_play));
        lyricsView.setPlaying(playing);
        if (backLyricsView != null) {
            backLyricsView.setPlaying(playing);
        }
        syncCoverBackPlayButton(playing);
        syncFullPlayerPlayButton(playing);
        if (playing) {
            failedAdvanceIndices.clear();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        publishPlaybackState();
    }

    @Override
    public void onProgress(long positionMs, long durationMs) {
        if (userSeeking) {
            return;
        }
        maybePreloadNextForCrossfade(positionMs, durationMs);
        updateProgress(positionMs, durationMs);
        pushLyricsPlayback(positionMs, durationMs);
        syncFullPlayerProgress(positionMs, durationMs);
    }

    @Override
    public void onError(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        playButton.setImageResource(R.drawable.ic_play);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    /**
     * 播放结束、准备自动续播：导入曲目需要先解析地址，由这里接管。
     * <p>返回 false 时交回播放器（普通曲目沿用原有的失败跳过与上限保护；
     * 单曲列表交回播放器后停在结尾）。</p>
     */
    @Override
    public boolean onAutoAdvance() {
        if (tracks.size() <= 1 || !player.hasTrack()) {
            return false;
        }
        // 在线搜索曲目没有歌单解析信息，若音源实际返回的是 30 秒试听片段，
        // 不能把它当成正常播放结束直接切下一首。
        Track current = player.getCurrentTrack();
        long actualDuration = player.getDurationMs();
        long expectedDuration = current == null ? 0L : current.durationMs;
        boolean suspiciousPreview = current != null && current.online
                && !current.imported && actualDuration > 0L
                && actualDuration < 60000L
                && (expectedDuration <= 0L
                        ? actualDuration < 45000L
                        : actualDuration < expectedDuration - 15000L);
        if (suspiciousPreview) {
            showTransientStatus(getString(R.string.lx_preview_only));
            return true;
        }
        int next = nextIndex();
        if (!LxPlaylist.isPlaylistTrack(tracks.get(next))) {
            return false;
        }
        playAtIndex(next, true);
        return true;
    }

    /**
     * 实际音频是 30 秒会员试听片段：不要继续播放，直接换完整音源。
     */
    @Override
    public void onPreviewPlaybackDetected() {
        Track track = player == null ? null : player.getCurrentTrack();
        int index = player == null ? -1 : player.getCurrentIndex();
        if (track == null || index < 0 || !LxPlaylist.isPlaylistTrack(track)) {
            return;
        }
        pendingResolveTrack = track;
        pendingResolveIndex = index;
        pendingAutoAdvance = false;
        showTransientStatus(getString(R.string.lx_preview_switching));
        startLoadingAnimation();
        if (isNeteaseTrack(track)) {
            if (previewCrossTried.add(track.id)) {
                startPreviewCrossFallback(track, index, false);
            }
            return;
        }
        handlePreviewResolved(track, index, false, "", ++resolveValidationToken);
    }

    private boolean isNeteaseTrack(Track track) {
        org.json.JSONObject info = LxPlaylist.infoFor(this, track);
        return info != null && isNeteaseInfo(info);
    }

    /**
     * 播放失败后的接管：只要失败曲目或下一首是歌单导入曲目，就由主界面先解析再播放。
     *
     * <p>不能让播放器直接打开下一首的 {@code lxmc://} 标识，否则会连续失败并误停。</p>
     */
    @Override
    public boolean onPlaybackFailed(int failedIndex) {
        if (tracks.size() <= 1 || failedIndex < 0 || failedIndex >= tracks.size()) {
            return false;
        }
        // 直链会过期或触发 403：清掉失败曲目的缓存地址，下次重播时重新解析，
        // 否则用户再点这首仍会拿同一条坏链接反复失败。
        Track failed = tracks.get(failedIndex);
        if (failed != null) {
            org.json.JSONObject failedInfo = LxPlaylist.infoFor(this, failed);
            if (failedInfo != null) {
                LinkCache.remove(this, failedInfo, PlayerPreferences.getLxQuality(this));
            }
            failed.resolvedUrl = null;
            kugouFastResolved.remove(failed.id);
        }
        int next = indexAfter(failedIndex);
        // 脚本 / 原平台给出的直链失效（403 / 过期）时，先对同一首做一次跨平台搜索；
        // 成功后仍播放这首，失败（或已经搜过）再跳到下一首。
        if (LxPlaylist.isPlaylistTrack(failed)
                && !crossPlatformTried.contains(failed.id)) {
            crossPlatformTried.add(failed.id);
            pendingResolveTrack = failed;
            pendingResolveIndex = failedIndex;
            pendingAutoAdvance = true;
            showTransientStatus(getString(R.string.lx_playlist_resolving));
            startLoadingAnimation();
            searchAlternativePlatform(failed, failedIndex, true, true);
            return true;
        }
        // 在线搜索曲目只有直链 URL，没有歌单解析信息。播放失败时先重开同一首，
        // 不能直接交给播放器自动跳到下一首。
        if (failed != null && failed.online && !failed.imported) {
            if (onlineFailureRetried.add(failed.id)) {
                showTransientStatus(getString(R.string.lx_playlist_resolving));
                player.play(tracks, failedIndex);
                return true;
            }
            showTransientStatus(getString(R.string.lx_online_playback_stopped));
            return true;
        }
        if (!LxPlaylist.isPlaylistTrack(tracks.get(failedIndex))
                && !LxPlaylist.isPlaylistTrack(tracks.get(next))) {
            // 本地曲目之间的坏文件跳过仍交给播放器自己的连续失败保护
            return false;
        }
        advanceAfterFailure(failedIndex);
        return true;
    }

    // ------------------------------------------------------------------ 系统媒体控制（通知栏 / 锁屏 / 耳机）

    /** 把当前播放状态同步给 PlaybackService：媒体控制通知与锁屏信息。 */
    private void publishPlaybackState() {
        Track track = player.getCurrentTrack();
        if (track == null) {
            PlaybackService.stop(this);
            return;
        }
        PlaybackService.publish(this, track, player.isPlaying(), player.getPositionMs(), player.getDurationMs());
    }

    @Override
    public void onToggleRequested() {
        togglePlayback();
    }

    @Override
    public void onSkipNextRequested() {
        skipNext();
    }

    @Override
    public void onSkipPreviousRequested() {
        skipPrevious();
    }

    @Override
    public void onSeekRequested(long positionMs) {
        player.seekTo((int) positionMs);
    }

    @Override
    public void onStopRequested() {
        if (player.isPlaying()) {
            player.toggle();
        }
    }

    private void updateProgress(long positionMs, long durationMs) {
        String positionLabel = formatTime(positionMs);
        String durationLabel = formatTime(durationMs);
        positionText.setText(positionLabel);
        durationText.setText(durationLabel);
        int progress = 0;
        if (durationMs > 0L) {
            progress = (int) (positionMs * seekBar.getMax() / durationMs);
            if (progress < 0) {
                progress = 0;
            }
            if (progress > seekBar.getMax()) {
                progress = seekBar.getMax();
            }
            seekBar.setProgress(progress);
        }
        // 简洁界面浮出的进度条与面板里的进度条保持同步
        if (simpleProgressVisible && simpleSeekBar != null) {
            simpleSeekBar.setProgress(progress);
            simplePositionText.setText(positionLabel);
            simpleDurationText.setText(durationLabel);
        }
        // 集成模式背面板上的进度条同样跟随（只在面板展开时存在）
        if (backSeekBar != null) {
            backSeekBar.setProgress(progress);
            if (backPositionText != null) {
                backPositionText.setText(positionLabel);
            }
            if (backDurationText != null) {
                backDurationText.setText(durationLabel);
            }
        }
    }

    /** 集成模式：把播放状态同步到背面板的播放/暂停键上（面板未展开时不做任何事）。 */
    private void syncCoverBackPlayButton(boolean playing) {
        if (backPlayButton == null) {
            return;
        }
        backPlayButton.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        backPlayButton.setContentDescription(getString(playing ? R.string.cd_pause : R.string.cd_play));
    }

    private static String formatTime(long millis) {
        if (millis < 0L) {
            millis = 0L;
        }
        long totalSeconds = millis / 1000L;
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        StringBuilder builder = new StringBuilder();
        builder.append(minutes);
        builder.append(':');
        if (seconds < 10L) {
            builder.append('0');
        }
        builder.append(seconds);
        return builder.toString();
    }

    // ------------------------------------------------------------------ 内嵌歌词

    /** 把「歌词」设置（文字大小 / 延迟校准 / 单行显示原文或译文）应用到歌词视图。 */
    /** 逐字开关关闭时，连“模拟逐字”也不能启用，否则普通歌词仍会被裁成一半。 */
    private boolean karaokeMimicAllowed() {
        if (!PlayerPreferences.isLyricsKaraokeMimic(this)) return false;
        Track track = player == null ? null : player.getCurrentTrack();
        if (track == null) {
            track = currentLyricsTrackId == Long.MIN_VALUE
                    ? null : findTrackById(currentLyricsTrackId);
        }
        if (track == null) return true;
        return track.online || track.imported
                ? PlayerPreferences.isOnlineWordLyricsEnabled(this)
                : PlayerPreferences.isLocalWordLyricsEnabled(this);
    }

    private Track findTrackById(long id) {
        for (int i = 0; i < tracks.size(); i++) {
            if (tracks.get(i).id == id) return tracks.get(i);
        }
        return null;
    }

    private void applyLyricsPreferences() {
        if (lyricsView == null) {
            return;
        }
        lyricsView.setTextSizeSp(lyricsTextSizeSp);
        lyricsView.setTextWeight(lyricsTextWeight);
        lyricsView.setDelayMs(lyricsDelayMs);
        lyricsView.setSingleRowTranslation(
                singleRowTextMode == PlayerPreferences.LYRICS_ROW_TRANSLATION);
        lyricsView.setBlurEffectEnabled(lyricsBlurEffect);
        lyricsView.setFadeEffectEnabled(lyricsFadeEffect);
        lyricsView.setAdvancedEffectEnabled(lyricsAdvancedEffect);
        lyricsView.setKaraokeMimic(karaokeMimicAllowed());
        lyricsView.setBlurStrength(lyricsBlurStrength / 100f);
        lyricsView.setBlurMode(lyricsBlurMode);
        lyricsView.setLeftAligned(lyricsAlignment == PlayerPreferences.LYRICS_ALIGN_LEFT);
        lyricsView.setWordAnimationCursor(
                lyricsWordAnimation == PlayerPreferences.LYRICS_WORD_ANIMATION_CURSOR);
        // 集成模式背面板上的歌词视图同样跟随这些设置
        if (backLyricsView != null) {
            backLyricsView.setTextSizeSp(lyricsTextSizeSp);
            backLyricsView.setTextWeight(lyricsTextWeight);
            backLyricsView.setDelayMs(lyricsDelayMs);
            backLyricsView.setSingleRowTranslation(
                    singleRowTextMode == PlayerPreferences.LYRICS_ROW_TRANSLATION);
            backLyricsView.setBlurEffectEnabled(lyricsBlurEffect);
            backLyricsView.setFadeEffectEnabled(lyricsFadeEffect);
            backLyricsView.setAdvancedEffectEnabled(lyricsAdvancedEffect);
            backLyricsView.setKaraokeMimic(karaokeMimicAllowed());
            backLyricsView.setBlurStrength(lyricsBlurStrength / 100f);
            backLyricsView.setBlurMode(lyricsBlurMode);
            backLyricsView.setLeftAligned(lyricsAlignment == PlayerPreferences.LYRICS_ALIGN_LEFT);
            backLyricsView.setWordAnimationCursor(
                    lyricsWordAnimation == PlayerPreferences.LYRICS_WORD_ANIMATION_CURSOR);
        }
        if (fullLyricsView != null) {
            fullLyricsView.setTextSizeSp(lyricsTextSizeSp);
            fullLyricsView.setTextWeight(lyricsTextWeight);
            fullLyricsView.setFullScreenScalePercent(lyricsFullScreenScalePercent);
            fullLyricsView.setDelayMs(lyricsDelayMs);
            fullLyricsView.setSingleRowTranslation(
                    singleRowTextMode == PlayerPreferences.LYRICS_ROW_TRANSLATION);
            fullLyricsView.setBlurEffectEnabled(lyricsBlurEffect);
            fullLyricsView.setFadeEffectEnabled(lyricsFadeEffect);
            fullLyricsView.setAdvancedEffectEnabled(lyricsAdvancedEffect);
        fullLyricsView.setKaraokeMimic(karaokeMimicAllowed());
            fullLyricsView.setBlurStrength(lyricsBlurStrength / 100f);
            fullLyricsView.setBlurMode(lyricsBlurMode);
            fullLyricsView.setLeftAligned(lyricsAlignment == PlayerPreferences.LYRICS_ALIGN_LEFT);
            fullLyricsView.setWordAnimationCursor(
                    lyricsWordAnimation == PlayerPreferences.LYRICS_WORD_ANIMATION_CURSOR);
        }
    }

    /** 把歌词内容与占位文字推送到所有歌词视图（主界面 + 集成模式背面板 + 全屏浮层）。 */
    private void pushLyricsState() {
        lyricsView.setPlaceholder(currentPlaceholder);
        lyricsView.setLyrics(currentLyrics);
        syncBackLyrics();
        if (fullLyricsView != null) {
            fullLyricsView.setPlaceholder(currentPlaceholder);
            fullLyricsView.setLyrics(currentLyrics);
        }
    }

    /** 把播放进度与播放状态推送到所有歌词视图（主界面 + 集成模式背面板 + 全屏浮层）。 */
    private void pushLyricsPlayback(long positionMs, long durationMs) {
        boolean playing = player.isPlaying();
        lyricsView.setPlayback(positionMs, durationMs, playing);
        if (backLyricsView != null) {
            backLyricsView.setPlayback(positionMs, durationMs, playing);
        }
        if (fullLyricsView != null) {
            fullLyricsView.setPlayback(positionMs, durationMs, playing);
        }
    }

    /**
     * 确保「正在播放的那首」有歌词：当前歌词为空且不在读取中时重新读一次。
     * 选中的不是正在播放的曲目时不做任何事（播放时渲染模式下浏览曲目本来就不加载）。
     */
    private void ensurePlayingLyrics(Track track) {
        if (track == null || player == null
                || !player.hasTrack() || player.getCurrentTrack() == null
                || player.getCurrentTrack().id != track.id) {
            return;
        }
        if (currentLyricsTrackId == track.id
                && (lyricsLoading || lyricsSettledTrackId == track.id
                        || !currentLyrics.isEmpty())) {
            return;
        }
        loadLyrics(track);
    }

    private final Runnable onlineLyricsTimeoutTask = new Runnable() {
        @Override
        public void run() {
            if (!onlineLyricsLoading) return;
            onlineLyricsLoading = false;
            if (currentLyrics.isEmpty()) {
                currentPlaceholder = getString(R.string.lyrics_empty);
                pushLyricsState();
            }
        }
    };

    private void showIdleLyrics() {
        // 作废可能还在排队的旧歌词读取：直接调用本方法（例如扫描完成）时
        // 也要保证旧结果不会在稍后把「无歌词」状态覆盖掉。
        lyricsGeneration++;
        lyricsLoading = false;
        onlineLyricsLoading = false;
        mainHandler.removeCallbacks(onlineLyricsTimeoutTask);
        currentLyricsTrackId = Long.MIN_VALUE;
        lyricsSettledTrackId = Long.MIN_VALUE;
        currentPlaceholder = getString(R.string.lyrics_idle);
        currentLyrics = Lyrics.EMPTY;
        pushLyricsState();
    }

    private void loadLyrics(Track track) {
        lyricsGeneration++;
        int generation = lyricsGeneration;
        if (track == null) {
            showIdleLyrics();
            return;
        }
        lyricsLoading = true;
        currentLyricsTrackId = track.id;
        lyricsSettledTrackId = Long.MIN_VALUE;
        String onlineKey = OnlineMedia.key(track);
        boolean waitOnlineLyric = (track.online || track.imported)
                && onlineKey.length() > 0 && !OnlineMedia.hasLyric(onlineKey);
        onlineLyricsLoading = waitOnlineLyric;
        onlineLyricsLoadingTrackId = waitOnlineLyric ? track.id : Long.MIN_VALUE;
        mainHandler.removeCallbacks(onlineLyricsTimeoutTask);
        if (waitOnlineLyric) {
            currentPlaceholder = getString(R.string.lyrics_online_loading);
            mainHandler.postDelayed(onlineLyricsTimeoutTask, 20000L);
        } else {
            currentPlaceholder = getString(R.string.lyrics_loading);
        }
        currentLyrics = Lyrics.EMPTY;
        lyricsView.setKaraokeMimic(karaokeMimicAllowed());
        if (backLyricsView != null) backLyricsView.setKaraokeMimic(karaokeMimicAllowed());
        if (fullLyricsView != null) fullLyricsView.setKaraokeMimic(karaokeMimicAllowed());
        pushLyricsState();
        lyricsExecutor.execute(new LyricsLoadTask(track, generation));
    }

    private final class LyricsLoadTask implements Runnable {
        private final Track track;
        private final int generation;

        LyricsLoadTask(Track track, int generation) {
            this.track = track;
            this.generation = generation;
        }

        @Override
        public void run() {
            // 排队期间可能已经切歌：过期任务直接返回，不再打开音频文件
            if (generation != lyricsGeneration) {
                return;
            }
            final Lyrics lyrics = LyricsReader.read(MainActivity.this, track);
            mainHandler.post(new LyricsResultTask(lyrics, generation, track));
        }
    }

    private final class LyricsResultTask implements Runnable {
        private final Lyrics lyrics;
        private final int generation;
        private final Track track;

        LyricsResultTask(Lyrics lyrics, int generation, Track track) {
            this.lyrics = lyrics;
            this.generation = generation;
            this.track = track;
        }

        @Override
        public void run() {
            if (generation != lyricsGeneration || isFinishing() || isDestroyed()) {
                return;
            }
            lyricsLoading = false;
            lyricsSettledTrackId = currentLyricsTrackId;
            currentPlaceholder = onlineLyricsLoading && lyrics.isEmpty()
                    ? getString(R.string.lyrics_online_loading)
                    : getString(R.string.lyrics_empty);
            currentLyrics = lyrics;
            pushLyricsState();
            pushLyricsPlayback(player.getPositionMs(), player.getDurationMs());
            maybeTranslateLyrics(lyrics, track, generation);
        }
    }

    /** 歌词语言与当前应用语言不同时，按行请求 AI 翻译并作为双语歌词显示。 */
    private void maybeTranslateLyrics(final Lyrics lyrics, final Track track, final int generation) {
        if (!PlayerPreferences.isLyricsTranslationEnabled(this)) return;
        if (lyrics == null || lyrics.isEmpty() || track == null) return;
        if (PlayerPreferences.getAiApi(this).length() == 0
                || PlayerPreferences.getAiKey(this).length() == 0
                || PlayerPreferences.getAiModel(this).length() == 0) {
            return;
        }
        String target = LanguageManager.targetLanguageCode(this);
        if (target.length() == 0) return;
        StringBuilder sample = new StringBuilder();
        for (int i = 0; i < lyrics.size() && i < 40; i++) {
            sample.append(lyrics.line(i)).append('\n');
        }
        String source = detectLyricsLanguage(sample.toString());
        if (source.length() == 0 || source.equals(target)) return;
        if (lyrics.hasTranslation()) {
            String translated = "";
            for (int i = 0; i < lyrics.size(); i++) {
                translated = lyrics.translationLine(i);
                if (translated.length() > 0) break;
            }
            if (target.equals(detectLyricsLanguage(translated))) return;
        }
        final String key = track.id + ":" + generation + ":" + target;
        if (key.equals(lyricsTranslationKey)) return;
        lyricsTranslationKey = key;
        final String[] lines = new String[lyrics.size()];
        for (int i = 0; i < lines.length; i++) lines[i] = lyrics.line(i);
        final String targetName = LanguageManager.targetLanguageName(this);
        AiRecommendationClient.translateLines(this, targetName, lines,
                new AiRecommendationClient.TextCallback() {
                    @Override
                    public void onFinished(final String text, String error) {
                        if (error != null && error.length() > 0) return;
                        final String[] translated = parseTranslatedLines(text, lines.length);
                        if (translated == null) return;
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (generation != lyricsGeneration || isFinishing()
                                        || isDestroyed() || currentLyricsTrackId != track.id) {
                                    return;
                                }
                                currentLyrics = lyrics.withTranslations(translated);
                                pushLyricsState();
                            }
                        });
                    }
                });
    }

    private static String detectLyricsLanguage(String text) {
        if (text == null) return "";
        int kana = 0, hangul = 0, cyrillic = 0, han = 0, latin = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            Character.UnicodeBlock block = Character.UnicodeBlock.of(c);
            if (block == Character.UnicodeBlock.HIRAGANA
                    || block == Character.UnicodeBlock.KATAKANA) kana++;
            else if (block == Character.UnicodeBlock.HANGUL_SYLLABLES
                    || block == Character.UnicodeBlock.HANGUL_JAMO) hangul++;
            else if (block == Character.UnicodeBlock.CYRILLIC) cyrillic++;
            else if (block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                    || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A) han++;
            else if (Character.isLetter(c) && c < 0x0250) latin++;
        }
        if (kana > 0) return "ja";
        if (hangul > 0) return "ko";
        if (cyrillic > latin && cyrillic > 0) return "ru";
        if (han > latin && han > 0) return "zh";
        if (latin > 0) return "en";
        return "";
    }

    private static String[] parseTranslatedLines(String text, int count) {
        if (text == null) return null;
        String value = text.trim();
        int start = value.indexOf('[');
        int end = value.lastIndexOf(']');
        if (start < 0 || end <= start) return null;
        try {
            org.json.JSONArray array = new org.json.JSONArray(value.substring(start, end + 1));
            if (array.length() < count) return null;
            String[] result = new String[count];
            for (int i = 0; i < count; i++) result[i] = array.optString(i, "");
            return result;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 进度条拖动

    @Override
    public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
        if (!fromUser) {
            return;
        }
        long duration = player.getDurationMs();
        if (duration <= 0L) {
            return;
        }
        String label = formatTime(duration * progress / bar.getMax());
        if (bar == simpleSeekBar) {
            simplePositionText.setText(label);
        } else if (bar == backSeekBar) {
            if (backPositionText != null) {
                backPositionText.setText(label);
            }
        } else if (bar == fullProgressBar) {
            fullTimePos.setText(label);
        } else {
            positionText.setText(label);
        }
    }

    @Override
    public void onStartTrackingTouch(SeekBar bar) {
        userSeeking = true;
        if (bar == simpleSeekBar) {
            // 拖动浮出的进度条期间不要自动收起
            mainHandler.removeCallbacks(simpleProgressHideTask);
        }
    }

    @Override
    public void onStopTrackingTouch(SeekBar bar) {
        userSeeking = false;
        pushLyricsPlayback(player.getPositionMs(), player.getDurationMs());
        long duration = player.getDurationMs();
        if (duration > 0L) {
            player.seekTo((int) (duration * bar.getProgress() / bar.getMax()));
            publishPlaybackState();
        }
        if (bar == simpleSeekBar) {
            // 停手后重新计时，浮出的进度条会自动收起
            keepSimpleProgressAlive();
        }
    }
    /** 切到后台时停掉加载动画，避免不可见时还逐帧重绘。 */
    @Override
    protected void onPause() {
        cancelLoadingAnimation();
        stopCommentLoadingAnimation();
        removeOrientationOverlay();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (currentInstance == this) currentInstance = null;
        // 翻转动画与「收起中」的旧面板都要清干净，否则动画会继续写一个已经废弃的视图
        cancelCoverFlip(false);
        hideFullPlayer(false);
        cancelLoadingAnimation();
        stopCommentLoadingAnimation();
        discardClosingCoverBack();
        removeOrientationOverlay();
        mainHandler.removeCallbacksAndMessages(null);
        // 歌词读取的排队任务一并作废，避免销毁后还有线程在打开文件
        lyricsExecutor.shutdownNow();
        // 评论请求不再需要：关闭浮层并作废排队的请求
        dismissCommentsDialog();
        commentsExecutor.shutdownNow();
        mediaPrefetchExecutor.shutdownNow();
        audioCheckExecutor.shutdownNow();
        // 在线封面/歌词的回调指向本界面，销毁时必须解绑
        OnlineMedia.setListener(null);
        // 解析导入歌单用的 LX 引擎：销毁 WebView，避免持有已销毁的界面
        cancelParallelResolve();
        if (resolveView != null && resolveView.getParent() instanceof ViewGroup) {
            ((ViewGroup) resolveView.getParent()).removeView(resolveView);
        }
        resolveView = null;
        if (resolveEngine != null) {
            resolveEngine.release();
            resolveEngine = null;
        }
        PlaybackLink.detach(this);
        if (player != null) {
            player.release();
        }
        // 解码播放随 Activity 一起结束，通知与控制栏一并收起
        PlaybackService.stop(this);
        super.onDestroy();
    }

    /** 把设置里的封面流背景套用到封面流：纯黑 / 自定义 HEX / 跟随封面主题色。 */
    private void applyCoverFlowBackground() {
        if (coverFlow == null) {
            return;
        }
        coverFlow.setStageColor(resolveCoverFlowStageColor());
        if (coverFlowBackground == PlayerPreferences.COVERFLOW_BG_COVER) {
            updateCoverFlowThemeColor(currentPlayingTrack());
        }
    }

    /** 当前应当使用的舞台背景色（主题色还没算出来时退回纯黑）。 */
    private int resolveCoverFlowStageColor() {
        if (coverFlowBackground == PlayerPreferences.COVERFLOW_BG_CUSTOM) {
            return coverFlowCustomColor;
        }
        if (coverFlowBackground == PlayerPreferences.COVERFLOW_BG_COVER && coverFlowThemeColor != 0) {
            return coverFlowThemeColor;
        }
        return PlayerPreferences.COVERFLOW_BG_BLACK_COLOR;
    }

    /** 当前正在播放的曲目；没有播放时返回 null。 */
    private Track currentPlayingTrack() {
        return player == null ? null : player.getCurrentTrack();
    }

    /**
     * 用某首歌的封面算出封面流背景的主题色。
     *
     * <p>封面还没解码完时直接返回（由 CoverUpdateHandler 在解码完成后重算），
     * 因此切歌瞬间背景可能仍是上一首的颜色，最多延迟一帧。</p>
     */
    private void updateCoverFlowThemeColor(Track track) {
        if (coverFlow == null || coverFlowBackground != PlayerPreferences.COVERFLOW_BG_COVER) {
            return;
        }
        int color = CoverFlowPalette.themeColorFrom(coverFlow.getCoverBitmap(track));
        if (color == 0 || color == coverFlowThemeColor) {
            return;
        }
        coverFlowThemeColor = color;
        coverFlow.setStageColor(color);
    }

    /** 封面位图变化（真实封面解码完成 / 在线封面下载完）：主题色背景需要跟着重算。 */
    private final class CoverUpdateHandler implements CoverFlowView.OnCoverUpdatedListener {
        @Override
        public void onCoverUpdated(Track track) {
            refreshGlassBackdrops();
            if (coverFlowBackground != PlayerPreferences.COVERFLOW_BG_COVER) {
                return;
            }
            Track current = currentPlayingTrack();
            if (current == null) {
                current = track;
            }
            updateCoverFlowThemeColor(current);
        }
    }
    /**
     * 封面信息（歌曲名 / 作者 / 专辑名）开启后，这些文字已经画在封面上了：
     * 竖屏标准模式与横屏分栏模式的面板不再重复显示；浮层模式只有顶部/底部那一行信息，保留。
     * 简洁界面在横屏分栏模式下会把面板收成「只留歌词」，此时仍然保持隐藏。
     */
    private void applyCoverInfoVisibility() {
        boolean lyricsOnly = simpleMode && !tracks.isEmpty()
                && lyricsPanel != null && lyricsPanel.getParent() == hud;
        boolean hide = (coverInfoEnabled && !isOverlayLayout()) || lyricsOnly;
        int visibility = hide ? View.GONE : View.VISIBLE;
        if (titleText != null) {
            titleText.setVisibility(visibility);
        }
        if (subtitleText != null) {
            subtitleText.setVisibility(visibility);
        }
    }

    /**
     * 背面面板的相机距离（像素）：取自封面流的翻转透视焦距，两个面因此共享同一焦距。
     * 焦距不一致时，两面在旋转过程中的宽度变化会差一截，交叉淡入看起来就会「抖」。
     */
    private float flipCameraDistance() {
        float distance = (coverFlow == null) ? 0f : coverFlow.getFlipPerspective();
        if (distance <= 0f) {
            distance = 8000f * getResources().getDisplayMetrics().density;
        }
        return distance;
    }

    // ------------------------------------------------------------------ 在线封面 / 歌词

    /** 逐字歌词开关变化：清掉当前歌曲缓存并重新抓取/解析。 */
    private void reloadLyricsForWordSetting() {
        Track track = player == null ? null : player.getCurrentTrack();
        if (track == null) return;
        String key = OnlineMedia.key(track);
        OnlineMedia.removeLyric(key);
        loadLyrics(track);
        requestMedia(track);
    }

    /** 为歌单曲目从平台接口补齐封面与歌词；普通在线曲目沿用播放时已有的媒体结果。 */
    private void requestMedia(Track track) {
        if (track == null) return;
        if (LxPlaylist.isPlaylistTrack(track)) {
            requestMedia(track, LxPlaylist.infoFor(this, track));
        }
    }

    /** 缓存判断要同时考虑逐字歌词开关，否则旧普通 LRC 会阻止重新抓取。 */
    private boolean needsLyricFetch(String key) {
        if (!OnlineMedia.hasLyric(key)) return true;
        String old = OnlineMedia.getLyricTextByKey(key);
        if (old == null) return false;
        boolean word = PlayerPreferences.isOnlineWordLyricsEnabled(this);
        return word ? old.indexOf('<') < 0 : old.indexOf('<') >= 0;
    }

    private void requestMedia(Track track, org.json.JSONObject info) {
        if (track == null || info == null) return;
        String key = OnlineMedia.key(track);
        if (key.length() == 0) return;
        boolean needCover = !OnlineMedia.hasCover(key);
        boolean needLyric = needsLyricFetch(key);
        if (!needCover && !needLyric) return;
        String source = info.optString("source", "");
        if (source.length() == 0) source = LxPlaylist.platformOf(track);
        if (source.length() == 0) return;
        LxMediaFetcher.fetch(this, source, info, key);
    }

    /** 在线封面集中到达时合并刷新，避免每个回调都强制重排可见封面。 */
    private boolean coverRefreshScheduled;

    private final class CoverRefreshTask implements Runnable {
        @Override
        public void run() {
            coverRefreshScheduled = false;
            if (coverFlow != null && !isFinishing() && !isDestroyed()) {
                coverFlow.refreshCovers();
            }
        }
    }

    /**
     * 在线封面 / 歌词到达后的处理。
     *
     * <p>在线歌的封面与歌词是在加入播放列表时向音源要的，可能比第一帧更晚到；
     * 这里让封面流重绘（封面缓存一旦有了真实位图就会被取到），
     * 并在正是当前播放曲目时重新读一次歌词（{@link OnlineMedia} 里此时已经有内容）。</p>
     */
    private final class OnlineMediaListener implements OnlineMedia.Listener {
        @Override
        public void onOnlineMediaReady(String cacheKey) {
            PlaybackService.refreshCover(MainActivity.this);
            if (coverFlow != null) {
                // 只 invalidate 会继续用缓存的占位封面：合并短时间内的多次到达，再统一刷新。
                if (!coverRefreshScheduled) {
                    coverRefreshScheduled = true;
                    mainHandler.postDelayed(new CoverRefreshTask(), 80L);
                }
            }
            int index = player == null ? -1 : player.getCurrentIndex();
            if (index < 0 || index >= tracks.size()) {
                return;
            }
            Track playing = tracks.get(index);
            if (cacheKey != null && cacheKey.equals(OnlineMedia.key(playing))) {
                if (onlineLyricsLoading && onlineLyricsLoadingTrackId == playing.id
                        && OnlineMedia.hasLyric(cacheKey)) {
                    onlineLyricsLoading = false;
                    mainHandler.removeCallbacks(onlineLyricsTimeoutTask);
                }
                if (integratedMode) {
                    // 集成模式背面板只显示正在播放的歌词：封面/歌词晚到时，
                    // 如果当前歌词属于别的曲目或还没有，就重读当前播放曲目。
                    if (currentLyrics.isEmpty() || currentLyricsTrackId != playing.id) {
                        loadLyrics(playing);
                    }
                } else if (currentLyrics.isEmpty()) {
                    // 非集成模式：封面晚到时如果歌词已经加载好就不要重读，
                    // 避免正在浏览别的歌曲时歌词突然被换成当前播放曲目。
                    loadLyrics(playing);
                }
            }
        }
    }
    
    /**
     * 本次运行期加入的在线曲目快照。
     *
     * <p>「搜索歌曲」二级界面会把它与本地曲库、导入的歌单合并显示；
     * 返回的是副本，调用方随意修改不会影响播放列表。</p>
     */
    public static List<Track> onlineTracksSnapshot() {
        return new ArrayList<Track>(sessionOnlineTracks);
    }
    /** 开始「等待解析」的加载动画，并记录起始时刻（用于最短显示时长）。 */
    private void startLoadingAnimation() {
        loadingStartTime = SystemClock.uptimeMillis();
        loadingAnimPending = true;
        mainHandler.removeCallbacks(stopLoadingTask);
        // 集成模式：卡片翻到背面时封面正面不再绘制，旋转动画会被背面的
        // 控制面板完全挡住。先把面板无动画地收起、让封面露出来，结束时再翻回去。
        loadingPanelWasOpen = coverBackPanel != null || closingCoverBack != null;
        if (loadingPanelWasOpen) {
            collapseCoverBackImmediately();
        }
        if (coverFlow != null) {
            coverFlow.startLoadingAnimation();
        }
    }

    /**
     * 停止加载动画：不足 {@link #MIN_LOADING_ANIM_MS} 时延后停止，
     * 避免解析太快导致旋转动画一闪而过。
     */
    private void stopLoadingAnimation() {
        if (!loadingAnimPending) {
            return;
        }
        loadingAnimPending = false;
        long elapsed = SystemClock.uptimeMillis() - loadingStartTime;
        long delay = MIN_LOADING_ANIM_MS - elapsed;
        mainHandler.removeCallbacks(stopLoadingTask);
        if (delay > 0L) {
            mainHandler.postDelayed(stopLoadingTask, delay);
        } else {
            finishLoadingAnimation();
        }
    }

    /** 立即停止（不等最短时长）：切后台 / 销毁时调用。 */
    private void cancelLoadingAnimation() {
        loadingAnimPending = false;
        // 切后台 / 销毁时不再恢复面板（界面可能已经在销毁），只清掉标记
        loadingPanelWasOpen = false;
        mainHandler.removeCallbacks(stopLoadingTask);
        if (coverFlow != null) {
            coverFlow.stopLoadingAnimation();
        }
    }

    /** 最短显示时间到点：真正停止中心封面的旋转。 */
    private final class StopLoadingTask implements Runnable {
        @Override
        public void run() {
            finishLoadingAnimation();
        }
    }
    // 真正停止旋转；集成模式下把开始动画时收起的背面控制面板翻回来。
    private void finishLoadingAnimation() {
        if (coverFlow != null) {
            coverFlow.stopLoadingAnimation();
        }
        if (!loadingPanelWasOpen) {
            return;
        }
        loadingPanelWasOpen = false;
        // 旋转期间用户可能已经手动翻开了面板：已有面板就不再重复展开；
        // 全屏歌词浮层打开时也不要再往它上面叠集成模式背面板。
        if (integratedMode && coverBackPanel == null && fullPlayerPanel == null) {
            showCoverBack();
        }
    }
    // 立刻收起背面板（无动画）：开始旋转动画前调用，让中心封面重新可见。
    // 集成模式下封面翻到背面后 CoverFlowView 直接跳过正面绘制，
    // 旋转动画会被面板完全挡住，因此这里先把面板摘掉、让封面瞬间回到正面。
    private void collapseCoverBackImmediately() {
        View panel = coverBackPanel;
        coverBackPanel = null;
        backTitle = null;
        backSubtitle = null;
        backLyricsView = null;
        backSeekBar = null;
        backPositionText = null;
        backDurationText = null;
        backPlayButton = null;
        mainHandler.removeCallbacks(coverBackRepositionTask);
        cancelCoverFlip(false);
        // 先清掉可能还挂在视图树上的旧面板，再把刚取下来的这张也摘掉
        discardClosingCoverBack();
        if (panel != null) {
            new PanelRemoveTask(panel).run();
        }
        if (coverFlow != null) {
            coverFlow.collapseFlip();
        }
    }

    // ------------------------------------------------------------------ 在线评论（长按播放键）

    /** 长按播放键后立即出现评论区；内容未到时先用跳动的「评论正在加载中」占位。 */
    private void showCommentsLoading() {
        if (isFinishing() || isDestroyed() || commentsLoadingPanel != null) return;
        dismissCommentsDialog();
        View container = findViewById(android.R.id.content);
        if (!(container instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) container;

        FrameLayout overlay = new FrameLayout(this);
        overlay.setClickable(true);
        overlay.setElevation(dp(24));
        overlay.setTranslationZ(dp(24));
        overlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                hideCommentsLoading();
            }
        });
        View scrim = new View(this);
        scrim.setBackgroundColor(0x99000000);
        scrim.setAlpha(0f);
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER);
        GradientDrawable sheet = new GradientDrawable();
        sheet.setColor(getColor(R.color.md3_surface));
        sheet.setCornerRadius(dp(28));
        sheet.setStroke(Math.max(1, Math.round(dp(1))),
                getColor(R.color.md3_outline_variant));
        content.setBackground(sheet);
        content.setElevation(dp(16));
        content.setPadding(Math.round(dp(20)), Math.round(dp(20)),
                Math.round(dp(20)), Math.round(dp(20)));

        TextView text = new TextView(this);
        text.setText(R.string.comments_loading);
        text.setTextColor(ThemeColor.resolve(this));
        text.setTextSize(18f);
        text.setGravity(Gravity.CENTER);
        text.setTypeface(text.getTypeface(), android.graphics.Typeface.BOLD);
        content.addView(text, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        int bottomInset = 0;
        WindowInsets insets = getWindow().getDecorView().getRootWindowInsets();
        if (insets != null) {
            bottomInset = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                    : insets.getSystemWindowInsetBottom();
        }
        FrameLayout.LayoutParams contentParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Math.round(dp(260)), Gravity.BOTTOM);
        contentParams.leftMargin = Math.round(dp(12));
        contentParams.rightMargin = Math.round(dp(12));
        contentParams.bottomMargin = Math.round(dp(12)) + bottomInset;
        overlay.addView(content, contentParams);
        group.addView(overlay, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        commentsLoadingPanel = overlay;
        commentsLoadingText = text;

        content.setTranslationY(dp(46));
        content.setAlpha(0f);
        content.animate().translationY(0f).alpha(1f)
                .setDuration(220L).setInterpolator(new DecelerateInterpolator()).start();
        scrim.animate().alpha(1f).setDuration(220L)
                .setInterpolator(new DecelerateInterpolator()).start();

        final float[] lastPhase = {-1f};
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(620L);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setRepeatMode(ValueAnimator.RESTART);
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                if (commentsLoadingText == null) return;
                float phase = animation.getAnimatedFraction();
                commentsLoadingText.setTranslationY(-
                        (float) Math.sin(phase * Math.PI) * dp(9));
                if (lastPhase[0] >= 0f && lastPhase[0] < 0.5f && phase >= 0.5f) {
                    VibrationFeedback.bounce(commentsLoadingText);
                }
                lastPhase[0] = phase;
            }
        });
        commentsLoadingAnimator = animator;
        animator.start();
    }

    private void hideCommentsLoading() {
        View panel = commentsLoadingPanel;
        commentsLoadingPanel = null;
        commentsLoadingText = null;
        if (commentsLoadingAnimator != null) {
            commentsLoadingAnimator.removeAllUpdateListeners();
            commentsLoadingAnimator.cancel();
            commentsLoadingAnimator = null;
        }
        if (panel != null) new PopupRemoveTask(panel, null).run();
    }

    /** 评论拉取期间播放键旋转并变成更多按钮；变形完成后停止旋转。 */
    private void startCommentLoadingAnimation(View button) {
        stopCommentLoadingAnimation();
        if (button == null) return;
        commentLoadingButton = button;
        commentLoadingTrack = player == null ? null : player.getCurrentTrack();
        commentMorphDone = false;
        final ImageView image = button instanceof ImageView ? (ImageView) button : null;
        if (image != null) {
            commentLoadingOriginalDrawable = image.getDrawable();
        }
        commentLoadingOriginalDescription = button.getContentDescription();
        button.setRotation(0f);
        button.setTranslationY(0f);
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showCommentMoreMenu(commentLoadingTrack);
            }
        });
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(420L);
        animator.setInterpolator(new DecelerateInterpolator(1.4f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                if (commentLoadingButton == null) return;
                float phase = animation.getAnimatedFraction();
                commentLoadingButton.setRotation(360f * phase);
                if (!commentMorphDone && phase >= 0.5f) {
                    commentMorphDone = true;
                    if (image != null) image.setImageResource(R.drawable.ic_more);
                    commentLoadingButton.setContentDescription(
                            getString(R.string.comments_more));
                    VibrationFeedback.bounce(commentLoadingButton);
                }
            }
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                if (commentLoadingButton == null) return;
                commentLoadingButton.setRotation(0f);
                startCommentMoreBounce();
            }
        });
        commentLoadingAnimator = animator;
        animator.start();
    }

    private void startCommentMoreBounce() {
        if (commentLoadingButton == null) return;
        stopCommentMoreBounce();
        final float[] last = {-1f};
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(320L);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setRepeatMode(ValueAnimator.RESTART);
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                if (commentLoadingButton == null) return;
                float phase = animation.getAnimatedFraction();
                commentLoadingButton.setTranslationY(
                        -(float) Math.sin(phase * Math.PI) * dp(7));
                // 动画在 phase=1 时回到最低点，振动与落点对齐。
                if (last[0] >= 0f && last[0] < 0.98f && phase >= 0.98f) {
                    VibrationFeedback.bounce(commentLoadingButton);
                }
                last[0] = phase;
            }
        });
        commentMoreBounceAnimator = animator;
        animator.start();
    }

    private void stopCommentMoreBounce() {
        if (commentMoreBounceAnimator != null) {
            commentMoreBounceAnimator.removeAllUpdateListeners();
            commentMoreBounceAnimator.cancel();
            commentMoreBounceAnimator = null;
        }
    }

    private void stopCommentLoadingAnimation() {
        ValueAnimator animator = commentLoadingAnimator;
        commentLoadingAnimator = null;
        if (animator != null) {
            animator.removeAllUpdateListeners();
            animator.cancel();
        }
        stopCommentMoreBounce();
        ImageView image = commentLoadingButton instanceof ImageView
                ? (ImageView) commentLoadingButton : null;
        if (commentLoadingButton != null) {
            commentLoadingButton.setRotation(0f);
            commentLoadingButton.setTranslationY(0f);
            commentLoadingButton.setOnClickListener(MainActivity.this);
            commentLoadingButton.setContentDescription(commentLoadingOriginalDescription);
            if (image != null && commentLoadingOriginalDrawable != null) {
                image.setImageDrawable(commentLoadingOriginalDrawable);
            }
        }
        commentLoadingButton = null;
        commentLoadingOriginalDrawable = null;
        commentLoadingOriginalDescription = null;
        commentLoadingTrack = null;
        commentMorphDone = false;
    }

    /** 长按播放键：后台拉取当前歌曲评论，结果回到主线程展示。 */
    private void fetchComments(final Track track) {
        if (track == null) {
            return;
        }
        designStyle = PlayerPreferences.getDesignStyle(this);
        // 周杰伦 / 王力宏的版权在腾讯系，网易云经常搜不到歌曲 id，改走 QQ 评论。
        if (isQQCopyrightArtist(track)) {
            commentsExecutor.execute(new QQCommentsLoadTask(track));
            return;
        }
        commentsExecutor.execute(new CommentsLoadTask(track));
    }

    /** 腾讯系版权歌手：评论优先走 QQ 音乐。 */
    private static boolean isQQCopyrightArtist(Track track) {
        if (track == null) {
            return false;
        }
        String artist = track.artist == null ? "" : track.artist;
        String normalized = normalizeMatch(artist);
        return artist.indexOf("周杰伦") >= 0 || artist.indexOf("周杰倫") >= 0
                || artist.indexOf("王力宏") >= 0 || normalized.indexOf("jaychou") >= 0
                || normalized.indexOf("leehom") >= 0;
    }

    /** 后台取评论：先确定网易云歌曲 id，再请求评论列表；失败也回主线程提示。 */
    private final class CommentsLoadTask implements Runnable {
        private final Track track;

        CommentsLoadTask(Track track) {
            this.track = track;
        }

        @Override
        public void run() {
            String id = null;
            List<Comment> comments = null;
            String favorite = "";
            try {
                id = neteaseIdFor(track);
                if (id == null || id.length() == 0) {
                    id = searchNeteaseId(track);
                }
                if (id != null && id.length() > 0) {
                    comments = requestNeteaseComments(id);
                }
                favorite = favoriteTextFor(track, id);
            } catch (Exception e) {
                Log.d(TAG, "拉取在线评论失败", e);
                comments = null;
            }
            mainHandler.post(new CommentsResultTask(comments,
                    id != null && id.length() > 0, favorite));
        }
    }

    /** 评论请求结束：没有歌曲 id 时单独提示，其余失败或空列表统一提示。 */
    private final class CommentsResultTask implements Runnable {
        private final List<Comment> comments;
        private final boolean hasTrackId;
        private final String favorite;

        CommentsResultTask(List<Comment> comments, boolean hasTrackId, String favorite) {
            this.comments = comments;
            this.hasTrackId = hasTrackId;
            this.favorite = favorite;
        }

        @Override
        public void run() {
            boolean stillLoading = commentLoadingButton != null;
            stopCommentLoadingAnimation();
            hideCommentsLoading();
            if (!stillLoading || isFinishing() || isDestroyed()) {
                return;
            }
            if (!hasTrackId) {
                Toast.makeText(MainActivity.this, R.string.comments_no_song,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            if (comments == null || comments.isEmpty()) {
                Toast.makeText(MainActivity.this, R.string.comments_empty,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            showCommentsDialog(comments, favorite);
        }
    }

    /** QQ 搜索结果：songmid 用于标识，songid 是评论接口实际需要的数字 topid。 */
    private static final class QQSongInfo {
        private final String songmid;
        private final String songid;

        QQSongInfo(String songmid, String songid) {
            this.songmid = songmid == null ? "" : songmid;
            this.songid = songid == null ? "" : songid;
        }
    }

    /** QQ 评论结果：同时带上「是否搜到歌曲」，用于区分无歌曲与无评论。 */
    private static final class QQCommentsResult {
        private final boolean songFound;
        private final List<Comment> comments;
        private final String favorite;

        QQCommentsResult(boolean songFound, List<Comment> comments, String favorite) {
            this.songFound = songFound;
            this.comments = comments;
            this.favorite = favorite;
        }
    }

    /** 后台请求 QQ 音乐评论（搜歌曲 + 拉评论），结果回主线程。 */
    private final class QQCommentsLoadTask implements Runnable {
        private final Track track;

        QQCommentsLoadTask(Track track) {
            this.track = track;
        }

        @Override
        public void run() {
            QQCommentsResult result = null;
            try {
                result = fetchQQComments(track);
            } catch (Exception e) {
                Log.d(TAG, "拉取 QQ 评论失败", e);
                result = null;
            }
            mainHandler.post(new QQCommentsResultTask(result));
        }
    }

    /** QQ 评论请求结束：搜不到歌曲、没有评论或展示统一评论浮层。 */
    private final class QQCommentsResultTask implements Runnable {
        private final QQCommentsResult result;

        QQCommentsResultTask(QQCommentsResult result) {
            this.result = result;
        }

        @Override
        public void run() {
            boolean stillLoading = commentLoadingButton != null;
            stopCommentLoadingAnimation();
            hideCommentsLoading();
            if (!stillLoading || isFinishing() || isDestroyed()) {
                return;
            }
            if (result == null || !result.songFound) {
                Toast.makeText(MainActivity.this, R.string.comments_qq_no_song,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            if (result.comments == null || result.comments.isEmpty()) {
                Toast.makeText(MainActivity.this, R.string.comments_empty,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            showCommentsDialog(result.comments, result.favorite);
        }
    }

    /**
     * 已经是网易云曲目时直接取 id：歌单曲目的地址是
     * {@code lxmc://song/<平台>/<歌曲 id>}，网易云直链则带 {@code ?id=}。
     * 取不到（本地曲目、其它平台）时返回 null，交给搜索接口。
     */
    private static String neteaseIdFor(Track track) {
        if (track == null || track.uri == null) {
            return null;
        }
        Uri uri = track.uri;
        if (LxPlaylist.SCHEME.equals(uri.getScheme())) {
            // lxmc://song/<平台>/<id>：song 是 authority，path 只有平台与 id 两段
            List<String> segments = uri.getPathSegments();
            if ("song".equals(uri.getAuthority()) && segments.size() >= 2
                    && isNeteaseSource(segments.get(0)) && isDigits(segments.get(1))) {
                return segments.get(1);
            }
            return null;
        }
        String text = uri.toString();
        if (text.indexOf("music.163.com") >= 0 || text.indexOf("163.com") >= 0) {
            String id = uri.getQueryParameter("id");
            if (id != null && id.endsWith(".mp3")) {
                id = id.substring(0, id.length() - 4);
            }
            if (isDigits(id)) {
                return id;
            }
        }
        return null;
    }

    /**
     * 本地或其它平台的曲目：用「歌名 + 歌手」在网易云搜索，取最匹配结果的 id。
     *
     * <p>本地歌曲没有网易云地址，只能搜索。先按「歌名 歌手」取前 10 条并按
     * 标题 / 歌手匹配度打分；没有结果时退回只用歌名、再退回只用歌手，
     * 避免第一首恰好是翻唱或同名歌曲时评论也跟错。</p>
     */
    private static String searchNeteaseId(Track track) {
        String title = track.title == null ? "" : track.title.trim();
        String artist = track.artist == null ? "" : track.artist.trim();
        if (title.length() == 0 && artist.length() == 0) {
            return null;
        }
        String keyword = title;
        if (artist.length() > 0) {
            keyword = title.length() > 0 ? title + " " + artist : artist;
        }
        String id = searchNeteaseId(keyword, title, artist);
        if (id == null && title.length() > 0 && artist.length() > 0) {
            // 带上歌手可能搜不到（别名 / 合唱 / 标点差异）：只用歌名再试一次
            id = searchNeteaseId(title, title, "");
        }
        return id;
    }

    /** 按关键词搜索网易云，并从结果中挑标题 / 歌手最匹配的一条。 */
    private static String searchNeteaseId(String keyword, String title, String artist) {
        try {
            if (keyword == null || keyword.length() == 0) {
                return null;
            }
            String url = NETEASE_BASE_URL + "/api/search/get/web?s="
                    + URLEncoder.encode(keyword, "UTF-8") + "&type=1&limit=10";
            String body = neteaseHttpGet(url);
            if (body.length() == 0) {
                return null;
            }
            JSONObject result = new JSONObject(body).optJSONObject("result");
            if (result == null) {
                return null;
            }
            JSONArray songs = result.optJSONArray("songs");
            if (songs == null || songs.length() == 0) {
                return null;
            }
            String targetTitle = normalizeMatch(title);
            String targetArtist = normalizeMatch(artist);
            String bestId = null;
            int bestScore = -1;
            for (int i = 0; i < songs.length(); i++) {
                JSONObject song = songs.optJSONObject(i);
                if (song == null) {
                    continue;
                }
                long id = song.optLong("id", 0L);
                if (id <= 0L) {
                    continue;
                }
                String itemTitle = normalizeMatch(song.optString("name", ""));
                String itemArtist = normalizeMatch(neteaseArtistNames(song));
                int score = 0;
                if (targetTitle.length() > 0 && itemTitle.length() > 0) {
                    if (targetTitle.equals(itemTitle)) {
                        score += 4;
                    } else if (itemTitle.indexOf(targetTitle) >= 0
                            || targetTitle.indexOf(itemTitle) >= 0) {
                        score += 2;
                    }
                }
                if (targetArtist.length() > 0 && itemArtist.length() > 0
                        && (itemArtist.indexOf(targetArtist) >= 0
                                || targetArtist.indexOf(itemArtist) >= 0)) {
                    score += 2;
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestId = String.valueOf(id);
                }
            }
            return bestId;
        } catch (Exception e) {
            Log.d(TAG, "搜索网易云歌曲失败", e);
            return null;
        }
    }

    /** 网易云搜索结果的歌手列表拼成文本（兼容多歌手）。 */
    private static String neteaseArtistNames(JSONObject song) {
        JSONArray artists = song.optJSONArray("artists");
        if (artists == null || artists.length() == 0) {
            return song.optString("artist", "");
        }
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < artists.length(); i++) {
            JSONObject artist = artists.optJSONObject(i);
            String name = artist == null ? "" : artist.optString("name", "");
            if (name.length() == 0) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append('/');
            }
            builder.append(name);
        }
        return builder.toString();
    }

    /** QQ 评论：先按「歌名 + 歌手」搜歌曲，再拉评论列表。 */
    private QQCommentsResult fetchQQComments(Track track) {
        QQSongInfo song = searchQQSong(track);
        if (song == null) {
            return new QQCommentsResult(false, null, "");
        }
        // 实测评论接口的 topid 要用数字 songid；songmid 只作为兜底。
        String topid = song.songid.length() > 0 ? song.songid : song.songmid;
        return new QQCommentsResult(true, requestQQComments(topid),
                requestQQFavCount(song.songid));
    }

    /** 搜索 QQ 音乐，取最匹配的 songmid 与数字 songid；失败返回 null。 */
    private static QQSongInfo searchQQSong(Track track) {
        try {
            String title = track.title == null ? "" : track.title.trim();
            String artist = track.artist == null ? "" : track.artist.trim();
            String keyword = title;
            if (artist.length() > 0) {
                keyword = title.length() > 0 ? title + " " + artist : artist;
            }
            if (keyword.length() == 0) {
                return null;
            }
            String url = "https://c.y.qq.com/soso/fcgi-bin/search_for_qq_cp"
                    + "?format=json&p=1&n=10&cr=1&new_json=1&platform=yqq.json&w="
                    + URLEncoder.encode(keyword, "UTF-8");
            JSONObject root = qqJson(qqHttpGet(url));
            if (root == null) return null;
            JSONObject data = root.optJSONObject("data");
            JSONObject song = data == null ? null : data.optJSONObject("song");
            JSONArray list = song == null ? null : song.optJSONArray("list");
            if (list == null || list.length() == 0) return null;
            JSONObject best = null;
            int bestScore = -1;
            String wantedTitle = normalizeMatch(title);
            String wantedArtist = normalizeMatch(artist);
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                String itemTitle = normalizeMatch(item.optString("songname",
                        item.optString("name", item.optString("title", ""))));
                String itemArtist = normalizeMatch(qqSingerNames(item.optJSONArray("singer")));
                int score = 0;
                if (wantedTitle.length() > 0 && itemTitle.equals(wantedTitle)) score += 4;
                else if (wantedTitle.length() > 0 && itemTitle.contains(wantedTitle)) score += 2;
                if (wantedArtist.length() > 0 && itemArtist.contains(wantedArtist)) score += 3;
                if (item.optBoolean("isonly", false)) score += 1;
                if (score > bestScore) {
                    bestScore = score;
                    best = item;
                }
            }
            if (best == null) return null;
            String songmid = best.optString("songmid", best.optString("mid", "")).trim();
            String songid = best.optString("songid", "").trim();
            if (songid.length() == 0) {
                long id = best.optLong("songid", best.optLong("id", 0L));
                if (id > 0L) songid = String.valueOf(id);
            }
            if (songmid.length() == 0 && songid.length() == 0) return null;
            return new QQSongInfo(songmid, songid);
        } catch (Exception e) {
            Log.d(TAG, "QQ 音乐搜索失败", e);
            return null;
        }
    }

    private static String qqSingerNames(JSONArray singers) {
        if (singers == null) return "";
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < singers.length(); i++) {
            JSONObject singer = singers.optJSONObject(i);
            String name = singer == null ? "" : singer.optString("name", "");
            if (name.length() == 0) continue;
            if (builder.length() > 0) builder.append('/');
            builder.append(name);
        }
        return builder.toString();
    }

    /** 歌曲收藏量：优先网易云红心数，取不到再用 QQ 音乐收藏数。 */
    private static String favoriteTextFor(Track track, String neteaseId) {
        if (neteaseId != null && neteaseId.length() > 0) {
            String netease = requestNeteaseFavCount(neteaseId);
            if (netease.length() > 0) {
                return netease;
            }
        }
        try {
            QQSongInfo song = searchQQSong(track);
            if (song != null && song.songid.length() > 0) {
                return requestQQFavCount(song.songid);
            }
        } catch (Exception e) {
            Log.d(TAG, "获取 QQ 收藏量失败", e);
        }
        return "";
    }

    /** 网易云歌曲红心数量；接口不可用或为 0 时返回空字符串。 */
    private static String requestNeteaseFavCount(String id) {
        try {
            String body = neteaseHttpGet(NETEASE_BASE_URL
                    + "/api/song/red/count?id=" + URLEncoder.encode(id, "UTF-8"));
            if (body.length() == 0) {
                return "";
            }
            JSONObject root = new JSONObject(body);
            JSONObject data = root.optJSONObject("data");
            if (data == null) {
                return "";
            }
            long count = data.optLong("count", 0L);
            if (count <= 0L) {
                return "";
            }
            String desc = data.optString("countDesc", "").trim();
            return desc.length() > 0 ? desc : String.valueOf(count);
        } catch (Exception e) {
            return "";
        }
    }

    /** QQ 音乐收藏数：返回接口给出的 "5700w+" 这类展示文本。 */
    private static String requestQQFavCount(String songid) {
        if (songid == null || songid.length() == 0) {
            return "";
        }
        try {
            JSONObject param = new JSONObject();
            param.put("v_songId", new JSONArray().put(Long.parseLong(songid)));
            JSONObject req = new JSONObject();
            req.put("module", "music.musicasset.SongFavRead");
            req.put("method", "GetSongFansNumberById");
            req.put("param", param);
            JSONObject data = new JSONObject();
            data.put("req", req);
            String url = "https://u.y.qq.com/cgi-bin/musicu.fcg?data="
                    + URLEncoder.encode(data.toString(), "UTF-8");
            JSONObject root = qqJson(qqHttpGet(url));
            JSONObject response = root == null ? null : root.optJSONObject("req");
            JSONObject body = response == null ? null : response.optJSONObject("data");
            if (body == null) {
                return "";
            }
            JSONObject show = body.optJSONObject("m_show");
            String text = show == null ? "" : show.optString(songid, "").trim();
            if (text.length() > 0) {
                return text;
            }
            JSONObject numbers = body.optJSONObject("m_numbers");
            long count = numbers == null ? 0L : numbers.optLong(songid, 0L);
            return count > 0L ? String.valueOf(count) : "";
        } catch (Exception e) {
            Log.d(TAG, "获取 QQ 收藏量失败 songid=" + songid, e);
            return "";
        }
    }

    /** 按 topid（数字 songid）分页拉取 QQ 评论；接口每页实际上限为 10 条。 */
    private static List<Comment> requestQQComments(String topid) {
        try {
            List<Comment> comments = new ArrayList<Comment>();
            int maxPages = 10;
            for (int page = 0; page < maxPages && comments.size() < COMMENTS_LIMIT; page++) {
                String url = "https://c.y.qq.com/base/fcgi-bin/fcg_global_comment_h5.fcg"
                        + "?g_tk=5381&loginUin=0&hostUin=0&format=json&inCharset=utf8"
                        + "&outCharset=07&notice=0&platform=yqq.json&needNewCode=0"
                        + "&cid=205360772&reqtype=2&biztype=1&topid="
                        + URLEncoder.encode(topid, "UTF-8")
                        + "&cmd=8&needmusiccrit=0&pagenum=" + page + "&pagesize=10";
                JSONObject root = qqJson(qqHttpGet(url));
                if (root == null) {
                    if (page == 0) {
                        return null;
                    }
                    break;
                }
                if (page == 0) {
                    JSONObject hot = root.optJSONObject("hot_comment");
                    appendQQComments(hot == null ? null : hot.optJSONArray("commentlist"),
                            comments);
                }
                JSONObject comment = root.optJSONObject("comment");
                JSONArray list = comment == null ? null : comment.optJSONArray("commentlist");
                if (list == null || list.length() == 0) {
                    break;
                }
                appendQQComments(list, comments);
            }
            return comments;
        } catch (Exception e) {
            Log.d(TAG, "请求 QQ 评论失败 topid=" + topid + " error=" + e);
            return null;
        }
    }

    private static void appendQQComments(JSONArray list, List<Comment> comments) {
        if (list == null) {
            return;
        }
        for (int i = 0; i < list.length() && comments.size() < COMMENTS_LIMIT; i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) {
                continue;
            }
            String content = item.optString("rootcommentcontent", "").trim();
            if (content.length() == 0) {
                content = item.optString("content", "").trim();
            }
            if (content.length() == 0) {
                continue;
            }
            String nickname = item.optString("nick", "").trim();
            if (nickname.length() == 0) {
                nickname = item.optString("nickname", "").trim();
            }
            String avatarUrl = item.optString("avatarurl", "").trim();
            int likedCount = item.optInt("praisenum", 0);
            String date = item.optString("commenttime", "");
            if (date.length() == 0) date = item.optString("time", "");
            Comment value = new Comment(nickname, avatarUrl, content, likedCount,
                    formatCommentDate(date));
            if (!containsComment(comments, value)) {
                comments.add(value);
            }
        }
    }

    /** QQ 接口的 GET 请求：PC UA + y.qq.com Referer，失败返回 null。 */
    private static byte[] qqHttpGetBytes(String url) {
        HttpURLConnection connection = null;
        InputStream stream = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(COMMENTS_TIMEOUT_MS);
            connection.setReadTimeout(COMMENTS_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", QQ_PC_USER_AGENT);
            connection.setRequestProperty("Referer", QQ_REFERER);
            connection.setRequestProperty("Accept", "application/json, text/plain, */*");
            connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            connection.setRequestProperty("Accept-Encoding", "identity");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                return null;
            }
            stream = connection.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = stream.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            return buffer.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (Exception ignored) {
                }
            }
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** QQ 接口正文：兼容 UTF-8 / GBK，失败返回空串。 */
    private static String qqHttpGet(String url) {
        byte[] data = qqHttpGetBytes(url);
        if (data == null || data.length == 0) {
            return "";
        }
        return LxMediaFetcher.decodeText(data);
    }

    /** 解析 QQ 返回的 JSON；个别接口会带 JSONP 外壳，取首尾大括号再试一次。 */
    private static JSONObject qqJson(String body) {
        if (body == null || body.length() == 0) {
            return null;
        }
        try {
            return new JSONObject(body);
        } catch (Exception ignored) {
        }
        int start = body.indexOf('{');
        int end = body.lastIndexOf('}');
        if (start >= 0 && end > start) {
            try {
                return new JSONObject(body.substring(start, end + 1));
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    /** 请求评论接口并解析出精彩评论与最新评论（同一作者的同一条内容只保留一次）。 */
    private static List<Comment> requestNeteaseComments(String id) {
        try {
            String url = NETEASE_BASE_URL + "/api/v1/resource/comments/R_SO_4_" + id
                    + "?limit=" + COMMENTS_LIMIT + "&offset=0";
            String body = neteaseHttpGet(url);
            if (body.length() == 0) {
                return null;
            }
            JSONObject root = new JSONObject(body);
            List<Comment> comments = new ArrayList<Comment>();
            appendComments(root.optJSONArray("hotComments"), comments);
            appendComments(root.optJSONArray("comments"), comments);
            return comments;
        } catch (Exception e) {
            Log.d(TAG, "请求网易云评论失败 id=" + id + " error=" + e);
            return null;
        }
    }

    /** 解析一个评论数组：没有内容或已经在列表里的条目跳过。 */
    private static void appendComments(JSONArray array, List<Comment> out) {
        if (array == null) {
            return;
        }
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) {
                continue;
            }
            String content = item.optString("content", "").trim();
            if (content.length() == 0) {
                continue;
            }
            JSONObject user = item.optJSONObject("user");
            String nickname = user == null ? "" : user.optString("nickname", "").trim();
            String avatarUrl = user == null ? "" : user.optString("avatarUrl", "");
            int likedCount = item.optInt("likedCount", 0);
            long timestamp = item.optLong("time", 0L);
            Comment comment = new Comment(nickname, avatarUrl, content, likedCount,
                    formatCommentDate(timestamp));
            if (!containsComment(out, comment)) {
                out.add(comment);
            }
        }
    }

    private static boolean containsComment(List<Comment> list, Comment comment) {
        for (int i = 0; i < list.size(); i++) {
            Comment item = list.get(i);
            if (item.nickname.equals(comment.nickname) && item.content.equals(comment.content)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 评论相关的 GET 请求：固定 {@link #COMMENTS_TIMEOUT_MS} 超时，带 UA 与
     * 网易云要求的 Referer；任何失败都返回 null，不抛异常。
     */
    private static byte[] neteaseHttpGetBytes(String url) {
        HttpURLConnection connection = null;
        InputStream stream = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(COMMENTS_TIMEOUT_MS);
            connection.setReadTimeout(COMMENTS_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                            + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
            connection.setRequestProperty("Referer", NETEASE_REFERER);
            connection.setRequestProperty("Accept", "application/json, text/plain, */*");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                return null;
            }
            stream = connection.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = stream.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            return buffer.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (Exception ignored) {
                }
            }
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** 以 UTF-8 取回文本；请求失败时返回空串。 */
    private static String neteaseHttpGet(String url) {
        byte[] data = neteaseHttpGetBytes(url);
        if (data == null || data.length == 0) {
            return "";
        }
        try {
            return new String(data, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean isNeteaseSource(String source) {
        if (source == null) {
            return false;
        }
        String value = source.trim().toLowerCase(Locale.US);
        return "wy".equals(value) || "netease".equals(value) || "163".equals(value);
    }

    private static boolean isDigits(String value) {
        if (value == null || value.length() == 0) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private GradientDrawable downloadIconDrawable() {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.md3_surface_high));
        bg.setCornerRadius(dp(14));
        bg.setStroke(Math.max(1, Math.round(dp(1))),
                getColor(R.color.md3_outline_variant));
        return bg;
    }

    private void showCommentMoreMenu(final Track track) {
        if (track == null) return;
        String qualityCode = currentSongQuality == null
                ? PlayerPreferences.getLxQuality(this) : currentSongQuality;
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.comments_more)
                .setItems(new String[]{
                        getString(R.string.comments_download),
                        getString(R.string.comments_quality, qualityLabel(qualityCode)),
                        getString(R.string.comments_ask_ai),
                        getString(R.string.comments_watch_mv)
                }, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        if (which == 0) {
                            showDownloadQualityDialog(track);
                        } else if (which == 1) {
                            showPlaybackQualityDialog(track);
                        } else if (which == 2) {
                            showAiAboutSong(track);
                        } else {
                            watchMv(track);
                        }
                    }
                })
                .setNegativeButton(R.string.lx_download_cancel, null)
                .show();
    }

    /** 评论“更多”里的一次性音质覆盖：只影响当前这首，不写回设置。 */
    private void showPlaybackQualityDialog(final Track track) {
        if (track == null) return;
        final String[] codes = {"128k", "320k", "flac", "flac24bit", "master"};
        String[] labels = {
                getString(R.string.lx_quality_128),
                getString(R.string.lx_quality_320),
                getString(R.string.lx_quality_flac),
                getString(R.string.lx_quality_hires),
                getString(R.string.lx_quality_master)
        };
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.comments_quality_title)
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        hideCommentsDialog();
                        replayCurrentWithQuality(track, codes[which]);
                    }
                })
                .setNegativeButton(R.string.lx_download_cancel, null)
                .show();
    }

    private void replayCurrentWithQuality(final Track track, String quality) {
        if (track == null) return;
        if (player == null || !player.hasTrack()
                || player.getCurrentTrack() == null
                || player.getCurrentTrack().id != track.id) {
            Toast.makeText(this, R.string.lx_playlist_missing, Toast.LENGTH_SHORT).show();
            return;
        }
        org.json.JSONObject info = LxPlaylist.infoFor(this, track);
        if (info == null) {
            Toast.makeText(this, R.string.comments_quality_local, Toast.LENGTH_SHORT).show();
            return;
        }
        int index = player.getCurrentIndex();
        clearCrossfadePreload();
        resolveValidationToken++;
        pendingResolveTrack = track;
        pendingResolveIndex = index;
        pendingAutoAdvance = false;
        pendingResolveInfo = info;
        pendingResolveQuality = quality;
        pendingResolveFromKugou = false;
        currentSongQuality = quality;
        showTransientStatus(getString(R.string.lx_playlist_resolving));
        requestMedia(track, info);
        startLoadingAnimation();
        ensureResolveEngine();
        requestResolve(info, quality);
    }

    private String qualityLabel(String code) {
        if ("128k".equals(code)) return getString(R.string.lx_quality_128);
        if ("flac".equals(code)) return getString(R.string.lx_quality_flac);
        if ("flac24bit".equals(code)) return getString(R.string.lx_quality_hires);
        if ("master".equals(code)) return getString(R.string.lx_quality_master);
        return getString(R.string.lx_quality_320);
    }

    private void watchMv(final Track track) {
        if (track == null) return;
        hideCommentsDialog();
        final android.app.ProgressDialog progress = new android.app.ProgressDialog(this);
        progress.setMessage(getString(R.string.mv_searching));
        progress.setCancelable(false);
        progress.show();
        BiliApiHelper.search(this, track.title, track.artist,
                new BiliApiHelper.SearchCallback() {
                    @Override
                    public void onFinished(java.util.List<BiliApiHelper.MvItem> items,
                            String error) {
                        progress.dismiss();
                        if (isFinishing() || isDestroyed()) return;
                        if (error != null && error.length() > 0) {
                            Toast.makeText(MainActivity.this,
                                    getString(R.string.mv_search_failed, error),
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (items == null || items.isEmpty()) {
                            Toast.makeText(MainActivity.this,
                                    getString(R.string.mv_search_failed, "没有结果"),
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (PlayerPreferences.isMvAutoBest(MainActivity.this)) {
                            playMvItem(items.get(0));
                        } else {
                            String[] labels = new String[items.size()];
                            for (int i = 0; i < items.size(); i++) {
                                BiliApiHelper.MvItem mv = items.get(i);
                                labels[i] = mv.title + " · " + mv.author;
                            }
                            final java.util.List<BiliApiHelper.MvItem> choices = items;
                            new android.app.AlertDialog.Builder(MainActivity.this)
                                    .setTitle(R.string.mv_choose_title)
                                    .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(android.content.DialogInterface d, int which) {
                                            playMvItem(choices.get(which));
                                        }
                                    })
                                    .setNegativeButton(R.string.lx_download_cancel, null)
                                    .show();
                        }
                    }
                });
    }

    private void playMvItem(BiliApiHelper.MvItem item) {
        final android.app.ProgressDialog progress = new android.app.ProgressDialog(this);
        progress.setMessage(getString(R.string.mv_resolving));
        progress.setCancelable(false);
        progress.show();
        BiliApiHelper.resolvePlayUrl(this, item.bvid, new BiliApiHelper.PlayCallback() {
            @Override
            public void onFinished(String url, String error) {
                progress.dismiss();
                if (isFinishing() || isDestroyed()) return;
                if (error != null && error.length() > 0 || url == null || url.length() == 0) {
                    Toast.makeText(MainActivity.this,
                            getString(R.string.mv_resolve_failed,
                                    error == null || error.length() == 0 ? "空地址" : error),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                Intent intent = new Intent(MainActivity.this, MvPlayerActivity.class);
                intent.putExtra(MvPlayerActivity.EXTRA_URL, url);
                startActivity(intent);
            }
        });
    }

    private void showAiAboutSong(final Track track) {
        if (PlayerPreferences.getAiApi(this).length() == 0
                || PlayerPreferences.getAiKey(this).length() == 0
                || PlayerPreferences.getAiModel(this).length() == 0) {
            Toast.makeText(this, R.string.ai_playlist_need_config, Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, AiSettingsActivity.class));
            return;
        }
        new AiChatDialog(this, track).show();
    }

    private void showDownloadQualityDialog(final Track track) {
        if (track == null) {
            return;
        }
        if (!LxSource.hasSource(this)) {
            Toast.makeText(this, R.string.comments_download_no_source,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final String[] codes = {"128k", "320k", "flac", "flac24bit", "master"};
        String[] labels = {
                getString(R.string.lx_quality_128),
                getString(R.string.lx_quality_320),
                getString(R.string.lx_quality_flac),
                getString(R.string.lx_quality_hires),
                getString(R.string.lx_quality_master)
        };
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.comments_download_quality)
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        String platform = "wy";
                        org.json.JSONObject info = LxPlaylist.infoFor(MainActivity.this, track);
                        if (info != null) {
                            String source = LxOnlineSearch.normalize(info.optString("source", ""));
                            if (source.length() > 0) {
                                platform = source;
                            }
                        }
                        hideCommentsDialog();
                        Intent intent = new Intent(MainActivity.this, LxSearchActivity.class);
                        String artist = track.artist == null ? "" : track.artist.trim();
                        intent.putExtra(LxSearchActivity.EXTRA_KEYWORD,
                                artist.length() == 0 ? track.title : track.title + " " + artist);
                        intent.putExtra(LxSearchActivity.EXTRA_PLATFORM, platform);
                        intent.putExtra(LxSearchActivity.EXTRA_DOWNLOAD_QUALITY,
                                codes[which]);
                        startActivity(intent);
                    }
                })
                .setNegativeButton(R.string.lx_download_cancel, null)
                .show();
    }

    private GradientDrawable artistIconDrawable() {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.md3_surface_high));
        bg.setCornerRadius(dp(14));
        bg.setStroke(Math.max(1, Math.round(dp(1.5f))), ThemeColor.resolve(this));
        return bg;
    }

    private GradientDrawable albumIconDrawable() {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(getColor(R.color.md3_surface_high));
        bg.setCornerRadius(dp(14));
        bg.setStroke(Math.max(1, Math.round(dp(1))),
                getColor(R.color.md3_outline_variant));
        return bg;
    }

    private ImageView commentIcon(Drawable background, Bitmap image, boolean artist) {
        ImageView view = new ImageView(this);
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        view.setBackground(background);
        view.setClipToOutline(true);
        view.setImageBitmap(image);
        return view;
    }

    private View iconBlock(ImageView icon, String labelText) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams iconParams =
                new LinearLayout.LayoutParams(Math.round(dp(46)), Math.round(dp(46)));
        block.addView(icon, iconParams);

        TextView label = new TextView(this);
        String text = labelText == null ? "" : labelText.trim();
        label.setText(text.length() == 0 ? "--" : text);
        label.setTextColor(getColor(R.color.md3_text_secondary));
        label.setTextSize(9f);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                Math.round(dp(58)), LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = Math.round(dp(3));
        block.addView(label, labelParams);
        return block;
    }

    private LinearLayout.LayoutParams iconBlockParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.leftMargin = Math.round(dp(8));
        return params;
    }

    private void openArtistSongs(Track track) {
        if (track == null || track.artist == null || track.artist.trim().length() == 0) {
            Toast.makeText(this, R.string.comments_artist_unavailable,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        hideCommentsDialog();
        Intent intent = new Intent(this, SearchActivity.class);
        intent.putExtra(SearchActivity.EXTRA_ARTIST, track.artist);
        startActivity(intent);
    }

    private void openAlbumSongs(Track track) {
        if (track == null || track.album == null || track.album.trim().length() == 0) {
            Toast.makeText(this, R.string.comments_album_unavailable,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        hideCommentsDialog();
        Intent intent = new Intent(this, AlbumSongsActivity.class);
        intent.putExtra(AlbumSongsActivity.EXTRA_ALBUM, track.album);
        intent.putExtra(AlbumSongsActivity.EXTRA_ARTIST, track.artist);
        startActivity(intent);
    }

    private void animateCommentSheetHeight(final View content,
            final FrameLayout.LayoutParams params, int from, int to,
            final ValueAnimator[] holder) {
        if (from == to) return;
        ValueAnimator animator = ValueAnimator.ofInt(from, to);
        holder[0] = animator;
        animator.setDuration(220L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                params.height = (Integer) animation.getAnimatedValue();
                content.setLayoutParams(params);
            }
        });
        animator.start();
    }

    /** MD3 底部评论卡片：收藏量、标题、评论数 + 可滚动评论列表。 */
    private void showCommentsDialog(List<Comment> comments, String favorite) {
        hideCommentsLoading();
        if (comments == null || comments.isEmpty() || isFinishing() || isDestroyed()) {
            return;
        }
        dismissCommentsDialog();
        View container = findViewById(android.R.id.content);
        if (!(container instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) container;
        int surface = getColor(R.color.md3_surface);
        int surfaceHigh = getColor(R.color.md3_surface_high);
        int textPrimary = getColor(R.color.md3_text_primary);
        int textSecondary = getColor(R.color.md3_text_secondary);
        int primary = ThemeColor.resolve(this);
        int outline = getColor(R.color.md3_outline_variant);

        FrameLayout overlay = new FrameLayout(this);
        overlay.setClickable(true);
        overlay.setElevation(dp(24));
        overlay.setTranslationZ(dp(24));
        overlay.setOnClickListener(new CommentsOverlayClickListener());
        View scrim = new View(this);
        scrim.setBackgroundColor(0x99000000);
        scrim.setAlpha(0f);
        overlay.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        LiquidGlassView content = new LiquidGlassView(this);
        content.setOrientation(LinearLayout.VERTICAL);
        if (designStyle == PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS) {
            content.setGlassEnabled(true);
            content.setCornerRadiusDp(28f);
            content.setBackground(null);
            Track glassTrack = currentPlayingTrack();
            content.setBackdrop(coverFlow == null || glassTrack == null
                    ? null : coverFlow.getCoverBitmap(glassTrack));
        } else {
            GradientDrawable sheet = new GradientDrawable();
            sheet.setColor(surface);
            sheet.setCornerRadius(dp(28));
            sheet.setStroke(Math.max(1, Math.round(dp(1))), outline);
            content.setBackground(sheet);
        }
        content.setClipToOutline(true);
        content.setElevation(dp(16));
        content.setClickable(true);
        int edge = Math.round(dp(20));
        content.setPadding(edge, Math.round(dp(10)), edge, Math.round(dp(12)));

        View handle = new View(this);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(outline);
        handleBg.setCornerRadius(dp(2));
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams handleParams =
                new LinearLayout.LayoutParams(Math.round(dp(40)), Math.round(dp(4)));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = Math.round(dp(14));
        content.addView(handle, handleParams);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleBlock = new LinearLayout(this);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(R.string.comments_title);
        title.setTextColor(textPrimary);
        title.setTextSize(22f);
        title.setSingleLine(true);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        titleBlock.addView(title, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView count = new TextView(this);
        count.setText(getString(R.string.comments_count, comments.size()));
        count.setTextColor(textSecondary);
        count.setTextSize(12f);
        LinearLayout.LayoutParams countParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        countParams.topMargin = Math.round(dp(2));
        titleBlock.addView(count, countParams);

        TextView favoriteView = new TextView(this);
        favoriteView.setText(getString(R.string.comments_favorite,
                favorite == null || favorite.length() == 0 ? "--" : favorite));
        favoriteView.setTextColor(primary);
        favoriteView.setTextSize(13f);
        favoriteView.setTypeface(favoriteView.getTypeface(), android.graphics.Typeface.BOLD);
        favoriteView.setContentDescription(getString(R.string.comments_save_cover));
        LinearLayout.LayoutParams favoriteParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        favoriteParams.topMargin = Math.round(dp(3));
        titleBlock.addView(favoriteView, favoriteParams);
        final Track commentedTrack = currentPlayingTrack();
        favoriteView.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View view) {
                saveSongCover(commentedTrack);
                return true;
            }
        });
        header.addView(titleBlock, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Bitmap commentCover = coverFlow == null || commentedTrack == null
                ? null : coverFlow.getCoverBitmap(commentedTrack);
        String commentArtist = commentedTrack == null ? "" : commentedTrack.artist;
        String commentAlbum = commentedTrack == null ? "" : commentedTrack.album;

        LinearLayout iconGroup = new LinearLayout(this);
        iconGroup.setOrientation(LinearLayout.HORIZONTAL);
        iconGroup.setGravity(Gravity.CENTER_VERTICAL);

        ImageView moreIcon = commentIcon(downloadIconDrawable(), null, false);
        moreIcon.setImageResource(R.drawable.ic_more);
        moreIcon.setColorFilter(textPrimary);
        moreIcon.setContentDescription(getString(R.string.comments_more));
        final Track moreTrack = commentedTrack;
        moreIcon.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showCommentMoreMenu(moreTrack);
            }
        });
        iconGroup.addView(iconBlock(moreIcon, getString(R.string.comments_more)),
                iconBlockParams());

        ImageView artistIcon = commentIcon(artistIconDrawable(), commentCover, true);
        artistIcon.setContentDescription(getString(R.string.comments_artist_icon));
        ArtistImageLoader.load(artistIcon, commentArtist, commentCover);
        final ImageView artistSaveView = artistIcon;
        final Track artistTrack = commentedTrack;
        artistIcon.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openArtistSongs(artistTrack);
            }
        });
        artistIcon.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View view) {
                Drawable drawable = artistSaveView.getDrawable();
                if (!(drawable instanceof BitmapDrawable)) {
                    Toast.makeText(MainActivity.this,
                            R.string.comments_artist_unavailable,
                            Toast.LENGTH_SHORT).show();
                    return true;
                }
                Bitmap bitmap = ((BitmapDrawable) drawable).getBitmap();
                saveBitmapAsync(bitmap, "artist_"
                        + (artistTrack == null ? "" : artistTrack.artist));
                return true;
            }
        });
        iconGroup.addView(iconBlock(artistIcon, commentArtist), iconBlockParams());

        ImageView albumIcon = commentIcon(albumIconDrawable(), commentCover, false);
        albumIcon.setContentDescription(getString(R.string.comments_album_icon));
        albumIcon.setImageBitmap(commentCover);
        final Track albumTrack = commentedTrack;
        albumIcon.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openAlbumSongs(albumTrack);
            }
        });
        iconGroup.addView(iconBlock(albumIcon, commentAlbum), iconBlockParams());
        LinearLayout.LayoutParams iconGroupParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        iconGroupParams.leftMargin = Math.round(dp(6));
        header.addView(iconGroup, iconGroupParams);

        TextView close = new TextView(this);
        close.setText("×");
        close.setTextColor(primary);
        close.setTextSize(24f);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription(getString(R.string.comments_close));
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setColor(surfaceHigh);
        closeBg.setShape(GradientDrawable.OVAL);
        close.setBackground(closeBg);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                hideCommentsDialog();
            }
        });
        LinearLayout.LayoutParams closeParams =
                new LinearLayout.LayoutParams(Math.round(dp(40)), Math.round(dp(40)));
        closeParams.leftMargin = Math.round(dp(12));
        header.addView(close, closeParams);
        content.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        ListView list = new ListView(this);
        list.setDivider(new ColorDrawable(outline));
        list.setDividerHeight(Math.max(1, Math.round(dp(1))));
        list.setBackgroundColor(Color.TRANSPARENT);
        list.setAdapter(new CommentAdapter(comments));
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        listParams.topMargin = Math.round(dp(8));
        content.addView(list, listParams);

        int bottomInset = 0;
        WindowInsets insets = getWindow().getDecorView().getRootWindowInsets();
        if (insets != null) {
            bottomInset = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                    : insets.getSystemWindowInsetBottom();
        }
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int sheetHeight = Math.max(Math.round(dp(240)), Math.round(screenHeight * 0.86f));
        FrameLayout.LayoutParams contentParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, sheetHeight, Gravity.BOTTOM);
        contentParams.leftMargin = Math.round(dp(12));
        contentParams.rightMargin = Math.round(dp(12));
        contentParams.bottomMargin = Math.round(dp(12)) + bottomInset;
        overlay.addView(content, contentParams);
        group.addView(overlay, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        final int collapsedHeight = sheetHeight;
        final int fullHeight = Math.max(collapsedHeight,
                screenHeight - bottomInset - Math.round(dp(12)));
        final ValueAnimator[] sheetAnimator = new ValueAnimator[1];
        final float[] downY = new float[1];
        final int[] startHeight = new int[1];
        list.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    downY[0] = event.getY();
                    startHeight[0] = contentParams.height;
                    if (sheetAnimator[0] != null) {
                        sheetAnimator[0].cancel();
                        sheetAnimator[0] = null;
                    }
                } else if (action == MotionEvent.ACTION_MOVE) {
                    float delta = event.getY() - downY[0];
                    if (delta < 0) {
                        int height = Math.min(fullHeight,
                                startHeight[0] + Math.round(-delta));
                        if (height > contentParams.height) {
                            contentParams.height = height;
                            content.setLayoutParams(contentParams);
                        }
                    }
                } else if (action == MotionEvent.ACTION_UP
                        || action == MotionEvent.ACTION_CANCEL) {
                    int target = contentParams.height
                            > (collapsedHeight + fullHeight) / 2
                            ? fullHeight : collapsedHeight;
                    animateCommentSheetHeight(content, contentParams,
                            contentParams.height, target, sheetAnimator);
                }
                return false;
            }
        });

        commentsPanel = overlay;
        commentsContent = content;
        commentsScrim = scrim;
        content.setTranslationY(dp(48));
        content.setAlpha(0f);
        content.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(OVERLAY_EXPAND_MS)
                .setInterpolator(new DecelerateInterpolator())
                .start();
        scrim.animate().alpha(1f).setDuration(OVERLAY_EXPAND_MS)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /** 点击评论浮层空白处：反向缩小并淡出后再移除。 */
    private final class CommentsOverlayClickListener implements View.OnClickListener {
        @Override
        public void onClick(View view) {
            hideCommentsDialog();
        }
    }

    /** 关闭评论浮层（带动画）。 */
    private void hideCommentsDialog() {
        View panel = commentsPanel;
        if (panel == null) {
            return;
        }
        View content = commentsContent;
        View scrim = commentsScrim;
        commentsPanel = null;
        commentsContent = null;
        commentsScrim = null;
        if (content == null) {
            new PopupRemoveTask(panel, null).run();
            return;
        }
        content.animate()
                .translationY(dp(48))
                .alpha(0f)
                .setDuration(OVERLAY_COLLAPSE_MS)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(new PopupRemoveTask(panel, null))
                .start();
        if (scrim != null) {
            scrim.animate().alpha(0f).setDuration(OVERLAY_COLLAPSE_MS)
                    .setInterpolator(new AccelerateInterpolator()).start();
        }
    }

    /** 立即移除评论浮层（界面重建 / 销毁时用）。 */
    private void dismissCommentsDialog() {
        hideCommentsLoading();
        View panel = commentsPanel;
        commentsPanel = null;
        commentsContent = null;
        commentsScrim = null;
        if (panel != null) {
            new PopupRemoveTask(panel, null).run();
        }
    }

    /** 在代码里拼一行评论：头像 + 右侧的用户名、内容与点赞数。 */
    private View createCommentRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int paddingH = Math.round(dp(16));
        int paddingV = Math.round(dp(12));
        row.setPadding(paddingH, paddingV, paddingH, paddingV);

        int avatarSize = Math.round(dp(44));
        ImageView avatar = new ImageView(this);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable placeholder = new GradientDrawable();
        placeholder.setShape(GradientDrawable.OVAL);
        placeholder.setColor(getColor(R.color.md3_surface_highest));
        avatar.setBackground(placeholder);
        avatar.setClipToOutline(true);
        row.addView(avatar, new LinearLayout.LayoutParams(avatarSize, avatarSize));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textsParams =
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        textsParams.leftMargin = Math.round(dp(14));
        row.addView(texts, textsParams);

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        meta.setGravity(Gravity.CENTER_VERTICAL);

        TextView nickname = new TextView(this);
        nickname.setTextColor(getColor(R.color.md3_primary));
        nickname.setTextSize(13f);
        nickname.setSingleLine(true);
        nickname.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(nickname, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView date = new TextView(this);
        date.setTextColor(getColor(R.color.md3_text_secondary));
        date.setTextSize(11f);
        date.setSingleLine(true);
        LinearLayout.LayoutParams dateParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        dateParams.leftMargin = Math.round(dp(8));
        meta.addView(date, dateParams);
        texts.addView(meta, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView body = new TextView(this);
        body.setTextColor(getColor(R.color.md3_text_primary));
        body.setTextSize(15f);
        body.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bodyParams.topMargin = Math.round(dp(3));
        texts.addView(body, bodyParams);

        TextView likes = new TextView(this);
        likes.setTextColor(getColor(R.color.md3_text_secondary));
        likes.setTextSize(12f);
        LinearLayout.LayoutParams likesParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        likesParams.topMargin = Math.round(dp(4));
        texts.addView(likes, likesParams);

        row.setTag(new CommentRow(avatar, nickname, body, likes, date));
        return row;
    }

    /** 长按评论或头像：保存当前已加载的作者头像。 */
    private final class AvatarSaveListener implements View.OnLongClickListener {
        private final ImageView avatar;
        private final String avatarUrl;

        AvatarSaveListener(ImageView avatar, String avatarUrl) {
            this.avatar = avatar;
            this.avatarUrl = avatarUrl;
        }

        @Override
        public boolean onLongClick(View view) {
            Drawable drawable = avatar.getDrawable();
            if (!(drawable instanceof BitmapDrawable)) {
                Toast.makeText(MainActivity.this, R.string.comments_avatar_unavailable,
                        Toast.LENGTH_SHORT).show();
                return true;
            }
            Bitmap bitmap = ((BitmapDrawable) drawable).getBitmap();
            saveBitmapAsync(bitmap, "avatar_" + (avatarUrl == null ? "" : avatarUrl));
            return true;
        }
    }

    private void saveSongCover(Track track) {
        if (coverFlow == null || track == null) {
            Toast.makeText(this, R.string.comments_cover_unavailable,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        Bitmap bitmap = coverFlow.getCoverBitmap(track);
        if (bitmap == null) {
            Toast.makeText(this, R.string.comments_cover_unavailable,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        saveBitmapAsync(bitmap, "cover_" + track.title);
    }

    private void saveBitmapAsync(Bitmap bitmap, String name) {
        Bitmap copy;
        try {
            copy = bitmap.copy(Bitmap.Config.ARGB_8888, false);
        } catch (Exception e) {
            copy = null;
        }
        if (copy == null) {
            Toast.makeText(this, R.string.comments_save_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        AVATAR_EXECUTOR.execute(new SaveImageTask(copy, name));
    }

    private final class SaveImageTask implements Runnable {
        private final Bitmap bitmap;
        private final String name;

        SaveImageTask(Bitmap bitmap, String name) {
            this.bitmap = bitmap;
            this.name = name;
        }

        @Override
        public void run() {
            String location = null;
            try {
                location = saveBitmapToStorage(bitmap, name);
            } catch (Exception e) {
                Log.d(TAG, "保存图片失败", e);
            } finally {
                bitmap.recycle();
            }
            final String saved = location;
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (saved == null) {
                        Toast.makeText(MainActivity.this, R.string.comments_save_failed,
                                Toast.LENGTH_SHORT).show();
                    } else if ("相册".equals(saved)) {
                        Toast.makeText(MainActivity.this, R.string.comments_save_success,
                                Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(MainActivity.this,
                                getString(R.string.comments_save_success_path, saved),
                                Toast.LENGTH_LONG).show();
                    }
                }
            });
        }
    }

    private String saveBitmapToStorage(Bitmap bitmap, String name) throws Exception {
        String fileName = safeImageName(name) + "_" + System.currentTimeMillis() + ".jpg";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CoverFlow");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
            Uri uri = getContentResolver().insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                return null;
            }
            OutputStream stream = getContentResolver().openOutputStream(uri);
            if (stream == null) {
                getContentResolver().delete(uri, null, null);
                return null;
            }
            try {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, stream);
            } finally {
                stream.close();
            }
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            getContentResolver().update(uri, values, null, null);
            return "相册";
        }
        File pictures = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
        if (pictures == null) {
            return null;
        }
        File directory = new File(pictures, "CoverFlow");
        if (!directory.exists() && !directory.mkdirs()) {
            return null;
        }
        File file = new File(directory, fileName);
        FileOutputStream stream = new FileOutputStream(file);
        try {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, stream);
        } finally {
            stream.close();
        }
        return file.getAbsolutePath();
    }

    private static String safeImageName(String name) {
        String value = name == null ? "image" : name.trim();
        value = value.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        if (value.length() == 0) {
            value = "image";
        }
        return value.length() > 40 ? value.substring(0, 40) : value;
    }

    /** 异步加载评论头像：结果回来时该行已经换成别的评论就丢弃。 */
    private void loadAvatar(ImageView view, String url) {
        view.setTag(url);
        view.setImageDrawable(null);
        if (url == null || url.length() == 0) {
            return;
        }
        AVATAR_EXECUTOR.execute(new AvatarLoadTask(view, url));
    }

    private final class AvatarLoadTask implements Runnable {
        private final ImageView view;
        private final String url;

        AvatarLoadTask(ImageView view, String url) {
            this.view = view;
            this.url = url;
        }

        @Override
        public void run() {
            Bitmap bitmap = null;
            try {
                String lower = url.toLowerCase(Locale.US);
                byte[] data = lower.indexOf("qq.com") >= 0 || lower.indexOf("qlogo.cn") >= 0
                        ? qqHttpGetBytes(url) : neteaseHttpGetBytes(url);
                if (data != null && data.length > 0) {
                    bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
                }
            } catch (Exception e) {
                Log.d(TAG, "评论头像加载失败", e);
            }
            if (bitmap == null) {
                return;
            }
            mainHandler.post(new AvatarApplyTask(view, url, bitmap));
        }
    }

    private final class AvatarApplyTask implements Runnable {
        private final ImageView view;
        private final String url;
        private final Bitmap bitmap;

        AvatarApplyTask(ImageView view, String url, Bitmap bitmap) {
            this.view = view;
            this.url = url;
            this.bitmap = bitmap;
        }

        @Override
        public void run() {
            if (isFinishing() || isDestroyed() || !url.equals(view.getTag())) {
                bitmap.recycle();
                return;
            }
            view.setImageBitmap(bitmap);
        }
    }

    /** 一条网易云评论（只保留界面需要的字段）。 */
    private static final class Comment {
        private final String nickname;
        private final String avatarUrl;
        private final String content;
        private final int likedCount;
        private final String date;

        Comment(String nickname, String avatarUrl, String content, int likedCount,
                String date) {
            this.nickname = nickname == null ? "" : nickname;
            this.avatarUrl = avatarUrl == null ? "" : avatarUrl;
            this.content = content == null ? "" : content;
            this.likedCount = likedCount;
            this.date = date == null ? "" : date;
        }
    }

    /** 评论时间：兼容毫秒、秒和接口直接返回的日期文本。 */
    private static String formatCommentDate(long timestamp) {
        if (timestamp <= 0L) return "";
        if (timestamp < 100000000000L) timestamp *= 1000L;
        return new SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
                .format(new Date(timestamp));
    }

    private static String formatCommentDate(String raw) {
        if (raw == null) return "";
        String text = raw.trim();
        if (text.length() == 0) return "";
        try {
            long value = Long.parseLong(text);
            return formatCommentDate(value);
        } catch (Exception ignored) {
        }
        if (text.length() > 10) {
            text = text.substring(0, 10);
        }
        return text;
    }

    /** 评论行内的控件，ListView 回收时复用。 */
    private static final class CommentRow {
        private final ImageView avatar;
        private final TextView nickname;
        private final TextView content;
        private final TextView likes;
        private final TextView date;

        CommentRow(ImageView avatar, TextView nickname, TextView content, TextView likes,
                TextView date) {
            this.avatar = avatar;
            this.nickname = nickname;
            this.content = content;
            this.likes = likes;
            this.date = date;
        }
    }

    /** 评论列表的适配器：头像、用户名、内容与点赞数。 */
    private final class CommentAdapter extends BaseAdapter {
        private final List<Comment> items;

        CommentAdapter(List<Comment> items) {
            this.items = items;
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Comment getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null || !(view.getTag() instanceof CommentRow)) {
                view = createCommentRow();
            }
            CommentRow row = (CommentRow) view.getTag();
            Comment item = items.get(position);
            row.nickname.setText(item.nickname.length() == 0
                    ? getString(R.string.comments_anonymous) : item.nickname);
            row.content.setText(item.content);
            row.date.setText(item.date);
            row.date.setVisibility(item.date.length() == 0 ? View.GONE : View.VISIBLE);
            row.likes.setText(getString(R.string.comments_like_count, item.likedCount));
            AvatarSaveListener saveListener = new AvatarSaveListener(row.avatar, item.avatarUrl);
            row.avatar.setOnLongClickListener(saveListener);
            view.setOnLongClickListener(saveListener);
            loadAvatar(row.avatar, item.avatarUrl);
            return view;
        }
    }
}
