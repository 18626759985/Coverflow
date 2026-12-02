package wza.Cover.flow;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * OpenAI 兼容 Chat Completions 客户端：让 AI 根据现有歌单推荐歌曲。
 */
public final class AiRecommendationClient {

    public interface Callback {
        void onFinished(Result result);
    }

    public interface TextCallback {
        void onFinished(String text, String error);
    }

    /** 流式文本回调：delta 可能在一个回答里被调用很多次。 */
    public interface StreamCallback {
        void onDelta(String text);
        void onComplete(String fullText);
        void onError(String error);
    }

    public static final class StreamHandle {
        private volatile boolean cancelled;
        private HttpURLConnection connection;

        public void cancel() {
            cancelled = true;
            if (connection != null) {
                try { connection.disconnect(); } catch (Exception ignored) {}
            }
        }
    }

    public static final class Song {
        public final String title;
        public final String artist;
        public final String album;

        Song(String title, String artist, String album) {
            this.title = title == null ? "" : title.trim();
            this.artist = artist == null ? "" : artist.trim();
            this.album = album == null ? "" : album.trim();
        }
    }

    public static final class Result {
        public String raw = "";
        public String playlistName = "";
        public final List<Song> songs = new ArrayList<Song>();
        public String error = "";
    }

    private static final String SYSTEM_PROMPT =
            "你是一名专业的中文音乐歌单策划。用户会给你一个已有歌单、已有歌曲和需要推荐的数量 N。"
            + "请根据已有歌单的风格、情绪、年代、语言和场景推荐 N 首真实歌曲。"
            + "只输出严格合法的 JSON 对象，不要输出 Markdown、代码块或解释。"
            + "JSON 格式必须是："
            + "{\"playlistName\":\"建议的新歌单名称\",\"songs\":["
            + "{\"title\":\"歌曲名\",\"artist\":\"主要歌手\",\"album\":\"专辑名，不确定时为空字符串\"}]}。"
            + "不得推荐已有歌曲，不得重复；判断重复按歌曲名加主要歌手，忽略大小写和空格。"
            + "只推荐真实存在、正式发行的歌曲，优先推荐在网易云、QQ音乐、酷狗、酷我、咪咕容易搜索到的版本。"
            + "尽量正好推荐 N 首；无法凑够时可以少于 N 首，但不得虚构歌曲。";

    private AiRecommendationClient() {
    }

