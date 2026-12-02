package wza.Cover.flow;

import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 设置界面，共二十二个功能：
 * 1. 清屏播放：只保留封面流、播放/暂停键与设置按钮；
 * 2. 横屏布局：封面流在左（3:1）或封面流占满全屏的浮层模式；
 * 3. 竖屏布局：标准竖屏（顶部歌词面板 + 底部控制面板），或把横屏浮层模式竖过来
 *    （封面流占满全屏，歌词在上方、透明控制栏在下方）；
 * 4. 横屏分栏模式一次展示的封面数量：7 张（默认）或 5 张（封面图更大）；
 * 5. 封面间距：封面流里卡片之间的距离（55% ~ 160% 倍率，所有形态通用）；
 * 6. 播放顺序：默认顺序 / 随机模式（封面流与播放顺序统一）；
 * 7. 睡眠计时：到达指定时间后自动停止播放；
 * 8. 扫描的文件夹：点击本项进入二级界面 {@link FolderPickerActivity} 勾选。
 * 9. 屏幕方向：跟随系统 / 固定竖屏 / 固定横屏（对所有界面生效）。
 * 10. 简洁界面：只显示封面流与歌词，点歌词暂停/播放、长按歌词进设置。
 * 11. 隐藏状态栏：全屏显示，不显示系统状态栏（对所有界面生效）。
 * 12. 歌词：点击本项进入二级界面 {@link LyricsSettingsActivity}，可调文字大小、
 *     延迟校准，以及单行歌词显示原文还是译文。
 * 13. 屏幕切换动画：旋转归位（默认）或淡入（只在「浮层 ←→ 浮层」切换时生效）。
 * 14. 集成模式：只保留封面流，点击封面翻转出背面控制面板、长按封面打开设置。
 * 15. 备份／恢复：点击本项进入二级界面 {@link BackupActivity}，可把当前全部设置导出为一个
 *     文件，换新手机后用该文件恢复。
 * 16. 封面大小：自定义封面流里卡片的尺寸（0.6 ~ 1.6 倍），间距与倒影随之等比变化。
 * 17. 集成模式背面板背景：纯色底板、封面高斯模糊、封面上下轴对称。
 * 18. 歌曲筛选：全部显示 / 只显示中文歌 / 只显示英文歌（只影响封面流与播放列表，
 *     不改变扫描范围，选回「全部」后所有曲目立即回来）。
 * 19. 在线搜索（LX 音源）：点击本项进入二级界面 {@link LxSearchActivity}，
 *     选择本地 LX 音源脚本后即可搜索在线歌曲并加入播放列表。
 * 20. 封面流背景：卡片之外的背景色（纯黑 / 自定义 HEX 颜色 / 动态跟随当前播放
 *     歌曲的封面主题色），见 {@link PlayerPreferences#getCoverFlowBackground}。
 * 21. 渲染模式：即时渲染（默认）/ 播放时渲染（拖动与浏览时不加载封面与歌词）。
 * 22. 卡片透明度：控制封面流里卡片的透明度（0% 完全不透明并按远近压暗，100% 最透明）。
 *
 * 文件夹的读取、勾选与保存都在二级界面里完成（点「确定」后立即写入设置），
 * 本界面只显示当前生效的摘要，长列表不会再挤在主界面里把「确定」挤出屏幕。
 * 勾选状态保存在确定按钮上：取消则完全不改动已保存的设置。
 */
public class SettingsActivity extends ThemedActivity implements View.OnClickListener {

    public static final String EXTRA_FROM_CARD = "from_cover_card";
    public static final String EXTRA_CARD_ALREADY_FLIPPED = "card_already_flipped";
    public static final String EXTRA_CARD_LEFT = "card_left";
    public static final String EXTRA_CARD_TOP = "card_top";
    public static final String EXTRA_CARD_WIDTH = "card_width";
    public static final String EXTRA_CARD_HEIGHT = "card_height";

    private boolean fromCard;
    private boolean cardTransitionRunning;
    private boolean cardStartApplied;
    private boolean cardExpandStarted;
    private boolean cardClosing;
    private boolean cardAlreadyFlipped;
    private int cardLeft, cardTop, cardWidth, cardHeight;
    private View cardRoot;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ScrollView settingsScroll;
    private final List<SearchEntry> searchEntries = new ArrayList<SearchEntry>();

    private Switch cleanSwitch;
    /** 简洁界面：只显示封面流与歌词（点击歌词暂停/播放，长按歌词进设置）。 */
    private Switch simpleSwitch;
    /** 集成模式：只保留封面流（点击封面翻转出控制面板，长按封面进设置）。 */
    private Switch integratedSwitch;
    /** 隐藏状态栏：开启后所有界面全屏显示。 */
    private Switch statusBarSwitch;
    private RadioGroup landscapeGroup;
    /** 竖屏布局的单选项组：标准竖屏 / 封面流占满全屏的浮层模式。 */
    private RadioGroup portraitGroup;
    /** 屏幕方向的单选项组：跟随系统 / 固定竖屏 / 固定横屏。 */
    private RadioGroup orientationGroup;
    /** 屏幕切换动画的单选项组：旋转归位与淡入。 */
    private RadioGroup orientationAnimGroup;
    private RadioGroup splitCoversGroup;
    /** Cover Flow 卡片动画：当前效果 / iOS6。 */
    private RadioGroup coverFlowStyleGroup;
    private RadioGroup ios6CardShapeGroup;
    private RadioGroup playOrderGroup;
    /** 进度条模式的单选项组：圆点样式 / 细线样式。 */
    private RadioGroup progressStyleGroup;
    /** 细线进度条粗细档位（1 / 1.5 / 2 / 3 / 4 dp，仅细线模式生效）。 */
    private SeekBar lineThicknessSeek;
    private TextView lineThicknessValue;
    /** 集成模式背面板背景的单选项组：纯色底板、封面高斯模糊、封面上下轴对称。 */
    private RadioGroup coverBackBgGroup;
    /** 集成模式背面板布局的单选项组：上下 / 左右分栏 / 纯歌词。 */
    private RadioGroup coverBackLayoutGroup;
    /** 歌曲筛选的单选项组：全部显示 / 只显示中文歌 / 只显示英文歌。 */
    /** 封面流背景的单选项组：纯黑、自定义 HEX 颜色、跟随当前播放歌曲封面主题色。 */
    private RadioGroup coverFlowBgGroup;
    /** 「自定义」封面流背景的 HEX 输入框。 */
    private EditText coverFlowColorInput;
    /** 全屏歌词背景：普通模糊 / 高斯模糊 / 纯色。 */
    private RadioGroup fullLyricsBgGroup;
    private EditText fullLyricsBgColorInput;
    /** 主题色来源与自定义 HEX。 */
    private RadioGroup themeColorGroup;
    private EditText themeColorInput;
    /** 全局背景色模式。 */
    private RadioGroup globalBackgroundGroup;
    private RadioGroup designStyleGroup;
    private SeekBar sleepSeek;
    private TextView sleepValue;
    private Button sleepCustomButton;
    private int sleepCustomMinutes = -1;
    private static final int SLEEP_SEEK_MAX = 90;
    private SeekBar spacingSeek;
    /** 显示当前间距档位对应的百分比（100% = 各形态原本的间距）。 */
    private TextView spacingValue;
    /** 封面大小：SeekBar 的刻度就是档位，右侧显示当前倍率（100% = 原本的卡片大小）。 */
    private SeekBar cardSizeSeek;
    private TextView cardSizeValue;
    /** 卡片透明度：SeekBar 的刻度就是 0 ~ 100 的百分比（0 = 完全不透明）。 */
    private SeekBar cardTransparencySeek;
    private TextView cardTransparencyValue;
    /** 动画速率：SeekBar 的刻度就是档位，右侧显示当前倍率（1.0x = 原本速度）。 */
    private SeekBar animationSpeedSeek;
    private TextView animationSpeedValue;
    private Switch crossfadeSwitch;
    private EditText crossfadeInput;
    private Switch integratedSlideFlipSwitch;
    private Spinner integratedSettingsAnimSpinner;
    private Spinner languageSpinner;
    private static final int REQUEST_LANGUAGE_PACK = 1401;
    private Switch volumeBalanceSwitch;
    private SeekBar volumeBalanceSeek;
    private TextView volumeBalanceValue;
    private Switch vibrationSwitch;
    private SeekBar vibrationStrengthSeek;
    private TextView vibrationStrengthValue;
    /** 显示当前生效的扫描文件夹摘要（文件夹在二级界面里修改）。 */
    private TextView folderSummary;
    /** 显示当前生效的歌词设置摘要（歌词在二级界面里修改）。 */
    private TextView lyricsSummary;

    /** 「封面信息」开关：是否在封面流每张封面上绘制歌曲名 / 作者 / 专辑名。 */
    private Switch coverInfoSwitch;
    private Switch autoCheckUpdateSwitch;
    /** 渲染模式的单选项组：即时渲染 / 播放时渲染（拖动时不加载封面与歌词）。 */
    private RadioGroup renderModeGroup;
    /** 封面获取模式的单选项组：默认模式 / 全部必应模式。 */
    private RadioGroup coverFetchGroup;
    /** 睡眠计时可选分钟数；第一项 0 表示关闭。 */
    private static final int[] SLEEP_MINUTES = {0, 5, 10, 15, 30, 60};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        setupCardTransition();

        settingsScroll = (ScrollView) findViewById(R.id.settings_scroll);
        findViewById(R.id.btn_settings_search).setOnClickListener(this);
        buildSearchEntries();

        cleanSwitch = (Switch) findViewById(R.id.switch_clean_mode);
        simpleSwitch = (Switch) findViewById(R.id.switch_simple_ui);
        integratedSwitch = (Switch) findViewById(R.id.switch_integrated_mode);
        integratedSlideFlipSwitch = (Switch) findViewById(R.id.switch_integrated_slide_flip);
        integratedSettingsAnimSpinner =
                (Spinner) findViewById(R.id.spinner_integrated_settings_anim);
        languageSpinner = (Spinner) findViewById(R.id.spinner_language);
        statusBarSwitch = (Switch) findViewById(R.id.switch_hide_status_bar);
        landscapeGroup = (RadioGroup) findViewById(R.id.group_landscape_mode);
        portraitGroup = (RadioGroup) findViewById(R.id.group_portrait_mode);
        orientationGroup = (RadioGroup) findViewById(R.id.group_orientation);
        orientationAnimGroup = (RadioGroup) findViewById(R.id.group_orientation_anim);
        splitCoversGroup = (RadioGroup) findViewById(R.id.group_split_covers);
        coverFlowStyleGroup = (RadioGroup) findViewById(R.id.group_coverflow_style);
        ios6CardShapeGroup = (RadioGroup) findViewById(R.id.group_ios6_card_shape);
        playOrderGroup = (RadioGroup) findViewById(R.id.group_play_order);
        progressStyleGroup = (RadioGroup) findViewById(R.id.group_progress_style);
        lineThicknessSeek = (SeekBar) findViewById(R.id.seek_line_thickness);
        lineThicknessValue = (TextView) findViewById(R.id.tv_line_thickness_value);
        coverBackBgGroup = (RadioGroup) findViewById(R.id.group_cover_back_bg);
        coverBackLayoutGroup = (RadioGroup) findViewById(R.id.group_cover_back_layout);
        coverFlowBgGroup = (RadioGroup) findViewById(R.id.group_coverflow_bg);
        coverFlowColorInput = (EditText) findViewById(R.id.et_coverflow_bg_color);
        fullLyricsBgGroup = (RadioGroup) findViewById(R.id.group_full_lyrics_bg);
        fullLyricsBgColorInput = (EditText) findViewById(R.id.et_full_lyrics_bg_color);
        themeColorGroup = (RadioGroup) findViewById(R.id.group_theme_color);
        themeColorInput = (EditText) findViewById(R.id.et_theme_color);
        globalBackgroundGroup = (RadioGroup) findViewById(R.id.group_global_background);
        designStyleGroup = (RadioGroup) findViewById(R.id.group_design_style);
        sleepSeek = (SeekBar) findViewById(R.id.seek_sleep_timer);
        sleepValue = (TextView) findViewById(R.id.tv_sleep_value);
        sleepCustomButton = (Button) findViewById(R.id.btn_sleep_custom);
        spacingSeek = (SeekBar) findViewById(R.id.seek_spacing);
        spacingValue = (TextView) findViewById(R.id.tv_spacing_value);
        cardSizeSeek = (SeekBar) findViewById(R.id.seek_card_size);
        cardSizeValue = (TextView) findViewById(R.id.tv_card_size_value);
        cardTransparencySeek = (SeekBar) findViewById(R.id.seek_card_transparency);
        cardTransparencyValue = (TextView) findViewById(R.id.tv_card_transparency_value);
        animationSpeedSeek = (SeekBar) findViewById(R.id.seek_animation_speed);
        animationSpeedValue = (TextView) findViewById(R.id.tv_animation_speed_value);
        crossfadeSwitch = (Switch) findViewById(R.id.switch_crossfade);
        crossfadeInput = (EditText) findViewById(R.id.et_crossfade_seconds);
        volumeBalanceSwitch = (Switch) findViewById(R.id.switch_volume_balance);
        volumeBalanceSeek = (SeekBar) findViewById(R.id.seek_volume_balance);
        volumeBalanceValue = (TextView) findViewById(R.id.tv_volume_balance_value);
        vibrationSwitch = (Switch) findViewById(R.id.switch_vibration_feedback);
        vibrationStrengthSeek = (SeekBar) findViewById(R.id.seek_vibration_strength);
        vibrationStrengthValue = (TextView) findViewById(R.id.tv_vibration_strength_value);
        folderSummary = (TextView) findViewById(R.id.folder_summary);
        lyricsSummary = (TextView) findViewById(R.id.lyrics_summary);
        coverInfoSwitch = (Switch) findViewById(R.id.switch_cover_info);
        autoCheckUpdateSwitch = (Switch) findViewById(R.id.switch_auto_check_update);
        renderModeGroup = (RadioGroup) findViewById(R.id.group_render_mode);
        coverFetchGroup = (RadioGroup) findViewById(R.id.group_cover_fetch);

        cleanSwitch.setChecked(PlayerPreferences.isCleanMode(this));
        simpleSwitch.setChecked(PlayerPreferences.isSimpleUi(this));
        integratedSwitch.setChecked(PlayerPreferences.isIntegratedMode(this));
        integratedSlideFlipSwitch.setChecked(
                PlayerPreferences.isIntegratedSlideFlipEnabled(this));
        ArrayAdapter<String> settingsAnimAdapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item,
                new String[]{getString(R.string.settings_integrated_settings_anim_expand),
                        getString(R.string.settings_integrated_settings_anim_rotate)});
        settingsAnimAdapter.setDropDownViewResource(
                android.R.layout.simple_spinner_dropdown_item);
        integratedSettingsAnimSpinner.setAdapter(settingsAnimAdapter);
        integratedSettingsAnimSpinner.setSelection(
                PlayerPreferences.getIntegratedSettingsAnimation(this)
                        == PlayerPreferences.INTEGRATED_SETTINGS_ANIMATION_ROTATE ? 1 : 0);
        setupLanguageSpinner();
        statusBarSwitch.setChecked(PlayerPreferences.isHideStatusBar(this));
        coverInfoSwitch.setChecked(PlayerPreferences.isCoverInfo(this));
        autoCheckUpdateSwitch.setChecked(PlayerPreferences.isAutoCheckUpdate(this));
        autoCheckUpdateSwitch.setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(android.widget.CompoundButton buttonView,
                            boolean isChecked) {
                        PlayerPreferences.setAutoCheckUpdate(SettingsActivity.this, isChecked);
                    }
                });
        findViewById(R.id.btn_netdisk_settings).setOnClickListener(this);
        // 渲染模式：即时渲染（默认）/ 播放时渲染
        renderModeGroup.check(renderModeRadioId(PlayerPreferences.getRenderMode(this)));
        // 封面获取模式：默认模式 / 全部必应模式
        coverFetchGroup.check(coverFetchRadioId(PlayerPreferences.getCoverFetchMode(this)));
        landscapeGroup.check(PlayerPreferences.getLandscapeMode(this)
                == PlayerPreferences.LANDSCAPE_MODE_OVERLAY
                ? R.id.radio_land_overlay : R.id.radio_land_split);
        // 竖屏布局：标准竖屏 / 把横屏浮层模式竖过来（封面流占满全屏）
        portraitGroup.check(PlayerPreferences.getPortraitMode(this)
                == PlayerPreferences.PORTRAIT_MODE_OVERLAY
                ? R.id.radio_portrait_overlay : R.id.radio_portrait_standard);
        // 屏幕方向：跟随系统 / 固定竖屏 / 固定横屏（对所有界面生效）
        orientationGroup.check(orientationRadioId(PlayerPreferences.getOrientation(this)));
        // 屏幕切换动画：旋转归位与淡入
        orientationAnimGroup.check(PlayerPreferences.getOrientationAnimation(this)
                == PlayerPreferences.ORIENTATION_ANIMATION_FADE
                ? R.id.radio_anim_fade : R.id.radio_anim_roll);
        splitCoversGroup.check(PlayerPreferences.getSplitCovers(this)
                == PlayerPreferences.SPLIT_COVERS_FIVE
                ? R.id.radio_split_covers_five : R.id.radio_split_covers_seven);
        coverFlowStyleGroup.check(PlayerPreferences.getCoverFlowStyle(this)
                == PlayerPreferences.COVERFLOW_STYLE_IOS6
                ? R.id.radio_coverflow_style_ios6 : R.id.radio_coverflow_style_current);
        ios6CardShapeGroup.check(PlayerPreferences.getIos6CardShape(this)
                == PlayerPreferences.IOS6_CARD_SHAPE_SQUARE
                ? R.id.radio_ios6_shape_square : R.id.radio_ios6_shape_default);
        playOrderGroup.check(PlayerPreferences.getPlayOrder(this)
                == PlayerPreferences.PLAY_ORDER_SHUFFLE
                ? R.id.radio_order_shuffle : R.id.radio_order_default);
        // 进度条模式：圆点样式（默认）/ 细线样式
        progressStyleGroup.check(PlayerPreferences.getProgressStyle(this)
                == PlayerPreferences.PROGRESS_STYLE_LINE
                ? R.id.radio_progress_line : R.id.radio_progress_dot);
        // 细线粗细：档位即 dp 值（1 / 1.5 / 2 / 3 / 4），实时刷新右侧数值
        lineThicknessSeek.setMax(PlayerPreferences.LINE_THICKNESS_LEVEL_COUNT - 1);
        lineThicknessSeek.setProgress(PlayerPreferences.getLineThicknessLevel(this));
        lineThicknessSeek.setOnSeekBarChangeListener(new LineThicknessSeekListener());
        updateLineThicknessValue(lineThicknessSeek.getProgress());
        // 集成模式背面板背景：纯色底板、封面高斯模糊、封面上下轴对称
        coverBackBgGroup.check(coverBackBgRadioId(PlayerPreferences.getCoverBackBackground(this)));
        // 集成模式背面板布局：上下 / 左右分栏 / 纯歌词
        coverBackLayoutGroup.check(coverBackLayoutRadioId(
                PlayerPreferences.getCoverBackLayout(this)));
        // 封面流背景：纯黑 / 自定义 HEX 颜色 / 跟随当前播放歌曲封面的主题色
        coverFlowBgGroup.check(coverFlowBgRadioId(PlayerPreferences.getCoverFlowBackground(this)));
        coverFlowColorInput.setText(
                PlayerPreferences.formatHexColor(PlayerPreferences.getCoverFlowCustomColor(this)));
        fullLyricsBgGroup.check(fullLyricsBgRadioId(
                PlayerPreferences.getFullLyricsBackground(this)));
        fullLyricsBgColorInput.setText(PlayerPreferences.formatHexColor(
                PlayerPreferences.getFullLyricsBackgroundColor(this)));
        themeColorGroup.check(PlayerPreferences.getThemeColorMode(this)
                == PlayerPreferences.THEME_COLOR_WALLPAPER
                ? R.id.radio_theme_wallpaper : R.id.radio_theme_custom);
        themeColorInput.setText(PlayerPreferences.formatHexColor(
                PlayerPreferences.getThemeCustomColor(this)));
        int globalBackgroundMode = PlayerPreferences.getGlobalBackgroundMode(this);
        globalBackgroundGroup.check(globalBackgroundMode
                == PlayerPreferences.GLOBAL_BACKGROUND_DARK ? R.id.radio_global_dark
                : globalBackgroundMode == PlayerPreferences.GLOBAL_BACKGROUND_LIGHT
                        ? R.id.radio_global_light : R.id.radio_global_follow);
        designStyleGroup.check(PlayerPreferences.getDesignStyle(this)
                == PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS
                ? R.id.radio_design_glass : R.id.radio_design_md3);
        setupSleepTimer();
        // 封面间距：SeekBar 的每个刻度对应一档倍率，右侧实时显示百分比
        spacingSeek.setMax(PlayerPreferences.spacingLevelCount() - 1);
        spacingSeek.setProgress(PlayerPreferences.getSpacingLevel(this));
        spacingSeek.setOnSeekBarChangeListener(new SpacingSeekListener());
        updateSpacingValue(spacingSeek.getProgress());
        // 封面大小：与封面间距同一套做法（刻度即档位），实际值在点「确定」后写入设置
        cardSizeSeek.setMax(PlayerPreferences.cardSizeLevelCount() - 1);
        cardSizeSeek.setProgress(PlayerPreferences.getCardSizeLevel(this));
        cardSizeSeek.setOnSeekBarChangeListener(new CardSizeSeekListener());
        updateCardSizeValue(cardSizeSeek.getProgress());
        // 卡片透明度：0 ~ 100 的百分比（0 = 完全不透明）
        cardTransparencySeek.setMax(100);
        cardTransparencySeek.setProgress(PlayerPreferences.getCardTransparency(this));
        cardTransparencySeek.setOnSeekBarChangeListener(new CardTransparencySeekListener());
        updateCardTransparencyValue(cardTransparencySeek.getProgress());
        // 动画速率：与封面大小同一套做法（刻度即档位），实际值在点「确定」后写入设置
        animationSpeedSeek.setMax(PlayerPreferences.animationSpeedLevelCount() - 1);
        animationSpeedSeek.setProgress(PlayerPreferences.getAnimationSpeedLevel(this));
        animationSpeedSeek.setOnSeekBarChangeListener(new AnimationSpeedSeekListener());
        updateAnimationSpeedValue(animationSpeedSeek.getProgress());
        crossfadeSwitch.setChecked(PlayerPreferences.isCrossfadeEnabled(this));
        crossfadeInput.setText(String.valueOf(
                PlayerPreferences.getCrossfadeSeconds(this)));
        crossfadeInput.setEnabled(crossfadeSwitch.isChecked());
        volumeBalanceSwitch.setChecked(VolumeBalance.isEnabled(this));
        volumeBalanceSeek.setMax(100);
        volumeBalanceSeek.setProgress(VolumeBalance.getPercent(this));
        volumeBalanceSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                volumeBalanceValue.setText(getString(
                        R.string.settings_volume_balance_value, progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        volumeBalanceValue.setText(getString(R.string.settings_volume_balance_value,
                volumeBalanceSeek.getProgress()));
        volumeBalanceSeek.setEnabled(volumeBalanceSwitch.isChecked());
        volumeBalanceSwitch.setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(android.widget.CompoundButton buttonView,
                            boolean isChecked) {
                        volumeBalanceSeek.setEnabled(isChecked);
                    }
                });
        crossfadeSwitch.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                crossfadeInput.setEnabled(isChecked);
            }
        });
        vibrationSwitch.setChecked(PlayerPreferences.isVibrationEnabled(this));
        vibrationStrengthSeek.setMax(100);
        vibrationStrengthSeek.setProgress(PlayerPreferences.getVibrationStrength(this));
        vibrationStrengthSeek.setOnSeekBarChangeListener(new VibrationStrengthSeekListener());
        updateVibrationStrengthValue(vibrationStrengthSeek.getProgress());
        vibrationStrengthSeek.setEnabled(vibrationSwitch.isChecked());
        vibrationSwitch.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                vibrationStrengthSeek.setEnabled(isChecked);
                if (isChecked) {
                    VibrationFeedback.selection(buttonView);
                }
            }
        });
        refreshFoldersSummary();
        refreshLyricsSummary();

        findViewById(R.id.btn_scan_folders).setOnClickListener(this);
        findViewById(R.id.btn_lyrics_settings).setOnClickListener(this);
        findViewById(R.id.btn_backup_settings).setOnClickListener(this);
        findViewById(R.id.btn_account_management).setOnClickListener(this);
        findViewById(R.id.btn_import_language).setOnClickListener(this);
        findViewById(R.id.btn_about).setOnClickListener(this);
        findViewById(R.id.btn_lx_search_settings).setOnClickListener(this);
        findViewById(R.id.btn_lx_source_settings).setOnClickListener(this);
        findViewById(R.id.btn_album_cover_manager).setOnClickListener(this);
        findViewById(R.id.btn_ai_settings).setOnClickListener(this);
        findViewById(R.id.btn_mv_settings).setOnClickListener(this);
        findViewById(R.id.btn_song_filter_settings).setOnClickListener(this);
        findViewById(R.id.btn_lx_playlist_settings).setOnClickListener(this);
        findViewById(R.id.btn_settings_cancel).setOnClickListener(this);
        findViewById(R.id.btn_settings_confirm).setOnClickListener(this);
    }

    /** 当前生效的扫描文件夹摘要：未启用过滤 = 全部；启用但一项没选 = 不扫描本地。 */
    private void refreshFoldersSummary() {
        List<String> picked = PlayerPreferences.getFolders(this);
        boolean filter = PlayerPreferences.isFolderFilterEnabled(this);
        String folders;
        if (!filter) {
            folders = getString(R.string.settings_folders_all);
        } else if (picked.isEmpty()) {
            folders = getString(R.string.settings_folders_none);
        } else {
            folders = getString(R.string.settings_folders_picked, picked.size());
        }
        // 歌单可以逐份勾选：这里显示实际参与封面流的歌单数量
        int enabledPlaylists = PlayerPreferences.isPlaylistIncluded(this)
                ? LxPlaylist.enabledPlaylists(this).size() : 0;
        String playlist = enabledPlaylists > 0
                ? getString(R.string.settings_folders_playlist_count, enabledPlaylists)
                : getString(R.string.settings_folders_playlist_off);
        folderSummary.setText(getString(R.string.settings_folders_summary, folders, playlist));
    }

    /** 当前生效的歌词设置摘要：字号 / 全屏比例 / 延迟校准 / 单行内容 / 对齐。 */
    private void refreshLyricsSummary() {
        if (lyricsSummary == null) {
            return;
        }
        int sp = PlayerPreferences.getLyricsTextSizeSp(this);
        int fullScreen = PlayerPreferences.getLyricsFullScreenScalePercent(this);
        String delay = LyricsSettingsActivity.delayLabel(this,
                PlayerPreferences.getLyricsDelayMs(this));
        String rowText = getString(PlayerPreferences.getSingleRowTextMode(this)
                == PlayerPreferences.LYRICS_ROW_TRANSLATION
                ? R.string.settings_lyrics_row_translation
                : R.string.settings_lyrics_row_original);
        String alignment = getString(PlayerPreferences.getLyricsAlignment(this)
                == PlayerPreferences.LYRICS_ALIGN_LEFT
                ? R.string.lyrics_alignment_left : R.string.lyrics_alignment_center);
        lyricsSummary.setText(getString(R.string.settings_lyrics_summary,
                sp, fullScreen, delay, rowText, alignment));
    }

    @Override
    public void onClick(View view) {
        VibrationFeedback.tap(view);
        int id = view.getId();
        if (id == R.id.btn_settings_search) {
            showSettingsSearch();
        } else if (id == R.id.btn_scan_folders) {
            startActivity(new Intent(this, FolderPickerActivity.class));
        } else if (id == R.id.btn_lyrics_settings) {
            startActivity(new Intent(this, LyricsSettingsActivity.class));
        } else if (id == R.id.btn_backup_settings) {
            startActivity(new Intent(this, BackupActivity.class));
        } else if (id == R.id.btn_account_management) {
            startActivity(new Intent(this, AccountActivity.class));
        } else if (id == R.id.btn_import_language) {
            importLanguagePack();
        } else if (id == R.id.btn_about) {
            startActivity(new Intent(this, AboutActivity.class));
        } else if (id == R.id.btn_netdisk_settings) {
            startActivity(new Intent(this, NetDiskActivity.class));
        } else if (id == R.id.btn_lx_search_settings) {
            startActivity(new Intent(this, LxSearchActivity.class));
        } else if (id == R.id.btn_lx_source_settings) {
            startActivity(new Intent(this, LxSourceSettingsActivity.class));
        } else if (id == R.id.btn_album_cover_manager) {
            startActivity(new Intent(this, AlbumCoverManagerActivity.class));
        } else if (id == R.id.btn_ai_settings) {
            startActivity(new Intent(this, AiSettingsActivity.class));
        } else if (id == R.id.btn_mv_settings) {
            startActivity(new Intent(this, MvSettingsActivity.class));
        } else if (id == R.id.btn_song_filter_settings) {
            startActivity(new Intent(this, SongFilterActivity.class));
        } else if (id == R.id.btn_lx_playlist_settings) {
            startActivity(new Intent(this, LxPlaylistActivity.class));
        } else if (id == R.id.btn_settings_cancel) {
            setResult(RESULT_CANCELED);
            finish();
        } else if (id == R.id.btn_settings_confirm) {
            save();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 文件夹在二级界面（FolderPickerActivity）里修改，回到本界面时刷新摘要
        refreshFoldersSummary();
        // 歌词设置同理：在二级界面（LyricsSettingsActivity）保存后立即生效
        refreshLyricsSummary();
    }

    /** 构建设置搜索索引：名称 + 常见别名，点击后定位到对应控件。 */
    private void buildSearchEntries() {
        searchEntries.clear();
        addSearchEntry(R.string.settings_lx_open, R.id.btn_lx_search_settings,
                "在线 搜索 歌曲 音源 下载 酷狗 网易 QQ 咪咕");
        addSearchEntry(R.string.settings_lx_sources_open, R.id.btn_lx_source_settings,
                "音源 设置 添加 文件 排序 清除 检测 音质 插件");
        addSearchEntry(R.string.settings_lx_playlist_open, R.id.btn_lx_playlist_settings,
                "导入 歌单 lxmc 酷狗 网易 QQ 咪咕");
        addSearchEntry(R.string.settings_clean_mode, R.id.switch_clean_mode,
                "清屏 隐藏 面板 全屏");
        addSearchEntry(R.string.settings_simple_title, R.id.switch_simple_ui,
                "简洁 界面 歌词 手势");
        addSearchEntry(R.string.settings_landscape_title, R.id.group_landscape_mode,
                "横屏 布局 分栏 浮层");
        addSearchEntry(R.string.settings_portrait_title, R.id.group_portrait_mode,
                "竖屏 布局 标准 浮层");
        addSearchEntry(R.string.settings_split_covers_title, R.id.group_split_covers,
                "横屏 分栏 封面 数量 7 5");
        addSearchEntry(R.string.settings_coverflow_style_title, R.id.group_coverflow_style,
                "coverflow 卡片 动画 iOS6 纵深 倾斜 透视 侧卡");
        addSearchEntry(R.string.settings_ios6_card_shape_title, R.id.group_ios6_card_shape,
                "iOS6 卡片 形状 方形 直角 圆角 白边 描边");
        addSearchEntry(R.string.settings_theme_color_title, R.id.group_theme_color,
                "主题色 强调色 壁纸 HEX 颜色 自定义");
        addSearchEntry(R.string.settings_global_background_title, R.id.group_global_background,
                "全局背景色 深色 浅色 夜间 日间 跟随系统");
        addSearchEntry(R.string.settings_design_style_title, R.id.group_design_style,
                "设计风格 MD3 液态玻璃 毛玻璃 模糊 glass");
        addSearchEntry(R.string.settings_spacing_title, R.id.seek_spacing,
                "封面 间距 距离 卡片");
        addSearchEntry(R.string.settings_play_order_title, R.id.group_play_order,
                "播放 顺序 随机 洗牌");
        addSearchEntry(R.string.settings_progress_style_title, R.id.group_progress_style,
                "进度条 模式 细线 圆点 拖动 手柄");
        addSearchEntry(R.string.settings_line_thickness_title, R.id.seek_line_thickness,
                "细线 粗细 轨道 高度 进度条");
        addSearchEntry(R.string.settings_sleep_title, R.id.seek_sleep_timer,
                "睡眠 定时 停止 计时 自定义 小时 分钟");
        addSearchEntry(R.string.settings_folders_title, R.id.btn_scan_folders,
                "扫描 文件夹 本地 音乐 歌单");
        addSearchEntry(R.string.settings_orientation_title, R.id.group_orientation,
                "屏幕 方向 旋转 竖屏 横屏 跟随系统");
        addSearchEntry(R.string.settings_hide_status_bar_title, R.id.switch_hide_status_bar,
                "状态栏 全屏 隐藏");
        addSearchEntry(R.string.settings_lyrics_title, R.id.btn_lyrics_settings,
                "歌词 字号 延迟 译文 原文 模糊 渐隐 对齐 全屏");
        addSearchEntry(R.string.settings_orientation_anim_title, R.id.group_orientation_anim,
                "切换 动画 旋转 淡入 横竖屏");
        addSearchEntry(R.string.settings_integrated_title, R.id.switch_integrated_mode,
                "集成 模式 翻转 背面板");
        addSearchEntry(R.string.settings_integrated_slide_flip, R.id.switch_integrated_slide_flip,
                "集成 滑动 翻转 跟手 卡片 背面");
        addSearchEntry(R.string.settings_integrated_settings_anim_title,
                R.id.spinner_integrated_settings_anim,
                "长按 设置 动画 翻转 旋转 扩展");
        addSearchEntry(R.string.settings_language_title, R.id.spinner_language,
                "语言 英语 English 中文 跟随系统 语言包 import");
        addSearchEntry(R.string.album_cover_manager_title, R.id.btn_album_cover_manager,
                "专辑 封面 上传 管理 删除 批量");
        addSearchEntry(R.string.settings_cover_back_bg_title, R.id.group_cover_back_bg,
                "背面板 背景 纯色 模糊 镜像");
        addSearchEntry(R.string.settings_back_layout_title, R.id.group_cover_back_layout,
                "背面板 布局 歌词 上下 左右");
        addSearchEntry(R.string.settings_backup_title, R.id.btn_backup_settings,
                "备份 恢复 导出 导入 设置");
        addSearchEntry(R.string.account_title, R.id.btn_account_management,
                "账号 管理 服务器 登录 注册 同步");
        addSearchEntry(R.string.settings_card_size_title, R.id.seek_card_size,
                "封面 大小 尺寸 卡片");
        addSearchEntry(R.string.settings_card_transparency_title, R.id.seek_card_transparency,
                "卡片 透明度 透明");
        addSearchEntry(R.string.settings_cover_info_title, R.id.switch_cover_info,
                "封面 信息 歌名 作者 专辑");
        addSearchEntry(R.string.settings_auto_check_update, R.id.switch_auto_check_update,
                "自动 检测 更新 新版本 启动");
        addSearchEntry(R.string.settings_netdisk_title, R.id.btn_netdisk_settings,
                "网盘 UC token 更新 账号文件 分享直链");
        addSearchEntry(R.string.settings_search_about, R.id.btn_about,
                "关于 版本 邮箱 开发者");
        addSearchEntry(R.string.settings_animation_speed_title, R.id.seek_animation_speed,
                "动画 速度 快慢 速率");
        addSearchEntry(R.string.settings_crossfade_title, R.id.switch_crossfade,
                "平滑 过渡 淡入 淡出 重叠 交叉 crossfade 切歌");
        addSearchEntry(R.string.settings_volume_balance_title, R.id.switch_volume_balance,
                "音量 平衡 响度 音量百分比 一致");
        addSearchEntry(R.string.settings_vibration_title, R.id.switch_vibration_feedback,
                "振动 反馈 触感 马达 强度");
        addSearchEntry(R.string.ai_settings_title, R.id.btn_ai_settings,
                "AI API Key 模型 歌单 推荐");
        addSearchEntry(R.string.mv_settings_open, R.id.btn_mv_settings,
                "MV 视频 B站 Bilibili 自动最佳");
        addSearchEntry(R.string.settings_search_song_filter, R.id.btn_song_filter_settings,
                "歌曲 筛选 中文 英文 歌手 AI 过滤 需求");
        addSearchEntry(R.string.settings_render_title, R.id.group_render_mode,
                "渲染 模式 即时 播放 卡顿 加载");
        addSearchEntry(R.string.settings_cover_fetch_title, R.id.group_cover_fetch,
                "封面 获取 模式 必应 全部音源 酷狗 周杰伦 专辑");
        addSearchEntry(R.string.settings_coverflow_bg_title, R.id.group_coverflow_bg,
                "封面流 背景 颜色 主题 黑色 HEX");
        addSearchEntry(R.string.settings_full_lyrics_bg_title, R.id.group_full_lyrics_bg,
                "全屏 歌词 背景 模糊 高斯 纯色 HEX");
    }

    private void addSearchEntry(int labelRes, int viewId, String keywords) {
        String label = getString(labelRes);
        searchEntries.add(new SearchEntry(label, keywords, viewId));
    }

    /** 顶部搜索按钮：输入关键词过滤设置功能，点击结果滚动并高亮。 */
    private void showSettingsSearch() {
        final LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(18), dp(10), dp(18), 0);

        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(R.string.settings_search_hint);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        input.setBackgroundResource(R.drawable.bg_md3_field);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setTextColor(getResources().getColor(R.color.md3_text_primary));
        input.setHintTextColor(getResources().getColor(R.color.md3_text_secondary));
        container.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        final FrameLayout listFrame = new FrameLayout(this);
        int listHeight = Math.min(dp(340),
                Math.round(getResources().getDisplayMetrics().heightPixels * 0.45f));
        LinearLayout.LayoutParams frameParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, listHeight);
        frameParams.topMargin = dp(8);
        container.addView(listFrame, frameParams);

        final ListView listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listFrame.addView(listView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        final TextView emptyView = new TextView(this);
        emptyView.setText(R.string.settings_search_empty);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setTextColor(getResources().getColor(R.color.md3_text_secondary));
        listFrame.addView(emptyView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        listView.setEmptyView(emptyView);

        final List<SearchEntry> filtered = new ArrayList<SearchEntry>();
        final List<String> labels = new ArrayList<String>();
        final ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_list_item_1, labels);
        listView.setAdapter(adapter);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.settings_search_title)
                .setView(container)
                .setNegativeButton(android.R.string.cancel, null)
                .create();

        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                applySearchFilter(s.toString(), filtered, labels, adapter);
            }
        });
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position < 0 || position >= filtered.size()) {
                    return;
                }
                SearchEntry entry = filtered.get(position);
                InputMethodManager imm = (InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
                }
                dialog.dismiss();
                scrollToSetting(entry.viewId);
            }
        });
        applySearchFilter("", filtered, labels, adapter);
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                input.requestFocus();
                if (dialog.getWindow() != null) {
                    dialog.getWindow().setSoftInputMode(
                            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
                }
            }
        });
        dialog.show();
    }

    private void applySearchFilter(String query, List<SearchEntry> filtered,
            List<String> labels, ArrayAdapter<String> adapter) {
        String keyword = query == null ? "" : query.trim().toLowerCase(Locale.US);
        filtered.clear();
        labels.clear();
        for (int i = 0; i < searchEntries.size(); i++) {
            SearchEntry entry = searchEntries.get(i);
            if (keyword.length() == 0 || entry.searchText.contains(keyword)) {
                filtered.add(entry);
                labels.add(entry.label);
            }
        }
        adapter.notifyDataSetChanged();
    }

    /** 滚动到命中的设置项，并短暂高亮。 */
    private void scrollToSetting(final int viewId) {
        final View target = findViewById(viewId);
        if (target == null || settingsScroll == null) {
            return;
        }
        settingsScroll.postDelayed(new Runnable() {
            @Override
            public void run() {
                int[] targetLocation = new int[2];
                int[] scrollLocation = new int[2];
                target.getLocationInWindow(targetLocation);
                settingsScroll.getLocationInWindow(scrollLocation);
                int y = targetLocation[1] - scrollLocation[1]
                        + settingsScroll.getScrollY() - dp(12);
                settingsScroll.smoothScrollTo(0, Math.max(0, y));
                final Drawable original = target.getBackground();
                target.setBackgroundColor(0x33FFC107);
                target.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        target.setBackground(original);
                    }
                }, 1600L);
            }
        }, 180L);
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private static final class SearchEntry {
        final String label;
        final String searchText;
        final int viewId;

        SearchEntry(String label, String keywords, int viewId) {
            this.label = label;
            String extra = keywords == null ? "" : keywords;
            this.searchText = (label + " " + extra).toLowerCase(Locale.US);
            this.viewId = viewId;
        }
    }

    private void setupSleepTimer() {
        int saved = PlayerPreferences.getSleepMinutes(this);
        sleepCustomMinutes = saved > SLEEP_SEEK_MAX ? saved : -1;
        sleepSeek.setMax(SLEEP_SEEK_MAX);
        sleepSeek.setProgress(Math.min(saved, SLEEP_SEEK_MAX));
        updateSleepValue();
        sleepSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) sleepCustomMinutes = -1;
                updateSleepValue();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        sleepCustomButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                showSleepCustomDialog();
            }
        });
    }

    private void updateSleepValue() {
        int minutes = sleepCustomMinutes >= 0
                ? sleepCustomMinutes : sleepSeek.getProgress();
        if (minutes <= 0) {
            sleepValue.setText(R.string.settings_sleep_off);
        } else if (minutes >= 60) {
            sleepValue.setText(getString(R.string.settings_sleep_value_hours,
                    minutes / 60, minutes % 60));
        } else {
            sleepValue.setText(getString(R.string.settings_sleep_value_minutes, minutes));
        }
    }

    private void showSleepCustomDialog() {
        int minutes = sleepCustomMinutes >= 0
                ? sleepCustomMinutes : sleepSeek.getProgress();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(20), dp(8), dp(20), dp(8));

        final EditText hoursInput = new EditText(this);
        hoursInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        hoursInput.setHint(R.string.settings_sleep_hours);
        hoursInput.setText(String.valueOf(minutes / 60));
        row.addView(hoursInput, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView hoursUnit = new TextView(this);
        hoursUnit.setText(R.string.settings_sleep_hours);
        hoursUnit.setPadding(dp(4), 0, dp(12), 0);
        row.addView(hoursUnit);

        final EditText minutesInput = new EditText(this);
        minutesInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        minutesInput.setHint(R.string.settings_sleep_minutes_label);
        minutesInput.setText(String.valueOf(minutes % 60));
        row.addView(minutesInput, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView minutesUnit = new TextView(this);
        minutesUnit.setText(R.string.settings_sleep_minutes_label);
        minutesUnit.setPadding(dp(4), 0, 0, 0);
        row.addView(minutesUnit);

        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_sleep_custom_title)
                .setView(row)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                int hours;
                                int mins;
                                try {
                                    hours = Integer.parseInt(
                                            hoursInput.getText().toString().trim());
                                    mins = Integer.parseInt(
                                            minutesInput.getText().toString().trim());
                                } catch (Exception e) {
                                    Toast.makeText(SettingsActivity.this,
                                            R.string.settings_sleep_custom_invalid,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                if (hours < 0 || mins < 0 || mins > 59
                                        || (long) hours * 60 + mins > Integer.MAX_VALUE) {
                                    Toast.makeText(SettingsActivity.this,
                                            R.string.settings_sleep_custom_invalid,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                sleepCustomMinutes = hours * 60 + mins;
                                sleepSeek.setProgress(Math.min(
                                        sleepCustomMinutes, SLEEP_SEEK_MAX));
                                updateSleepValue();
                            }
                        })
                .show();
    }

    /** 已保存的分钟数在选项列表中的位置；找不到时回到「关闭」。 */
    private static int sleepIndex(int minutes) {
        for (int i = 0; i < SLEEP_MINUTES.length; i++) {
            if (SLEEP_MINUTES[i] == minutes) {
                return i;
            }
        }
        return 0;
    }

    /** 把间距档位换算成百分比显示在 SeekBar 右侧（100% = 各形态原本的间距）。 */
    private void updateSpacingValue(int level) {
        spacingValue.setText(getString(R.string.settings_spacing_value,
                Math.round(PlayerPreferences.spacingFactor(level) * 100f)));
    }

    /** 拖动间距 SeekBar 时实时刷新右侧百分比（实际值在点「确定」后写入设置）。 */
    private final class SpacingSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            updateSpacingValue(progress);
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }

    /** 细线粗细档位对应的 dp 值（1 / 1.5 / 2 / 3 / 4），显示在 SeekBar 右侧。 */
    private void updateLineThicknessValue(int level) {
        lineThicknessValue.setText(getString(R.string.settings_line_thickness_value,
                String.valueOf(PlayerPreferences.lineThicknessDp(level))));
    }

    /** 拖动细线粗细 SeekBar 时实时刷新右侧 dp 数值（实际值在点「确定」后写入设置）。 */
    private final class LineThicknessSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            updateLineThicknessValue(progress);
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }

    /** 屏幕方向设置值 → 单选项 id（进入界面时回显）。 */
    private static int orientationRadioId(int mode) {
        if (mode == PlayerPreferences.ORIENTATION_PORTRAIT) {
            return R.id.radio_orientation_portrait;
        }
        if (mode == PlayerPreferences.ORIENTATION_LANDSCAPE) {
            return R.id.radio_orientation_landscape;
        }
        return R.id.radio_orientation_system;
    }

    /** 单选项 id → 屏幕方向设置值（点「确定」时写入）。 */
    private static int orientationValue(int checkedId) {
        if (checkedId == R.id.radio_orientation_portrait) {
            return PlayerPreferences.ORIENTATION_PORTRAIT;
        }
        if (checkedId == R.id.radio_orientation_landscape) {
            return PlayerPreferences.ORIENTATION_LANDSCAPE;
        }
        return PlayerPreferences.ORIENTATION_SYSTEM;
    }

    /** 渲染模式设置值 → 单选项 id（进入界面时回显）。 */
    private static int renderModeRadioId(int mode) {
        if (mode == PlayerPreferences.RENDER_MODE_ON_PLAY) {
            return R.id.radio_render_on_play;
        }
        return R.id.radio_render_immediate;
    }

    /** 封面获取模式设置值 → 单选项 id（进入界面时回显）。 */
    private static int coverFetchRadioId(int mode) {
        if (mode == PlayerPreferences.COVER_FETCH_MODE_BING) {
            return R.id.radio_cover_fetch_bing;
        }
        if (mode == PlayerPreferences.COVER_FETCH_MODE_ALL_SOURCE) {
            return R.id.radio_cover_fetch_all_source;
        }
        return R.id.radio_cover_fetch_default;
    }

    /** 单选项 id → 封面获取模式设置值（点「确定」时写入）。 */
    private static int coverFetchValue(int checkedId) {
        if (checkedId == R.id.radio_cover_fetch_bing) {
            return PlayerPreferences.COVER_FETCH_MODE_BING;
        }
        if (checkedId == R.id.radio_cover_fetch_all_source) {
            return PlayerPreferences.COVER_FETCH_MODE_ALL_SOURCE;
        }
        return PlayerPreferences.COVER_FETCH_MODE_DEFAULT;
    }

    /** 背面板布局设置值 → 单选项 id（进入界面时回显）。 */
    private static int coverBackLayoutRadioId(int layout) {
        if (layout == PlayerPreferences.COVER_BACK_LAYOUT_SPLIT) {
            return R.id.radio_back_layout_horizontal;
        }
        if (layout == PlayerPreferences.COVER_BACK_LAYOUT_SPLIT_MINIMAL) {
            return R.id.radio_back_layout_split_minimal;
        }
        if (layout == PlayerPreferences.COVER_BACK_LAYOUT_LYRICS_ONLY) {
            return R.id.radio_back_layout_lyrics;
        }
        return R.id.radio_back_layout_vertical;
    }

    /** 单选项 id → 背面板布局设置值（点「确定」时写入）。 */
    private static int coverBackLayoutValue(int checkedId) {
        if (checkedId == R.id.radio_back_layout_horizontal) {
            return PlayerPreferences.COVER_BACK_LAYOUT_SPLIT;
        }
        if (checkedId == R.id.radio_back_layout_split_minimal) {
            return PlayerPreferences.COVER_BACK_LAYOUT_SPLIT_MINIMAL;
        }
        if (checkedId == R.id.radio_back_layout_lyrics) {
            return PlayerPreferences.COVER_BACK_LAYOUT_LYRICS_ONLY;
        }
        return PlayerPreferences.COVER_BACK_LAYOUT_VERTICAL;
    }

    /** 背面板背景设置值 → 单选项 id（进入界面时回显）。 */
    private static int coverBackBgRadioId(int mode) {
        if (mode == PlayerPreferences.COVER_BACK_BG_BLUR) {
            return R.id.radio_cover_back_blur;
        }
        if (mode == PlayerPreferences.COVER_BACK_BG_MIRROR) {
            return R.id.radio_cover_back_mirror;
        }
        return R.id.radio_cover_back_solid;
    }
    /** 单选项 id → 背面板背景设置值（点「确定」时写入）。 */
    private static int coverBackBgValue(int checkedId) {
        if (checkedId == R.id.radio_cover_back_blur) {
            return PlayerPreferences.COVER_BACK_BG_BLUR;
        }
        if (checkedId == R.id.radio_cover_back_mirror) {
            return PlayerPreferences.COVER_BACK_BG_MIRROR;
        }
        return PlayerPreferences.COVER_BACK_BG_SOLID;
    }

    private void setupLanguageSpinner() {
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item,
                new String[]{
                        getString(R.string.settings_language_follow_system),
                        getString(R.string.settings_language_zh),
                        getString(R.string.settings_language_en),
                        getString(R.string.settings_language_pack)
                });
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        languageSpinner.setAdapter(adapter);
        String mode = LanguagePreferences.getMode(this);
        int position = 0;
        if (LanguagePreferences.MODE_ZH.equals(mode)) position = 1;
        else if (LanguagePreferences.MODE_EN.equals(mode)) position = 2;
        else if (LanguagePreferences.MODE_PACK.equals(mode)) position = 3;
        languageSpinner.setSelection(position);
    }

    private void importLanguagePack() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_language_import)
                .setItems(new String[]{
                        "从文件选择 JSON",
                        "Русский (встроенный)",
                        "日本語（内置）"
                }, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            pickLanguageFile();
                        } else {
                            importBundledLanguage(which == 1 ? "ru" : "ja");
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void pickLanguageFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_LANGUAGE_PACK);
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.settings_language_import_failed,
                    e.getMessage()), Toast.LENGTH_SHORT).show();
        }
    }

    private void importBundledLanguage(String language) {
        try {
            LanguageManager.importBundledPack(this, language);
            LanguagePreferences.setMode(this, LanguagePreferences.MODE_PACK);
            languageSpinner.setSelection(3);
            Toast.makeText(this, getString(R.string.settings_language_imported,
                    LanguagePreferences.getPackName(this)), Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.settings_language_import_failed,
                    e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_LANGUAGE_PACK || resultCode != RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) return;
        try {
            java.io.InputStream input = getContentResolver().openInputStream(uri);
            if (input == null) throw new Exception("无法读取文件");
            try {
                LanguageManager.importPack(this, input);
            } finally {
                input.close();
            }
            LanguagePreferences.setMode(this, LanguagePreferences.MODE_PACK);
            languageSpinner.setSelection(3);
            Toast.makeText(this, getString(R.string.settings_language_imported,
                    LanguagePreferences.getPackName(this)), Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.settings_language_import_failed,
                    e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    private void save() {
        // 扫描的文件夹由二级界面（FolderPickerActivity）自己保存，点「确定」后立即生效
        PlayerPreferences.setCleanMode(this, cleanSwitch.isChecked());
        PlayerPreferences.setSimpleUi(this, simpleSwitch.isChecked());
        PlayerPreferences.setIntegratedMode(this, integratedSwitch.isChecked());
        PlayerPreferences.setIntegratedSlideFlipEnabled(this,
                integratedSlideFlipSwitch.isChecked());
        PlayerPreferences.setIntegratedSettingsAnimation(this,
                integratedSettingsAnimSpinner.getSelectedItemPosition() == 1
                        ? PlayerPreferences.INTEGRATED_SETTINGS_ANIMATION_ROTATE
                        : PlayerPreferences.INTEGRATED_SETTINGS_ANIMATION_EXPAND);
        int languagePosition = languageSpinner.getSelectedItemPosition();
        if (languagePosition == 1) {
            LanguagePreferences.setMode(this, LanguagePreferences.MODE_ZH);
        } else if (languagePosition == 2) {
            LanguagePreferences.setMode(this, LanguagePreferences.MODE_EN);
        } else if (languagePosition == 3
                && new java.io.File(getFilesDir(), LanguageManager.PACK_FILE).isFile()) {
            LanguagePreferences.setMode(this, LanguagePreferences.MODE_PACK);
        } else {
            LanguagePreferences.setMode(this, LanguagePreferences.MODE_SYSTEM);
            if (languagePosition == 3) {
                Toast.makeText(this, R.string.settings_language_pack_required,
                        Toast.LENGTH_SHORT).show();
            }
        }
        PlayerPreferences.setHideStatusBar(this, statusBarSwitch.isChecked());
        PlayerPreferences.setCoverInfo(this, coverInfoSwitch.isChecked());
        PlayerPreferences.setLandscapeMode(this,
                landscapeGroup.getCheckedRadioButtonId() == R.id.radio_land_overlay
                        ? PlayerPreferences.LANDSCAPE_MODE_OVERLAY
                        : PlayerPreferences.LANDSCAPE_MODE_SPLIT);
        PlayerPreferences.setPortraitMode(this,
                portraitGroup.getCheckedRadioButtonId() == R.id.radio_portrait_overlay
                        ? PlayerPreferences.PORTRAIT_MODE_OVERLAY
                        : PlayerPreferences.PORTRAIT_MODE_STANDARD);
        PlayerPreferences.setOrientation(this,
                orientationValue(orientationGroup.getCheckedRadioButtonId()));
        PlayerPreferences.setOrientationAnimation(this,
                orientationAnimGroup.getCheckedRadioButtonId() == R.id.radio_anim_fade
                        ? PlayerPreferences.ORIENTATION_ANIMATION_FADE
                        : PlayerPreferences.ORIENTATION_ANIMATION_ROLL);
        PlayerPreferences.setSplitCovers(this,
                splitCoversGroup.getCheckedRadioButtonId() == R.id.radio_split_covers_five
                        ? PlayerPreferences.SPLIT_COVERS_FIVE
                        : PlayerPreferences.SPLIT_COVERS_SEVEN);
        PlayerPreferences.setCoverFlowStyle(this,
                coverFlowStyleGroup.getCheckedRadioButtonId() == R.id.radio_coverflow_style_ios6
                        ? PlayerPreferences.COVERFLOW_STYLE_IOS6
                        : PlayerPreferences.COVERFLOW_STYLE_CURRENT);
        PlayerPreferences.setIos6CardShape(this,
                ios6CardShapeGroup.getCheckedRadioButtonId() == R.id.radio_ios6_shape_square
                        ? PlayerPreferences.IOS6_CARD_SHAPE_SQUARE
                        : PlayerPreferences.IOS6_CARD_SHAPE_DEFAULT);
        // 主题色：自定义 HEX 或跟随壁纸
        boolean wallpaperTheme = themeColorGroup.getCheckedRadioButtonId()
                == R.id.radio_theme_wallpaper;
        PlayerPreferences.setThemeColorMode(this, wallpaperTheme
                ? PlayerPreferences.THEME_COLOR_WALLPAPER
                : PlayerPreferences.THEME_COLOR_CUSTOM);
        int globalBackground = globalBackgroundGroup.getCheckedRadioButtonId()
                == R.id.radio_global_dark ? PlayerPreferences.GLOBAL_BACKGROUND_DARK
                : globalBackgroundGroup.getCheckedRadioButtonId() == R.id.radio_global_light
                        ? PlayerPreferences.GLOBAL_BACKGROUND_LIGHT
                        : PlayerPreferences.GLOBAL_BACKGROUND_FOLLOW_SYSTEM;
        PlayerPreferences.setGlobalBackgroundMode(this, globalBackground);
        PlayerPreferences.setDesignStyle(this, designStyleGroup.getCheckedRadioButtonId()
                == R.id.radio_design_glass
                ? PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS
                : PlayerPreferences.DESIGN_STYLE_MD3);
        if (!wallpaperTheme) {
            int parsedTheme = PlayerPreferences.parseHexColor(
                    themeColorInput.getText().toString());
            if (parsedTheme != -1) {
                PlayerPreferences.setThemeCustomColor(this, parsedTheme);
            } else {
                Toast.makeText(this, R.string.settings_theme_color_invalid,
                        Toast.LENGTH_SHORT).show();
            }
        }
        // 封面间距：SeekBar 的刻度就是档位，直接写入
        PlayerPreferences.setSpacingLevel(this, spacingSeek.getProgress());
        // 封面大小：同样直接写入档位
        PlayerPreferences.setCardSizeLevel(this, cardSizeSeek.getProgress());
        // 卡片透明度：0 ~ 100 的百分比
        PlayerPreferences.setCardTransparency(this, cardTransparencySeek.getProgress());
        // 动画速率：同样直接写入档位（回到主界面后由 MainActivity 重新读取并应用）
        PlayerPreferences.setAnimationSpeedLevel(this, animationSpeedSeek.getProgress());
        PlayerPreferences.setCrossfadeEnabled(this, crossfadeSwitch.isChecked());
        int crossfadeSeconds;
        try {
            crossfadeSeconds = Integer.parseInt(crossfadeInput.getText().toString().trim());
        } catch (Exception e) {
            crossfadeSeconds = -1;
        }
        if (crossfadeSeconds < 0) {
            Toast.makeText(this, R.string.settings_crossfade_invalid,
                    Toast.LENGTH_SHORT).show();
            crossfadeSeconds = PlayerPreferences.getCrossfadeSeconds(this);
        }
        PlayerPreferences.setCrossfadeSeconds(this, crossfadeSeconds);
        VolumeBalance.setEnabled(this, volumeBalanceSwitch.isChecked());
        VolumeBalance.setPercent(this, volumeBalanceSeek.getProgress());
        PlayerPreferences.setVibrationEnabled(this, vibrationSwitch.isChecked());
        PlayerPreferences.setVibrationStrength(this, vibrationStrengthSeek.getProgress());
        PlayerPreferences.setCoverBackBackground(this,
                coverBackBgValue(coverBackBgGroup.getCheckedRadioButtonId()));
        // 背面板布局：上下 / 左右分栏 / 纯歌词
        PlayerPreferences.setCoverBackLayout(this,
                coverBackLayoutValue(coverBackLayoutGroup.getCheckedRadioButtonId()));
        // 渲染模式：即时渲染 / 播放时渲染（播放时渲染可缓解拖动封面流时的卡顿）
        PlayerPreferences.setRenderMode(this,
                renderModeGroup.getCheckedRadioButtonId() == R.id.radio_render_immediate
                        ? PlayerPreferences.RENDER_MODE_IMMEDIATE : PlayerPreferences.RENDER_MODE_ON_PLAY);
        // 封面获取模式：默认模式 / 全部必应模式（影响封面来源，保存后立即生效）
        int coverMode = coverFetchValue(coverFetchGroup.getCheckedRadioButtonId());
        if (coverMode != PlayerPreferences.getCoverFetchMode(this)) {
            // 切换来源后清掉旧的网络封面缓存，否则旧封面会阻止新来源生效。
            OnlineMedia.clearCovers();
        }
        PlayerPreferences.setCoverFetchMode(this, coverMode);
        // 封面流背景：自定义颜色先解析 HEX，格式不合法就保留原值并提示
        int coverFlowBg = coverFlowBgValue(coverFlowBgGroup.getCheckedRadioButtonId());
        if (coverFlowBg == PlayerPreferences.COVERFLOW_BG_CUSTOM) {
            int parsed = PlayerPreferences.parseHexColor(
                    coverFlowColorInput.getText().toString());
            if (parsed != -1) {
                PlayerPreferences.setCoverFlowCustomColor(this, parsed);
            } else {
                Toast.makeText(this, R.string.settings_coverflow_bg_invalid,
                        Toast.LENGTH_SHORT).show();
            }
        }
        PlayerPreferences.setCoverFlowBackground(this, coverFlowBg);
        // 全屏歌词背景：纯色时先解析 HEX，格式不合法则保留原颜色
        int fullLyricsBg = fullLyricsBgValue(fullLyricsBgGroup.getCheckedRadioButtonId());
        PlayerPreferences.setFullLyricsBackground(this, fullLyricsBg);
        if (fullLyricsBg == PlayerPreferences.FULL_LYRICS_BG_SOLID) {
            int parsed = PlayerPreferences.parseHexColor(
                    fullLyricsBgColorInput.getText().toString());
            if (parsed != -1) {
                PlayerPreferences.setFullLyricsBackgroundColor(this, parsed);
            } else {
                Toast.makeText(this, R.string.settings_full_lyrics_bg_invalid,
                        Toast.LENGTH_SHORT).show();
            }
        }
        PlayerPreferences.setPlayOrder(this,
                playOrderGroup.getCheckedRadioButtonId() == R.id.radio_order_shuffle
                        ? PlayerPreferences.PLAY_ORDER_SHUFFLE
                        : PlayerPreferences.PLAY_ORDER_DEFAULT);
        // 进度条模式：圆点样式 / 细线样式（保存后主界面重建并统一套用）
        PlayerPreferences.setProgressStyle(this,
                progressStyleGroup.getCheckedRadioButtonId() == R.id.radio_progress_line
                        ? PlayerPreferences.PROGRESS_STYLE_LINE
                        : PlayerPreferences.PROGRESS_STYLE_DOT);
        // 细线粗细：档位即 dp 值（仅细线模式生效，保存后主界面重建并重新套用）
        PlayerPreferences.setLineThicknessLevel(this, lineThicknessSeek.getProgress());
        int sleepMinutes = sleepCustomMinutes >= 0
                ? sleepCustomMinutes : sleepSeek.getProgress();
        PlayerPreferences.setSleepMinutes(this, sleepMinutes);
        setResult(RESULT_OK);
        if (!finishWithCardTransition()) {
            finish();
        }
    }

    @Override
    public void onBackPressed() {
        if (!finishWithCardTransition()) {
            super.onBackPressed();
        }
    }

    private void setupCardTransition() {
        Intent intent = getIntent();
        fromCard = intent != null && intent.getBooleanExtra(EXTRA_FROM_CARD, false);
        if (!fromCard) return;
        cardLeft = intent.getIntExtra(EXTRA_CARD_LEFT, 0);
        cardTop = intent.getIntExtra(EXTRA_CARD_TOP, 0);
        cardWidth = intent.getIntExtra(EXTRA_CARD_WIDTH, 0);
        cardHeight = intent.getIntExtra(EXTRA_CARD_HEIGHT, 0);
        cardAlreadyFlipped = intent.getBooleanExtra(EXTRA_CARD_ALREADY_FLIPPED, false);
        if (cardWidth <= 0 || cardHeight <= 0) return;
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        getWindow().setWindowAnimations(0);
        ViewGroup content = findViewById(android.R.id.content);
        if (content == null || content.getChildCount() == 0) return;
        cardRoot = content.getChildAt(0);
        // 首帧之前先变成卡片背面的小方形；等窗口真正显示后再展开。
        cardRoot.getViewTreeObserver().addOnPreDrawListener(
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        if (!cardStartApplied) applyCardStartTransform();
                        if (cardRoot.getViewTreeObserver().isAlive()) {
                            cardRoot.getViewTreeObserver().removeOnPreDrawListener(this);
                        }
                        if (cardStartApplied && !cardExpandStarted) {
                            cardRoot.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    startCardExpand();
                                }
                            }, 48L);
                        }
                        return true;
                    }
                });
    }

    private void applyCardStartTransform() {
        if (cardRoot == null) return;
        int width = cardRoot.getWidth();
        int height = cardRoot.getHeight();
        if (width <= 0 || height <= 0) return;
        int[] screen = new int[2];
        cardRoot.getLocationOnScreen(screen);
        float centerX = cardLeft + cardWidth * 0.5f - screen[0];
        float centerY = cardTop + cardHeight * 0.5f - screen[1];
        cardRoot.setPivotX(width * 0.5f);
        cardRoot.setPivotY(height * 0.5f);
        cardRoot.setCameraDistance(9000f * getResources().getDisplayMetrics().density);
        cardRoot.setTranslationX(centerX - width * 0.5f);
        cardRoot.setTranslationY(centerY - height * 0.5f);
        cardRoot.setScaleX((float) cardWidth / width);
        cardRoot.setScaleY((float) cardHeight / height);
        cardRoot.setRotationY(cardAlreadyFlipped ? 0f : 180f);
        cardRoot.setAlpha(cardAlreadyFlipped ? 0f : 1f);
        cardStartApplied = true;
    }

    private void startCardExpand() {
        if (!fromCard || cardClosing || cardExpandStarted || cardRoot == null) return;
        if (!cardStartApplied) applyCardStartTransform();
        if (!cardStartApplied) return;
        cardExpandStarted = true;
        cardTransitionRunning = true;
        cardRoot.animate()
                .translationX(0f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .rotationY(0f)
                .alpha(1f)
                .setDuration(420L)
                .setInterpolator(new DecelerateInterpolator(1.25f))
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        cardTransitionRunning = false;
                    }
                })
                .start();
    }

    @Override
    public void onEnterAnimationComplete() {
        super.onEnterAnimationComplete();
        if (fromCard && cardRoot != null) {
            cardRoot.postDelayed(new Runnable() {
                @Override
                public void run() {
                    startCardExpand();
                }
            }, 32L);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && fromCard && !cardExpandStarted && cardRoot != null) {
            cardRoot.postDelayed(new Runnable() {
                @Override
                public void run() {
                    startCardExpand();
                }
            }, 48L);
        }
    }

    /** 返回键：设置页缩回封面卡片并翻回正面，然后结束。 */
    private boolean finishWithCardTransition() {
        if (!fromCard || cardRoot == null) return false;
        if (cardClosing) return true;
        cardClosing = true;
        // 展开动画未结束时立刻接管，反向从当前姿态缩回。
        cardRoot.animate().cancel();
        cardTransitionRunning = false;
        int width = cardRoot.getWidth();
        int height = cardRoot.getHeight();
        if (width <= 0 || height <= 0) {
            cardClosing = false;
            return false;
        }
        int[] screen = new int[2];
        cardRoot.getLocationOnScreen(screen);
        float centerX = cardLeft + cardWidth * 0.5f - screen[0];
        float centerY = cardTop + cardHeight * 0.5f - screen[1];
        cardRoot.animate()
                .translationX(centerX - width * 0.5f)
                .translationY(centerY - height * 0.5f)
                .scaleX((float) cardWidth / width)
                .scaleY((float) cardHeight / height)
                .rotationY(cardAlreadyFlipped ? 0f : 180f)
                .alpha(cardAlreadyFlipped ? 0f : 1f)
                .setDuration(260L)
                .setInterpolator(new DecelerateInterpolator(1.25f))
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        finish();
                        overridePendingTransition(0, 0);
                    }
                })
                .start();
        return true;
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
    /** 把封面大小档位换算成百分比显示在 SeekBar 右侧（100% = 各形态原本的卡片大小）。 */
    private void updateCardSizeValue(int level) {
        cardSizeValue.setText(getString(R.string.settings_card_size_value,
                Math.round(PlayerPreferences.cardSizeFactor(level) * 100f)));
    }
    /** 拖动封面大小 SeekBar 时实时刷新右侧百分比（实际值在点「确定」后写入设置）。 */
    private final class CardSizeSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            updateCardSizeValue(progress);
        }
        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }
        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }

    /** 把卡片透明度百分比显示在 SeekBar 右侧。 */
    private void updateCardTransparencyValue(int percent) {
        cardTransparencyValue.setText(
                getString(R.string.settings_card_transparency_value, percent));
    }

    /** 拖动卡片透明度 SeekBar 时实时刷新右侧百分比（实际值在点「确定」后写入设置）。 */
    private final class CardTransparencySeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            updateCardTransparencyValue(progress);
        }
        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }
        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }

    /** 把动画速率档位换算成倍率显示在 SeekBar 右侧（1.0x = 原本速度）。 */
    private void updateAnimationSpeedValue(int level) {
        float factor = PlayerPreferences.animationSpeedFactor(level);
        animationSpeedValue.setText(
                new java.text.DecimalFormat("0.0#").format(factor) + "x");
    }

    private void updateVibrationStrengthValue(int progress) {
        vibrationStrengthValue.setText(
                getString(R.string.settings_vibration_strength_value, progress));
    }

    /** 拖动振动强度时实时刷新百分比（实际值在点「确定」后写入设置）。 */
    private final class VibrationStrengthSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            updateVibrationStrengthValue(progress);
        }
        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }
        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
            if (vibrationSwitch.isChecked()) {
                VibrationFeedback.selection(seekBar);
            }
        }
    }
    /** 拖动动画速率 SeekBar 时实时刷新右侧倍率（实际值在点「确定」后写入设置）。 */
    private final class AnimationSpeedSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            updateAnimationSpeedValue(progress);
        }
        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }
        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }

    /** 全屏歌词背景设置值 → 单选项 id。 */
    private static int fullLyricsBgRadioId(int mode) {
        if (mode == PlayerPreferences.FULL_LYRICS_BG_BLUR_GAUSSIAN) {
            return R.id.radio_full_lyrics_bg_gaussian;
        }
        if (mode == PlayerPreferences.FULL_LYRICS_BG_SOLID) {
            return R.id.radio_full_lyrics_bg_solid;
        }
        return R.id.radio_full_lyrics_bg_normal;
    }

    /** 单选项 id → 全屏歌词背景设置值。 */
    private static int fullLyricsBgValue(int checkedId) {
        if (checkedId == R.id.radio_full_lyrics_bg_gaussian) {
            return PlayerPreferences.FULL_LYRICS_BG_BLUR_GAUSSIAN;
        }
        if (checkedId == R.id.radio_full_lyrics_bg_solid) {
            return PlayerPreferences.FULL_LYRICS_BG_SOLID;
        }
        return PlayerPreferences.FULL_LYRICS_BG_BLUR_NORMAL;
    }

    /** 封面流背景设置值 → 单选项 id（进入界面时回显）。 */
    private static int coverFlowBgRadioId(int mode) {
        if (mode == PlayerPreferences.COVERFLOW_BG_CUSTOM) {
            return R.id.radio_coverflow_bg_custom;
        }
        if (mode == PlayerPreferences.COVERFLOW_BG_COVER) {
            return R.id.radio_coverflow_bg_theme;
        }
        return R.id.radio_coverflow_bg_black;
    }

    /** 单选项 id → 封面流背景设置值（点「确定」时写入）。 */
    private static int coverFlowBgValue(int checkedId) {
        if (checkedId == R.id.radio_coverflow_bg_custom) {
            return PlayerPreferences.COVERFLOW_BG_CUSTOM;
        }
        if (checkedId == R.id.radio_coverflow_bg_theme) {
            return PlayerPreferences.COVERFLOW_BG_COVER;
        }
        return PlayerPreferences.COVERFLOW_BG_BLACK;
    }

}
