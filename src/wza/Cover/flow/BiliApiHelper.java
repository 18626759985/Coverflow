package wza.Cover.flow;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/** B站搜索、cid 获取和 html5 MP4 直链解析。 */
public final class BiliApiHelper {

    public interface SearchCallback {
        void onFinished(List<MvItem> items, String error);
    }

    public interface PlayCallback {
        void onFinished(String url, String error);
    }

    public static final class MvItem {
        public String bvid = "";
        public String title = "";
        public String author = "";
        public String duration = "";
        public String cover = "";
    }

    private static final String UA =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    private static final String REFERER = "https://www.bilibili.com/";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private BiliApiHelper() {
    }

    public static void search(Context context, String title, String artist,
            final SearchCallback callback) {
        String keyword = ((title == null ? "" : title) + " "
                + (artist == null ? "" : artist) + " MV").trim();
        searchByKeyword(context, keyword, callback);
    }

    public static void searchByKeyword(Context context, String query,
            final SearchCallback callback) {
        final String keyword = query == null ? "" : query.trim();
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<MvItem> result = new ArrayList<MvItem>();
                String error = "";
                HttpURLConnection connection = null;
                try {
                    String url = "https://api.bilibili.com/x/web-interface/search/type"
                            + "?search_type=video&keyword=" + URLEncoder.encode(keyword, "UTF-8");
                    JSONObject root = readJson(url, 3);
                    int code = root.optInt("code", -1);
                    if (code != 0) {
                        error = "B站搜索失败：" + root.optString("message", "code " + code);
                    } else {
                        JSONArray list = root.optJSONObject("data") == null ? null
                                : root.optJSONObject("data").optJSONArray("result");
                        if (list != null) {
                            for (int i = 0; i < list.length(); i++) {
                                JSONObject item = list.optJSONObject(i);
                                if (item == null) continue;
                                MvItem mv = new MvItem();
                                mv.bvid = item.optString("bvid", "");
                                mv.title = stripHtml(item.optString("title", ""));
                                mv.author = item.optString("author", "");
                                mv.duration = item.optString("duration", "");
                                mv.cover = item.optString("pic", "");
                                if (mv.bvid.length() > 0 && mv.title.length() > 0) {
                                    result.add(mv);
                                }
                            }
                        }
                        if (result.isEmpty()) error = "没有找到相关 MV";
                    }
                } catch (Exception e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    if (connection != null) connection.disconnect();
                }
                final List<MvItem> finalResult = result;
                final String finalError = error;
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        callback.onFinished(finalResult, finalError);
                    }
                });
            }
        }).start();
    }

    public static void resolvePlayUrl(Context context, String bvid, final PlayCallback callback) {
        final String target = bvid == null ? "" : bvid;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String url = "";
                String error = "";
                try {
                    JSONObject view = readJson("https://api.bilibili.com/x/web-interface/view?bvid="
                            + URLEncoder.encode(target, "UTF-8"), 3);
                    JSONObject data = view.optJSONObject("data");
                    long cid = data == null ? 0L : data.optLong("cid", 0L);
                    if (cid <= 0L && data != null) {
                        JSONArray pages = data.optJSONArray("pages");
                        JSONObject firstPage = pages == null || pages.length() == 0
                                ? null : pages.optJSONObject(0);
                        if (firstPage != null) cid = firstPage.optLong("cid", 0L);
                    }
                    if (cid <= 0L) {
                        error = "没有找到 MV 的分P信息";
                    } else {
                        String base = "https://api.bilibili.com/x/player/playurl?bvid="
                                + URLEncoder.encode(target, "UTF-8") + "&cid=" + cid;
                        String[] variants = new String[]{
                                base + "&platform=html5&high_quality=1&qn=64&fnval=1&fnver=0&fourk=1",
                                base + "&platform=html5&high_quality=1",
                                base + "&platform=html5&qn=64"
                        };
                        for (int i = 0; i < variants.length && url.length() == 0; i++) {
                            try {
                                JSONObject play = readJson(variants[i], 2);
                                JSONObject playData = play.optJSONObject("data");
                                JSONArray durl = playData == null ? null
                                        : playData.optJSONArray("durl");
                                if (durl != null && durl.length() > 0) {
                                    JSONObject first = durl.optJSONObject(0);
                                    url = first == null ? "" : first.optString("url", "");
                                }
                                if (url.length() == 0 && playData != null) {
                                    JSONObject dash = playData.optJSONObject("dash");
                                    JSONArray videos = dash == null ? null
                                            : dash.optJSONArray("video");
                                    if (videos != null && videos.length() > 0) {
                                        JSONObject first = videos.optJSONObject(0);
                                        url = first == null ? "" : first.optString("baseUrl", "");
                                    }
                                }
                            } catch (Exception ignored) {
                            }
                        }
                        if (url.length() == 0) error = "B站没有返回可播放的 MP4 地址";
                    }
                } catch (Exception e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
                final String finalUrl = url;
                final String finalError = error;
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        callback.onFinished(finalUrl, finalError);
                    }
                });
            }
        }).start();
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(20000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", UA);
        connection.setRequestProperty("Referer", REFERER);
        connection.setRequestProperty("Accept", "application/json, text/plain, */*");
        return connection;
    }

    private static JSONObject readJson(String url, int attempts) throws Exception {
        Exception last = null;
        for (int i = 0; i < attempts; i++) {
            HttpURLConnection connection = null;
            try {
                connection = open(url);
                int status = connection.getResponseCode();
                InputStream input = status >= 200 && status < 300
                        ? connection.getInputStream() : connection.getErrorStream();
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int read;
                if (input != null) {
                    while ((read = input.read(chunk)) > 0) buffer.write(chunk, 0, read);
                    input.close();
                }
                String body = new String(buffer.toByteArray(), "UTF-8");
                if (status >= 200 && status < 300 && body.length() > 0) {
                    return new JSONObject(body);
                }
                last = new Exception("HTTP " + status + ": " + body);
            } catch (Exception e) {
                last = e;
            } finally {
                if (connection != null) connection.disconnect();
            }
            try { Thread.sleep(250L * (i + 1)); } catch (InterruptedException ignored) {}
        }
        throw last == null ? new Exception("B站请求失败") : last;
    }

    private static String stripHtml(String value) {
        if (value == null) return "";
        return value.replaceAll("<[^>]+>", "").replace("&amp;", "&")
                .replace("&quot;", "\"").replace("&#39;", "'").trim();
    }
}
