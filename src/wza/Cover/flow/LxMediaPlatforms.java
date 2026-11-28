package wza.Cover.flow;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * QQ 音乐 / 酷狗音乐的直连接口：取封面地址与歌词文本。
 *
 * <p>网易云的接口在 {@link LxMediaFetcher} 里；这份工具类只处理另外两家，
 * 由 {@link LxMediaFetcher} 按平台代号分派过来。所有失败都会写进 logcat
 * （过滤 {@code LxMedia}），失败时返回空串，界面继续用占位封面。</p>
 */
final class LxMediaPlatforms {

    private static final String TAG = "LxMedia";
    private static final int TIMEOUT_MS = 12000;
    /** 接口返回的正文上限，避免异常响应把内存撑爆。 */
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private LxMediaPlatforms() {
    }

    /** 按平台取封面地址（只处理 tx / kg；其它平台返回空串）。 */
    static String coverUrl(String platform, String songId) {
        return coverUrlAtSize(platform, songId, 0);
    }

    /** 按指定分辨率取封面地址；无法调整尺寸的平台返回原始地址。 */
    static String coverUrlAtSize(String platform, String songId, int size) {
        if ("tx".equals(platform)) {
            return coverUrlTx(songId, size > 0 ? size : 500);
        }
        if ("kg".equals(platform)) {
            return coverUrlKg(songId, size > 0 ? size : 400);
        }
        if ("kw".equals(platform)) {
            return coverUrlKw(songId);
        }
        Log.w(TAG, "封面：未实现的平台 " + platform);
        return "";
    }

    /** 按平台取歌词（原文与译文按时间戳合并后返回）。 */
    static String lyricText(String platform, String songId) {
        return lyricText(platform, songId, false);
    }

    static String lyricText(String platform, String songId, boolean wordLyrics) {
        if ("tx".equals(platform)) {
            return lyricTextTx(songId, wordLyrics);
        }
        if ("kg".equals(platform)) {
            return lyricTextKg(songId, wordLyrics);
        }
        if ("kw".equals(platform)) {
            return lyricTextKw(songId);
        }
        Log.w(TAG, "歌词：未实现的平台 " + platform);
        return "";
    }

    /** 封面（QQ音乐）：先取专辑 mid，再拼 gtimg 封面地址。 */
    private static String coverUrlTx(String songmid) {
        return coverUrlTx(songmid, 500);
    }

    private static String coverUrlTx(String songmid, int size) {
        String url = "https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg?songmid="
                + encode(songmid) + "&format=json&platform=yqq&needNewCode=0";
        JSONObject root = readJson(url, "https://y.qq.com/");
        JSONArray data = root == null ? null : root.optJSONArray("data");
        if (data == null || data.length() == 0) {
            Log.w(TAG, "QQ 歌曲详情为空，songmid=" + songmid);
            return "";
        }
        JSONObject song = data.optJSONObject(0);
        JSONObject album = song == null ? null : song.optJSONObject("album");
        String albumMid = album == null ? "" : album.optString("mid", "").trim();
        if (albumMid.length() == 0) {
            Log.w(TAG, "QQ 歌曲详情里没有专辑 mid，songmid=" + songmid);
            return "";
        }
        return "https://y.gtimg.cn/music/photo_new/T002R" + size + "x" + size + "M000"
                + albumMid + ".jpg";
    }

    /** 歌词（QQ音乐）：fcg_query_lyric_new，返回体可能被 JSONP 包裹。 */
    private static String lyricTextTx(String songmid) {
        return lyricTextTx(songmid, false);
    }

