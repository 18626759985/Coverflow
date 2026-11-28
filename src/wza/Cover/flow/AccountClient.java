package wza.Cover.flow;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * 自建服务器的 HTTP 客户端：注册、登录、退出、上传备份、列出备份、下载恢复、删除备份。
 *
 * <p>服务端就是 KSWeb 里跑的 {@code api.php}，所有操作都是「一个 action + JSON/字节流」，
 * 鉴权用登录时拿到的一次性令牌（Authorization: Bearer），令牌过期返回 401。
 *
 * <p>所有方法都是阻塞调用，必须在后台线程执行；界面层（{@link AccountActivity}）负责
 * 把异常翻译成提示文字，并把 401 当成「需要重新登录」处理。
 */
public final class AccountClient {

    private static final String USER_AGENT = "CoverFlazw-Account";
    private static final int CONNECT_TIMEOUT = 12 * 1000;
    private static final int READ_TIMEOUT = 40 * 1000;

    private AccountClient() {
    }

    /** 服务器返回的错误，带 HTTP 状态码，401 表示登录失效。 */
    public static final class ApiException extends Exception {
        public final int status;

        public ApiException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    /** 服务器上的一份备份。 */
    public static final class BackupItem {
        public final int id;
        public final String kind;
        public final String label;
        public final long size;
        public final String createdAt;

        BackupItem(int id, String kind, String label, long size, String createdAt) {
            this.id = id;
            this.kind = kind;
            this.label = label;
            this.size = size;
            this.createdAt = createdAt;
        }

        public boolean isAdvanced() {
            return "advanced".equals(kind);
        }

        public String typeLabel() {
            return isAdvanced() ? "全量 tar.gz" : "设置 txt";
        }
    }

    // ------------------------------------------------------------------
    // 地址处理
    // ------------------------------------------------------------------

    /**
     * 把用户输入的地址补成接口地址：
     * 没有协议时补 http://，没有 api.php 时补 /api.php。
     */
    public static String normalizeBase(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.length() == 0) {
            throw new IllegalArgumentException("请填写服务器地址");
        }
        if (!value.startsWith("http://") && !value.startsWith("https://")) {
            value = "http://" + value;
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (!value.endsWith("api.php")) {
            value = value + "/api.php";
        }
        return value;
    }

    // ------------------------------------------------------------------
    // 账号
    // ------------------------------------------------------------------

    /** 测试连接：不需要登录，返回服务器的名称/版本/时间。 */
    public static JSONObject ping(String serverUrl) throws Exception {
        return callJson(serverUrl, null, "GET", "ping", null, null, null);
    }

    /** 注册，成功后保存登录状态。 */
    public static void register(Context context, String serverUrl, String username,
            String password, String inviteCode) throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("username", username);
        payload.put("password", password);
        if (inviteCode != null) {
            payload.put("code", inviteCode);
        }
        JSONObject result = callJson(serverUrl, null, "POST", "register", null,
                payload.toString().getBytes("UTF-8"), "application/json; charset=utf-8");
        signIn(context, serverUrl, result, username);
    }

