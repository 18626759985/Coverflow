package wza.Cover.flow;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/** 在线双人猜曲的 HTTP 中继客户端。协议见 server/relay.php。 */
public final class GuessRelayClient {

    private static final int TIMEOUT = 15000;
    public static volatile String key = "";

    private GuessRelayClient() {
    }

    public static String normalize(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.length() == 0) return "";
        if (!value.startsWith("http://") && !value.startsWith("https://")) {
            value = "http://" + value;
        }
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        if (!value.endsWith(".php")) value += "/relay.php";
        return value;
    }

    public static JSONObject join(String relay, String room, String player, String peer)
            throws Exception {
        JSONObject body = new JSONObject();
        body.put("action", "join");
        body.put("room", room);
        body.put("player", player);
        body.put("peer", peer);
        return post(relay, body);
    }

    public static JSONObject sync(String relay, String room, String player) throws Exception {
        JSONObject body = new JSONObject();
        body.put("action", "sync");
        body.put("room", room);
        body.put("player", player);
        return post(relay, body);
    }

    public static JSONObject publish(String relay, String room, String player, String rounds)
            throws Exception {
        JSONObject body = new JSONObject();
        body.put("action", "publish");
        body.put("room", room);
        body.put("player", player);
        body.put("rounds", rounds);
        return post(relay, body);
    }

    public static JSONObject answer(String relay, String room, String player, int round,
            String choice) throws Exception {
        JSONObject body = new JSONObject();
        body.put("action", "answer");
        body.put("room", room);
        body.put("player", player);
        body.put("round", round);
        body.put("choice", choice);
        return post(relay, body);
    }

    public static JSONObject score(String relay, String room, String player, String scores)
            throws Exception {
        JSONObject body = new JSONObject();
        body.put("action", "score");
        body.put("room", room);
        body.put("player", player);
        body.put("scores", scores);
        return post(relay, body);
    }

    public static JSONObject advance(String relay, String room, String player, int round)
            throws Exception {
        JSONObject body = new JSONObject();
        body.put("action", "advance");
        body.put("room", room);
        body.put("player", player);
        body.put("round", round);
        return post(relay, body);
    }

    public static String fromApiServer(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.length() == 0) return "";
        if (value.endsWith("/api.php")) {
            return value.substring(0, value.length() - "api.php".length()) + "relay.php";
        }
        return normalize(value);
    }

    private static JSONObject post(String relay, JSONObject body) throws Exception {
        String base = normalize(relay);
        if (base.length() == 0) throw new Exception("中继服务器地址为空");
        HttpURLConnection connection = (HttpURLConnection) new URL(base).openConnection();
        connection.setConnectTimeout(TIMEOUT);
        connection.setReadTimeout(TIMEOUT);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        connection.setRequestProperty("User-Agent", "CoverFlazw-OnlineGuess");
        if (key != null && key.length() > 0) {
            connection.setRequestProperty("X-Relay-Key", key);
            body.put("key", key);
        }
        OutputStream output = null;
        InputStream input = null;
        try {
            byte[] payload = body.toString().getBytes("UTF-8");
            connection.setFixedLengthStreamingMode(payload.length);
            output = connection.getOutputStream();
            output.write(payload);
            output.flush();
            int status = connection.getResponseCode();
            input = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while (input != null && (read = input.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            String text = new String(buffer.toByteArray(), "UTF-8").trim();
            if (status < 200 || status >= 300) {
                if (status == 404) {
                    throw new Exception("中继接口不存在（HTTP 404）。请确认 relay.php 已上传到 API 服务器目录，且地址为 .../relay.php");
                }
                throw new Exception("中继服务器 HTTP " + status
                        + (text.length() == 0 ? "" : "：" + text));
            }
            if (text.length() == 0) {
                throw new Exception("中继服务器没有返回内容");
            }
            JSONObject root;
            try {
                root = new JSONObject(text);
            } catch (Exception e) {
                throw new Exception("中继服务器返回的不是 JSON：" + text.substring(0,
                        Math.min(80, text.length())));
            }
            if (!root.optBoolean("ok", false)) {
                throw new Exception(root.optString("error", "中继服务器返回失败"));
            }
            return root;
        } finally {
            if (output != null) try { output.close(); } catch (Exception ignored) {}
            if (input != null) try { input.close(); } catch (Exception ignored) {}
            connection.disconnect();
        }
    }

    static String encode(String value) throws Exception {
        return URLEncoder.encode(value == null ? "" : value, "UTF-8");
    }
}