    private static String lyricTextTx(String songmid, boolean wordLyrics) {
        String url = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid="
                + encode(songmid) + "&format=json&nobase64=1&g_tk=5381"
                + (wordLyrics ? "&qrc=1" : "");
        JSONObject root = jsonFromBody(read(url, "https://y.qq.com/portal/player.html"));
        if (root == null) {
            Log.w(TAG, "QQ 歌词返回无法解析，songmid=" + songmid);
            return "";
        }
        String qrc = wordLyrics ? unescapeHtml(root.optString("qrc", "")) : "";
        String word = LxMediaFetcher.convertWordLyric(qrc);
        if (word.length() > 0) {
            String translation = unescapeHtml(root.optString("trans", ""));
            return LxMediaFetcher.merge(word, translation);
        }
        String lyric = unescapeHtml(root.optString("lyric", ""));
        String translation = unescapeHtml(root.optString("trans", ""));
        if (lyric.length() == 0) {
            return "";
        }
        return LxMediaFetcher.merge(lyric, translation);
    }

    // 酷狗默认封面关键字：命中任何一个都说明接口给的是占位黑胶图，宁可用我们自己的渐变图
    private static final String[] KG_PLACEHOLDER_HINTS = {
            "default", "stdmusic", "black", "no_img", "nopic"
    };

    // 封面（酷狗）：优先官方 webapi（play/getdata 的 album_img），失败再退回移动端接口；
    // 拿到的地址还要过一遍 validKgCover —— 酷狗经常返回同一张黑胶默认图。
    private static String coverUrlKg(String hash) {
        return coverUrlKg(hash, 400);
    }

    private static String coverUrlKg(String hash, int size) {
        String url = coverUrlKgWebApi(hash, size);
        if (url.length() == 0) {
            url = coverUrlKgMobile(hash);
        }
        Log.d(TAG, "酷狗封面 URL: " + url);
        return url;
    }

    // 首选接口：wwwapi.kugou.com，必须带 kg_mid Cookie，否则返回的 data 为空。
    private static String coverUrlKgWebApi(String hash, int size) {
        String url = "https://wwwapi.kugou.com/yy/index.php?r=play/getdata&hash=" + encode(hash);
        JSONObject root = readJson(url, "https://www.kugou.com/", "kg_mid=2333");
        JSONObject data = root == null ? null : root.optJSONObject("data");
        if (data == null) {
            Log.w(TAG, "酷狗 play/getdata 没有 data 字段，hash=" + hash);
            return "";
        }
        String img = data.optString("album_img", "").trim();
        if (img.length() == 0) {
            img = data.optString("img", "").trim();
        }
        // album_img 里带 {size} 占位符，换成请求的分辨率
        img = img.replace("{size}", String.valueOf(size));
        return validKgCover(img, hash, "play/getdata");
    }

    // 备用接口：移动端 getSongInfo（老接口，常常只给默认黑胶图）。
    private static String coverUrlKgMobile(String hash) {
        String url = "https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=" + encode(hash);
        JSONObject root = readJson(url, "https://m.kugou.com/");
        if (root == null) {
            Log.w(TAG, "酷狗 getSongInfo 返回无法解析，hash=" + hash);
            return "";
        }
        String img = root.optString("img", "").trim();
        if (img.length() == 0) {
            // 部分返回把封面放在 album_img / cover 字段里
            img = root.optString("album_img", root.optString("cover", "")).trim();
        }
        return validKgCover(img, hash, "getSongInfo");
    }

    // 校验酷狗封面地址：空值、非 http、命中默认图关键字的全部丢弃（返回空串）。
    // 返回空串而不是 null：调用方 coverUrl() 的约定就是「空串 = 没有封面」，上层据此回退渐变图。
    private static String validKgCover(String img, String hash, String source) {
        if (img == null || img.length() == 0) {
            Log.d(TAG, "酷狗封面为空（" + source + "），hash=" + hash);
            return "";
        }
        String lower = img.toLowerCase(java.util.Locale.ROOT);
        if (!lower.startsWith("http")) {
            Log.d(TAG, "酷狗封面不是 http 地址（" + source + "）：" + img);
            return "";
        }
        for (int i = 0; i < KG_PLACEHOLDER_HINTS.length; i++) {
            if (lower.contains(KG_PLACEHOLDER_HINTS[i])) {
                Log.d(TAG, "酷狗封面命中默认图「" + KG_PLACEHOLDER_HINTS[i] + "」（" + source + "）：" + img);
                return "";
            }
        }
        return img;
    }

