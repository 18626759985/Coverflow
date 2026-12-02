package wza.Cover.flow;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 播放器设置（SharedPreferences）：
 * 1. 扫描的文件夹列表与「只扫描选定文件夹」开关（未启用 = 全部，启用但列表为空 = 不扫描本地）；
 * 2. 清屏播放开关（只保留封面流、播放/暂停键与设置按钮）；
 * 3. 横屏布局模式（左 3 右 1 分栏 / 封面流占满全屏的浮层）；
 * 4. 横屏分栏模式下一次展示的封面数量（7 张 / 5 张）；
 * 5. 播放顺序（默认顺序 / 随机模式，封面流与播放列表保持一致）；
 * 6. 睡眠计时（分钟数，0 = 关闭）。
 * 7. 封面间距档位（封面流里卡片之间的距离，0.55 ~ 1.6 倍）。
 * 8. 屏幕方向（跟随系统 / 固定竖屏 / 固定横屏）。
 * 9. 简洁界面（只保留封面流与歌词，点歌词暂停/播放、长按歌词进设置）。
 * 10. 隐藏状态栏（全屏显示，隐藏系统状态栏）。
 * 11. 竖屏布局（标准：顶部歌词面板 + 底部控制面板 / 浮层：封面流占满全屏）。
 * 12. 歌词设置（文字大小 / 延迟校准 / 单行歌词显示原文还是译文），
 *     在二级界面 {@link LyricsSettingsActivity} 里调整。
 * 13. 横竖屏切换动画（旋转归位 / 淡入）。
 * 14. 集成模式（屏幕上只留下封面流：点击封面翻转出播放控制面板，
 *     长按封面打开设置界面）。
 * 15. 封面大小（自定义封面流里卡片的尺寸，0.6 ~ 1.6 倍，所有布局通用）。
 * 16. 封面信息（在封面流每张封面上绘制歌曲名 / 作者 / 专辑名，
 *     开启后竖屏标准模式与横屏分栏模式不再在面板上重复显示这三项）。
 * 17. 集成模式背面板背景（纯色底板 / 封面高斯模糊 / 封面上下轴对称），
 *     见 {@link #getCoverBackBackground} 与 {@link CoverBackBackground}。
 * 18. 歌曲筛选（全部 / 只听中文歌 / 只听英文歌），见 {@link #getSongFilter}。
 * 19. 在线搜索平台（聚合 / 网易云 / 酷我 / 酷狗 / QQ / 咪咕）与音质（128k / 320k / FLAC），
 *     见 {@link #getLxPlatform} 与 {@link #getLxQuality}。
 * 20. 封面流背景（纯黑 / 自定义 HEX 颜色 / 动态跟随当前播放歌曲的封面主题色），
 *     见 {@link #getCoverFlowBackground} 与 {@link CoverFlowPalette}。
 * 21. 渲染模式（即时渲染 / 播放时渲染），见 {@link #getRenderMode}：后者在拖动与浏览时
 *     不加载真实封面与歌词，只在开始播放时统一加载，用来缓解拖动卡顿。
 * 22. 卡片透明度（0% = 完全不透明，100% = 最透明），见 {@link #getCardTransparency}。
 * 23. 全屏歌词背景（普通模糊 / 高斯模糊 / 纯色 HEX），见
 *     {@link #getFullLyricsBackground} 与 {@link #getFullLyricsBackgroundColor}。
 */
public final class PlayerPreferences {

    private static final String FILE = "coverflow_settings";
    private static final String KEY_CLEAN_MODE = "clean_mode";
    private static final String KEY_FOLDERS = "scan_folders";
    /** 是否启用「只扫描选定文件夹」（见 {@link #isFolderFilterEnabled}）。 */
    private static final String KEY_FOLDER_FILTER_ENABLED = "folder_filter_enabled";
    /** 每个文件夹里被用户取消显示的歌曲 id 集合前缀。 */
    private static final String KEY_FOLDER_SONG_EXCLUDED_PREFIX = "folder_song_excluded:";
    /** 文件夹单曲显示规则变化版本号：主界面据此触发重新扫描。 */
    private static final String KEY_FOLDER_SONG_VERSION = "folder_song_version";
    /** 是否把导入的 LX 歌单曲目一起显示在封面流里（见 {@link #isPlaylistIncluded}）。 */
    private static final String KEY_INCLUDE_PLAYLIST = "include_playlist";
    /** 未勾选的歌单 id 集合（见 {@link #setPlaylistEnabled}）：新歌单默认勾选，所以存的是排除集合。 */
    private static final String KEY_PLAYLIST_EXCLUDED = "playlist_excluded";
    private static final String KEY_LANDSCAPE_MODE = "landscape_mode";
    private static final String KEY_SPLIT_COVERS = "split_covers";
    private static final String KEY_PLAY_ORDER = "play_order";
    private static final String KEY_SLEEP_MINUTES = "sleep_minutes";
    private static final String KEY_SPACING_LEVEL = "spacing_level";
    private static final String KEY_ORIENTATION = "orientation";
    private static final String KEY_SIMPLE_UI = "simple_ui";
    private static final String KEY_HIDE_STATUS_BAR = "hide_status_bar";
    private static final String KEY_PORTRAIT_MODE = "portrait_mode";
    private static final String KEY_LYRICS_TEXT_SIZE = "lyrics_text_size";
    private static final String KEY_LYRICS_DELAY = "lyrics_delay_ms";
    private static final String KEY_LYRICS_ROW_TEXT = "lyrics_row_text";
    /** 歌词边缘模糊与渐隐效果（见 {@link #isLyricsBlurEffectEnabled}）。 */
    private static final String KEY_LYRICS_BLUR_EFFECT = "lyrics_blur_effect";
    private static final String KEY_LYRICS_FADE_EFFECT = "lyrics_fade_effect";
    private static final String KEY_LYRICS_ADVANCED_EFFECT = "lyrics_advanced_effect";
    private static final String KEY_LYRICS_KARAOKE_MIMIC = "lyrics_karaoke_mimic";
    private static final String KEY_VIBRATION_ENABLED = "vibration_enabled";
    private static final String KEY_VIBRATION_STRENGTH = "vibration_strength";
    private static final String KEY_LYRICS_TEXT_WEIGHT = "lyrics_text_weight";
    private static final String KEY_LYRICS_FULLSCREEN_WEIGHT = "lyrics_fullscreen_weight_percent";
    private static final String KEY_DESIGN_STYLE = "design_style";
    private static final String KEY_LYRICS_FULLSCREEN_SCALE = "lyrics_fullscreen_scale_percent";
    private static final String KEY_LYRICS_BLUR_STRENGTH = "lyrics_blur_strength";
    private static final String KEY_LYRICS_ALIGNMENT = "lyrics_alignment";
    private static final String KEY_LYRICS_WORD_ANIMATION = "lyrics_word_animation";
    private static final String KEY_LYRICS_BLUR_MODE = "lyrics_blur_mode";
    private static final String KEY_ORIENTATION_ANIMATION = "orientation_animation";
    private static final String KEY_INTEGRATED_MODE = "integrated_mode";
    /** 「封面大小」档位（见 {@link #getCardSizeLevel}）。 */
    private static final String KEY_CARD_SIZE_LEVEL = "card_size_level";
    /** 「卡片透明度」百分比（见 {@link #getCardTransparency}）：0 = 完全不透明，100 = 最透明。 */
    private static final String KEY_CARD_TRANSPARENCY = "card_transparency";
    /** 是否在封面流的封面上绘制歌曲名 / 作者 / 专辑名（见 {@link #isCoverInfo}）。 */
    private static final String KEY_COVER_INFO = "cover_info";
    /** 集成模式背面板的背景样式（见 {@link #getCoverBackBackground}）。 */
    private static final String KEY_COVER_BACK_BG = "cover_back_bg";
    /** 集成模式背面板的布局（见 {@link #getCoverBackLayout}）：上下 / 左右分栏 / 纯歌词。 */
    private static final String KEY_COVER_BACK_LAYOUT = "cover_back_layout";
    /** 在线搜索使用的平台代号（见 {@link #getLxPlatform}）。 */
    private static final String KEY_LX_PLATFORM = "lx_platform";
    /** 在线搜索解析 / 下载使用的音质（见 {@link #getLxQuality}）：128k / 320k / flac。 */
    private static final String KEY_LX_QUALITY = "lx_quality";
    /** Cover Flow 卡片动画样式（见 {@link #getCoverFlowStyle}）。 */
    private static final String KEY_COVERFLOW_STYLE = "coverflow_style";
    private static final String KEY_IOS6_CARD_SHAPE = "ios6_card_shape";
    /** 渲染模式（见 {@link #getRenderMode}）：即时渲染 / 播放时渲染。 */
    private static final String KEY_RENDER_MODE = "render_mode";
    /** 歌曲筛选（见 {@link #getSongFilter}）。 */
    private static final String KEY_SONG_FILTER = "song_filter";
    private static final String KEY_SONG_FILTER_ARTIST = "song_filter_artist";
    private static final String KEY_AI_FILTER_IDS = "ai_filter_ids";
    private static final String KEY_AI_FILTER_LABEL = "ai_filter_label";
    private static final String KEY_SONG_FILTER_VERSION = "song_filter_version";
    /** 动画速率档位（见 {@link #getAnimationSpeedLevel}）：全局缩放 App 内动画快慢。 */
    private static final String KEY_ANIMATION_SPEED = "animation_speed";
    /** AI 设置：OpenAI 兼容接口地址、Key 与模型名。 */
    private static final String KEY_AI_API = "ai_api";
    private static final String KEY_AI_KEY = "ai_key";
    private static final String KEY_AI_MODEL = "ai_model";
    /** 打开软件时自动检测更新。 */
    private static final String KEY_AUTO_CHECK_UPDATE = "auto_check_update";
    /** 软件内更新：使用 UC 网盘 token 获取直链并下载安装。 */
    private static final String KEY_IN_APP_UPDATE = "in_app_update";
    private static final String KEY_UC_TOKEN = "uc_token";
    /** 自然播完时的歌曲平滑过渡开关与重叠时长（0~10 秒）。 */
    private static final String KEY_CROSSFADE_ENABLED = "crossfade_enabled";
    private static final String KEY_CROSSFADE_SECONDS = "crossfade_seconds";
    /** 在线歌曲分段渲染：按进度位置 Range 读取，不整首下载。 */
    private static final String KEY_SEGMENT_RENDERING = "segment_rendering";
    /** 集成模式：滑动跟手翻转卡片。 */
    private static final String KEY_INTEGRATED_SLIDE_FLIP = "integrated_slide_flip";
    /** 集成模式长按卡片打开设置的动画：连贯扩展 / 旋转扩张。 */
    private static final String KEY_INTEGRATED_SETTINGS_ANIMATION =
            "integrated_settings_animation";
    /** 在线歌曲优先请求逐字歌词（yrc/qrc）。 */
    private static final String KEY_ONLINE_WORD_LYRICS = "online_word_lyrics";
    private static final String KEY_ONLINE_WORD_LYRICS_VERSION =
            "online_word_lyrics_version";
    /** 歌词翻译开关：关闭时保持原始歌词。 */
    private static final String KEY_LYRICS_TRANSLATION = "lyrics_translation";
    /** 多音源并行解析。 */
    private static final String KEY_MULTI_SOURCE_RESOLVE = "multi_source_resolve";
    private static final String KEY_MULTI_SOURCE_COUNT = "multi_source_count";
    /** 在线双人猜曲：RustDesk 式服务器配置、房间 ID、游玩号。 */
    private static final String KEY_ONLINE_GUESS_ID_SERVER = "online_guess_id_server";
    private static final String KEY_ONLINE_GUESS_RELAY_SERVER = "online_guess_relay_server";
    private static final String KEY_ONLINE_GUESS_API_SERVER = "online_guess_api_server";
    private static final String KEY_ONLINE_GUESS_KEY = "online_guess_key";
    private static final String KEY_ONLINE_GUESS_ROOM = "online_guess_room";
    private static final String KEY_ONLINE_GUESS_PLAYER = "online_guess_player";
    private static final String KEY_LOCAL_WORD_LYRICS = "local_word_lyrics";
    private static final String KEY_LOCAL_WORD_LYRICS_VERSION =
            "local_word_lyrics_version";
    private static final String KEY_MV_AUTO_BEST = "mv_auto_best";
    /** 设置界面的主题色来源：自定义 HEX / 跟随壁纸。 */
    private static final String KEY_THEME_COLOR_MODE = "theme_color_mode";
    private static final String KEY_THEME_COLOR = "theme_color";
    /** 全局背景色：跟随系统 / 始终深色 / 始终浅色。 */
    private static final String KEY_GLOBAL_BACKGROUND_MODE = "global_background_mode";
    /** 全屏歌词背景样式（见 {@link #getFullLyricsBackground}）。 */
    private static final String KEY_FULL_LYRICS_BG = "full_lyrics_bg";
    /** 全屏歌词纯色背景（ARGB）。 */
    private static final String KEY_FULL_LYRICS_BG_COLOR = "full_lyrics_bg_color";
    /** 进度条模式（见 {@link #getProgressStyle}）：圆点 / 细线。 */
    private static final String KEY_PROGRESS_STYLE = "progress_style";
    /** 细线进度条粗细档位（见 {@link #getLineThicknessLevel}），仅细线模式生效。 */
    private static final String KEY_LINE_THICKNESS = "line_thickness";

    /** 横屏布局：Cover Flow 在左、播放器控制界面在右（约 3:1）。 */
    public static final int LANDSCAPE_MODE_SPLIT = 0;
    /** 横屏布局：Cover Flow 占满全屏，歌词浮在封面上方、透明控制栏浮在封面下方（出厂默认）。 */
    public static final int LANDSCAPE_MODE_OVERLAY = 1;

    /** 进度条模式：圆点样式（SeekBar 默认，带拖动手柄，出厂默认）。 */
    public static final int PROGRESS_STYLE_DOT = 0;
    /** 进度条模式：细线样式（无拖动手柄，所有播放界面的进度条统一为细横条）。 */
    public static final int PROGRESS_STYLE_LINE = 1;

    /** 细线进度条粗细档位数量（1 / 1.5 / 2 / 3 / 4 dp）。 */
    public static final int LINE_THICKNESS_LEVEL_COUNT = 5;
    /** 细线进度条默认档位（第 2 档 = 2dp）。 */
    public static final int LINE_THICKNESS_DEFAULT_LEVEL = 1;
    /** 细线进度条各档位对应的轨道高度（dp）。 */
    private static final float[] LINE_THICKNESS_DP = {1f, 1.5f, 2f, 3f, 4f};

    /** 竖屏布局：与沿用至今的一致（顶部歌词面板 + 底部控制面板）。 */
    public static final int PORTRAIT_MODE_STANDARD = 0;
    /** 竖屏布局：把横屏浮层模式竖过来 —— 封面流占满全屏，歌词在上方、透明控制栏在下方（出厂默认）。 */
    public static final int PORTRAIT_MODE_OVERLAY = 1;

    /** 横屏分栏模式：一次展示 7 张封面（默认）。 */
    public static final int SPLIT_COVERS_SEVEN = 7;
    /** 横屏分栏模式：一次展示 5 张封面，封面图更大。 */
    public static final int SPLIT_COVERS_FIVE = 5;

    /** 播放顺序：扫描顺序。 */
    public static final int PLAY_ORDER_DEFAULT = 0;
    /** 播放顺序：随机模式，封面流的排列与播放顺序一起打乱（出厂默认）。 */
    public static final int PLAY_ORDER_SHUFFLE = 1;
    /** 屏幕方向：跟随系统（默认）。 */
    public static final int ORIENTATION_SYSTEM = 0;
    /** 屏幕方向：固定竖屏。 */
    public static final int ORIENTATION_PORTRAIT = 1;
    /** 屏幕方向：固定横屏。 */
    public static final int ORIENTATION_LANDSCAPE = 2;

    /** 横竖屏切换动画：封面墙每张封面从 90° 姿态旋转归位（默认，当前效果）。 */
    public static final int ORIENTATION_ANIMATION_ROLL = 0;
    /** 横竖屏切换动画：不做旋转，封面与上下控制栏柔和淡入（先前版本的效果）。 */
    public static final int ORIENTATION_ANIMATION_FADE = 1;

    /** 单行歌词显示原文（默认）。 */
    public static final int LYRICS_ROW_ORIGINAL = 0;
    /** 单行歌词显示译文；该句没有译文时自动回退为原文。 */
    public static final int LYRICS_ROW_TRANSLATION = 1;

    /** 歌词文字大小可选范围（sp）。 */
    public static final int LYRICS_TEXT_SIZE_MIN_SP = 12;
    public static final int LYRICS_TEXT_SIZE_MAX_SP = 32;
    /** 歌词文字大小默认值：与 LyricsView 原本的 15sp 一致。 */
    public static final int LYRICS_TEXT_SIZE_DEFAULT_SP = 15;

    /** 全屏歌词大小相对普通模式的百分比。 */
    public static final int LYRICS_FULLSCREEN_SCALE_MIN_PERCENT = 80;
    public static final int LYRICS_FULLSCREEN_SCALE_MAX_PERCENT = 180;
    public static final int LYRICS_FULLSCREEN_SCALE_DEFAULT_PERCENT = 110;

    /** 全屏歌词字重相对普通模式的百分比。 */
    public static final int LYRICS_FULLSCREEN_WEIGHT_MIN_PERCENT = 50;
    public static final int LYRICS_FULLSCREEN_WEIGHT_MAX_PERCENT = 200;

    /** 模糊模式下边缘歌词的模糊强度（0 = 不模糊，100 = 最大）。 */
    public static final int LYRICS_BLUR_STRENGTH_DEFAULT = 60;

    /** 歌词对齐：居中 / 靠左。 */
    public static final int LYRICS_ALIGN_CENTER = 0;
    public static final int LYRICS_ALIGN_LEFT = 1;

    /** 逐字歌词动画：光标扫过 / 仅颜色深浅。 */
    public static final int LYRICS_WORD_ANIMATION_CURSOR = 0;
    public static final int LYRICS_WORD_ANIMATION_COLOR = 1;

    /** 歌词边缘模糊模式：默认兼容 / Android 12+ 系统模糊。 */
    public static final int LYRICS_BLUR_MODE_DEFAULT = 0;
    public static final int LYRICS_BLUR_MODE_SYSTEM = 1;

    /** 歌词延迟校准范围与步进（毫秒）：正值 = 歌词延后，负值 = 歌词提前。 */
    public static final int LYRICS_DELAY_MIN_MS = -3000;
    public static final int LYRICS_DELAY_MAX_MS = 3000;
    public static final int LYRICS_DELAY_STEP_MS = 100;

    /** 集成模式背面板背景：纯色底板（默认，与改动前一致）。 */
    public static final int COVER_BACK_BG_SOLID = CoverBackBackground.MODE_SOLID;
    /** 集成模式背面板背景：把当前封面高斯模糊后铺满面板。 */
    public static final int COVER_BACK_BG_BLUR = CoverBackBackground.MODE_BLUR;
    /** 集成模式背面板背景：把当前封面做上下轴对称（关于水平中轴镜像）。 */
    public static final int COVER_BACK_BG_MIRROR = CoverBackBackground.MODE_MIRROR;

    /** 集成模式背面板布局：上下布局（标题在上、中间歌词、底部进度条与按钮，默认）。 */
    public static final int COVER_BACK_LAYOUT_VERTICAL = 0;
    /** 集成模式背面板布局：左右分栏（左侧歌词 7、右侧控制器 3）。 */
    public static final int COVER_BACK_LAYOUT_SPLIT = 1;
    /** 集成模式背面板布局：纯歌词（大号标题 + 全屏歌词，不含进度条与按钮）。 */
    public static final int COVER_BACK_LAYOUT_LYRICS_ONLY = 2;
    /** 左右分栏：歌词 9、竖向进度条 1，去掉上一曲/播放/下一曲。 */
    public static final int COVER_BACK_LAYOUT_SPLIT_MINIMAL = 3;

    /** 歌曲筛选：显示全部歌曲（默认）。 */
    public static final int SONG_FILTER_ALL = 0;
    /** 歌曲筛选：只显示中文歌（标题 / 作者 / 专辑以中日韩文字为主的曲目）。 */
    public static final int SONG_FILTER_CHINESE = 1;
    /** 歌曲筛选：只显示英文歌（标题 / 作者 / 专辑以拉丁字母为主的曲目）。 */
    public static final int SONG_FILTER_ENGLISH = 2;
    /** 歌曲筛选：只显示指定歌手的歌曲。 */
    public static final int SONG_FILTER_ARTIST = 3;
    /** 歌曲筛选：只显示 AI 从曲库中筛选出的歌曲。 */
    public static final int SONG_FILTER_AI = 4;

    /**
     * 封面间距档位对应的倍率：封面流里各形态的默认间距（0.48 / 0.56 / 0.58 / 反算值）都会
     * 乘上这里的倍率，再夹在「不会互相撕开、也不会完全重叠」的区间内。
     */
    private static final float[] SPACING_FACTORS = {0.55f, 0.7f, 0.85f, 1f, 1.2f, 1.4f, 1.6f};
    /** 「封面大小」倍率：卡片边长、间距与倒影一起等比变化（1.0 = 各形态原本的尺寸）。 */
    private static final float[] CARD_SIZE_FACTORS = {0.6f, 0.75f, 0.9f, 1f, 1.15f, 1.35f, 1.6f};
    /** 动画速率档位对应的倍率：1.0 = 原本速度，0.5 = 慢一半，2.0 = 快一倍。 */
    private static final float[] ANIMATION_SPEED_FACTORS = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
    /** 「动画速率」默认档位（出厂默认倍率 1.0x）。 */
    public static final int ANIMATION_SPEED_DEFAULT_LEVEL = 2;
    /** 「封面大小」默认档位（出厂默认倍率 1.15，即各形态原本的卡片大小再放大一档）。 */
    public static final int CARD_SIZE_DEFAULT_LEVEL = 4;
    /** 封面间距默认档位（出厂默认倍率 0.85，即各形态原本的间距略收紧）。 */
    public static final int SPACING_DEFAULT_LEVEL = 2;
    /**
     * 「卡片透明度」默认值（百分比）：22% 正好等于各形态原本的距离渐隐系数，
     * 即不调整时保持与旧版本完全一致的观感；设为 0 时卡片不透明，并按原本的
     * 距离渐隐压暗，因此重叠处只显示最上层卡片，同时保留远近明暗。
     */
    public static final int CARD_TRANSPARENCY_DEFAULT = 22;

    /*
     * 出厂默认设置（与随应用附带的备份文件一一对应）：
     * clean_mode=false, simple_ui=false, integrated_mode=true, hide_status_bar=true,
     * landscape_mode=1（浮层）, portrait_mode=1（浮层）, split_covers=7, play_order=1（随机）,
     * orientation=0（跟随系统）, orientation_animation=0（旋转归位）, spacing_level=2,
     * card_size_level=4, cover_info=false, cover_back_bg=0（纯色）, sleep_minutes=0,
     * card_transparency=22,
     * lyrics_text_size=15, lyrics_delay_ms=0, lyrics_row_text=0, song_filter=0（全部），
     * 扫描文件夹 = 全部。改动下面几个 DEFAULT_* 常量或各默认档位，即等于改动出厂默认设置。
     */
    /** 出厂默认：开启集成模式（屏幕上只留下封面流）。 */
    public static final boolean DEFAULT_INTEGRATED_MODE = true;
    /** 出厂默认：隐藏状态栏。 */
    public static final boolean DEFAULT_HIDE_STATUS_BAR = true;
    /** 出厂默认：横屏使用浮层布局（封面流占满全屏）。 */
    public static final int DEFAULT_LANDSCAPE_MODE = LANDSCAPE_MODE_OVERLAY;
    /** 出厂默认：竖屏使用浮层布局（封面流占满全屏）。 */
    public static final int DEFAULT_PORTRAIT_MODE = PORTRAIT_MODE_OVERLAY;
    /** 出厂默认：随机播放顺序。 */
    public static final int DEFAULT_PLAY_ORDER = PLAY_ORDER_SHUFFLE;

    private PlayerPreferences() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static boolean isCleanMode(Context context) {
        return prefs(context).getBoolean(KEY_CLEAN_MODE, false);
    }

    public static void setCleanMode(Context context, boolean clean) {
        prefs(context).edit().putBoolean(KEY_CLEAN_MODE, clean).apply();
    }

    /** 横屏布局模式，取值 {@link #LANDSCAPE_MODE_SPLIT} 或 {@link #LANDSCAPE_MODE_OVERLAY}。 */
    public static int getLandscapeMode(Context context) {
        return prefs(context).getInt(KEY_LANDSCAPE_MODE, DEFAULT_LANDSCAPE_MODE);
    }

    public static void setLandscapeMode(Context context, int mode) {
        prefs(context).edit()
                .putInt(KEY_LANDSCAPE_MODE,
                        mode == LANDSCAPE_MODE_OVERLAY ? LANDSCAPE_MODE_OVERLAY : LANDSCAPE_MODE_SPLIT)
                .apply();
    }

    /**
     * 竖屏布局模式，取值 {@link #PORTRAIT_MODE_STANDARD} 或 {@link #PORTRAIT_MODE_OVERLAY}。
     */
    public static int getPortraitMode(Context context) {
        return prefs(context).getInt(KEY_PORTRAIT_MODE, DEFAULT_PORTRAIT_MODE)
                == PORTRAIT_MODE_OVERLAY ? PORTRAIT_MODE_OVERLAY : PORTRAIT_MODE_STANDARD;
    }

    public static void setPortraitMode(Context context, int mode) {
        prefs(context).edit()
                .putInt(KEY_PORTRAIT_MODE, mode == PORTRAIT_MODE_OVERLAY
                        ? PORTRAIT_MODE_OVERLAY : PORTRAIT_MODE_STANDARD)
                .apply();
    }

    /** 歌词文字大小（sp），夹在 {@link #LYRICS_TEXT_SIZE_MIN_SP} ~ {@link #LYRICS_TEXT_SIZE_MAX_SP} 之间。 */
    public static int getLyricsTextSizeSp(Context context) {
        return clampLyricsTextSize(prefs(context).getInt(KEY_LYRICS_TEXT_SIZE,
                LYRICS_TEXT_SIZE_DEFAULT_SP));
    }

    public static void setLyricsTextSizeSp(Context context, int sp) {
        prefs(context).edit().putInt(KEY_LYRICS_TEXT_SIZE, clampLyricsTextSize(sp)).apply();
    }

    /** 歌词延迟校准（毫秒）：正值 = 歌词延后显示，负值 = 歌词提前显示。 */
    public static int getLyricsDelayMs(Context context) {
        return clampLyricsDelay(prefs(context).getInt(KEY_LYRICS_DELAY, 0));
    }

    public static void setLyricsDelayMs(Context context, int delayMs) {
        prefs(context).edit().putInt(KEY_LYRICS_DELAY, clampLyricsDelay(delayMs)).apply();
    }

    /** 延迟校准的档位数量（配合 SeekBar 的 max 使用）。 */
    public static int lyricsDelaySteps() {
        return (LYRICS_DELAY_MAX_MS - LYRICS_DELAY_MIN_MS) / LYRICS_DELAY_STEP_MS + 1;
    }

    /** 延迟毫秒数 → SeekBar 档位（0 ~ {@link #lyricsDelaySteps()} - 1）。 */
    public static int lyricsDelayProgress(int delayMs) {
        return (clampLyricsDelay(delayMs) - LYRICS_DELAY_MIN_MS) / LYRICS_DELAY_STEP_MS;
    }

    /** SeekBar 档位 → 延迟毫秒数。 */
    public static int lyricsDelayFromProgress(int progress) {
        int steps = lyricsDelaySteps();
        if (progress < 0) {
            progress = 0;
        } else if (progress >= steps) {
            progress = steps - 1;
        }
        return LYRICS_DELAY_MIN_MS + progress * LYRICS_DELAY_STEP_MS;
    }

    /** 单行歌词的显示内容，取值 {@link #LYRICS_ROW_ORIGINAL} 或 {@link #LYRICS_ROW_TRANSLATION}。 */
    public static int getSingleRowTextMode(Context context) {
        return prefs(context).getInt(KEY_LYRICS_ROW_TEXT, LYRICS_ROW_ORIGINAL)
                == LYRICS_ROW_TRANSLATION ? LYRICS_ROW_TRANSLATION : LYRICS_ROW_ORIGINAL;
    }

    public static void setSingleRowTextMode(Context context, int mode) {
        prefs(context).edit()
                .putInt(KEY_LYRICS_ROW_TEXT, mode == LYRICS_ROW_TRANSLATION
                        ? LYRICS_ROW_TRANSLATION : LYRICS_ROW_ORIGINAL)
                .apply();
    }

    /** 歌词边缘模糊与渐隐效果：默认开启。 */
    public static boolean isLyricsBlurEffectEnabled(Context context) {
        return prefs(context).getBoolean(KEY_LYRICS_BLUR_EFFECT, true);
    }

    public static void setLyricsBlurEffectEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_LYRICS_BLUR_EFFECT, enabled).apply();
    }

    /** 普通渐隐：关闭后所有非当前行透明度一致。 */
    public static boolean isLyricsFadeEffectEnabled(Context context) {
        return prefs(context).getBoolean(KEY_LYRICS_FADE_EFFECT, true);
    }

    public static void setLyricsFadeEffectEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_LYRICS_FADE_EFFECT, enabled).apply();
    }

    /** 高级歌词动效：逐字上浮、缩放辉光与当前行入场。 */
    public static boolean isLyricsAdvancedEffectEnabled(Context context) {
        return prefs(context).getBoolean(KEY_LYRICS_ADVANCED_EFFECT, false);
    }

    public static void setLyricsAdvancedEffectEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_LYRICS_ADVANCED_EFFECT, enabled).apply();
    }

    /** 逐字高亮模式：已唱字亮白加粗、未唱字与普通行同色，普通行不模糊、不放大、不拖尾。 */
    public static boolean isLyricsKaraokeMimic(Context context) {
        return prefs(context).getBoolean(KEY_LYRICS_KARAOKE_MIMIC, false);
    }

    public static void setLyricsKaraokeMimic(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_LYRICS_KARAOKE_MIMIC, enabled).apply();
    }

    /** 振动反馈总开关。 */
    public static boolean isVibrationEnabled(Context context) {
        return prefs(context).getBoolean(KEY_VIBRATION_ENABLED, true);
    }

    public static void setVibrationEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_VIBRATION_ENABLED, enabled).apply();
    }

    /** 振动强度 0~100；0 表示不振动。 */
    public static int getVibrationStrength(Context context) {
        return clamp(prefs(context).getInt(KEY_VIBRATION_STRENGTH, 60), 0, 100);
    }

    public static void setVibrationStrength(Context context, int strength) {
        prefs(context).edit().putInt(KEY_VIBRATION_STRENGTH,
                clamp(strength, 0, 100)).apply();
    }

    /** 歌词文字粗细 0~100；0 为系统原始字重。 */
    public static int getLyricsTextWeight(Context context) {
        return clamp(prefs(context).getInt(KEY_LYRICS_TEXT_WEIGHT, 0), 0, 100);
    }

    public static void setLyricsTextWeight(Context context, int weight) {
        prefs(context).edit().putInt(KEY_LYRICS_TEXT_WEIGHT,
                clamp(weight, 0, 100)).apply();
    }

    /** 全屏歌词字重相对普通模式的百分比。 */
    public static int getLyricsFullScreenWeightPercent(Context context) {
        return clamp(prefs(context).getInt(KEY_LYRICS_FULLSCREEN_WEIGHT, 100), 50, 200);
    }

    public static void setLyricsFullScreenWeightPercent(Context context, int percent) {
        prefs(context).edit().putInt(KEY_LYRICS_FULLSCREEN_WEIGHT,
                clamp(percent, 50, 200)).apply();
    }

    /** 设计风格：当前 MD3 / 液态玻璃。 */
    public static final int DESIGN_STYLE_MD3 = 0;
    public static final int DESIGN_STYLE_LIQUID_GLASS = 1;

    public static int getDesignStyle(Context context) {
        return prefs(context).getInt(KEY_DESIGN_STYLE, DESIGN_STYLE_MD3)
                == DESIGN_STYLE_LIQUID_GLASS
                ? DESIGN_STYLE_LIQUID_GLASS : DESIGN_STYLE_MD3;
    }

    public static void setDesignStyle(Context context, int style) {
        prefs(context).edit().putInt(KEY_DESIGN_STYLE,
                style == DESIGN_STYLE_LIQUID_GLASS
                        ? DESIGN_STYLE_LIQUID_GLASS : DESIGN_STYLE_MD3).apply();
    }

    public static int getLyricsFullScreenScalePercent(Context context) {
        int value = prefs(context).getInt(KEY_LYRICS_FULLSCREEN_SCALE,
                LYRICS_FULLSCREEN_SCALE_DEFAULT_PERCENT);
        return clamp(value, LYRICS_FULLSCREEN_SCALE_MIN_PERCENT,
                LYRICS_FULLSCREEN_SCALE_MAX_PERCENT);
    }

    public static void setLyricsFullScreenScalePercent(Context context, int percent) {
        prefs(context).edit().putInt(KEY_LYRICS_FULLSCREEN_SCALE,
                clamp(percent, LYRICS_FULLSCREEN_SCALE_MIN_PERCENT,
                        LYRICS_FULLSCREEN_SCALE_MAX_PERCENT)).apply();
    }

    public static int getLyricsBlurStrength(Context context) {
        return clamp(prefs(context).getInt(KEY_LYRICS_BLUR_STRENGTH,
                LYRICS_BLUR_STRENGTH_DEFAULT), 0, 100);
    }

    public static void setLyricsBlurStrength(Context context, int strength) {
        prefs(context).edit().putInt(KEY_LYRICS_BLUR_STRENGTH,
                clamp(strength, 0, 100)).apply();
    }

    public static int getLyricsAlignment(Context context) {
        return prefs(context).getInt(KEY_LYRICS_ALIGNMENT, LYRICS_ALIGN_CENTER)
                == LYRICS_ALIGN_LEFT ? LYRICS_ALIGN_LEFT : LYRICS_ALIGN_CENTER;
    }

    public static void setLyricsAlignment(Context context, int alignment) {
        prefs(context).edit().putInt(KEY_LYRICS_ALIGNMENT,
                alignment == LYRICS_ALIGN_LEFT ? LYRICS_ALIGN_LEFT : LYRICS_ALIGN_CENTER)
                .apply();
    }

    public static int getLyricsWordAnimation(Context context) {
        return prefs(context).getInt(KEY_LYRICS_WORD_ANIMATION,
                LYRICS_WORD_ANIMATION_CURSOR) == LYRICS_WORD_ANIMATION_COLOR
                ? LYRICS_WORD_ANIMATION_COLOR : LYRICS_WORD_ANIMATION_CURSOR;
    }

    public static void setLyricsWordAnimation(Context context, int mode) {
        prefs(context).edit().putInt(KEY_LYRICS_WORD_ANIMATION,
                mode == LYRICS_WORD_ANIMATION_COLOR
                        ? LYRICS_WORD_ANIMATION_COLOR : LYRICS_WORD_ANIMATION_CURSOR)
                .apply();
    }

    public static int getLyricsBlurMode(Context context) {
        return prefs(context).getInt(KEY_LYRICS_BLUR_MODE,
                LYRICS_BLUR_MODE_DEFAULT) == LYRICS_BLUR_MODE_SYSTEM
                ? LYRICS_BLUR_MODE_SYSTEM : LYRICS_BLUR_MODE_DEFAULT;
    }

    public static void setLyricsBlurMode(Context context, int mode) {
        prefs(context).edit().putInt(KEY_LYRICS_BLUR_MODE,
                mode == LYRICS_BLUR_MODE_SYSTEM
                        ? LYRICS_BLUR_MODE_SYSTEM : LYRICS_BLUR_MODE_DEFAULT)
                .apply();
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        return value > max ? max : value;
    }

    private static int clampLyricsTextSize(int sp) {
        if (sp < LYRICS_TEXT_SIZE_MIN_SP) {
            return LYRICS_TEXT_SIZE_MIN_SP;
        }
        return sp > LYRICS_TEXT_SIZE_MAX_SP ? LYRICS_TEXT_SIZE_MAX_SP : sp;
    }

    private static int clampLyricsDelay(int delayMs) {
        if (delayMs < LYRICS_DELAY_MIN_MS) {
            return LYRICS_DELAY_MIN_MS;
        }
        return delayMs > LYRICS_DELAY_MAX_MS ? LYRICS_DELAY_MAX_MS : delayMs;
    }

    /**
     * 已选择的扫描文件夹。
     *
     * <p>这个列表只表示勾选内容，空列表本身不代表「全部」；是否把它作为过滤条件，
     * 由 {@link #isFolderFilterEnabled(Context)} 决定：未启用 = 扫描全部，
     * 启用且列表为空 = 不扫描任何本地文件夹。</p>
     */
    public static List<String> getFolders(Context context) {
        Set<String> stored = prefs(context).getStringSet(KEY_FOLDERS, null);
        if (stored == null || stored.isEmpty()) {
            return new ArrayList<String>();
        }
        List<String> result = new ArrayList<String>(stored);
        Collections.sort(result);
        return result;
    }

    /**
     * 是否按「扫描的文件夹」列表过滤本地曲目。
     *
     * <p>默认关闭（扫描全部）。旧版本只存了文件夹集合：升级后如果集合非空，
     * 自动视为启用，保持用户原来已选文件夹的扫描范围；集合为空则仍是全部。</p>
     */
    public static boolean isFolderFilterEnabled(Context context) {
        SharedPreferences preferences = prefs(context);
        if (preferences.contains(KEY_FOLDER_FILTER_ENABLED)) {
            return preferences.getBoolean(KEY_FOLDER_FILTER_ENABLED, false);
        }
        Set<String> stored = preferences.getStringSet(KEY_FOLDERS, null);
        return stored != null && !stored.isEmpty();
    }

    public static void setFolderFilterEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_FOLDER_FILTER_ENABLED, enabled).apply();
    }

    /** 一次性写入文件夹集合与过滤开关（文件夹选择界面保存时用）。 */
    public static void setFolderSelection(Context context, List<String> folders, boolean filterEnabled) {
        Set<String> stored = new HashSet<String>();
        if (folders != null) {
            stored.addAll(folders);
        }
        prefs(context).edit()
                .putStringSet(KEY_FOLDERS, stored)
                .putBoolean(KEY_FOLDER_FILTER_ENABLED, filterEnabled)
                .apply();
    }

    /** 某个文件夹里被取消显示的歌曲 id 集合（歌曲管理界面保存）。 */
    public static Set<String> getExcludedFolderSongs(Context context, String folder) {
        String key = KEY_FOLDER_SONG_EXCLUDED_PREFIX + (folder == null ? "" : folder);
        Set<String> stored = prefs(context).getStringSet(key, null);
        return stored == null ? new HashSet<String>() : new HashSet<String>(stored);
    }

    public static void setExcludedFolderSongs(Context context, String folder, Set<String> ids) {
        String key = KEY_FOLDER_SONG_EXCLUDED_PREFIX + (folder == null ? "" : folder);
        Set<String> stored = ids == null ? new HashSet<String>() : new HashSet<String>(ids);
        int version = getFolderSongVersion(context) + 1;
        prefs(context).edit()
                .putStringSet(key, stored)
                .putInt(KEY_FOLDER_SONG_VERSION, version)
                .apply();
    }

    /** 文件夹单曲显示规则的版本号：每次保存歌曲管理都会递增。 */
    public static int getFolderSongVersion(Context context) {
        return prefs(context).getInt(KEY_FOLDER_SONG_VERSION, 0);
    }

    /**
     * 是否把导入的 LX 歌单曲目一起显示在封面流里。
     *
     * <p>关闭后，封面流只显示本地曲目与「在线搜索」加入的歌曲（默认开启）。</p>
     */
    public static boolean isPlaylistIncluded(Context context) {
        return prefs(context).getBoolean(KEY_INCLUDE_PLAYLIST, true);
    }

    public static void setPlaylistIncluded(Context context, boolean included) {
        prefs(context).edit().putBoolean(KEY_INCLUDE_PLAYLIST, included).apply();
    }

    /**
     * 未勾选（不显示在封面流里）的歌单 id 集合。
     *
     * <p>新导入的歌单默认勾选，所以这里存的是<b>排除</b>集合 —— 这样升级后已导入的歌单仍会显示。</p>
     */
    public static Set<String> getExcludedPlaylists(Context context) {
        Set<String> stored = prefs(context).getStringSet(KEY_PLAYLIST_EXCLUDED, null);
        if (stored == null) {
            return new HashSet<String>();
        }
        return new HashSet<String>(stored);
    }

    /** 一次性写入未勾选的歌单 id（备份 / 恢复用）。 */
    public static void setExcludedPlaylists(Context context, List<String> ids) {
        Set<String> stored = new HashSet<String>();
        if (ids != null) {
            stored.addAll(ids);
        }
        prefs(context).edit().putStringSet(KEY_PLAYLIST_EXCLUDED, stored).apply();
    }

    /**
     * 单份歌单是否参与封面流（对应「选择要扫描的文件夹」里每一份歌单的勾选状态）。
     */
    public static boolean isPlaylistEnabled(Context context, long playlistId) {
        return !getExcludedPlaylists(context).contains(String.valueOf(playlistId));
    }

    public static void setPlaylistEnabled(Context context, long playlistId, boolean enabled) {
        Set<String> excluded = getExcludedPlaylists(context);
        String key = String.valueOf(playlistId);
        if (enabled) {
            excluded.remove(key);
        } else {
            excluded.add(key);
        }
        prefs(context).edit().putStringSet(KEY_PLAYLIST_EXCLUDED, excluded).apply();
    }

    /** 横屏分栏模式一次展示的封面数量，取值 {@link #SPLIT_COVERS_SEVEN} 或 {@link #SPLIT_COVERS_FIVE}。 */
    public static int getSplitCovers(Context context) {
        return prefs(context).getInt(KEY_SPLIT_COVERS, SPLIT_COVERS_SEVEN)
                == SPLIT_COVERS_FIVE ? SPLIT_COVERS_FIVE : SPLIT_COVERS_SEVEN;
    }

    public static void setSplitCovers(Context context, int count) {
        prefs(context).edit()
                .putInt(KEY_SPLIT_COVERS, count == SPLIT_COVERS_FIVE
                        ? SPLIT_COVERS_FIVE : SPLIT_COVERS_SEVEN)
                .apply();
    }

    /** 播放顺序，取值 {@link #PLAY_ORDER_DEFAULT} 或 {@link #PLAY_ORDER_SHUFFLE}。 */
    public static int getPlayOrder(Context context) {
        return prefs(context).getInt(KEY_PLAY_ORDER, DEFAULT_PLAY_ORDER)
                == PLAY_ORDER_SHUFFLE ? PLAY_ORDER_SHUFFLE : PLAY_ORDER_DEFAULT;
    }

    public static void setPlayOrder(Context context, int order) {
        prefs(context).edit()
                .putInt(KEY_PLAY_ORDER, order == PLAY_ORDER_SHUFFLE
                        ? PLAY_ORDER_SHUFFLE : PLAY_ORDER_DEFAULT)
                .apply();
    }

    /** 进度条模式，取值 {@link #PROGRESS_STYLE_DOT} 或 {@link #PROGRESS_STYLE_LINE}。 */
    public static int getProgressStyle(Context context) {
        return prefs(context).getInt(KEY_PROGRESS_STYLE, PROGRESS_STYLE_DOT)
                == PROGRESS_STYLE_LINE ? PROGRESS_STYLE_LINE : PROGRESS_STYLE_DOT;
    }

    public static void setProgressStyle(Context context, int style) {
        prefs(context).edit()
                .putInt(KEY_PROGRESS_STYLE, style == PROGRESS_STYLE_LINE
                        ? PROGRESS_STYLE_LINE : PROGRESS_STYLE_DOT)
                .apply();
    }

    /** 细线进度条粗细档位（0 = 1dp，1 = 1.5dp，2 = 2dp，3 = 3dp，4 = 4dp）。 */
    public static int getLineThicknessLevel(Context context) {
        return clampLineThickness(prefs(context).getInt(KEY_LINE_THICKNESS,
                LINE_THICKNESS_DEFAULT_LEVEL));
    }

    public static void setLineThicknessLevel(Context context, int level) {
        prefs(context).edit().putInt(KEY_LINE_THICKNESS,
                clampLineThickness(level)).apply();
    }

    /** 档位对应的轨道高度（dp）。 */
    public static float lineThicknessDp(int level) {
        return LINE_THICKNESS_DP[clampLineThickness(level)];
    }

    private static int clampLineThickness(int level) {
        if (level < 0) {
            return 0;
        }
        if (level >= LINE_THICKNESS_LEVEL_COUNT) {
            return LINE_THICKNESS_LEVEL_COUNT - 1;
        }
        return level;
    }

    /**
     * 屏幕方向，取值 {@link #ORIENTATION_SYSTEM}、{@link #ORIENTATION_PORTRAIT}
     * 或 {@link #ORIENTATION_LANDSCAPE}。
     */
    public static int getOrientation(Context context) {
        int mode = prefs(context).getInt(KEY_ORIENTATION, ORIENTATION_SYSTEM);
        return (mode == ORIENTATION_PORTRAIT || mode == ORIENTATION_LANDSCAPE)
                ? mode : ORIENTATION_SYSTEM;
    }

    public static void setOrientation(Context context, int mode) {
        int value = (mode == ORIENTATION_PORTRAIT || mode == ORIENTATION_LANDSCAPE)
                ? mode : ORIENTATION_SYSTEM;
        prefs(context).edit().putInt(KEY_ORIENTATION, value).apply();
    }

    /**
     * 横竖屏切换动画，取值 {@link #ORIENTATION_ANIMATION_ROLL}
     * 或 {@link #ORIENTATION_ANIMATION_FADE}。
     *
     * <p>只影响两种「封面流占满全屏」的浮层布局之间切换时的过渡：
     * 旋转模式让每张封面从上一朝向的 90° 姿态转回归位，淡入模式则沿用
     * 布局重排自带的淡入效果（不旋转）。
     */
    public static int getOrientationAnimation(Context context) {
        return prefs(context).getInt(KEY_ORIENTATION_ANIMATION, ORIENTATION_ANIMATION_ROLL)
                == ORIENTATION_ANIMATION_FADE
                ? ORIENTATION_ANIMATION_FADE : ORIENTATION_ANIMATION_ROLL;
    }

    public static void setOrientationAnimation(Context context, int mode) {
        prefs(context).edit()
                .putInt(KEY_ORIENTATION_ANIMATION, mode == ORIENTATION_ANIMATION_FADE
                        ? ORIENTATION_ANIMATION_FADE : ORIENTATION_ANIMATION_ROLL)
                .apply();
    }

    /**
     * 简洁界面：开启后只显示封面流与歌词，点击歌词切换播放/暂停、长按歌词打开设置。
     */
    public static boolean isSimpleUi(Context context) {
        return prefs(context).getBoolean(KEY_SIMPLE_UI, false);
    }

    public static void setSimpleUi(Context context, boolean simple) {
        prefs(context).edit().putBoolean(KEY_SIMPLE_UI, simple).apply();
    }

    /**
     * 隐藏状态栏：开启后所有界面全屏显示，不显示系统状态栏；
     * 关闭后恢复系统的状态栏显示。
     */
    public static boolean isHideStatusBar(Context context) {
        return prefs(context).getBoolean(KEY_HIDE_STATUS_BAR, DEFAULT_HIDE_STATUS_BAR);
    }

    public static void setHideStatusBar(Context context, boolean hide) {
        prefs(context).edit().putBoolean(KEY_HIDE_STATUS_BAR, hide).apply();
    }

    /** 睡眠计时分钟数；0 表示未开启。 */
    public static int getSleepMinutes(Context context) {
        int minutes = prefs(context).getInt(KEY_SLEEP_MINUTES, 0);
        return minutes < 0 ? 0 : minutes;
    }

    public static void setSleepMinutes(Context context, int minutes) {
        prefs(context).edit().putInt(KEY_SLEEP_MINUTES, minutes < 0 ? 0 : minutes).apply();
    }

    /** 封面间距的可选档位数量（配合 SeekBar 的 max 使用）。 */
    public static int spacingLevelCount() {
        return SPACING_FACTORS.length;
    }

    /** 封面间距档位，取值 0 ~ {@link #spacingLevelCount()} - 1。 */
    public static int getSpacingLevel(Context context) {
        return clampSpacingLevel(prefs(context).getInt(KEY_SPACING_LEVEL, SPACING_DEFAULT_LEVEL));
    }

    public static void setSpacingLevel(Context context, int level) {
        prefs(context).edit().putInt(KEY_SPACING_LEVEL, clampSpacingLevel(level)).apply();
    }

    /** 档位对应的间距倍率（1.0 = 各形态原本的间距）。 */
    public static float spacingFactor(int level) {
        return SPACING_FACTORS[clampSpacingLevel(level)];
    }

    private static int clampSpacingLevel(int level) {
        if (level < 0) {
            return 0;
        }
        return level >= SPACING_FACTORS.length ? SPACING_FACTORS.length - 1 : level;
    }

    /**
     * 集成模式：屏幕上只留下封面流 —— 点击封面翻转出「封面背面」的播放控制面板
     * （内容与横屏分栏模式右侧的控制面板类似），长按封面打开设置界面。
     */
    public static boolean isIntegratedMode(Context context) {
        return prefs(context).getBoolean(KEY_INTEGRATED_MODE, DEFAULT_INTEGRATED_MODE);
    }

    public static void setIntegratedMode(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_INTEGRATED_MODE, enabled).apply();
    }

    /**
     * 是否在封面流的封面上显示歌曲名、作者与专辑名（设置里的「封面信息」）。
     *
     * <p>开启后这三项只画在封面上：竖屏标准模式与横屏分栏模式原本把歌曲信息显示在控制
     * 面板里，此时会隐藏面板上的标题与副标题，避免同一屏里重复出现两处。
     */
    public static boolean isCoverInfo(Context context) {
        return prefs(context).getBoolean(KEY_COVER_INFO, false);
    }

    public static void setCoverInfo(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_COVER_INFO, enabled).apply();
    }

    /** 封面大小的可选档位数量（配合 SeekBar 的 max 使用）。 */
    public static int cardSizeLevelCount() {
        return CARD_SIZE_FACTORS.length;
    }
    /** 封面大小档位，取值 0 ~ {@link #cardSizeLevelCount()} - 1。 */
    public static int getCardSizeLevel(Context context) {
        return clampCardSizeLevel(prefs(context).getInt(KEY_CARD_SIZE_LEVEL,
                CARD_SIZE_DEFAULT_LEVEL));
    }
    public static void setCardSizeLevel(Context context, int level) {
        prefs(context).edit().putInt(KEY_CARD_SIZE_LEVEL, clampCardSizeLevel(level)).apply();
    }
    /** 档位对应的封面大小倍率（1.0 = 各形态原本的卡片大小）。 */
    public static float cardSizeFactor(int level) {
        return CARD_SIZE_FACTORS[clampCardSizeLevel(level)];
    }
    private static int clampCardSizeLevel(int level) {
        if (level < 0) {
            return 0;
        }
        return level >= CARD_SIZE_FACTORS.length ? CARD_SIZE_FACTORS.length - 1 : level;
    }

    /** 卡片透明度百分比：0 = 完全不透明，100 = 最透明。 */
    public static int getCardTransparency(Context context) {
        int value = prefs(context).getInt(KEY_CARD_TRANSPARENCY, CARD_TRANSPARENCY_DEFAULT);
        if (value < 0) {
            return 0;
        }
        return value > 100 ? 100 : value;
    }

    public static void setCardTransparency(Context context, int percent) {
        int value = percent < 0 ? 0 : (percent > 100 ? 100 : percent);
        prefs(context).edit().putInt(KEY_CARD_TRANSPARENCY, value).apply();
    }

    /** 动画速率档位数量（配合 SeekBar 的 max 使用）。 */
    public static int animationSpeedLevelCount() {
        return ANIMATION_SPEED_FACTORS.length;
    }

    /** 动画速率档位，取值 0 ~ {@link #animationSpeedLevelCount()} - 1；出厂默认 1.0x。 */
    public static int getAnimationSpeedLevel(Context context) {
        return clampAnimationSpeedLevel(prefs(context).getInt(KEY_ANIMATION_SPEED,
                ANIMATION_SPEED_DEFAULT_LEVEL));
    }

    public static String getAiApi(Context context) {
        return prefs(context).getString(KEY_AI_API, "");
    }

    public static void setAiApi(Context context, String value) {
        prefs(context).edit().putString(KEY_AI_API, value == null ? "" : value.trim()).apply();
    }

    public static String getAiKey(Context context) {
        return prefs(context).getString(KEY_AI_KEY, "");
    }

    public static void setAiKey(Context context, String value) {
        prefs(context).edit().putString(KEY_AI_KEY, value == null ? "" : value.trim()).apply();
    }

    public static String getAiModel(Context context) {
        return prefs(context).getString(KEY_AI_MODEL, "");
    }

    public static void setAiModel(Context context, String value) {
        prefs(context).edit().putString(KEY_AI_MODEL, value == null ? "" : value.trim()).apply();
    }

    public static boolean isAutoCheckUpdate(Context context) {
        return prefs(context).getBoolean(KEY_AUTO_CHECK_UPDATE, true);
    }

    public static void setAutoCheckUpdate(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_AUTO_CHECK_UPDATE, enabled).apply();
    }

    public static boolean isInAppUpdate(Context context) {
        return prefs(context).getBoolean(KEY_IN_APP_UPDATE, false);
    }

    public static void setInAppUpdate(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_IN_APP_UPDATE, enabled).apply();
    }

    public static String getUcToken(Context context) {
        return prefs(context).getString(KEY_UC_TOKEN, "");
    }

    public static void setUcToken(Context context, String token) {
        prefs(context).edit().putString(KEY_UC_TOKEN,
                token == null ? "" : token.trim()).apply();
    }

    public static boolean isCrossfadeEnabled(Context context) {
        return prefs(context).getBoolean(KEY_CROSSFADE_ENABLED, false);
    }

    public static void setCrossfadeEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_CROSSFADE_ENABLED, enabled).apply();
    }

    public static boolean isOnlineWordLyricsEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ONLINE_WORD_LYRICS, true);
    }

    public static boolean isLyricsTranslationEnabled(Context context) {
        return prefs(context).getBoolean(KEY_LYRICS_TRANSLATION, false);
    }

    public static void setLyricsTranslationEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_LYRICS_TRANSLATION, enabled).apply();
    }

    public static boolean isMultiSourceResolveEnabled(Context context) {
        return prefs(context).getBoolean(KEY_MULTI_SOURCE_RESOLVE, false);
    }

    public static void setMultiSourceResolveEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_MULTI_SOURCE_RESOLVE, enabled).apply();
    }

    public static int getMultiSourceResolveCount(Context context) {
        int value = prefs(context).getInt(KEY_MULTI_SOURCE_COUNT, 2);
        return Math.max(2, Math.min(4, value));
    }

    public static void setMultiSourceResolveCount(Context context, int count) {
        prefs(context).edit().putInt(KEY_MULTI_SOURCE_COUNT,
                Math.max(2, Math.min(4, count))).apply();
    }

    public static String getOnlineGuessRelay(Context context) {
        return prefs(context).getString(KEY_ONLINE_GUESS_API_SERVER, "");
    }

    public static String getOnlineGuessIdServer(Context context) {
        return prefs(context).getString(KEY_ONLINE_GUESS_ID_SERVER, "");
    }

    public static String getOnlineGuessRelayServer(Context context) {
        return prefs(context).getString(KEY_ONLINE_GUESS_RELAY_SERVER, "");
    }

    public static String getOnlineGuessApiServer(Context context) {
        return prefs(context).getString(KEY_ONLINE_GUESS_API_SERVER, "");
    }

    public static String getOnlineGuessKey(Context context) {
        return prefs(context).getString(KEY_ONLINE_GUESS_KEY, "");
    }

    public static void setOnlineGuessServers(Context context, String idServer,
            String relayServer, String apiServer, String key) {
        prefs(context).edit()
                .putString(KEY_ONLINE_GUESS_ID_SERVER, idServer == null ? "" : idServer.trim())
                .putString(KEY_ONLINE_GUESS_RELAY_SERVER, relayServer == null ? "" : relayServer.trim())
                .putString(KEY_ONLINE_GUESS_API_SERVER, apiServer == null ? "" : apiServer.trim())
                .putString(KEY_ONLINE_GUESS_KEY, key == null ? "" : key.trim())
                .apply();
    }

    public static String getOnlineGuessRoom(Context context) {
        return prefs(context).getString(KEY_ONLINE_GUESS_ROOM, "");
    }

    public static void setOnlineGuessRoom(Context context, String value) {
        prefs(context).edit().putString(KEY_ONLINE_GUESS_ROOM,
                value == null ? "" : value.trim()).apply();
    }

    public static String getOnlineGuessPlayer(Context context) {
        return prefs(context).getString(KEY_ONLINE_GUESS_PLAYER, "");
    }

    public static void setOnlineGuessPlayer(Context context, String value) {
        prefs(context).edit().putString(KEY_ONLINE_GUESS_PLAYER,
                value == null ? "" : value.trim()).apply();
    }

    public static void setOnlineWordLyricsEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_ONLINE_WORD_LYRICS, enabled)
                .putInt(KEY_ONLINE_WORD_LYRICS_VERSION,
                        getOnlineWordLyricsVersion(context) + 1).apply();
    }

    public static boolean isMvAutoBest(Context context) {
        return prefs(context).getBoolean(KEY_MV_AUTO_BEST, true);
    }

    public static void setMvAutoBest(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_MV_AUTO_BEST, enabled).apply();
    }

    public static boolean isLocalWordLyricsEnabled(Context context) {
        return prefs(context).getBoolean(KEY_LOCAL_WORD_LYRICS, true);
    }

    public static void setLocalWordLyricsEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_LOCAL_WORD_LYRICS, enabled)
                .putInt(KEY_LOCAL_WORD_LYRICS_VERSION,
                        getLocalWordLyricsVersion(context) + 1).apply();
    }

    public static int getLocalWordLyricsVersion(Context context) {
        return prefs(context).getInt(KEY_LOCAL_WORD_LYRICS_VERSION, 0);
    }

    public static int getOnlineWordLyricsVersion(Context context) {
        return prefs(context).getInt(KEY_ONLINE_WORD_LYRICS_VERSION, 0);
    }

    public static boolean isIntegratedSlideFlipEnabled(Context context) {
        return prefs(context).getBoolean(KEY_INTEGRATED_SLIDE_FLIP, false);
    }

    public static void setIntegratedSlideFlipEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_INTEGRATED_SLIDE_FLIP, enabled).apply();
    }

    public static final int INTEGRATED_SETTINGS_ANIMATION_EXPAND = 0;
    public static final int INTEGRATED_SETTINGS_ANIMATION_ROTATE = 1;

    public static int getIntegratedSettingsAnimation(Context context) {
        return prefs(context).getInt(KEY_INTEGRATED_SETTINGS_ANIMATION,
                INTEGRATED_SETTINGS_ANIMATION_EXPAND);
    }

    public static void setIntegratedSettingsAnimation(Context context, int mode) {
        prefs(context).edit().putInt(KEY_INTEGRATED_SETTINGS_ANIMATION,
                mode == INTEGRATED_SETTINGS_ANIMATION_ROTATE
                        ? INTEGRATED_SETTINGS_ANIMATION_ROTATE
                        : INTEGRATED_SETTINGS_ANIMATION_EXPAND).apply();
    }

    public static boolean isSegmentRenderingEnabled(Context context) {
        return prefs(context).getBoolean(KEY_SEGMENT_RENDERING, false);
    }

    public static void setSegmentRenderingEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SEGMENT_RENDERING, enabled).apply();
    }

    public static int getCrossfadeSeconds(Context context) {
        int value = prefs(context).getInt(KEY_CROSSFADE_SECONDS, 3);
        return value < 0 ? 0 : value;
    }

    public static void setCrossfadeSeconds(Context context, int seconds) {
        int value = seconds < 0 ? 0 : seconds;
        prefs(context).edit().putInt(KEY_CROSSFADE_SECONDS, value).apply();
    }

    public static void setAnimationSpeedLevel(Context context, int level) {
        prefs(context).edit().putInt(KEY_ANIMATION_SPEED, clampAnimationSpeedLevel(level)).apply();
    }

    /** 档位对应的动画倍率（0.5x ~ 2.0x，1.0 = 原本速度）。 */
    public static float animationSpeedFactor(int level) {
        return ANIMATION_SPEED_FACTORS[clampAnimationSpeedLevel(level)];
    }

    /**
     * 当前生效的动画倍率，默认 1.0f。
     *
     * <p>所有动画适配点都从这里取倍率：封面流步长、ValueAnimator 时长等。
     * 值被限制在档位范围内，不会出现 0 或负数导致动画卡死。</p>
     */
    public static float getAnimationSpeedFactor(Context context) {
        return animationSpeedFactor(getAnimationSpeedLevel(context));
    }

    private static int clampAnimationSpeedLevel(int level) {
        if (level < 0) {
            return 0;
        }
        return level >= ANIMATION_SPEED_FACTORS.length
                ? ANIMATION_SPEED_FACTORS.length - 1 : level;
    }

    /**
     * 集成模式翻转出来的播放控制面板用哪种背景，取值
     * {@link #COVER_BACK_BG_SOLID} / {@link #COVER_BACK_BG_BLUR} / {@link #COVER_BACK_BG_MIRROR}。
     */
    public static int getCoverBackBackground(Context context) {
        return clampCoverBackBackground(
                prefs(context).getInt(KEY_COVER_BACK_BG, COVER_BACK_BG_SOLID));
    }

    public static void setCoverBackBackground(Context context, int mode) {
        prefs(context).edit()
                .putInt(KEY_COVER_BACK_BG, clampCoverBackBackground(mode)).apply();
    }

    private static int clampCoverBackBackground(int mode) {
        if (mode < COVER_BACK_BG_SOLID || mode > COVER_BACK_BG_MIRROR) {
            return COVER_BACK_BG_SOLID;
        }
        return mode;
    }

    /**
     * 集成模式背面板布局，取值 {@link #COVER_BACK_LAYOUT_VERTICAL}（上下布局，默认）、
     * {@link #COVER_BACK_LAYOUT_SPLIT}（左右分栏）或
     * {@link #COVER_BACK_LAYOUT_LYRICS_ONLY}（纯歌词）。
     */
    public static int getCoverBackLayout(Context context) {
        return clampCoverBackLayout(
                prefs(context).getInt(KEY_COVER_BACK_LAYOUT, COVER_BACK_LAYOUT_VERTICAL));
    }

    public static void setCoverBackLayout(Context context, int layout) {
        prefs(context).edit()
                .putInt(KEY_COVER_BACK_LAYOUT, clampCoverBackLayout(layout)).apply();
    }

    private static int clampCoverBackLayout(int layout) {
        if (layout == COVER_BACK_LAYOUT_SPLIT || layout == COVER_BACK_LAYOUT_LYRICS_ONLY) {
            return layout;
        }
        if (layout == COVER_BACK_LAYOUT_SPLIT_MINIMAL) {
            return COVER_BACK_LAYOUT_SPLIT_MINIMAL;
        }
        return COVER_BACK_LAYOUT_VERTICAL;
    }

    /**
     * 歌曲筛选，取值 {@link #SONG_FILTER_ALL}、{@link #SONG_FILTER_CHINESE}
     * 或 {@link #SONG_FILTER_ENGLISH}。
     *
     * <p>筛选只影响封面流与播放列表里出现哪些曲目，不改变扫描范围：
     * 选回「全部」后所有曲目立即回来。
     */
    public static int getSongFilter(Context context) {
        return clampSongFilter(prefs(context).getInt(KEY_SONG_FILTER, SONG_FILTER_ALL));
    }

    public static void setSongFilter(Context context, int filter) {
        prefs(context).edit().putInt(KEY_SONG_FILTER, clampSongFilter(filter))
                .putInt(KEY_SONG_FILTER_VERSION, getSongFilterVersion(context) + 1).apply();
    }

    public static String getSongFilterArtist(Context context) {
        return prefs(context).getString(KEY_SONG_FILTER_ARTIST, "");
    }

    public static void setSongFilterArtist(Context context, String artist) {
        prefs(context).edit().putString(KEY_SONG_FILTER_ARTIST,
                artist == null ? "" : artist.trim())
                .putInt(KEY_SONG_FILTER_VERSION, getSongFilterVersion(context) + 1).apply();
    }

    public static java.util.Set<String> getAiFilterIds(Context context) {
        java.util.Set<String> stored = prefs(context).getStringSet(KEY_AI_FILTER_IDS, null);
        return stored == null
                ? new java.util.HashSet<String>() : new java.util.HashSet<String>(stored);
    }

    public static void setAiFilterIds(Context context, java.util.Set<String> ids) {
        java.util.Set<String> copy = ids == null
                ? new java.util.HashSet<String>() : new java.util.HashSet<String>(ids);
        prefs(context).edit().putStringSet(KEY_AI_FILTER_IDS, copy)
                .putInt(KEY_SONG_FILTER_VERSION, getSongFilterVersion(context) + 1).apply();
    }

    public static String getAiFilterLabel(Context context) {
        return prefs(context).getString(KEY_AI_FILTER_LABEL, "");
    }

    public static void setAiFilterLabel(Context context, String label) {
        prefs(context).edit().putString(KEY_AI_FILTER_LABEL,
                label == null ? "" : label.trim()).apply();
    }

    public static int getSongFilterVersion(Context context) {
        return prefs(context).getInt(KEY_SONG_FILTER_VERSION, 0);
    }

    private static int clampSongFilter(int filter) {
        if (filter < SONG_FILTER_ALL || filter > SONG_FILTER_AI) {
            return SONG_FILTER_ALL;
        }
        return filter;
    }

    /**
     * 在线搜索的平台代号，取值见 {@link LxOnlineSearch#PLATFORM_CODES}：
     * {@code all}（聚合）、{@code wy}、{@code kw}、{@code kg}、{@code tx}、{@code mg}。
     *
     * <p>音源脚本必须支持所选平台才能取到播放地址，所以这里把代号原样保存，
     * 由 {@link LxOnlineSearch#normalize(String)} 负责把非法值退回聚合搜索。</p>
     */
    public static String getLxPlatform(Context context) {
        return LxOnlineSearch.normalize(
                prefs(context).getString(KEY_LX_PLATFORM, LxOnlineSearch.PLATFORM_ALL));
    }

    public static void setLxPlatform(Context context, String platform) {
        prefs(context).edit().putString(KEY_LX_PLATFORM, LxOnlineSearch.normalize(platform)).apply();
    }

    /** 在线搜索解析 / 下载使用的音质：128k / 320k / flac / flac24bit / master。 */
    public static String getLxQuality(Context context) {
        return normalizeLxQuality(prefs(context).getString(KEY_LX_QUALITY, "320k"));
    }

    public static void setLxQuality(Context context, String quality) {
        prefs(context).edit().putString(KEY_LX_QUALITY, normalizeLxQuality(quality)).apply();
    }

    public static String normalizeLxQualityValue(String quality) {
        return normalizeLxQuality(quality);
    }

    /** 全屏歌词背景：普通模糊。 */
    public static final int FULL_LYRICS_BG_BLUR_NORMAL = 0;
    /** 全屏歌词背景：高斯模糊。 */
    public static final int FULL_LYRICS_BG_BLUR_GAUSSIAN = 1;
    /** 全屏歌词背景：纯色。 */
    public static final int FULL_LYRICS_BG_SOLID = 2;
    /** 全屏歌词纯色背景的出厂颜色。 */
    public static final int FULL_LYRICS_BG_COLOR_DEFAULT = 0xFF14142A;

    /** Cover Flow 卡片动画：当前效果（两侧卡片统一大小与倾斜）。 */
    public static final int COVERFLOW_STYLE_CURRENT = 0;
    /** Cover Flow 卡片动画：iOS6 经典纵深递进效果。 */
    public static final int COVERFLOW_STYLE_IOS6 = 1;

    /** iOS6 卡片形状：默认圆角卡片与细描边。 */
    public static final int IOS6_CARD_SHAPE_DEFAULT = 0;
    /** iOS6 卡片形状：直角卡片，无白色描边。 */
    public static final int IOS6_CARD_SHAPE_SQUARE = 1;

    /** 主题色：用户输入 HEX 颜色。 */
    public static final int THEME_COLOR_CUSTOM = 0;
    /** 主题色：跟随当前系统壁纸。 */
    public static final int THEME_COLOR_WALLPAPER = 1;

    /** 全局背景色：跟随系统深色/浅色模式。 */
    public static final int GLOBAL_BACKGROUND_FOLLOW_SYSTEM = 0;
    /** 全局背景色：始终深色。 */
    public static final int GLOBAL_BACKGROUND_DARK = 1;
    /** 全局背景色：始终浅色。 */
    public static final int GLOBAL_BACKGROUND_LIGHT = 2;

    public static int getGlobalBackgroundMode(Context context) {
        int value = prefs(context).getInt(KEY_GLOBAL_BACKGROUND_MODE,
                GLOBAL_BACKGROUND_FOLLOW_SYSTEM);
        return value == GLOBAL_BACKGROUND_DARK || value == GLOBAL_BACKGROUND_LIGHT
                ? value : GLOBAL_BACKGROUND_FOLLOW_SYSTEM;
    }

    public static void setGlobalBackgroundMode(Context context, int mode) {
        int normalized = mode == GLOBAL_BACKGROUND_DARK || mode == GLOBAL_BACKGROUND_LIGHT
                ? mode : GLOBAL_BACKGROUND_FOLLOW_SYSTEM;
        prefs(context).edit().putInt(KEY_GLOBAL_BACKGROUND_MODE, normalized).apply();
    }

    public static int getThemeColorMode(Context context) {
        int value = prefs(context).getInt(KEY_THEME_COLOR_MODE, THEME_COLOR_CUSTOM);
        return value == THEME_COLOR_WALLPAPER ? THEME_COLOR_WALLPAPER : THEME_COLOR_CUSTOM;
    }

    public static void setThemeColorMode(Context context, int mode) {
        prefs(context).edit().putInt(KEY_THEME_COLOR_MODE,
                mode == THEME_COLOR_WALLPAPER ? THEME_COLOR_WALLPAPER : THEME_COLOR_CUSTOM)
                .apply();
    }

    /** 自定义主题色；未设置时取当前深浅色模式的 MD3 主色。 */
    public static int getThemeCustomColor(Context context) {
        return prefs(context).getInt(KEY_THEME_COLOR,
                context.getResources().getColor(R.color.md3_primary));
    }

    public static void setThemeCustomColor(Context context, int color) {
        prefs(context).edit().putInt(KEY_THEME_COLOR, color | 0xFF000000).apply();
    }

    public static int getCoverFlowStyle(Context context) {
        int value = prefs(context).getInt(KEY_COVERFLOW_STYLE, COVERFLOW_STYLE_CURRENT);
        return value == COVERFLOW_STYLE_IOS6 ? COVERFLOW_STYLE_IOS6 : COVERFLOW_STYLE_CURRENT;
    }

    public static void setCoverFlowStyle(Context context, int style) {
        prefs(context).edit().putInt(KEY_COVERFLOW_STYLE,
                style == COVERFLOW_STYLE_IOS6 ? COVERFLOW_STYLE_IOS6 : COVERFLOW_STYLE_CURRENT)
                .apply();
    }

    public static int getIos6CardShape(Context context) {
        int value = prefs(context).getInt(KEY_IOS6_CARD_SHAPE, IOS6_CARD_SHAPE_DEFAULT);
        return value == IOS6_CARD_SHAPE_SQUARE
                ? IOS6_CARD_SHAPE_SQUARE : IOS6_CARD_SHAPE_DEFAULT;
    }

    public static void setIos6CardShape(Context context, int shape) {
        prefs(context).edit().putInt(KEY_IOS6_CARD_SHAPE,
                shape == IOS6_CARD_SHAPE_SQUARE
                        ? IOS6_CARD_SHAPE_SQUARE : IOS6_CARD_SHAPE_DEFAULT).apply();
    }

    public static int getFullLyricsBackground(Context context) {
        int mode = prefs(context).getInt(KEY_FULL_LYRICS_BG, FULL_LYRICS_BG_BLUR_NORMAL);
        if (mode < FULL_LYRICS_BG_BLUR_NORMAL || mode > FULL_LYRICS_BG_SOLID) {
            return FULL_LYRICS_BG_BLUR_NORMAL;
        }
        return mode;
    }

    public static void setFullLyricsBackground(Context context, int mode) {
        int value = mode < FULL_LYRICS_BG_BLUR_NORMAL || mode > FULL_LYRICS_BG_SOLID
                ? FULL_LYRICS_BG_BLUR_NORMAL : mode;
        prefs(context).edit().putInt(KEY_FULL_LYRICS_BG, value).apply();
    }

    public static int getFullLyricsBackgroundColor(Context context) {
        return prefs(context).getInt(KEY_FULL_LYRICS_BG_COLOR, FULL_LYRICS_BG_COLOR_DEFAULT);
    }

    public static void setFullLyricsBackgroundColor(Context context, int color) {
        prefs(context).edit().putInt(KEY_FULL_LYRICS_BG_COLOR, color | 0xFF000000).apply();
    }

    private static String normalizeLxQuality(String quality) {
        if ("128k".equals(quality)) {
            return "128k";
        }
        if ("flac".equals(quality)) {
            return "flac";
        }
        if ("flac24bit".equals(quality) || "hires".equals(quality)) {
            return "flac24bit";
        }
        if ("master".equals(quality)) {
            return "master";
        }
        return "320k";
    }

    /** 封面流背景：纯黑（默认，与改动前一致）。 */
    public static final int COVERFLOW_BG_BLACK = 0;
    /** 封面流背景：用户输入的 HEX 颜色。 */
    public static final int COVERFLOW_BG_CUSTOM = 1;
    /** 封面流背景：动态跟随当前播放歌曲封面的主题色。 */
    public static final int COVERFLOW_BG_COVER = 2;

    /** 纯黑背景的取值。 */
    public static final int COVERFLOW_BG_BLACK_COLOR = 0xFF000000;
    /** 「自定义」背景的出厂颜色：深靛蓝，与纯黑有区分度但不刺眼。 */
    public static final int COVERFLOW_BG_CUSTOM_DEFAULT = 0xFF14142A;

    /** 封面流背景的样式（见 {@link #getCoverFlowBackground}）。 */
    private static final String KEY_COVERFLOW_BG = "coverflow_bg";
    /** 「自定义」封面流背景的颜色（ARGB）。 */
    private static final String KEY_COVERFLOW_BG_COLOR = "coverflow_bg_color";

    /**
     * 封面流背景样式，取值 {@link #COVERFLOW_BG_BLACK}、{@link #COVERFLOW_BG_CUSTOM}
     * 或 {@link #COVERFLOW_BG_COVER}。
     */
    public static int getCoverFlowBackground(Context context) {
        return clampCoverFlowBackground(prefs(context).getInt(KEY_COVERFLOW_BG, COVERFLOW_BG_BLACK));
    }

    public static void setCoverFlowBackground(Context context, int mode) {
        prefs(context).edit().putInt(KEY_COVERFLOW_BG, clampCoverFlowBackground(mode)).apply();
    }

    private static int clampCoverFlowBackground(int mode) {
        if (mode < COVERFLOW_BG_BLACK || mode > COVERFLOW_BG_COVER) {
            return COVERFLOW_BG_BLACK;
        }
        return mode;
    }

    /** 「自定义」封面流背景的颜色（ARGB），未设置时返回 {@link #COVERFLOW_BG_CUSTOM_DEFAULT}。 */
    public static int getCoverFlowCustomColor(Context context) {
        return prefs(context).getInt(KEY_COVERFLOW_BG_COLOR, COVERFLOW_BG_CUSTOM_DEFAULT);
    }

    public static void setCoverFlowCustomColor(Context context, int color) {
        prefs(context).edit().putInt(KEY_COVERFLOW_BG_COLOR, color | 0xFF000000).apply();
    }

    /**
     * 解析用户输入的 HEX 颜色：接受 {@code #RRGGBB}、{@code RRGGBB}、{@code #AARRGGBB}
     * 与 {@code AARRGGBB}（大小写均可，忽略首尾空格）。
     *
     * @return 不透明 ARGB 颜色；格式不合法时返回 -1
     */
    public static int parseHexColor(String text) {
        if (text == null) {
            return -1;
        }
        String value = text.trim();
        if (value.startsWith("#")) {
            value = value.substring(1);
        }
        if (value.length() != 6 && value.length() != 8) {
            return -1;
        }
        long color = 0L;
        for (int i = 0; i < value.length(); i++) {
            int digit = Character.digit(value.charAt(i), 16);
            if (digit < 0) {
                return -1;
            }
            color = (color << 4) | digit;
        }
        int argb = (int) color;
        if (value.length() == 6) {
            argb |= 0xFF000000;
        } else if ((argb >>> 24) == 0) {
            // 全透明没有意义：按不透明处理，否则背景会直接消失
            argb |= 0xFF000000;
        }
        return argb;
    }

    /** 把颜色格式化成 {@code #RRGGBB}，供设置界面回显。 */
    public static String formatHexColor(int color) {
        return String.format(java.util.Locale.US, "#%06X", color & 0xFFFFFF);
    }

    /**
     * 在线歌单勾选状态的指纹：勾选 / 取消任意一份歌单、或改动「在线歌单」总开关都会变。
     *
     * <p>主界面用它判断「选择要扫描的文件夹」里对歌单的改动 —— 只看曲目总数会漏掉
     * 「取消勾选 A、同时勾选 B，总数恰好不变」这种情形。</p>
     */
    public static String getPlaylistSelectionSignature(Context context) {
        List<String> ids = new ArrayList<String>(getExcludedPlaylists(context));
        Collections.sort(ids);
        StringBuilder builder = new StringBuilder(isPlaylistIncluded(context) ? "1:" : "0:");
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(ids.get(i));
        }
        return builder.toString();
    }
    /** 渲染模式：即时渲染（默认）—— 拖到哪一张就立刻加载哪一张的封面与歌词。 */
    public static final int RENDER_MODE_IMMEDIATE = 0;
    /** 渲染模式：播放时渲染 —— 拖动与浏览时只显示占位封面与无歌词状态，开始播放才加载。 */
    public static final int RENDER_MODE_ON_PLAY = 1;
    /**
     * 渲染模式，见 {@link #RENDER_MODE_IMMEDIATE} 与 {@link #RENDER_MODE_ON_PLAY}。
     * <p>「播放时渲染」用于缓解拖动封面流时的卡顿：绘制过程不再发起真实封面与倒影
     * 解码，也不在浏览时读取歌词，只有开始播放某首时才统一加载一次。</p>
     */
    public static int getRenderMode(Context context) {
        return prefs(context).getInt(KEY_RENDER_MODE, RENDER_MODE_IMMEDIATE)
                == RENDER_MODE_ON_PLAY ? RENDER_MODE_ON_PLAY : RENDER_MODE_IMMEDIATE;
    }
    public static void setRenderMode(Context context, int mode) {
        prefs(context).edit()
                .putInt(KEY_RENDER_MODE, mode == RENDER_MODE_ON_PLAY
                        ? RENDER_MODE_ON_PLAY : RENDER_MODE_IMMEDIATE)
                .apply();
    }
    /** 封面获取方式：默认（本地读内嵌封面，在线用音源封面）。 */
    public static final int COVER_FETCH_MODE_DEFAULT = 0;
    /** 封面获取方式：全部使用必应图片搜索。 */
    public static final int COVER_FETCH_MODE_BING = 1;
    /** 封面获取方式：全部音源模式（普通歌曲同默认，周杰伦专属酷狗封面）。 */
    public static final int COVER_FETCH_MODE_ALL_SOURCE = 2;

    /** 封面获取方式设置键。 */
    private static final String KEY_COVER_FETCH_MODE = "cover_fetch_mode";

    /** 读取封面获取方式，非法值回落到默认模式。 */
    public static int getCoverFetchMode(Context context) {
        int value = prefs(context).getInt(KEY_COVER_FETCH_MODE, COVER_FETCH_MODE_DEFAULT);
        if (value == COVER_FETCH_MODE_BING || value == COVER_FETCH_MODE_ALL_SOURCE) {
            return value;
        }
        return COVER_FETCH_MODE_DEFAULT;
    }

    /** 写入封面获取方式。 */
    public static void setCoverFetchMode(Context context, int mode) {
        int value = mode == COVER_FETCH_MODE_BING || mode == COVER_FETCH_MODE_ALL_SOURCE
                ? mode : COVER_FETCH_MODE_DEFAULT;
        prefs(context).edit().putInt(KEY_COVER_FETCH_MODE, value).apply();
    }
}
/* end of PlayerPreferences */
