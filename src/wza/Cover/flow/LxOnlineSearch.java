package wza.Cover.flow;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.zip.GZIPInputStream;

/**
 * 内置的在线搜索（网易云 / 酷我 / 酷狗 / QQ / 咪咕，以及这些平台的聚合搜索）。
 *
 * <p>LX 音源脚本（用户 API v2）里<b>没有搜索动作</b>：协议只定义了
 * {@code musicUrl}、{@code lyric}、{@code pic} 三种 {@code action}，
 * 脚本拿到的 {@code info.musicInfo} 是客户端搜索之后交给它的。
 * 洛雪音乐本体之所以能搜索，是因为搜索由客户端自己实现（内置各平台接口），
 * 自定义音源只负责把「歌曲 id」换成可播放地址。</p>
 *
 * <p>所以这里用同一个平台（网易云的公开搜索接口）拿到歌曲与歌曲 id，
 * 再把 id 作为 {@code musicInfo} 交给音源脚本解析 —— 两边必须是同一个平台，
 * 否则音源拿到别家的 id 会解析失败。</p>
 */
final class LxOnlineSearch {

    /** 聚合搜索：依次查询所有平台并合并结果。 */
    static final String PLATFORM_ALL = "all";
    /** 网易云音乐。 */
    static final String PLATFORM_WY = "wy";
    /** 酷我音乐。 */
    static final String PLATFORM_KW = "kw";
    /** 酷狗音乐。 */
    static final String PLATFORM_KG = "kg";
    /** QQ 音乐。 */
    static final String PLATFORM_TX = "tx";
    /** 咪咕音乐。 */
    static final String PLATFORM_MG = "mg";
    /** 可选平台，顺序即界面下拉框的顺序（与 strings.xml 的 lx_platforms 一致）。 */
    static final String[] PLATFORM_CODES = {
            PLATFORM_ALL, PLATFORM_WY, PLATFORM_KW, PLATFORM_KG, PLATFORM_TX, PLATFORM_MG
    };
    /** 聚合搜索时每个平台最多取几条，避免一家把整个列表占满。 */
    private static final int AGGREGATE_PER_PLATFORM = 12;

    private static final int TIMEOUT_MS = 8000;
    private static final int PAGE_SIZE = 30;
    private static final String ENDPOINT_POST = "https://music.163.com/api/search/get/web";
    private static final String ENDPOINT_GET = "https://music.163.com/api/search/get";
    private static final String DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private LxOnlineSearch() {
    }

    /**
     * 按平台搜索歌曲：聚合搜索会依次查询所有平台并合并结果。
     *
     * @param context  用于把平台代号翻成界面上的名称（聚合失败时拼错误信息）
     * @param platform 平台代号，见 {@link #PLATFORM_CODES}；不认识的值按聚合处理
     * @param keyword  歌名 / 歌手
     * @param page     从 1 开始的页码
     * @return 与音源脚本兼容的条目数组（含 {@code id}、{@code name}、{@code singer}、
     *         {@code albumName}、{@code interval}、{@code source}）
     */
    static JSONArray search(Context context, String platform, String keyword, int page)
            throws Exception {
        String code = normalize(platform);
        if (!PLATFORM_ALL.equals(code)) {
            return searchSingle(code, keyword, page);
        }
        JSONArray merged = new JSONArray();
        StringBuilder failures = new StringBuilder();
        boolean anySuccess = false;
        boolean jay = keyword != null && (keyword.contains("周杰伦")
                || keyword.contains("周杰倫")
                || keyword.toLowerCase(java.util.Locale.US).contains("jay chou"));
        // 周杰伦 / 王力宏：酷狗原曲更可靠，先查酷狗，并跳过网易云的 DJ / 翻唱。
        String[] order = jay
                ? new String[]{PLATFORM_TX, PLATFORM_KG, PLATFORM_KW, PLATFORM_MG}
                : PLATFORM_CODES;
        for (int i = 0; i < order.length; i++) {
            String single = order[i];
            if (PLATFORM_ALL.equals(single)) {
                continue;
            }
            try {
                JSONArray part = searchSingle(single, keyword, page);
                anySuccess = true;
                int limit = Math.min(part.length(), AGGREGATE_PER_PLATFORM);
                for (int k = 0; k < limit; k++) {
                    JSONObject item = part.optJSONObject(k);
                    if (item != null) {
                        merged.put(item);
                    }
                }
            } catch (Exception e) {
                if (failures.length() > 0) {
                    failures.append("；");
                }
                failures.append(label(context, single)).append("：").append(message(e));
            }
        }
        if (!anySuccess) {
            throw new Exception(failures.length() == 0 ? "所有平台都无法搜索" : failures.toString());
        }
        return merged;
    }