    private static String stripSongSuffix(String value) {
        if (value == null) return "";
        return value.replaceAll("[（(].*$", "").trim();
    }

    /** 按歌名/歌手搜索酷狗 KRC 逐字歌词，作为其它平台缺失 yrc/qrc 时的兜底。 */
    static String wordLyricKgByKeyword(String title, String artist) {
        String keyword = (title == null ? "" : title.trim());
        if (artist != null && artist.trim().length() > 0) {
            keyword += " " + artist.trim();
        }
        if (keyword.length() == 0) return "";
        try {
            String search = "https://krcs.kugou.com/search?ver=1&man=yes&client=mobi"
                    + "&keyword=" + encode(keyword) + "&duration=&hash=";
            JSONObject root = readJson(search, "https://m.kugou.com/");
            JSONArray candidates = root == null ? null : root.optJSONArray("candidates");
            if (candidates == null) return "";
            JSONObject best = null;
            int bestScore = -1;
            String baseTitle = stripSongSuffix(title).toLowerCase(java.util.Locale.ROOT);
            String wantedArtist = artist == null ? "" : artist.trim().toLowerCase(java.util.Locale.ROOT);
            for (int i = 0; i < candidates.length() && i < 10; i++) {
                JSONObject item = candidates.optJSONObject(i);
                if (item == null) continue;
                String song = stripSongSuffix(item.optString("song", ""))
                        .toLowerCase(java.util.Locale.ROOT);
                String singer = item.optString("singer", "")
                        .toLowerCase(java.util.Locale.ROOT);
                int score = 0;
                if (song.equals(baseTitle)) score += 5;
                else if (song.contains(baseTitle) || baseTitle.contains(song)) score += 2;
                if (wantedArtist.length() > 0 && singer.contains(wantedArtist)) score += 3;
                int extra = item.optString("song", "").trim().length()
                        - (title == null ? 0 : title.trim().length());
                if (extra > 0) score -= Math.min(2, extra / 2);
                if (score > bestScore) {
                    bestScore = score;
                    best = item;
                }
            }
            if (best == null) return "";
            String id = best.optString("id", "").trim();
            String accessKey = best.optString("accesskey", "").trim();
            if (id.length() == 0 || accessKey.length() == 0) return "";
            String download = "https://lyrics.kugou.com/download?ver=1&client=pc&id="
                    + id + "&accesskey=" + accessKey + "&fmt=krc&charset=utf8";
            JSONObject info = readJson(download, "https://m.kugou.com/");
            String content = info == null ? "" : info.optString("content", "").trim();
            String krc = decodeKrc(content);
            String lrc = LxMediaFetcher.convertWordLyric(krc);
            return lrc.indexOf('<') >= 0 ? lrc : "";
        } catch (Exception ignored) {
        }
        return "";
    }

