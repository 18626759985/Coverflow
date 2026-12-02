package wza.Cover.flow;

import android.content.Context;
import android.content.SharedPreferences;

/** 语言模式与外部语言包的本地存储。 */
public final class LanguagePreferences {

    public static final String MODE_SYSTEM = "system";
    public static final String MODE_ZH = "zh";
    public static final String MODE_EN = "en";
    public static final String MODE_PACK = "pack";

    private static final String PREFS = "coverflow_language";
    private static final String KEY_MODE = "mode";
    private static final String KEY_PACK_NAME = "pack_name";

    private LanguagePreferences() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String getMode(Context context) {
        String mode = prefs(context).getString(KEY_MODE, MODE_SYSTEM);
        if (MODE_ZH.equals(mode) || MODE_EN.equals(mode) || MODE_PACK.equals(mode)) {
            return mode;
        }
        return MODE_SYSTEM;
    }

    public static void setMode(Context context, String mode) {
        String value = MODE_ZH.equals(mode) || MODE_EN.equals(mode)
                || MODE_PACK.equals(mode) ? mode : MODE_SYSTEM;
        prefs(context).edit().putString(KEY_MODE, value).apply();
    }

    public static String getPackName(Context context) {
        return prefs(context).getString(KEY_PACK_NAME, "自定义语言包");
    }

    public static void setPackName(Context context, String name) {
        prefs(context).edit().putString(KEY_PACK_NAME,
                name == null || name.length() == 0 ? "自定义语言包" : name).apply();
    }
}
