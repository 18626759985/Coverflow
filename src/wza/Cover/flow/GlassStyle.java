package wza.Cover.flow;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * 把二级设置界面现有的 MD3 容器替换为液态玻璃材质。
 * 只改背景，不动布局与交互。
 */
final class GlassStyle {

    private GlassStyle() {
    }

    static void apply(Activity activity) {
        if (activity == null
                || PlayerPreferences.getDesignStyle(activity)
                != PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS) {
            return;
        }
        View content = activity.findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup)) {
            return;
        }
        ViewGroup group = (ViewGroup) content;
        if (group.getChildCount() == 0) {
            return;
        }
        View root = group.getChildAt(0);
        root.setBackgroundResource(R.drawable.bg_glass_window);
        applyChildren(root, true);
    }

    private static void applyChildren(View view, boolean root) {        if (!root) {
            if (view instanceof EditText) {
                view.setBackgroundResource(R.drawable.bg_glass_field);
                EditText editText = (EditText) view;
                editText.setTextColor(0xFFF2EEF7);
                editText.setHintTextColor(0xFFB8B1C2);
            } else if (view instanceof CompoundButton) {
                ((CompoundButton) view).setTextColor(0xFFF2EEF7);
            } else if (view instanceof SeekBar || view instanceof ProgressBar
                    || view instanceof ImageView) {
                // 滑块、进度条与图片保留功能绘制
            } else if (view instanceof Button) {
                Button button = (Button) view;
                int accent = ThemeColor.resolve(view.getContext());
                GradientDrawable disabled = new GradientDrawable();
                disabled.setColor(withAlpha(accent, 0x33));
                disabled.setCornerRadius(100f * view.getResources().getDisplayMetrics().density);
                StateListDrawable states = new StateListDrawable();
                states.addState(new int[]{-android.R.attr.state_enabled}, disabled);
                states.addState(new int[]{}, new GlassButtonDrawable(view.getContext()));
                RippleDrawable ripple = new RippleDrawable(
                        ColorStateList.valueOf(0x33FFFFFF), states, null);
                view.setBackground(ripple);
                button.setTextColor(new ColorStateList(
                        new int[][]{{
                                -android.R.attr.state_enabled
                        }, {}},
                        new int[]{withAlpha(accent, 0x99), 0xFF151318}));
                view.setElevation(6f * view.getResources().getDisplayMetrics().density);
            } else if (view instanceof TextView) {
                if (view.getBackground() != null) {
                    view.setBackgroundResource(R.drawable.bg_glass_card);
                }
                ((TextView) view).setTextColor(0xFFF2EEF7);
            } else if (view instanceof ViewGroup) {
                if (view.getBackground() != null) {
                    view.setBackgroundResource(R.drawable.bg_glass_card);
                }
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                applyChildren(group.getChildAt(i), false);
            }
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }
}
