package wza.Cover.flow;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 自建服务器账号的本地状态：服务器地址、当前登录的账号、登录令牌、自动同步开关。
 *
 * <p>只保存「登录凭证」和「服务器地址」，不保存服务器上的备份内容；备份本体由
 * {@link AccountClient} 通过 HTTP 直接上传/下载。令牌由服务器签发，30 天有效，
 * 过期后接口返回 401，这里会被 {@link #clearToken()} 清掉并提示重新登录。
 */
public final class ServerAccount {

    private static final String PREFS = "coverflow_account";
    private static final String KEY_SERVER = "server";
    private static final String KEY_USERNAME = "username";
    private static final String KEY_NICKNAME = "nickname";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_LOGIN_AT = "login_at";
    private static final String KEY_AUTO_SYNC = "auto_sync";
    private static final String KEY_LAST_SYNC = "last_sync";

    private ServerAccount() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 服务器地址（已补全到 api.php），未配置时返回空串。 */
    public static String getServerUrl(Context context) {
        return prefs(context).getString(KEY_SERVER, "");
    }

    public static void setServerUrl(Context context, String url) {
        prefs(context).edit().putString(KEY_SERVER, url == null ? "" : url.trim()).apply();
    }

    public static String getUsername(Context context) {
        return prefs(context).getString(KEY_USERNAME, "");
    }

    public static String getNickname(Context context) {
        String nickname = prefs(context).getString(KEY_NICKNAME, "");
        return nickname == null || nickname.length() == 0 ? getUsername(context) : nickname;
    }

    public static String getToken(Context context) {
        return prefs(context).getString(KEY_TOKEN, "");
    }

    public static boolean isLoggedIn(Context context) {
        return getToken(context).length() > 0;
    }

    /** 登录成功（或注册成功自动登录）后调用，一并记住服务器地址。 */
    public static void signIn(Context context, String serverUrl, String username,
            String nickname, String token) {
        String nick = nickname == null || nickname.length() == 0 ? username : nickname;
        prefs(context).edit()
                .putString(KEY_SERVER, serverUrl == null ? "" : serverUrl.trim())
                .putString(KEY_USERNAME, username == null ? "" : username)
                .putString(KEY_NICKNAME, nick)
                .putString(KEY_TOKEN, token == null ? "" : token)
                .putLong(KEY_LOGIN_AT, System.currentTimeMillis())
                .commit();
    }

    /** 只清登录状态，保留服务器地址，方便直接换个账号登录。 */
    public static void clearToken(Context context) {
        prefs(context).edit()
                .remove(KEY_TOKEN)
                .remove(KEY_USERNAME)
                .remove(KEY_NICKNAME)
                .remove(KEY_LOGIN_AT)
                .commit();
    }

    public static boolean isAutoSync(Context context) {
        return prefs(context).getBoolean(KEY_AUTO_SYNC, false);
    }

    public static void setAutoSync(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_AUTO_SYNC, enabled).apply();
    }

    public static long getLastSync(Context context) {
        return prefs(context).getLong(KEY_LAST_SYNC, 0L);
    }

    public static void setLastSync(Context context, long time) {
        prefs(context).edit().putLong(KEY_LAST_SYNC, time).apply();
    }

    /** 给备份界面显示的一行摘要。 */
    public static String summary(Context context) {
        if (!isLoggedIn(context)) {
            return "账号：未登录";
        }
        String server = getServerUrl(context);
        String host = server;
        try {
            java.net.URL url = new java.net.URL(server);
            host = url.getHost() + (url.getPort() > 0 ? ":" + url.getPort() : "");
        } catch (Exception ignored) {
        }
        return "账号：" + getNickname(context) + "（" + host + "）";
    }
}