    /** 登录，成功后保存登录状态。 */
    public static void login(Context context, String serverUrl, String username,
            String password) throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("username", username);
        payload.put("password", password);
        JSONObject result = callJson(serverUrl, null, "POST", "login", null,
                payload.toString().getBytes("UTF-8"), "application/json; charset=utf-8");
        signIn(context, serverUrl, result, username);
    }

    private static void signIn(Context context, String serverUrl, JSONObject result,
            String fallbackName) throws Exception {
        String token = result.optString("token", "");
        if (token.length() == 0) {
            throw new ApiException(500, "服务器没有返回登录凭证");
        }
        String username = result.optString("username", fallbackName);
        String nickname = result.optString("nickname", username);
        ServerAccount.signIn(context, normalizeBase(serverUrl), username, nickname, token);
    }

    /** 退出登录：尽力通知服务器作废令牌，无论成败都清掉本地状态。 */
    public static void logout(Context context) {
        try {
            if (ServerAccount.isLoggedIn(context)) {
                callJson(ServerAccount.getServerUrl(context), ServerAccount.getToken(context),
                        "POST", "logout", null, null, null);
            }
        } catch (Exception ignored) {
        }
        ServerAccount.clearToken(context);
    }

    /** 上传当前账号头像（任意常见图片二进制）。 */
    public static void uploadAvatar(Context context, byte[] data) throws Exception {
        if (data == null || data.length == 0) throw new ApiException(400, "头像内容为空");
        callJson(ServerAccount.getServerUrl(context), ServerAccount.getToken(context),
                "POST", "avatar", null, data, "image/jpeg");
    }

    /** 读取当前账号头像；没有头像时返回 null。 */
    public static byte[] fetchAvatar(Context context) throws Exception {
        try {
            byte[] data = raw(ServerAccount.getServerUrl(context),
                    ServerAccount.getToken(context), "GET", "avatar_get", null, null, null);
            return data == null || data.length == 0 ? null : data;
        } catch (ApiException e) {
            if (e.status == 404) return null;
            throw e;
        }
    }

    // ------------------------------------------------------------------
    // 备份
    // ------------------------------------------------------------------

    /** 上传一份备份；normal = 设置文本，advanced = 全量 tar.gz。 */
    public static BackupItem upload(Context context, String kind, String label, byte[] data)
            throws Exception {
        StringBuilder query = new StringBuilder();
        query.append("&kind=").append(encode(kind));
        if (label != null && label.length() > 0) {
            query.append("&label=").append(encode(label));
        }
        JSONObject result = callJson(ServerAccount.getServerUrl(context),
                ServerAccount.getToken(context), "POST", "upload", query.toString(), data,
                kind.equals("advanced") ? "application/gzip" : "text/plain; charset=utf-8");
        ServerAccount.setLastSync(context, System.currentTimeMillis());
        return new BackupItem(result.optInt("id"), kind, label,
                result.optLong("size", data.length), result.optString("created_at", ""));
    }

    /** 列出当前账号在服务器上的备份，最新的在前。 */
    public static List<BackupItem> list(Context context) throws Exception {
        JSONObject result = callJson(ServerAccount.getServerUrl(context),
                ServerAccount.getToken(context), "GET", "list", null, null, null);
        List<BackupItem> items = new ArrayList<BackupItem>();
        JSONArray array = result.optJSONArray("backups");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                items.add(new BackupItem(
                        item.optInt("id"),
                        item.optString("kind", "normal"),
                        item.optString("label", ""),
                        item.optLong("size", 0),
                        item.optString("created_at", "")));
            }
        }
        return items;
    }

    /** 下载一份备份的原始字节。 */
    public static byte[] download(Context context, int id) throws Exception {
        String base = ServerAccount.getServerUrl(context);
        byte[] data = raw(base, ServerAccount.getToken(context), "GET", "download",
                "&id=" + id, null, null);
        if (data == null || data.length == 0) {
            throw new ApiException(500, "服务器返回的备份内容为空");
        }
        return data;
    }

    /** 删除服务器上的一份备份。 */
    public static void delete(Context context, int id) throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("id", id);
        callJson(ServerAccount.getServerUrl(context), ServerAccount.getToken(context),
                "POST", "delete", null, payload.toString().getBytes("UTF-8"),
                "application/json; charset=utf-8");
    }

    // ------------------------------------------------------------------
    // 底层请求
    // ------------------------------------------------------------------

    private static JSONObject callJson(String serverUrl, String token, String method,
            String action, String query, byte[] body, String contentType) throws Exception {
        byte[] data = raw(serverUrl, token, method, action, query, body, contentType);
        String text = new String(data == null ? new byte[0] : data, "UTF-8").trim();
        if (text.length() == 0) {
            throw new ApiException(500, "服务器没有返回内容");
        }
        JSONObject json;
        try {
            json = new JSONObject(text);
        } catch (Exception e) {
            throw new ApiException(500, "服务器返回的不是 JSON：" + shortText(text));
        }
        if (!json.optBoolean("ok", false)) {
            throw new ApiException(400, json.optString("error", "服务器返回失败"));
        }
        return json;
    }

    private static byte[] raw(String serverUrl, String token, String method, String action,
            String query, byte[] body, String contentType) throws Exception {
        String base = normalizeBase(serverUrl);
        StringBuilder url = new StringBuilder(base);
        url.append(base.indexOf('?') >= 0 ? '&' : '?').append("action=").append(encode(action));
        if (query != null && query.length() > 0) {
            url.append(query);
        }
        // 同时把令牌放在 query 里：个别服务器的 PHP 会丢掉 Authorization 头
        if (token != null && token.length() > 0) {
            url.append("&token=").append(encode(token));
        }
        HttpURLConnection connection = (HttpURLConnection) new URL(url.toString()).openConnection();
        connection.setConnectTimeout(CONNECT_TIMEOUT);
        connection.setReadTimeout(READ_TIMEOUT);
        connection.setRequestMethod(method);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", USER_AGENT);
        connection.setRequestProperty("Accept", "*/*");
        if (token != null && token.length() > 0) {
            connection.setRequestProperty("Authorization", "Bearer " + token);
        }
        OutputStream output = null;
        try {
            if (body != null || "POST".equals(method)) {
                connection.setDoOutput(true);
                if (contentType != null) {
                    connection.setRequestProperty("Content-Type", contentType);
                }
                byte[] payload = body == null ? new byte[0] : body;
                connection.setFixedLengthStreamingMode(payload.length);
                output = connection.getOutputStream();
                output.write(payload);
                output.flush();
            }
            int status = connection.getResponseCode();
            byte[] response = status >= 200 && status < 300
                    ? readFully(connection.getInputStream())
                    : readFully(connection.getErrorStream());
            if (status < 200 || status >= 300) {
                throw new ApiException(status, errorMessage(status, response));
            }
            return response;
        } finally {
            if (output != null) try { output.close(); } catch (Exception ignored) {}
            connection.disconnect();
        }
    }

    private static String errorMessage(int status, byte[] response) {
        if (response != null && response.length > 0) {
            try {
                JSONObject json = new JSONObject(new String(response, "UTF-8"));
                String message = json.optString("error", "");
                if (message.length() > 0) {
                    return message;
                }
            } catch (Exception ignored) {
            }
        }
        if (status == 401) return "登录已失效，请重新登录";
        if (status == 403) return "服务器拒绝访问（HTTP 403）";
        if (status == 404) return "接口不存在，请检查服务器地址是否包含 api.php";
        return "HTTP " + status;
    }

    private static byte[] readFully(InputStream input) throws Exception {
        if (input == null) return new byte[0];
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = input.read(chunk)) > 0) {
            buffer.write(chunk, 0, read);
        }
        input.close();
        return buffer.toByteArray();
    }

    private static String shortText(String text) {
        String value = text.replace('\n', ' ').replace('\r', ' ').trim();
        return value.length() > 80 ? value.substring(0, 80) + "…" : value;
    }

    private static String encode(String value) throws Exception {
        return URLEncoder.encode(value == null ? "" : value, "UTF-8").replace("+", "%20");
    }
}
