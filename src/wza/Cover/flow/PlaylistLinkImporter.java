package wza.Cover.flow;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 从网易云 / QQ / 酷狗 / 酷我歌单链接读取歌曲并导入到本地歌单。 */
public final class PlaylistLinkImporter {

    public static final class Result {
        public final String name;
        public final JSONArray songs = new JSONArray();

        Result(String name) {
            this.name = name;
        }
    }

    private PlaylistLinkImporter() {
    }

    public static Result fetch(Context context, String link) throws Exception {
        if (link == null || link.trim().length() == 0) throw new Exception("歌单链接为空");
        String url = link.trim();
        String lower = url.toLowerCase(java.util.Locale.US);
        if (lower.contains("music.163.com") || lower.contains("163cn.tv")) {
            return fetchNetease(context, url);
        }
        if (lower.contains("y.qq.com") || lower.contains("qq.com")) {
            return fetchQQ(context, url);
        }
        if (lower.contains("kugou.com")) {
            return fetchKugou(context, url);
        }
        if (lower.contains("kuwo.cn")) {
            return fetchKuwo(context, url);
        }
        throw new Exception("暂不支持这个歌单链接");
    }

    private static Result fetchNetease(Context context, String link) throws Exception {
        String id = idOf(link, "playlist", "id");
        if (id.length() == 0) throw new Exception("无法识别网易云歌单 ID");
        JSONObject detail = getJson("https://music.163.com/api/v6/playlist/detail?id="
                + encode(id) + "&n=1000", "https://music.163.com/");
        JSONObject playlist = detail.optJSONObject("playlist");
        if (playlist == null) throw new Exception(detail.optString("message", "网易云歌单读取失败"));
        Result result = new Result(playlist.optString("name", "网易云歌单"));
        int expected = playlist.optJSONArray("trackIds") == null
                ? 0 : playlist.optJSONArray("trackIds").length();
        java.util.Set<String> added = new java.util.HashSet<String>();
        JSONArray detailTracks = playlist.optJSONArray("tracks");
        if (detailTracks != null) {
            addNeteaseSongs(result, detailTracks, added);
        }
        if (result.songs.length() > 0
                && (expected <= 0 || result.songs.length() >= expected)) {
            return result;
        }
        int offset = 0;
        int page = 0;
        // 详情接口只给前 200 首或更少时，继续用 track/all 分页补齐。
        while (page < 200 && (expected <= 0 || offset < expected)) {
            JSONObject all = getJson("https://music.163.com/api/playlist/track/all?id="
                    + encode(id) + "&limit=1000&offset=" + offset,
                    "https://music.163.com/");
            JSONArray songs = all.optJSONArray("songs");
            if (songs == null || songs.length() == 0) break;
            int before = result.songs.length();
            addNeteaseSongs(result, songs, added);
            int got = songs.length();
            offset += got;
            page++;
            if (expected > 0 && offset >= expected) break;
            if (got < 1000 && before == result.songs.length()) break;
        }
        if (result.songs.length() == 0) throw new Exception("网易云歌单没有可用歌曲");
        return result;
    }

    private static void addNeteaseSongs(Result result, JSONArray songs,
            java.util.Set<String> added) throws Exception {
        for (int i = 0; i < songs.length(); i++) {
            JSONObject song = songs.optJSONObject(i);
            if (song == null) continue;
            String songId = song.optString("id", "");
            if (songId.length() > 0 && !added.add(songId)) continue;
            String title = song.optString("name", "");
            if (title.length() == 0) continue;
            JSONObject out = new JSONObject();
            out.put("source", "wy");
            out.put("id", songId);
            out.put("name", title);
            out.put("singer", names(song.optJSONArray("ar")));
            JSONObject album = song.optJSONObject("al");
            out.put("albumName", album == null ? "" : album.optString("name", ""));
            long duration = song.optLong("dt", 0L);
            if (duration > 0L) out.put("duration", duration);
            result.songs.put(out);
        }
    }

