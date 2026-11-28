package wza.Cover.flow;

import android.app.WallpaperColors;
import android.app.WallpaperManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.RadioButton;
import android.widget.SeekBar;
import android.widget.Switch;

/**
 * 设置界面的动态主题色：用户 HEX 色或当前系统壁纸主色。
 * 不修改主题资源，而是遍历二级界面控件做运行时着色。
 */
final class ThemeColor {

    private ThemeColor() {
    }

    static int resolve(Context context) {
        int mode = PlayerPreferences.getThemeColorMode(context);
        if (mode == PlayerPreferences.THEME_COLOR_WALLPAPER) {
            try {
                WallpaperManager manager =
                        (WallpaperManager) context.getSystemService(Context.WALLPAPER_SERVICE);
                if (manager != null) {
                    WallpaperColors colors = manager.getWallpaperColors(
                            WallpaperManager.FLAG_SYSTEM);
                    if (colors != null && colors.getPrimaryColor() != null) {
                        int color = colors.getPrimaryColor().toArgb();
                        if (Color.alpha(color) > 0) {
                            return color | 0xFF000000;
                        }
                    }
                }
            } catch (Exception ignored) {
                // 壁纸不可读时回退到自定义颜色
            }
        }
        return PlayerPreferences.getThemeCustomColor(context) | 0xFF000000;
    }

    static void apply(View root, int accent) {
        if (root == null) {
            return;
        }
        int onAccent = contrastColor(accent);
        if (root instanceof Switch) {
            Switch switchView = (Switch) root;
            switchView.setThumbTintList(ColorStateList.valueOf(accent));
            switchView.setTrackTintList(ColorStateList.valueOf(withAlpha(accent, 0x66)));
        } else if (root instanceof RadioButton) {
            ((RadioButton) root).setButtonTintList(ColorStateList.valueOf(accent));
        } else if (root instanceof CheckBox) {
            ((CheckBox) root).setButtonTintList(ColorStateList.valueOf(accent));
        } else if (root instanceof CompoundButton) {
            ((CompoundButton) root).setButtonTintList(ColorStateList.valueOf(accent));
        } else if (root instanceof Button) {
            Button button = (Button) root;
            Object storedRole = button.getTag(R.id.theme_button_role);
            String role;
            if (storedRole instanceof String) {
                role = (String) storedRole;
            } else {
                int textColor = button.getCurrentTextColor();
                if (sameRgb(textColor, button.getContext().getResources().getColor(
                        R.color.md3_primary))) {
                    role = "outlined";
                } else {
                    role = "filled";
                }
                button.setTag(R.id.theme_button_role, role);
            }
            Drawable background = button.getBackground();
            if (background != null) {
                ColorStateList backgroundStates = new ColorStateList(
                        new int[][]{{
                                -android.R.attr.state_enabled
                        }, {}},
                        new int[]{withAlpha(accent, 0x33), accent});
                background.mutate().setTintList(backgroundStates);
            }
            int enabledText = "outlined".equals(role) ? accent : onAccent;
            button.setTextColor(new ColorStateList(
                    new int[][]{{
                            -android.R.attr.state_enabled
                    }, {}},
                    new int[]{withAlpha(accent, 0x99), enabledText}));
        } else if (root instanceof SeekBar) {
            SeekBar seekBar = (SeekBar) root;
            ColorStateList accentList = ColorStateList.valueOf(accent);
            seekBar.setProgressTintList(accentList);
            seekBar.setThumbTintList(accentList);
            seekBar.setProgressBackgroundTintList(ColorStateList.valueOf(
                    seekBar.getContext().getResources().getColor(
                            R.color.md3_outline_variant)));
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                apply(group.getChildAt(i), accent);
            }
        }
    }

    private static int contrastColor(int color) {
        double luminance = (0.2126 * Color.red(color)
                + 0.7152 * Color.green(color)
                + 0.0722 * Color.blue(color)) / 255.0;
        return luminance > 0.58 ? 0xFF000000 : 0xFFFFFFFF;
    }

    private static boolean sameRgb(int first, int second) {
        return (first & 0x00FFFFFF) == (second & 0x00FFFFFF);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }
}
