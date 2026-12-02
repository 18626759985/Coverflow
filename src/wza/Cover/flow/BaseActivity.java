package wza.Cover.flow;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.DisplayCutout;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

/**
 * 所有界面的公共基类：按设置里的「屏幕方向」统一应用请求方向，
 * 并按「隐藏状态栏」设置统一显示或隐藏系统状态栏。
 *
 * <p>放在基类里而不是只写主界面，是为了让设置界面（{@link SettingsActivity}）与
 * 文件夹选择界面（{@link FolderPickerActivity}）一起跟随 —— 固定竖屏时进设置不会突然转成横屏。
 *
 * <p>onCreate 与 onResume 各应用一次：从设置界面返回时，新选择的方向立即生效。
 *
 * <p>这里顺便安装 {@link CrashLogger}：闪退时把堆栈写入应用私有目录，
 * 便于在拿不到 logcat 的情况下定位原因。
 */
public class BaseActivity extends Activity {

    private String appliedLanguageSignature;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LanguageManager.wrap(GlobalBackground.wrap(newBase)));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        appliedLanguageSignature = LanguageManager.signature(this);
        CrashLogger.install(this);
        DefaultSettings.applyIfNeeded(this);
        applyOrientation(PlayerPreferences.getOrientation(this));
        // 开启 edge-to-edge：背景（封面流）可以一直画到状态栏与导航栏之下，
        // 上下的浮层再各自让出系统栏高度（见 setContentView 的覆写）。
        enableEdgeToEdge();
        // 状态栏不在这里应用：此刻 DecorView 尚未创建，
        // PhoneWindow.getInsetsController() 内部会对 null 的 mDecor 调用方法并抛
        // NullPointerException（表现为启动即闪退）。统一交给 onResume。
    }

    @Override
    protected void onResume() {
        super.onResume();
        String language = LanguageManager.signature(this);
        if (appliedLanguageSignature != null && !appliedLanguageSignature.equals(language)) {
            appliedLanguageSignature = language;
            recreate();
            return;
        }
        // 从设置界面返回时，方向可能已经改动，这里再应用一次
        applyOrientation(PlayerPreferences.getOrientation(this));
        applyStatusBar(PlayerPreferences.isHideStatusBar(this));
    }

    /** 把设置里的方向模式换算成 {@code setRequestedOrientation} 的取值。 */
    protected void applyOrientation(int mode) {
        int requested;
        if (mode == PlayerPreferences.ORIENTATION_PORTRAIT) {
            requested = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
        } else if (mode == PlayerPreferences.ORIENTATION_LANDSCAPE) {
            requested = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
        } else {
            requested = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        }
        if (getRequestedOrientation() != requested) {
            setRequestedOrientation(requested);
        }
    }

    /**
     * 按设置显示或隐藏系统状态栏。
     *
     * <p>API 30 及以上走 {@link WindowInsetsController}；更早的版本退回窗口标志
     * {@code FLAG_FULLSCREEN}（该标志在所有版本上都有效）。
     */
    @SuppressWarnings("deprecation")
    protected void applyStatusBar(boolean hide) {
        Window window = getWindow();
        // DecorView 尚未创建时 PhoneWindow.getInsetsController() 会抛 NPE：
        // getDecorView() 会触发 installDecor，确保窗口装饰已存在。
        if (window == null || window.getDecorView() == null) {
            return;
        }
        // 先放开挖孔区域的布局限制，否则隐藏状态栏后挖孔那一带仍会空出一条黑边
        applyDisplayCutout(hide);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller == null) {
                return;
            }
            if (hide) {
                // 用户从边缘轻扫时让系统栏临时浮在内容之上，而不是把内容挤下去
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.statusBars());
            } else {
                controller.show(WindowInsets.Type.statusBars());
            }
        } else if (hide) {
            window.setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                    WindowManager.LayoutParams.FLAG_FULLSCREEN);
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        }
    }

    /**
     * 放开挖孔屏的布局限制。
     *
     * <p>窗口默认的 {@code LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT} 会把竖屏下的内容排布到摄像头挖孔之下，
     * 于是隐藏状态栏之后，挖孔那一带仍留出一条黑边（小米 10 等挖孔屏机型必然出现）。
     * 这里按「隐藏状态栏」开关放开限制：
     * <ul>
     *   <li>API 30 及以上用 {@code LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS}，四个方向都能画进挖孔区；</li>
     *   <li>API 28 / 29 退回 {@code LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES}。</li>
     * </ul>
     */
    private void applyDisplayCutout(boolean hide) {
        Window window = getWindow();
        if (window == null) {
            return;
        }
        int mode;
        if (hide && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            mode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else {
            mode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        WindowManager.LayoutParams params = window.getAttributes();
        if (params.layoutInDisplayCutoutMode != mode) {
            params.layoutInDisplayCutoutMode = mode;
            window.setAttributes(params);
        }
    }

    /**
     * 开启 edge-to-edge（等效于 AndroidX 的 {@code enableEdgeToEdge()}，不额外引入依赖）。
     *
     * <p>API 30 及以上走 {@code setDecorFitsSystemWindows(false)}，更早的版本退回
     * {@code SYSTEM_UI_FLAG_LAYOUT_*} 组合；同时把状态栏与导航栏设为透明，
     * 背景（封面流）因此能一直画到屏幕边缘。
     */
    @SuppressWarnings("deprecation")
    protected void enableEdgeToEdge() {
        Window window = getWindow();
        if (window == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
        } else {
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
    }

    /**
     * 主界面三套布局的封面流保持全屏，只给上下的浮层让出系统栏高度；
     * 其它界面（设置、搜索等）的根布局自带 {@code fitsSystemWindows}，交由系统处理。
     */
    @Override
    public void setContentView(int layoutResID) {
        super.setContentView(layoutResID);
        installEdgeToEdgeInsets(layoutResID);
    }

    @Override
    public void setContentView(View view) {
        super.setContentView(view);
        installEdgeToEdgeInsets(-1);
    }

    @Override
    public void setContentView(View view, ViewGroup.LayoutParams params) {
        super.setContentView(view, params);
        installEdgeToEdgeInsets(-1);
    }

    private void installEdgeToEdgeInsets(int layoutResID) {
        if (layoutResID != R.layout.activity_main
                && layoutResID != R.layout.activity_main_overlay
                && layoutResID != R.layout.activity_main_portrait_overlay) {
            return;
        }
        View content = findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) content;
        View root = group.getChildCount() > 0 ? group.getChildAt(0) : null;
        if (root == null) {
            return;
        }
        View topBar = root.findViewById(R.id.top_bar);
        View hud = root.findViewById(R.id.hud);
        View lyrics = root.findViewById(R.id.lyrics_panel);
        View progress = root.findViewById(R.id.simple_progress_panel);
        View settings = root.findViewById(R.id.btn_settings);
        View quickPlay = root.findViewById(R.id.btn_quick_play);
        // 顶部浮层：歌词条、设置按钮（已经在上方容器里的不重复加）
        addTopInset(topBar);
        if (!isInside(lyrics, hud)) {
            addTopInset(lyrics);
        }
        if (!isInside(settings, topBar)) {
            addTopMargin(settings);
        }
        // 底部浮层：控制栏、进度条、悬浮播放键
        addBottomInset(hud);
        addBottomInset(progress);
        if (!isInside(quickPlay, hud)) {
            addBottomMargin(quickPlay);
        }
    }

    private void addTopInset(View view) {
        if (view == null) {
            return;
        }
        view.setOnApplyWindowInsetsListener(new InsetPaddingListener(view, true, false, true));
        view.requestApplyInsets();
    }

    private void addBottomInset(View view) {
        if (view == null) {
            return;
        }
        view.setOnApplyWindowInsetsListener(new InsetPaddingListener(view, false, true, true));
        view.requestApplyInsets();
    }

    /** child 是否位于 ancestor 内部（任一为空、或不在其中时返回 false）。 */
    private boolean isInside(View child, View ancestor) {
        if (child == null || ancestor == null) {
            return false;
        }
        ViewParent parent = child.getParent();
        while (parent instanceof View) {
            if (parent == ancestor) {
                return true;
            }
            parent = parent.getParent();
        }
        return false;
    }

    /** 把系统栏与挖孔尺寸叠加到视图原有的内边距上（可重复回调，结果不变）。 */
    private static final class InsetPaddingListener implements View.OnApplyWindowInsetsListener {
        private final boolean extraTop;
        private final boolean extraBottom;
        private final boolean extraHorizontal;
        private final int baseLeft;
        private final int baseTop;
        private final int baseRight;
        private final int baseBottom;

        InsetPaddingListener(View view, boolean top, boolean bottom, boolean horizontal) {
            extraTop = top;
            extraBottom = bottom;
            extraHorizontal = horizontal;
            baseLeft = view.getPaddingLeft();
            baseTop = view.getPaddingTop();
            baseRight = view.getPaddingRight();
            baseBottom = view.getPaddingBottom();
        }

        @SuppressWarnings("deprecation")
        @Override
        public WindowInsets onApplyWindowInsets(View view, WindowInsets insets) {
            int left;
            int top;
            int right;
            int bottom;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = bars.left;
                top = bars.top;
                right = bars.right;
                bottom = bars.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
                DisplayCutout cutout = insets.getDisplayCutout();
                if (cutout != null) {
                    left = Math.max(left, cutout.getSafeInsetLeft());
                    top = Math.max(top, cutout.getSafeInsetTop());
                    right = Math.max(right, cutout.getSafeInsetRight());
                    bottom = Math.max(bottom, cutout.getSafeInsetBottom());
                }
            }
            view.setPadding(
                    baseLeft + (extraHorizontal ? left : 0),
                    baseTop + (extraTop ? top : 0),
                    baseRight + (extraHorizontal ? right : 0),
                    baseBottom + (extraBottom ? bottom : 0));
            return insets;
        }
    }

    /** 取系统栏（含挖孔）在四个方向上的尺寸。 */
    @SuppressWarnings("deprecation")
    private static int[] systemBars(WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            return new int[] {bars.left, bars.top, bars.right, bars.bottom};
        }
        int left = insets.getSystemWindowInsetLeft();
        int top = insets.getSystemWindowInsetTop();
        int right = insets.getSystemWindowInsetRight();
        int bottom = insets.getSystemWindowInsetBottom();
        DisplayCutout cutout = insets.getDisplayCutout();
        if (cutout != null) {
            left = Math.max(left, cutout.getSafeInsetLeft());
            top = Math.max(top, cutout.getSafeInsetTop());
            right = Math.max(right, cutout.getSafeInsetRight());
            bottom = Math.max(bottom, cutout.getSafeInsetBottom());
        }
        return new int[] {left, top, right, bottom};
    }

    /** 固定尺寸的按钮用外边距让位（加内边距会把图标压小）。 */
    private void addTopMargin(View view) {
        if (view == null) {
            return;
        }
        view.setOnApplyWindowInsetsListener(new InsetMarginListener(view, true, false, true));
        view.requestApplyInsets();
    }

    private void addBottomMargin(View view) {
        if (view == null) {
            return;
        }
        view.setOnApplyWindowInsetsListener(new InsetMarginListener(view, false, true, true));
        view.requestApplyInsets();
    }

    /** 把系统栏尺寸叠加到视图原有的外边距上。 */
    private static final class InsetMarginListener implements View.OnApplyWindowInsetsListener {
        private final boolean extraTop;
        private final boolean extraBottom;
        private final boolean extraHorizontal;
        private final int baseLeft;
        private final int baseTop;
        private final int baseRight;
        private final int baseBottom;

        InsetMarginListener(View view, boolean top, boolean bottom, boolean horizontal) {
            extraTop = top;
            extraBottom = bottom;
            extraHorizontal = horizontal;
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (params instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
                baseLeft = margins.leftMargin;
                baseTop = margins.topMargin;
                baseRight = margins.rightMargin;
                baseBottom = margins.bottomMargin;
            } else {
                baseLeft = 0;
                baseTop = 0;
                baseRight = 0;
                baseBottom = 0;
            }
        }

        @Override
        public WindowInsets onApplyWindowInsets(View view, WindowInsets insets) {
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (!(params instanceof ViewGroup.MarginLayoutParams)) {
                return insets;
            }
            int[] bars = systemBars(insets);
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
            margins.leftMargin = baseLeft + (extraHorizontal ? bars[0] : 0);
            margins.topMargin = baseTop + (extraTop ? bars[1] : 0);
            margins.rightMargin = baseRight + (extraHorizontal ? bars[2] : 0);
            margins.bottomMargin = baseBottom + (extraBottom ? bars[3] : 0);
            view.setLayoutParams(margins);
            return insets;
        }
    }
}