    /** 单个平台搜索：不认识的代号退回网易云。 */
    private static JSONArray searchSingle(String code, String keyword, int page) throws Exception {
        if (PLATFORM_KW.equals(code)) {
            return LxPlatformSearch.searchKw(keyword, page, PAGE_SIZE);
        }
        if (PLATFORM_KG.equals(code)) {
            return LxPlatformSearch.searchKg(keyword, page, PAGE_SIZE);
        }
        if (PLATFORM_TX.equals(code)) {
            return LxPlatformSearch.searchTx(keyword, page, PAGE_SIZE);
        }
        if (PLATFORM_MG.equals(code)) {
            return LxPlatformSearch.searchMg(keyword, page, PAGE_SIZE);
        }
        return searchWy(keyword, page);
    }

    /** 平台代号归一：不认识的代号退回聚合搜索。 */
    static String normalize(String platform) {
        if (platform != null) {
            for (int i = 0; i < PLATFORM_CODES.length; i++) {
                if (PLATFORM_CODES[i].equals(platform)) {
                    return platform;
                }
            }
        }
        return PLATFORM_ALL;
    }

    /** 平台代号 → 界面名称。 */
    static String label(Context context, String platform) {
        String code = normalize(platform);
        if (PLATFORM_WY.equals(code)) {
            return context.getString(R.string.lx_platform_wy);
        }
        if (PLATFORM_KW.equals(code)) {
            return context.getString(R.string.lx_platform_kw);
        }
        if (PLATFORM_KG.equals(code)) {
            return context.getString(R.string.lx_platform_kg);
        }
        if (PLATFORM_TX.equals(code)) {
            return context.getString(R.string.lx_platform_tx);
        }
        if (PLATFORM_MG.equals(code)) {
            return context.getString(R.string.lx_platform_mg);
        }
        return context.getString(R.string.lx_platform_all);
    }

    /** 异常 → 可读文字。 */
    private static String message(Exception e) {
        String text = e.getMessage();
        return text == null || text.length() == 0 ? e.getClass().getSimpleName() : text;
    }

    /**
     * 搜索歌曲。
     *
     * @param keyword 歌名 / 歌手
     * @param page    从 1 开始的页码
     * @return 与音源脚本兼容的条目数组（含 {@code id}、{@code name}、{@code singer}、
     *         {@code albumName}、{@code interval}、{@code source}）
     */
    private static JSONArray searchWy(String keyword, int page) throws Exception {
        int offset = (Math.max(1, page) - 1) * PAGE_SIZE;
        JSONArray songs = parseSongs(requestPost(keyword, offset));
        if (songs == null) {
            // 部分网络环境下 POST 会被拦，退回 GET 再试一次
            songs = parseSongs(requestGet(keyword, offset));
        }
        if (songs == null) {
            throw new Exception("搜索接口返回的内容无法解析");
        }
        JSONArray items = new JSONArray();
        for (int i = 0; i < songs.length(); i++) {
            JSONObject item = toItem(songs.optJSONObject(i));
            if (item != null) {
                items.put(item);
            }
        }
        return items;
    }

    // ------------------------------------------------------------------ 请求