    private static Result fetchQQ(Context context, String link) throws Exception {
        String id = idOf(link, "playlist", "disstid");
        if (id.length() == 0) throw new Exception("无法识别 QQ 音乐歌单 ID");
        Result result = null;
        // i.y.qq.com 的旧接口会一次返回完整 songlist；musicu 接口有时只给前 10 首。
        try {
            String url = "https://i.y.qq.com/qzone-music/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg"
                    + "?type=1&json=1&utf8=1&onlysong=0&disstid=" + encode(id)
                    + "&format=json&g_tk=5381";
            JSONObject root = getJson(url, "https://y.qq.com/");
            JSONArray lists = root.optJSONArray("cdlist");
            JSONObject list = lists == null || lists.length() == 0
                    ? null : lists.optJSONObject(0);
            if (list != null) {
                result = new Result(list.optString("dissname", "QQ 音乐歌单"));
                addQQSongs(result, list.optJSONArray("songlist"));
            }
        } catch (Exception ignored) {
        }
        if (result == null || result.songs.length() == 0) {
            JSONObject param = new JSONObject();
            param.put("disstid", id);
            param.put("num", 1000);
            param.put("begin", 0);
            JSONObject req = new JSONObject();
            req.put("module", "music.playlist.PlaylistInfoServer");
            req.put("method", "GetPlaylistInfo");
            req.put("param", param);
            JSONObject body = new JSONObject();
            body.put("req_0", req);
            JSONObject root = getJson("https://u.y.qq.com/cgi-bin/musicu.fcg?format=json&data="
                    + encode(body.toString()), "https://y.qq.com/");
            JSONObject resp = root.optJSONObject("req_0");
            JSONObject data = resp == null ? null : resp.optJSONObject("data");
            if (data == null) throw new Exception("QQ 歌单读取失败");
            result = new Result(data.optString("dissname", "QQ 音乐歌单"));
            addQQSongs(result, data.optJSONArray("songlist"));
        }
        if (result.songs.length() == 0) throw new Exception("QQ 歌单没有可用歌曲");
        return result;
    }

    private static void addQQSongs(Result result, JSONArray songs) throws Exception {
        if (songs == null) return;
        for (int i = 0; i < songs.length(); i++) {
            JSONObject song = songs.optJSONObject(i);
            if (song == null) continue;
            String title = song.optString("songname", song.optString("name", ""));
            if (title.length() == 0) continue;
            JSONObject out = new JSONObject();
            out.put("source", "tx");
            out.put("songmid", song.optString("songmid", ""));
            out.put("name", title);
            out.put("singer", names(song.optJSONArray("singer")));
            out.put("albumName", song.optString("albumname", ""));
            long duration = song.optLong("interval", 0L) * 1000L;
            if (duration > 0L) out.put("duration", duration);
            result.songs.put(out);
        }
    }

    private static Result fetchKugou(Context context, String link) throws Exception {
        String id = idOf(link, "special/single", "specialid");
        if (id.length() == 0) throw new Exception("无法识别酷狗歌单 ID");
        String name = "酷狗歌单";
        try {
            JSONObject info = getJson("http://mobilecdn.kugou.com/api/v3/special/info?specialid="
                    + encode(id) + "&version=8000", "https://www.kugou.com/");
            JSONObject data = info.optJSONObject("data");
            if (data != null && data.optString("specialname", "").length() > 0) {
                name = data.optString("specialname");
            }
        } catch (Exception ignored) {
        }
        Result result = new Result(name);
        int page = 1;
        while (page <= 10) {
            String url = "http://mobilecdn.kugou.com/api/v3/special/song?specialid="
                    + encode(id) + "&page=" + page + "&pagesize=300&version=8000&plat=0";
            JSONObject root = getJson(url, "https://www.kugou.com/");
            JSONObject data = root.optJSONObject("data");
            JSONArray songs = data == null ? null : data.optJSONArray("info");
            if (songs == null || songs.length() == 0) break;
            for (int i = 0; i < songs.length(); i++) {
                JSONObject song = songs.optJSONObject(i);
                if (song == null) continue;
                String title = song.optString("songname", "");
                String artist = song.optString("singername", "");
                String filename = song.optString("filename", "");
                if (title.length() == 0 && filename.length() > 0) {
                    int split = filename.indexOf(" - ");
                    if (split > 0) {
                        artist = filename.substring(0, split).trim();
                        title = filename.substring(split + 3).trim();
                    } else {
                        title = filename;
                    }
                }
                if (title.length() == 0) continue;
                JSONObject out = new JSONObject();
                out.put("source", "kg");
                out.put("hash", song.optString("hash", ""));
                out.put("name", title);
                out.put("singer", artist);
                out.put("albumName", song.optString("album_name", ""));
                long duration = song.optLong("duration", 0L) * 1000L;
                if (duration > 0L) out.put("duration", duration);
                result.songs.put(out);
            }
            int total = data.optInt("total", 0);
            if (total <= 0 || page * 300 >= total) break;
            page++;
        }
        if (result.songs.length() == 0) throw new Exception("酷狗歌单没有可用歌曲");
        return result;
    }

