package wza.Cover.flow;

import android.content.res.Configuration;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;

/**
 * 设置类二级界面的基类：在布局创建后应用“主题色”设置。
 */
public class ThemedActivity extends BaseActivity {

    private int appliedNightMode = Configuration.UI_MODE_NIGHT_NO;
    private int appliedDesignStyle;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (PlayerPreferences.getDesignStyle(this)
                == PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS
                && !isTranslucentTheme()) {
            setTheme(R.style.SettingsThemeGlass);
        }
        super.onCreate(savedInstanceState);
        appliedNightMode = getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        appliedDesignStyle = PlayerPreferences.getDesignStyle(this);
    }

    private boolean isTranslucentTheme() {
        TypedValue value = new TypedValue();
        return getTheme().resolveAttribute(android.R.attr.windowIsTranslucent, value, true)
                && value.data != 0;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        int nightMode = newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK;
        if (nightMode != appliedNightMode) {
            recreate();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (PlayerPreferences.getDesignStyle(this) != appliedDesignStyle) {
            recreate();
            return;
        }
        applyThemeColor();
        GlassStyle.apply(this);
    }

    @Override
    public void setContentView(int layoutResID) {
        super.setContentView(layoutResID);
        applyThemeColor();
        GlassStyle.apply(this);
    }

    @Override
    public void setContentView(View view) {
        super.setContentView(view);
        applyThemeColor();
        GlassStyle.apply(this);
    }

    @Override
    public void setContentView(View view, ViewGroup.LayoutParams params) {
        super.setContentView(view, params);
        applyThemeColor();
        GlassStyle.apply(this);
    }

    private void applyThemeColor() {
        if (getWindow() == null) {
            return;
        }
        View decor = getWindow().getDecorView();
        ThemeColor.apply(decor, ThemeColor.resolve(this));
    }
}