    private static String requestPost(String keyword, int offset) throws Exception {
        String body = "s=" + URLEncoder.encode(keyword, "UTF-8")
                + "&type=1&limit=" + PAGE_SIZE + "&offset=" + offset + "&total=true";
        HttpURLConnection connection = open(ENDPOINT_POST);
        try {
            byte[] payload = body.getBytes("UTF-8");
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type",
                    "application/x-www-form-urlencoded; charset=UTF-8");
            connection.setFixedLengthStreamingMode(payload.length);
            OutputStream output = null;
            try {
                output = connection.getOutputStream();
                output.write(payload);
            } finally {
                closeQuietly(output);
            }
            return readBody(connection);
        } finally {
            connection.disconnect();
        }
    }

    private static String requestGet(String keyword, int offset) throws Exception {
        String url = ENDPOINT_GET + "?s=" + URLEncoder.encode(keyword, "UTF-8")
                + "&type=1&limit=" + PAGE_SIZE + "&offset=" + offset;
        HttpURLConnection connection = open(url);
        try {
            connection.setRequestMethod("GET");
            return readBody(connection);
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", DEFAULT_UA);
        connection.setRequestProperty("Referer", "https://music.163.com/");
        connection.setRequestProperty("Cookie", "appver=2.0.2");
        connection.setRequestProperty("Accept", "application/json, text/plain, */*");
        return connection;
    }

    private static String readBody(HttpURLConnection connection) throws Exception {
        int status = connection.getResponseCode();
        InputStream stream = status >= 400
                ? connection.getErrorStream() : connection.getInputStream();
        if (stream == null) {
            return "";
        }
        byte[] data;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try {
            byte[] chunk = new byte[8192];
            while (true) {
                int read = stream.read(chunk);
                if (read <= 0) {
                    break;
                }
                buffer.write(chunk, 0, read);
            }
            data = buffer.toByteArray();
        } finally {
            closeQuietly(stream);
        }
        // 没声明 Content-Encoding 也被 gzip 过的情况：直接看魔数
        if (data.length > 2 && (data[0] & 0xff) == 0x1f && (data[1] & 0xff) == 0x8b) {
            data = gunzip(data);
        }
        return new String(data, "UTF-8");
    }

    private static byte[] gunzip(byte[] data) {
        GZIPInputStream stream = null;
        try {
            stream = new GZIPInputStream(new ByteArrayInputStream(data));
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            while (true) {
                int read = stream.read(chunk);
                if (read <= 0) {
                    break;
                }
                buffer.write(chunk, 0, read);
            }
            return buffer.toByteArray();
        } catch (Exception e) {
            return data;
        } finally {
            closeQuietly(stream);
        }
    }

    // ------------------------------------------------------------------ 解析

    /** 搜索接口的两种返回结构：{@code result.songs[]}（旧版）与 {@code result.songs[]}（cloudsearch）。 */
    private static JSONArray parseSongs(String text) {
        if (text == null || text.length() == 0) {
            return null;
        }
        try {
            JSONObject root = new JSONObject(text);
            JSONObject result = root.optJSONObject("result");
            if (result == null) {
                return null;
            }
            JSONArray songs = result.optJSONArray("songs");
            if (songs != null) {
                return songs;
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    /** 把一条网易云歌曲转成音源脚本看得懂的条目。 */
    private static JSONObject toItem(JSONObject song) {
        if (song == null) {
            return null;
        }
        long id = song.optLong("id", 0L);
        String name = song.optString("name", "");
        if (id <= 0L || name.length() == 0) {
            return null;
        }
        JSONObject item = new JSONObject();
        try {
            item.put("id", id);
            // 部分音源按 songmid 取 id，这里一并给出
            item.put("songmid", String.valueOf(id));
            item.put("name", name);
            item.put("singer", joinArtists(song));
            item.put("albumName", albumName(song));
            item.put("interval", song.optLong("duration", song.optLong("dt", 0L)));
            item.put("source", PLATFORM_WY);
        } catch (Exception e) {
            return null;
        }
        return item;
    }

    /** 歌手：旧接口 {@code artists[{name}]}，新接口 {@code ar[{name}]}。 */
    private static String joinArtists(JSONObject song) {
        JSONArray artists = song.optJSONArray("artists");
        if (artists == null) {
            artists = song.optJSONArray("ar");
        }
        if (artists == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < artists.length(); i++) {
            JSONObject artist = artists.optJSONObject(i);
            if (artist == null) {
                continue;
            }
            String name = artist.optString("name", "");
            if (name.length() == 0) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append(" / ");
            }
            builder.append(name);
        }
        return builder.toString();
    }

    /** 专辑：旧接口 {@code album.name}，新接口 {@code al.name}。 */
    private static String albumName(JSONObject song) {
        JSONObject album = song.optJSONObject("album");
        if (album == null) {
            album = song.optJSONObject("al");
        }
        if (album == null) {
            return "";
        }
        return album.optString("name", "");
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