    private static Result fetchKuwo(Context context, String link) throws Exception {
        String id = idOf(link, "playlist_detail", "pid");
        if (id.length() == 0) throw new Exception("无法识别酷我歌单 ID");
        Result result = null;
        try {
            JSONObject root = getJson("https://www.kuwo.cn/api/www/playlist/playListInfo?pid="
                    + encode(id) + "&pn=1&rn=1000&httpsStatus=1", "https://www.kuwo.cn/");
            JSONObject data = root.optJSONObject("data");
            if (data != null) {
                result = new Result(data.optString("name", "酷我歌单"));
                JSONArray songs = data.optJSONArray("musicList");
                if (songs != null) addKuwoSongs(result, songs);
            }
        } catch (Exception ignored) {
        }
        if (result == null || result.songs.length() == 0) {
            JSONObject root = getJson("http://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid="
                    + encode(id) + "&pn=0&rn=1000&encode=utf8&keyset=pl2012"
                    + "&identity=kuwo&pcmp4=1&vipver=MUSIC_9.0.5.0_W1&newver=1",
                    "http://www.kuwo.cn/");
            result = new Result(root.optString("title",
                    root.optString("name", "酷我歌单")));
            addKuwoSongs(result, root.optJSONArray("musiclist"));
        }
        if (result == null || result.songs.length() == 0) {
            throw new Exception("酷我歌单没有可用歌曲");
        }
        return result;
    }

    private static void addKuwoSongs(Result result, JSONArray songs) throws Exception {
        if (songs == null) return;
        for (int i = 0; i < songs.length(); i++) {
            JSONObject song = songs.optJSONObject(i);
            if (song == null) continue;
            String title = song.optString("name", song.optString("songname", ""));
            if (title.length() == 0) continue;
            JSONObject out = new JSONObject();
            out.put("source", "kw");
            out.put("rid", song.optString("rid", song.optString("id", "")));
            out.put("name", title);
            out.put("singer", song.optString("artist", song.optString("singername", "")));
            out.put("albumName", song.optString("album", song.optString("albumname", "")));
            long duration = song.optLong("duration", 0L) * 1000L;
            if (duration > 0L) out.put("duration", duration);
            result.songs.put(out);
        }
    }

    private static String names(JSONArray array) {
        if (array == null) return "";
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            String name = item == null ? "" : item.optString("name", "");
            if (name.length() == 0) continue;
            if (builder.length() > 0) builder.append(" / ");
            builder.append(name);
        }
        return builder.toString();
    }

    private static String idOf(String link, String pathKeyword, String queryKeyword) {
        try {
            String value = link.trim();
            int index = value.indexOf(pathKeyword);
            if (index >= 0) {
                String rest = value.substring(index + pathKeyword.length());
                rest = rest.replaceFirst("^/+", "");
                StringBuilder digits = new StringBuilder();
                for (int i = 0; i < rest.length(); i++) {
                    char c = rest.charAt(i);
                    if (Character.isDigit(c)) digits.append(c);
                    else if (digits.length() > 0) break;
                }
                if (digits.length() > 0) return digits.toString();
            }
            Matcher matcher = Pattern.compile("[?&#]" + queryKeyword + "=(\\d+)").matcher(value);
            if (matcher.find()) return matcher.group(1);
        } catch (Exception ignored) {
        }
        return "";
    }

    private static JSONObject getJson(String url, String referer) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                        + " (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
        connection.setRequestProperty("Accept", "application/json,text/plain,*/*");
        connection.setRequestProperty("Referer", referer);
        InputStream input = null;
        try {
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
                throw new Exception("HTTP " + status + (text.length() > 0 ? "：" + text : ""));
            }
            int start = text.indexOf('{');
            int end = text.lastIndexOf('}');
            if (start >= 0 && end > start) text = text.substring(start, end + 1);
            return new JSONObject(text);
        } finally {
            if (input != null) try { input.close(); } catch (Exception ignored) {}
            connection.disconnect();
        }
    }

    private static String encode(String value) throws Exception {
        return URLEncoder.encode(value == null ? "" : value, "UTF-8").replace("+", "%20");
    }
}
