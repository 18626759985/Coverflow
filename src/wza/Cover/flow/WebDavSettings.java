package wza.Cover.flow;

import android.content.Context;
import android.content.SharedPreferences;

/** WebDAV 配置与每日自动备份开关。 */
public final class WebDavSettings {

    private static final String PREFS = "coverflow_webdav";
    private static final String KEY_URL = "url";
    private static final String KEY_USER = "user";
    private static final String KEY_PASSWORD = "password";
    private static final String KEY_DIRECTORY = "directory";
    private static final String KEY_AUTO_NORMAL = "auto_normal";
    private static final String KEY_AUTO_ADVANCED = "auto_advanced";

    private WebDavSettings() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String getUrl(Context context) {
        return prefs(context).getString(KEY_URL, "");
    }

    public static String getUsername(Context context) {
        return prefs(context).getString(KEY_USER, "");
    }

    public static String getPassword(Context context) {
        return prefs(context).getString(KEY_PASSWORD, "");
    }

    public static String getDirectory(Context context) {
        return prefs(context).getString(KEY_DIRECTORY, "CoverFlazw");
    }

    public static void save(Context context, String url, String user, String password,
            String directory) {
        prefs(context).edit()
                .putString(KEY_URL, url == null ? "" : url.trim())
                .putString(KEY_USER, user == null ? "" : user.trim())
                .putString(KEY_PASSWORD, password == null ? "" : password)
                .putString(KEY_DIRECTORY, directory == null ? "" : directory.trim())
                .apply();
    }

    public static boolean isAutoNormal(Context context) {
        return prefs(context).getBoolean(KEY_AUTO_NORMAL, false);
    }

    public static void setAutoNormal(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_AUTO_NORMAL, enabled).apply();
    }

    public static boolean isAutoAdvanced(Context context) {
        return prefs(context).getBoolean(KEY_AUTO_ADVANCED, false);
    }

    public static void setAutoAdvanced(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_AUTO_ADVANCED, enabled).apply();
    }
}
