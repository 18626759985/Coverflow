package wza.Cover.flow;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.zip.GZIPInputStream;

/**
 * QQ 音乐 / 酷狗音乐 / 酷我音乐 / 咪咕音乐 四家的公开搜索接口。
 *
 * <p>LX 音源脚本（用户 API v2）里没有搜索动作，搜索只能由客户端完成，
 * 各家返回的字段又完全不同，所以在这里统一归一成音源脚本看得懂的条目：</p>
 *
 * <pre>
 * { id, songmid, name, singer, albumName, interval(毫秒), source }
 * </pre>
 *
 * <p>{@code source} 决定取播放地址时把这一条交给音源脚本的哪个平台处理器
 * （{@code tx / kg / kw / mg}），所以必须与搜索所用的平台一致；
 * 另外各家还有自己的 id 字段（{@code songmid / hash / rid / copyrightId}），
 * 一并给出，避免音源因为缺字段而解析失败。</p>
 *
 * <p>这些接口都是各平台网页端的公开接口，可能随时调整或限流；
 * 调用方（{@link LxOnlineSearch} 的聚合搜索）会逐个容错，单个平台失败不影响其它平台。</p>
 */
final class LxPlatformSearch {

    private static final int TIMEOUT_MS = 10000;
    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Mobile)"
            + " AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private LxPlatformSearch() {
    }

    /** QQ 音乐：返回结构 {@code data.song.list[]}。 */
    static JSONArray searchTx(String keyword, int page, int size) throws Exception {
        // client_search_cp 在部分网络/风控下会返回空 song.list；
        // search_for_qq_cp 仍能正常返回周杰伦等原版歌曲。
        String url = "https://c.y.qq.com/soso/fcgi-bin/search_for_qq_cp"
                + "?format=json&n=" + size + "&p=" + page
                + "&w=" + URLEncoder.encode(keyword, "UTF-8")
                + "&cr=1&g_tk=5381&loginUin=0&hostUin=0"
                + "&inCharset=utf8&outCharset=utf-8&notice=0"
                + "&platform=yqq.json&needNewCode=0";
        JSONObject root = new JSONObject(fetch(url, "https://y.qq.com/", ""));
        JSONArray items = new JSONArray();
        JSONObject data = root.optJSONObject("data");
        JSONObject song = data == null ? null : data.optJSONObject("song");
        JSONArray list = song == null ? null : song.optJSONArray("list");
        if (list == null) {
            return items;
        }
        for (int i = 0; i < list.length(); i++) {
            JSONObject entry = list.optJSONObject(i);
            if (entry == null) {
                continue;
            }
            String mid = firstText(entry, "mid", "songmid");
            String name = firstText(entry, "name", "songname", "title");
            if (mid.length() == 0 || name.length() == 0) {
                continue;
            }
            JSONObject item = newItem("tx", mid, name);
            item.put("mid", mid);
            item.put("singer", joinNames(entry.optJSONArray("singer")));
            item.put("albumName", albumOf(entry));
            item.put("interval", milliseconds(entry.opt("interval")));
            items.put(item);
        }
        return items;
    }

    /** 酷狗音乐：返回结构 {@code data.info[]}，标识符是 {@code hash}。 */
    static JSONArray searchKg(String keyword, int page, int size) throws Exception {
        String url = "http://mobilecdn.kugou.com/api/v3/search/song?format=json&keyword="
                + URLEncoder.encode(keyword, "UTF-8") + "&page=" + page
                + "&pagesize=" + size + "&showtype=1";
        JSONObject root = new JSONObject(fetch(url, "http://m.kugou.com/", ""));
        JSONArray items = new JSONArray();
        JSONObject data = root.optJSONObject("data");
        JSONArray list = data == null ? null : data.optJSONArray("info");
        if (list == null) {
            return items;
        }
        for (int i = 0; i < list.length(); i++) {
            JSONObject entry = list.optJSONObject(i);
            if (entry == null) {
                continue;
            }
            String hash = entry.optString("hash", "").trim();
            if (hash.length() == 0) {
                continue;
            }
            String name = firstText(entry, "songname", "song_name");
            String singer = firstText(entry, "singername", "singer_name");
            String fileName = entry.optString("filename", "");
            if ((name.length() == 0 || singer.length() == 0) && fileName.length() > 0) {
                // filename 一般是「歌手 - 歌名」，缺字段时从里面拆
                int dash = fileName.indexOf(" - ");
                if (dash > 0) {
                    if (singer.length() == 0) {
                        singer = fileName.substring(0, dash).trim();
                    }
                    if (name.length() == 0) {
                        name = fileName.substring(dash + 3).trim();
                    }
                } else if (name.length() == 0) {
                    name = fileName.trim();
                }
            }
            if (name.length() == 0) {
                continue;
            }
            JSONObject item = newItem("kg", hash, name);
            item.put("hash", hash);
            item.put("singer", singer);
            item.put("albumName", entry.optString("album_name", ""));
            item.put("interval", milliseconds(entry.opt("duration")));
            items.put(item);
        }
        return items;
    }

    /** 酷我音乐：返回结构 {@code abslist[]}，标识符是 {@code MUSICRID}（如 {@code MUSIC_123}）。 */
    static JSONArray searchKw(String keyword, int page, int size) throws Exception {
        String url = "http://search.kuwo.cn/r.s?all=" + URLEncoder.encode(keyword, "UTF-8")
                + "&ft=music&itemset=web_2013&client=kt&pn=" + Math.max(0, page - 1)
                + "&rn=" + size + "&rformat=json&encoding=utf8";
        JSONObject root = new JSONObject(fetch(url, "http://www.kuwo.cn/", ""));
        JSONArray items = new JSONArray();
        JSONArray list = root.optJSONArray("abslist");
        if (list == null) {
            return items;
        }
        for (int i = 0; i < list.length(); i++) {
            JSONObject entry = list.optJSONObject(i);
            if (entry == null) {
                continue;
            }
            String musicRid = entry.optString("MUSICRID", "").trim();
            String rid = musicRid;
            int underscore = musicRid.indexOf('_');
            if (underscore >= 0) {
                rid = musicRid.substring(underscore + 1);
            }
            String name = clean(entry.optString("SONGNAME", ""));
            if (rid.length() == 0 || name.length() == 0) {
                continue;
            }
            JSONObject item = newItem("kw", rid, name);
            item.put("rid", rid);
            item.put("MUSICRID", musicRid);
            item.put("singer", clean(entry.optString("ARTIST", "")));
            item.put("albumName", clean(entry.optString("ALBUM", "")));
            item.put("interval", milliseconds(entry.opt("DURATION")));
            items.put(item);
        }
        return items;
    }

    /** 咪咕音乐：返回结构 {@code songResultData.resultList[]}。 */
    static JSONArray searchMg(String keyword, int page, int size) throws Exception {
        String switchJson = URLEncoder.encode("{\"song\":1}", "UTF-8");
        String url = "https://app.c.nf.migu.cn/MIGUM2.0/v1.0/content/search_all.do"
                + "?isCopyright=1&isQueryAvatar=1&pageNo=" + page + "&pageSize=" + size
                + "&searchSwitch=" + switchJson + "&sort=0&text="
                + URLEncoder.encode(keyword, "UTF-8") + "&ua=Android_migu&version=5.0.1";
        JSONObject root = new JSONObject(fetch(url, "https://music.migu.cn/", ""));
        JSONArray items = new JSONArray();
        JSONObject data = root.optJSONObject("songResultData");
        JSONArray list = data == null ? null : data.optJSONArray("resultList");
        if (list == null) {
            return items;
        }
        for (int i = 0; i < list.length(); i++) {
            Object entryValue = list.opt(i);
            if (entryValue instanceof JSONArray) {
                JSONArray group = (JSONArray) entryValue;
                for (int k = 0; k < group.length(); k++) {
                    addMgItem(items, group.optJSONObject(k));
                }
            } else if (entryValue instanceof JSONObject) {
                addMgItem(items, (JSONObject) entryValue);
            }
        }
        return items;
    }

    private static void addMgItem(JSONArray items, JSONObject entry) throws Exception {
        if (entry == null) return;
        String id = firstText(entry, "copyrightId", "songId", "id");
        String name = firstText(entry, "name", "songName", "title");
        if (id.length() == 0 || name.length() == 0) return;
        JSONObject item = newItem("mg", id, name);
        item.put("copyrightId", id);
        item.put("songId", firstText(entry, "songId", "id"));
        item.put("singer", joinNames(entry.optJSONArray("singers")));
        item.put("albumName", albumsOf(entry));
        Object length = entry.opt("length");
        item.put("interval", milliseconds(length == null ? entry.opt("duration") : length));
        items.put(item);
    }

    // ------------------------------------------------------------------ 工具

    /** 建一条归一后的条目：{@code songmid} 与 {@code id} 默认取同一个值。 */
    private static JSONObject newItem(String source, String id, String name) throws Exception {
        JSONObject item = new JSONObject();
        item.put("id", id);
        item.put("songmid", id);
        item.put("name", name);
        item.put("singer", "");
        item.put("albumName", "");
        item.put("interval", 0L);
        item.put("source", source);
        return item;
    }

    private static String firstText(JSONObject object, String first, String second) {
        return firstText(object, first, second, "");
    }

    private static String firstText(JSONObject object, String first, String second, String third) {
        String value = object == null ? "" : object.optString(first, "");
        if (value == null) {
            value = "";
        }
        value = value.trim();
        if (value.length() == 0 && object != null) {
            value = object.optString(second, "").trim();
        }
        if (value.length() == 0 && object != null && third.length() > 0) {
            value = object.optString(third, "").trim();
        }
        return value == null ? "" : value;
    }

    /** 歌手数组 {@code [{name}]} 拼成「甲 / 乙」。 */
    private static String joinNames(JSONArray array) {
        if (array == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < array.length(); i++) {
            JSONObject entry = array.optJSONObject(i);
            if (entry == null) {
                continue;
            }
            String name = entry.optString("name", "").trim();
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

    /** QQ：专辑字段可能是 {@code album{name}}，也可能是 {@code albumname}。 */
    private static String albumOf(JSONObject entry) {
        JSONObject album = entry.optJSONObject("album");
        if (album != null) {
            String name = album.optString("name", "").trim();
            if (name.length() > 0) {
                return name;
            }
        }
        return entry.optString("albumname", "").trim();
    }

    /** 咪咕：专辑是数组 {@code albums[{name}]}。 */
    private static String albumsOf(JSONObject entry) {
        JSONArray albums = entry.optJSONArray("albums");
        if (albums == null) {
            return "";
        }
        JSONObject first = albums.optJSONObject(0);
        return first == null ? "" : first.optString("name", "").trim();
    }

    /** 酷我返回的文本里带 {@code &nbsp;} 之类的实体。 */
    private static String clean(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&nbsp;", " ").trim();
    }

    /** 时长：秒、毫秒、{@code "03:45"} 三种写法都归一成毫秒。 */
    private static long milliseconds(Object value) {
        if (value instanceof Number) {
            long raw = ((Number) value).longValue();
            return raw <= 0L ? 0L : (raw > 10000L ? raw : raw * 1000L);
        }
        if (value instanceof String) {
            String text = ((String) value).trim();
            if (text.length() == 0) {
                return 0L;
            }
            int colon = text.indexOf(':');
            if (colon > 0) {
                try {
                    int minutes = Integer.parseInt(text.substring(0, colon).trim());
                    int seconds = Integer.parseInt(text.substring(colon + 1).trim());
                    return (minutes * 60L + seconds) * 1000L;
                } catch (NumberFormatException ignored) {
                    return 0L;
                }
            }
            try {
                long raw = Long.parseLong(text);
                return raw <= 0L ? 0L : (raw > 10000L ? raw : raw * 1000L);
            } catch (NumberFormatException ignored) {
                return 0L;
            }
        }
        return 0L;
    }

    private static String fetch(String url, String referer, String cookie) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", UA);
        if (referer.length() > 0) {
            connection.setRequestProperty("Referer", referer);
        }
        if (cookie.length() > 0) {
            connection.setRequestProperty("Cookie", cookie);
        }
        connection.setRequestProperty("Accept", "application/json, text/plain, */*");
        try {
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
        } finally {
            connection.disconnect();
        }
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
