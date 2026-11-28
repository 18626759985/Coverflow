package wza.Cover.flow;

import android.content.Context;
import android.content.res.Configuration;

/**
 * 按「全局背景色」设置强制 Activity 使用深色或浅色资源。
 */
final class GlobalBackground {

    private GlobalBackground() {
    }

    static Context wrap(Context base) {
        int mode = PlayerPreferences.getGlobalBackgroundMode(base);
        if (mode == PlayerPreferences.GLOBAL_BACKGROUND_FOLLOW_SYSTEM) {
            return base;
        }
        Configuration configuration =
                new Configuration(base.getResources().getConfiguration());
        int nightMode = mode == PlayerPreferences.GLOBAL_BACKGROUND_DARK
                ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
        configuration.uiMode = (configuration.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | nightMode;
        return base.createConfigurationContext(configuration);
    }
}
