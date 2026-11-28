package wza.Cover.flow;

import android.util.Log;
import android.webkit.JavascriptInterface;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Iterator;
import java.util.zip.GZIPInputStream;

/**
 * 暴露给音源脚本的 Java 桥接对象（页面里通过 {@code LxNative} 访问）。
 *
 * <p>音源脚本里的 {@code lx.request} 最终调到这里：方法在 WebView 的 JS 线程上执行，
 * 同步发一次 HTTP 请求并把结果以 JSON 字符串返回，因此脚本可以用返回值写法，
 * 也可以继续用回调写法。阻塞只影响 JS 线程，不会卡住界面。</p>
 */
public final class LxBridge {

    /** 把脚本的回调转交给引擎（实现方负责切回主线程）。 */
    public interface Host {
        /** 搜索完成：{@code json} 是 {@code {"ok":true,"data":...}} 或 {@code {"ok":false,"error":"..."}}。 */
        void onSearchFromScript(String json);

        /** 取播放地址完成：成功时 {@code url} 非空，失败时 {@code error} 非空。 */
        void onResolveFromScript(String url, String error);

        /** 取封面完成：成功时 {@code url} 是图片地址，失败时 {@code error} 非空。 */
        void onPicFromScript(String url, String error);

        /** 取歌词完成：成功时 {@code text} 是 LRC 或纯文本歌词，失败时 {@code error} 非空。 */
        void onLyricFromScript(String text, String error);
    }

    private static final String TAG = "LxBridge";
    /** 单次请求超时：音源大多在国内，超过这个时间基本可以认为不可用。 */
    private static final int TIMEOUT_MS = 12000;
    /** 部分音源不带 UA 会被拒绝，这里给一个常见的移动端 UA 兜底。 */
    private static final String DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private final Host host;

    public LxBridge(Host host) {
        this.host = host;
    }

    /**
     * 执行一次 HTTP 请求。
     *
     * @param url         请求地址
     * @param method      GET / POST 等
     * @param headersJson 请求头（JSON 对象文本，可为空）
     * @param body        请求体（GET 时忽略）
     * @return {@code {"status":200,"body":"...","headers":{...},"error":""}}
     */
    @JavascriptInterface
    public String request(String url, String method, String headersJson, String body) {
        JSONObject result = new JSONObject();
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setRequestMethod(method == null || method.length() == 0 ? "GET" : method);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", DEFAULT_USER_AGENT);
            connection.setRequestProperty("Accept-Encoding", "gzip");

            boolean hasUserAgent = false;
            JSONObject headers = parseHeaders(headersJson);
            if (headers != null) {
                Iterator<String> keys = headers.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    String value = headers.optString(key, "");
                    if (key == null || key.length() == 0) {
                        continue;
                    }
                    if ("User-Agent".equalsIgnoreCase(key) && value.length() > 0) {
                        hasUserAgent = true;
                    }
                    connection.setRequestProperty(key, value);
                }
            }
            if (!hasUserAgent) {
                connection.setRequestProperty("User-Agent", DEFAULT_USER_AGENT);
            }

            if (body != null && body.length() > 0
                    && !"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method)) {
                byte[] payload = body.getBytes("UTF-8");
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(payload.length);
                OutputStream output = connection.getOutputStream();
                try {
                    output.write(payload);
                } finally {
                    closeQuietly(output);
                }
            }

            int status = connection.getResponseCode();
            InputStream stream;
            if (status >= 400) {
                stream = connection.getErrorStream();
            } else {
                stream = connection.getInputStream();
            }
            String text = readAll(stream, connection.getContentEncoding());

            result.put("status", status);
            result.put("statusMessage", connection.getResponseMessage());
            result.put("body", text == null ? "" : text);
            result.put("headers", collectHeaders(connection));
            result.put("error", "");
        } catch (Exception e) {
            try {
                result.put("status", 0);
                result.put("statusMessage", "");
                result.put("body", "");
                result.put("headers", new JSONObject());
                result.put("error", e.getClass().getSimpleName()
                        + (e.getMessage() == null ? "" : ": " + e.getMessage()));
            } catch (Exception ignored) {
            }
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
        return result.toString();
    }

    /** 脚本里的搜索回调。 */
    @JavascriptInterface
    public void onSearchResult(String json) {
        if (host != null) {
            host.onSearchFromScript(json);
        }
    }

    /** 脚本里的播放地址回调。 */
    @JavascriptInterface
    public void onResolveResult(String url, String error) {
        if (host != null) {
            host.onResolveFromScript(url, error);
        }
    }

    /** 脚本里的封面地址回调。 */
    @JavascriptInterface
    public void onPicResult(String url, String error) {
        if (host != null) {
            host.onPicFromScript(url, error);
        }
    }

    /** 脚本里的歌词回调。 */
    @JavascriptInterface
    public void onLyricResult(String text, String error) {
        if (host != null) {
            host.onLyricFromScript(text, error);
        }
    }

    /** 脚本里的调试输出（只写日志，不打扰界面）。 */
    @JavascriptInterface
    public void log(String message) {
        Log.d(TAG, message == null ? "" : message);
    }

    /** 解析请求头 JSON；格式不对时返回 null（继续用默认头）。 */
    private static JSONObject parseHeaders(String headersJson) {
        if (headersJson == null || headersJson.length() == 0) {
            return null;
        }
        try {
            return new JSONObject(headersJson);
        } catch (Exception e) {
            return null;
        }
    }

    /** 把响应头收成 JSON 对象（同名头用逗号拼接）。 */
    private static JSONObject collectHeaders(HttpURLConnection connection) {
        JSONObject headers = new JSONObject();
        try {
            java.util.Map<String, java.util.List<String>> fields = connection.getHeaderFields();
            if (fields == null) {
                return headers;
            }
            Iterator<java.util.Map.Entry<String, java.util.List<String>>> iterator = fields.entrySet().iterator();
            while (iterator.hasNext()) {
                java.util.Map.Entry<String, java.util.List<String>> entry = iterator.next();
                String key = entry.getKey();
                if (key == null) {
                    continue;
                }
                java.util.List<String> values = entry.getValue();
                if (values == null || values.isEmpty()) {
                    continue;
                }
                StringBuilder builder = new StringBuilder();
                for (int i = 0; i < values.size(); i++) {
                    if (i > 0) {
                        builder.append(", ");
                    }
                    builder.append(values.get(i));
                }
                headers.put(key, builder.toString());
            }
        } catch (Exception ignored) {
        }
        return headers;
    }

    /** 读取响应正文（自动解 gzip）。 */
    private static String readAll(InputStream stream, String encoding) throws Exception {
        if (stream == null) {
            return "";
        }
        InputStream source = stream;
        if (encoding != null && encoding.toLowerCase(java.util.Locale.US).contains("gzip")) {
            source = new GZIPInputStream(stream);
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        try {
            while (true) {
                int read = source.read(chunk);
                if (read <= 0) {
                    break;
                }
                buffer.write(chunk, 0, read);
            }
        } finally {
            closeQuietly(source);
        }
        return new String(buffer.toByteArray(), "UTF-8");
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
        }
    }
}