    /** 酷狗 KRC：base64 -> 去掉 krc1 头 -> 固定 key XOR -> zlib。 */
    private static String decodeKrc(String content) {
        if (content == null || content.length() == 0) return "";
        try {
            byte[] raw = android.util.Base64.decode(content.trim(), android.util.Base64.DEFAULT);
            if (raw.length <= 4) return "";
            byte[] key = new byte[] {
                    0x40, 0x47, 0x61, 0x77, 0x5e, 0x32, 0x74, 0x47,
                    0x51, 0x36, 0x31, 0x2d, (byte) 0xce, (byte) 0xd2, 0x6e, 0x69
            };
            byte[] data = new byte[raw.length - 4];
            for (int i = 0; i < data.length; i++) {
                data[i] = (byte) (raw[i + 4] ^ key[i % key.length]);
            }
            java.util.zip.Inflater inflater = new java.util.zip.Inflater();
            inflater.setInput(data);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            while (!inflater.finished()) {
                int count = inflater.inflate(buffer);
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break;
                } else {
                    out.write(buffer, 0, count);
                }
            }
            inflater.end();
            return new String(out.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    /** 歌词（酷狗）：先搜候选，再按 id + accesskey 下载 lrc（内容为 base64）。 */
    private static String lyricTextKg(String hash) {
        return lyricTextKg(hash, false);
    }

    private static String lyricTextKg(String hash, boolean wordLyrics) {
        String search = "https://krcs.kugou.com/search?ver=1&man=yes&client=mobi"
                + "&keyword=&duration=&hash=" + encode(hash);
        JSONObject root = readJson(search, "https://m.kugou.com/");
        JSONArray candidates = root == null ? null : root.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) {
            Log.w(TAG, "酷狗歌词没有候选，hash=" + hash);
            return "";
        }
        JSONObject first = candidates.optJSONObject(0);
        if (first == null) {
            return "";
        }
        String id = first.optString("id", "").trim();
        String accessKey = first.optString("accesskey", "").trim();
        if (id.length() == 0 || accessKey.length() == 0) {
            Log.w(TAG, "酷狗歌词候选缺少 id/accesskey，hash=" + hash);
            return "";
        }
        String download = "https://lyrics.kugou.com/download?ver=1&client=pc&id=" + id
                + "&accesskey=" + accessKey + "&fmt=" + (wordLyrics ? "krc" : "lrc")
                + "&charset=utf8";
        JSONObject info = readJson(download, "https://m.kugou.com/");
        String content = info == null ? "" : info.optString("content", "").trim();
        if (content.length() == 0) {
            Log.w(TAG, "酷狗歌词下载结果为空，hash=" + hash);
            return "";
        }
        try {
            if (wordLyrics) {
                String krc = decodeKrc(content);
                String converted = LxMediaFetcher.convertWordLyric(krc);
                if (converted.length() > 0 && converted.indexOf('<') >= 0) return converted;
            }
            byte[] data = android.util.Base64.decode(content, android.util.Base64.DEFAULT);
            return LxMediaFetcher.decodeText(data);
        } catch (Exception e) {
            Log.e(TAG, "酷狗歌词 base64 解码失败", e);
            return "";
        }
    }

    /** 解析可能被 JSONP 包裹的返回体（QQ 接口会包一层 MusicJsonCallback(...)）。 */
    private static JSONObject jsonFromBody(String body) {
        if (body == null) {
            return null;
        }
        int start = body.indexOf('{');
        int end = body.lastIndexOf('}');
        if (start < 0 || end <= start) {
            Log.w(TAG, "返回体里找不到 JSON，前 80 字符：" + head(body));
            return null;
        }
        try {
            return new JSONObject(body.substring(start, end + 1));
        } catch (Exception e) {
            Log.e(TAG, "返回体 JSON 解析失败，前 80 字符：" + head(body), e);
            return null;
        }
    }

    /** 接口返回里常见的 HTML 实体反转义（歌词换行会被编码成 &amp;#10;）。 */
    private static String unescapeHtml(String text) {
        if (text == null || text.length() == 0) {
            return "";
        }
        String value = text;
        value = value.replace("&#10;", "\n");
        value = value.replace("&#13;", "");
        value = value.replace("&quot;", "\"");
        value = value.replace("&#39;", "'");
        value = value.replace("&apos;", "'");
        value = value.replace("&lt;", "<");
        value = value.replace("&gt;", ">");
        value = value.replace("&amp;", "&");
        return value;
    }

    /** URL 参数编码；编码失败时原样返回（这些 id 一般只有字母数字）。 */
    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception e) {
            return value == null ? "" : value;
        }
    }

    /** 日志里只打印头部，避免把整篇歌词 / HTML 刷进 logcat。 */
    private static String head(String text) {
        if (text == null) {
            return "";
        }
        String value = text.replace('\n', ' ').trim();
        return value.length() <= 80 ? value : value.substring(0, 80);
    }

    private static JSONObject readJson(String url, String referer) {
        return readJson(url, referer, null);
    }

    // 带 Cookie 的版本：酷狗 wwwapi 必须带 kg_mid，否则返回的 data 为空。
    private static JSONObject readJson(String url, String referer, String cookie) {
        String body = read(url, referer, cookie);
        if (body == null || body.length() == 0) {
            Log.w(TAG, "返回为空：" + url);
            return null;
        }
        Log.d(TAG, "JSON 长度=" + body.length() + " url=" + url);
        try {
            return new JSONObject(body);
        } catch (Exception e) {
            Log.e(TAG, "JSON 解析失败：" + url + " 前 80 字符：" + head(body), e);
            return null;
        }
    }

    private static String read(String url, String referer) {
        return read(url, referer, null);
    }

    // 带 Cookie 的版本：见 readJson 的三参重载。
    private static String read(String url, String referer, String cookie) {
        HttpURLConnection connection = null;
        InputStream stream = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", UA);
            // 两家的接口都校验来源：QQ 要 y.qq.com，酷狗要 m.kugou.com
            connection.setRequestProperty("Referer", referer);
            if (cookie != null && cookie.length() > 0) {
                connection.setRequestProperty("Cookie", cookie);
            }
            connection.setRequestProperty("Accept", "application/json, text/plain, */*");
            connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            int status = connection.getResponseCode();
            Log.d(TAG, "HTTP " + status + " " + url);
            if (status < 200 || status >= 300) {
                return null;
            }
            stream = connection.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int total = 0;
            while (true) {
                int count = stream.read(chunk);
                if (count <= 0) {
                    break;
                }
                total += count;
                if (total > MAX_BYTES) {
                    return null;
                }
                buffer.write(chunk, 0, count);
            }
            byte[] data = buffer.toByteArray();
            if (data.length >= 2 && (data[0] & 0xFF) == 0x1F && (data[1] & 0xFF) == 0x8B) {
                data = gunzip(data);
                if (data == null) {
                    return null;
                }
            }
            Log.d(TAG, "正文长度=" + data.length + " url=" + url);
            return LxMediaFetcher.decodeText(data);
        } catch (Exception e) {
            Log.e(TAG, "请求失败：" + url, e);
            return null;
        } catch (OutOfMemoryError e) {
            Log.e(TAG, "返回内容过大：" + url, e);
            return null;
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (Exception ignored) {
                }
            }
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static byte[] gunzip(byte[] data) {
        InputStream stream = null;
        try {
            stream = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(data));
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int total = 0;
            while (true) {
                int count = stream.read(chunk);
                if (count <= 0) {
                    break;
                }
                total += count;
                if (total > MAX_BYTES) {
                    return null;
                }
                buffer.write(chunk, 0, count);
            }
            return buffer.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (Exception ignored) {
                }
            }
        }
    }
    // 封面（酷我）：先试 mobi 信息接口的 pic / albumpic，再试 www 的 musicInfo。
    private static String coverUrlKw(String rid) {
        if (rid == null || rid.length() == 0) {
            Log.w(TAG, "酷我封面缺少 rid");
            return "";
        }
        String img = "";
        String url = "https://mobi.kuwo.cn/mobi.s?f=web&source=jiakong&type=info&rid="
                + encode(rid) + "&vipver=1";
        JSONObject root = readJson(url, "https://www.kuwo.cn/");
        JSONObject data = root == null ? null : root.optJSONObject("data");
        if (data != null) {
            img = data.optString("pic", "").trim();
            if (img.length() == 0) {
                img = data.optString("albumpic", "").trim();
            }
            if (img.length() == 0) {
                img = data.optString("albumPic", "").trim();
            }
        } else if (root != null) {
            img = root.optString("pic", "").trim();
        }
        img = validCover(img, "酷我mobi", rid);
        if (img.length() == 0) {
            img = coverUrlKwWeb(rid);
        }
        Log.d(TAG, "酷我封面 URL: " + img);
        return img;
    }
    // 酷我 www 接口：部分歌 mobi 没有图，这里常能拿到。
    private static String coverUrlKwWeb(String rid) {
        String url = "https://www.kuwo.cn/api/www/music/musicInfo?mid="
                + encode(rid) + "&httpsStatus=1";
        JSONObject root = readJson(url, "https://www.kuwo.cn/");
        JSONObject data = root == null ? null : root.optJSONObject("data");
        String img = data == null ? "" : data.optString("albumpic", "").trim();
        if (img.length() == 0 && data != null) {
            img = data.optString("albumPic", "").trim();
        }
        return validCover(img, "酷我www", rid);
    }
    // 歌词（酷我）：type=lyric 返回 JSON（data.lyric）或直接是 LRC / base64。
    private static String lyricTextKw(String rid) {
        String url = "https://mobi.kuwo.cn/mobi.s?f=web&source=jiakong&type=lyric&rid="
                + encode(rid);
        String body = read(url, "https://www.kuwo.cn/");
        if (body == null || body.length() == 0) {
            Log.w(TAG, "酷我歌词返回为空，rid=" + rid);
            return "";
        }
        String lyric = "";
        String translation = "";
        if (body.trim().startsWith("{")) {
            JSONObject root = jsonFromBody(body);
            JSONObject data = root == null ? null : root.optJSONObject("data");
            if (data != null) {
                lyric = data.optString("lyric", "");
                translation = data.optString("trans", "");
            }
            if (lyric.length() == 0 && root != null) {
                lyric = root.optString("lyric", "");
            }
        }
        if (lyric.length() == 0) {
            lyric = body;
            if (lyric.indexOf('[') < 0) {
                String decoded = decodeBase64Text(lyric);
                if (decoded.length() > 0) {
                    lyric = decoded;
                }
            }
        }
        lyric = lyric == null ? "" : lyric.trim();
        if (lyric.length() == 0) {
            Log.w(TAG, "酷我歌词内容为空，rid=" + rid);
            return "";
        }
        Log.d(TAG, "酷我歌词长度=" + lyric.length() + " rid=" + rid);
        return LxMediaFetcher.merge(lyric, translation == null ? "" : translation.trim());
    }
    // 按 base64 解码文本；失败返回空串。
    private static String decodeBase64Text(String text) {
        try {
            byte[] data = android.util.Base64.decode(text, android.util.Base64.DEFAULT);
            if (data == null || data.length == 0) {
                return "";
            }
            return LxMediaFetcher.decodeText(data);
        } catch (Exception e) {
            return "";
        }
    }
    // 通用封面校验：空值、非 http、命中占位图关键字的全部丢弃（返回空串）。
    private static final String[] COVER_PLACEHOLDER_HINTS = {
            "default", "no_img", "nopic", "noalbum", "stdmusic", "black"
    };
    private static String validCover(String img, String source, String id) {
        if (img == null || img.length() == 0) {
            Log.d(TAG, "封面为空（" + source + "），id=" + id);
            return "";
        }
        String lower = img.toLowerCase(java.util.Locale.ROOT);
        if (!lower.startsWith("http")) {
            Log.d(TAG, "封面不是 http 地址（" + source + "）：" + img);
            return "";
        }
        for (int i = 0; i < COVER_PLACEHOLDER_HINTS.length; i++) {
            if (lower.contains(COVER_PLACEHOLDER_HINTS[i])) {
                Log.d(TAG, "封面命中默认图「" + COVER_PLACEHOLDER_HINTS[i] + "」（" + source + "）：" + img);
                return "";
            }
        }
        return img;
    }
}