    /** 流式聊天：按 SSE 增量输出，供微信式对话界面使用。 */
    public static StreamHandle chatStream(final Context context,
            final JSONArray messages, final StreamCallback callback,
            final String api, final String key, final String model) {
        final StreamHandle handle = new StreamHandle();
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (api.length() == 0 || key.length() == 0 || model.length() == 0) {
                    callback.onError(context.getString(R.string.ai_incomplete));
                    return;
                }
                HttpURLConnection connection = null;
                java.io.BufferedReader reader = null;
                StringBuilder full = new StringBuilder();
                try {
                    JSONObject body = new JSONObject();
                    body.put("model", model);
                    body.put("messages", messages);
                    body.put("temperature", 0.7);
                    body.put("stream", true);

                    connection = (HttpURLConnection) new URL(normalizeEndpoint(api)).openConnection();
                    handle.connection = connection;
                    connection.setConnectTimeout(30000);
                    connection.setReadTimeout(180000);
                    connection.setRequestMethod("POST");
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    connection.setRequestProperty("Authorization", "Bearer " + key);
                    connection.setRequestProperty("Accept", "text/event-stream");
                    OutputStream output = connection.getOutputStream();
                    output.write(body.toString().getBytes("UTF-8"));
                    output.flush();
                    output.close();

                    int status = connection.getResponseCode();
                    if (status < 200 || status >= 300) {
                        InputStream error = connection.getErrorStream();
                        callback.onError("HTTP " + status + ": " + read(error));
                        return;
                    }
                    reader = new java.io.BufferedReader(
                            new java.io.InputStreamReader(connection.getInputStream(), "UTF-8"));
                    String line;
                    while (!handle.cancelled && (line = reader.readLine()) != null) {
                        line = line.trim();
                        if (line.length() == 0 || line.startsWith(":")) continue;
                        String data = line.startsWith("data:") ? line.substring(5).trim() : line;
                        if ("[DONE]".equals(data)) break;
                        String delta = extractDelta(data);
                        if (delta != null && delta.length() > 0) {
                            full.append(delta);
                            callback.onDelta(delta);
                        }
                    }
                    if (!handle.cancelled) {
                        callback.onComplete(full.toString());
                    }
                } catch (Exception e) {
                    if (!handle.cancelled) {
                        callback.onError(e.getMessage() == null
                                ? e.getClass().getSimpleName() : e.getMessage());
                    }
                } finally {
                    if (reader != null) try { reader.close(); } catch (Exception ignored) {}
                    if (connection != null) connection.disconnect();
                }
            }
        }).start();
        return handle;
    }

    /** 只接受真正的字符串内容；JSON null / 对象 / 数组一律当作空增量。 */
    private static String textContent(Object value) {
        if (!(value instanceof String)) {
            return "";
        }
        String text = (String) value;
        return "null".equals(text) ? "" : text;
    }

    private static String extractDelta(String data) {
        if (data == null || data.length() == 0) return "";
        try {
            JSONObject root = new JSONObject(data);
            JSONArray choices = root.optJSONArray("choices");
            JSONObject choice = choices == null || choices.length() == 0
                    ? null : choices.optJSONObject(0);
            if (choice == null) return "";
            JSONObject delta = choice.optJSONObject("delta");
            if (delta != null) {
                String content = textContent(delta.opt("content"));
                if (content.length() > 0) return content;
            }
            JSONObject message = choice.optJSONObject("message");
            if (message != null) return textContent(message.opt("content"));
        } catch (Exception ignored) {
        }
        return "";
    }

    /** 通用问答：用于“询问 AI 关于此歌”等文本输出场景。 */
    public static void ask(final Context context, final String prompt,
            final TextCallback callback) {
        final String api = PlayerPreferences.getAiApi(context);
        final String key = PlayerPreferences.getAiKey(context);
        final String model = PlayerPreferences.getAiModel(context);
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (api.length() == 0 || key.length() == 0 || model.length() == 0) {
                    callback.onFinished("", context.getString(R.string.ai_incomplete));
                    return;
                }
                HttpURLConnection connection = null;
                try {
                    JSONArray messages = new JSONArray();
                    JSONObject system = new JSONObject();
                    system.put("role", "system");
                    system.put("content", "你是一名严谨的中文音乐知识助手。用中文回答，条理清晰；不确定的信息不要编造。");
                    messages.put(system);
                    JSONObject user = new JSONObject();
                    user.put("role", "user");
                    user.put("content", prompt);
                    messages.put(user);
                    JSONObject body = new JSONObject();
                    body.put("model", model);
                    body.put("messages", messages);
                    body.put("temperature", 0.7);

                    connection = (HttpURLConnection) new URL(normalizeEndpoint(api)).openConnection();
                    connection.setConnectTimeout(30000);
                    connection.setReadTimeout(120000);
                    connection.setRequestMethod("POST");
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    connection.setRequestProperty("Authorization", "Bearer " + key);
                    connection.setRequestProperty("Accept", "application/json");
                    OutputStream output = connection.getOutputStream();
                    output.write(body.toString().getBytes("UTF-8"));
                    output.flush();
                    output.close();

                    int status = connection.getResponseCode();
                    InputStream input = status >= 200 && status < 300
                            ? connection.getInputStream() : connection.getErrorStream();
                    String response = read(input);
                    if (status < 200 || status >= 300) {
                        callback.onFinished("", "HTTP " + status + ": " + response);
                        return;
                    }
                    JSONObject root = new JSONObject(response);
                    JSONArray choices = root.optJSONArray("choices");
                    JSONObject message = choices == null || choices.length() == 0
                            ? null : choices.optJSONObject(0) == null
                                    ? null : choices.optJSONObject(0).optJSONObject("message");
                    String text = message == null ? "" : message.optString("content", "");
                    if (text.length() == 0) {
                        callback.onFinished("", "AI 返回内容为空");
                    } else {
                        callback.onFinished(text, "");
                    }
                } catch (Exception e) {
                    callback.onFinished("", e.getMessage() == null
                            ? e.getClass().getSimpleName() : e.getMessage());
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
        }).start();
    }

    /** 把歌词逐行翻译成目标语言，返回严格 JSON 字符串数组。 */
    public static void translateLines(final Context context, final String targetLanguage,
            final String[] lines, final TextCallback callback) {
        final String api = PlayerPreferences.getAiApi(context);
        final String key = PlayerPreferences.getAiKey(context);
        final String model = PlayerPreferences.getAiModel(context);
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (api.length() == 0 || key.length() == 0 || model.length() == 0) {
                    callback.onFinished("", context.getString(R.string.ai_incomplete));
                    return;
                }
                HttpURLConnection connection = null;
                try {
                    JSONArray source = new JSONArray();
                    for (String line : lines) source.put(line == null ? "" : line);
                    JSONArray messages = new JSONArray();
                    JSONObject system = new JSONObject();
                    system.put("role", "system");
                    system.put("content", "You are a professional lyric translator. "
                            + "Translate every line into " + targetLanguage + ". "
                            + "Keep the same number of lines and the same order. "
                            + "Do not merge, split, explain or add text. "
                            + "Output only a strict JSON array of strings, without Markdown.");
                    messages.put(system);
                    JSONObject user = new JSONObject();
                    user.put("role", "user");
                    user.put("content", "Lyrics JSON array:\n" + source.toString());
                    messages.put(user);
                    JSONObject body = new JSONObject();
                    body.put("model", model);
                    body.put("messages", messages);
                    body.put("temperature", 0.2);

                    connection = (HttpURLConnection) new URL(normalizeEndpoint(api)).openConnection();
                    connection.setConnectTimeout(30000);
                    connection.setReadTimeout(120000);
                    connection.setRequestMethod("POST");
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    connection.setRequestProperty("Authorization", "Bearer " + key);
                    connection.setRequestProperty("Accept", "application/json");
                    OutputStream output = connection.getOutputStream();
                    output.write(body.toString().getBytes("UTF-8"));
                    output.flush();
                    output.close();

                    int status = connection.getResponseCode();
                    InputStream input = status >= 200 && status < 300
                            ? connection.getInputStream() : connection.getErrorStream();
                    String response = read(input);
                    if (status < 200 || status >= 300) {
                        callback.onFinished("", "HTTP " + status + ": " + response);
                        return;
                    }
                    JSONObject root = new JSONObject(response);
                    JSONArray choices = root.optJSONArray("choices");
                    JSONObject message = choices == null || choices.length() == 0
                            ? null : choices.optJSONObject(0) == null
                                    ? null : choices.optJSONObject(0).optJSONObject("message");
                    String text = message == null ? "" : message.optString("content", "");
                    if (text.length() == 0) {
                        callback.onFinished("", "AI 返回内容为空");
                    } else {
                        callback.onFinished(text, "");
                    }
                } catch (Exception e) {
                    callback.onFinished("", e.getMessage() == null
                            ? e.getClass().getSimpleName() : e.getMessage());
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
        }).start();
    }

    public static void recommend(final Context context, final String playlistName,
            final List<String> existingSongs, final int count, final Callback callback) {
        recommendWithPrompt(context, buildUserPrompt(playlistName, existingSongs, count),
                callback);
    }

    /** 根据用户输入的主题/需求新建歌单。 */
    public static void recommendFromRequirement(final Context context,
            final String requirement, final int count, final Callback callback) {
        String prompt = "用户需求：" + (requirement == null ? "" : requirement)
                + "\n\n请根据该需求新建一个在线歌单，推荐 " + count + " 首歌曲。"
                + "\n只输出要求的 JSON，不要输出解释。";
        recommendWithPrompt(context, prompt, callback);
    }

    private static void recommendWithPrompt(final Context context, final String userPrompt,
            final Callback callback) {
        final String api = PlayerPreferences.getAiApi(context);
        final String key = PlayerPreferences.getAiKey(context);
        final String model = PlayerPreferences.getAiModel(context);
        new Thread(new Runnable() {
            @Override
            public void run() {
                Result result = new Result();
                if (api.length() == 0 || key.length() == 0 || model.length() == 0) {
                    result.error = context.getString(R.string.ai_incomplete);
                    callback.onFinished(result);
                    return;
                }
                HttpURLConnection connection = null;
                try {
                    JSONArray messages = new JSONArray();
                    JSONObject system = new JSONObject();
                    system.put("role", "system");
                    system.put("content", SYSTEM_PROMPT);
                    messages.put(system);
                    JSONObject user = new JSONObject();
                    user.put("role", "user");
                    user.put("content", userPrompt);
                    messages.put(user);

                    JSONObject body = new JSONObject();
                    body.put("model", model);
                    body.put("messages", messages);
                    body.put("temperature", 0.7);

                    String endpoint = normalizeEndpoint(api);
                    connection = (HttpURLConnection) new URL(endpoint).openConnection();
                    connection.setConnectTimeout(30000);
                    connection.setReadTimeout(120000);
                    connection.setRequestMethod("POST");
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    connection.setRequestProperty("Authorization", "Bearer " + key);
                    connection.setRequestProperty("Accept", "application/json");
                    OutputStream output = connection.getOutputStream();
                    output.write(body.toString().getBytes("UTF-8"));
                    output.flush();
                    output.close();

                    int status = connection.getResponseCode();
                    InputStream input = status >= 200 && status < 300
                            ? connection.getInputStream() : connection.getErrorStream();
                    String response = read(input);
                    if (status < 200 || status >= 300) {
                        result.error = "HTTP " + status + ": " + response;
                        callback.onFinished(result);
                        return;
                    }
                    result.raw = response;
                    parse(response, result);
                    if (result.songs.isEmpty() && result.error.length() == 0) {
                        result.error = "AI 没有返回可解析的歌曲";
                    }
                } catch (Exception e) {
                    result.error = e.getMessage() == null
                            ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    if (connection != null) connection.disconnect();
                }
                callback.onFinished(result);
            }
        }).start();
    }

    private static String buildUserPrompt(String playlistName, List<String> songs, int count) {
        StringBuilder builder = new StringBuilder();
        builder.append("已有歌单名称：").append(playlistName == null ? "" : playlistName).append('\n');
        builder.append("已有歌曲：\n");
        if (songs != null) {
            for (int i = 0; i < songs.size(); i++) {
                builder.append(i + 1).append(". ").append(songs.get(i)).append('\n');
            }
        }
        builder.append("请推荐 ").append(count).append(" 首适合加入该歌单的新歌。")
                .append("排除以上歌曲，不要重复；只输出要求的 JSON。");
        return builder.toString();
    }

    private static void parse(String response, Result result) {
        try {
            JSONObject root = new JSONObject(response);
            JSONArray choices = root.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                result.error = "AI 返回中没有 choices";
                return;
            }
            JSONObject message = choices.optJSONObject(0) == null
                    ? null : choices.optJSONObject(0).optJSONObject("message");
            String content = message == null ? "" : message.optString("content", "");
            if (content.length() == 0) {
                result.error = "AI 返回内容为空";
                return;
            }
            String json = content.trim();
            int start = json.indexOf('{');
            int end = json.lastIndexOf('}');
            if (start >= 0 && end > start) {
                json = json.substring(start, end + 1);
            }
            JSONObject data = new JSONObject(json);
            result.playlistName = data.optString("playlistName", "").trim();
            JSONArray songs = data.optJSONArray("songs");
            if (songs == null) {
                result.error = "AI JSON 中没有 songs 数组";
                return;
            }
            for (int i = 0; i < songs.length(); i++) {
                JSONObject song = songs.optJSONObject(i);
                if (song == null) continue;
                String title = song.optString("title", song.optString("name", "")).trim();
                String artist = song.optString("artist", song.optString("singer", "")).trim();
                String album = song.optString("album", "").trim();
                if (title.length() > 0 && artist.length() > 0) {
                    result.songs.add(new Song(title, artist, album));
                }
            }
        } catch (Exception e) {
            result.error = "解析 AI 输出失败：" + (e.getMessage() == null
                    ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private static String normalizeEndpoint(String api) {
        String value = api.trim();
        if (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        if (value.endsWith("/chat/completions")) return value;
        if (value.endsWith("/v1")) return value + "/chat/completions";
        return value + "/chat/completions";
    }

    private static String read(InputStream input) throws Exception {
        if (input == null) return "";
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = input.read(chunk)) > 0) buffer.write(chunk, 0, read);
        input.close();
        return new String(buffer.toByteArray(), "UTF-8");
    }
}
