package wza.Cover.flow;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 直接向音乐平台接口取封面与歌词（LX 客户端本体就是这么做的）。
 */
public final class LxMediaFetcher {

    private static final int TIMEOUT_MS = 12000;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Charset GBK = Charset.forName("GBK");

    private static final String BING_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final Pattern BING_MURL = Pattern.compile("murl&quot;:&quot;(.*?)&quot;");
    private static final int BING_TIMEOUT_MS = 6000;
    private static final int BING_MIN_URL_LENGTH = 12;

    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(4);
    private static final Set<String> PENDING = new HashSet<String>();
    private static final Set<String> JAY_SOURCE_FETCHED = new HashSet<String>();
    private static final String TAG = "LxMedia";

    private LxMediaFetcher() {
    }

    public static void fetch(Context context, String source, JSONObject info, String cacheKey) {
        if (cacheKey == null || cacheKey.length() == 0 || info == null) {
            Log.w(TAG, "跳过：缺少缓存键或搜索结果");
            return;
        }
        OnlineMedia.init(context);
        String id = songId(info);
        if (id.length() == 0) {
            Log.w(TAG, "跳过：搜索结果里没有歌曲 id，key=" + cacheKey);
            return;
        }
        String platform = platform(source);
        if (platform.length() == 0) {
            Log.w(TAG, "跳过：搜索结果里没有平台代号，id=" + id);
            return;
        }
        if (!"wy".equals(platform) && !"tx".equals(platform) && !"kg".equals(platform)
                && !"kw".equals(platform)) {
            Log.w(TAG, "跳过：平台 " + platform + " 暂无直连接口，id=" + id);
            return;
        }
        String title = firstNonEmpty(info, "name", "title");
        String artist = firstNonEmpty(info, "singer", "artist", "author");
        String album = firstNonEmpty(info, "albumName", "album");
        Log.d(TAG, "开始取媒体：platform=" + platform + " id=" + id + " 歌名=" + title
                + " 歌手=" + artist + " 专辑=" + album + " key=" + cacheKey);
        synchronized (PENDING) {
            if (!PENDING.add(cacheKey)) {
                return;
            }
        }
        EXECUTOR.execute(new FetchDispatchTask(context, platform, id, cacheKey,
                title, artist, album));
    }

    /** 按指定分辨率取一张封面位图；平台不支持时返回 null。 */
    static android.graphics.Bitmap downloadCoverBitmap(Context context,
            String platform, String songId, int size) {
        android.graphics.Bitmap bitmap = downloadCoverBitmapExact(context, platform, songId, size);
        if (bitmap == null && !"wy".equals(platform)) {
            // 部分平台不接受大尺寸参数：退回默认尺寸，再由 LocalCoverStore 缩放到目标分辨率。
            String fallback = LxMediaPlatforms.coverUrl(platform, songId);
            if (fallback != null && fallback.length() > 0) {
                bitmap = OnlineMedia.download(fallback);
            }
        }
        return bitmap;
    }

    /** 只请求指定分辨率，不做默认尺寸回退；自适应下载用它逐档尝试。 */
    static android.graphics.Bitmap downloadCoverBitmapExact(Context context,
            String platform, String songId, int size) {
        if (context == null || songId == null || songId.length() == 0) {
            return null;
        }
        OnlineMedia.init(context);
        String cover;
        if ("wy".equals(platform)) {
            cover = coverUrl(songId);
        } else {
            cover = LxMediaPlatforms.coverUrlAtSize(platform, songId, size);
        }
        if (cover == null || cover.length() == 0) {
            return null;
        }
        return OnlineMedia.download(cover);
    }

    public static String platform(String source) {
        if (source == null) return "";
        String value = source.trim().toLowerCase(Locale.US);
        if ("netease".equals(value) || "wy".equals(value) || "163".equals(value)) return "wy";
        if ("qq".equals(value) || "tx".equals(value)) return "tx";
        if ("kugou".equals(value) || "kg".equals(value)) return "kg";
        if ("kuwo".equals(value) || "kw".equals(value)) return "kw";
        if ("migu".equals(value) || "mg".equals(value)) return "mg";
        return value;
    }

    public static String songId(JSONObject info) {
        if (info == null) return "";
        return firstNonEmpty(info, "songmid", "mid", "hash", "id", "rid", "copyrightId");
    }

    private static String firstNonEmpty(JSONObject info, String... names) {
        for (int i = 0; i < names.length; i++) {
            String value = info.optString(names[i], "").trim();
            if (value.length() > 0) return value;
        }
        return "";
    }

    /** 对外暴露的异步必应封面搜索方法，供“全必应模式”直接调用。 */
    public static void fetchBingCoverAsync(final String title, final String artist, final String album, final String cacheKey) {
        if (cacheKey == null || cacheKey.length() == 0) return;
        EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                if (!OnlineMedia.hasCover(cacheKey)) {
                    String cover = fetchBingCover(title, artist, album);
                    if (isUsableCover(cover)) {
                        OnlineMedia.requestPicture(cacheKey, cover);
                    }
                }
            }
        });
    }

    /**
     * 供 {@link CoverArtLoader} 的本地必应封面调用：返回必应图片 URL（不下载图片）。
     * 必应模式下本地歌曲用「歌名+歌手」搜索；周杰伦可传 albumOnly=true 用专辑名搜索。
     */
    static String searchBingCoverUrl(String title, String artist, String album, boolean albumOnly) {
        String cover = fetchBingCover(title, artist, album, albumOnly);
        return isUsableCover(cover) ? cover : "";
    }

    // 后台任务
    private static final class FetchDispatchTask implements Runnable {
        private final Context appContext;
        private final String platform;
        private final String songId;
        private final String cacheKey;
        private final String title;
        private final String artist;
        private final String album;

        FetchDispatchTask(Context context, String platform, String songId, String cacheKey,
                          String title, String artist, String album) {
            this.appContext = context == null ? null : context.getApplicationContext();
            this.platform = platform;
            this.songId = songId;
            this.cacheKey = cacheKey;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.album = album == null ? "" : album;
        }

        @Override
        public void run() {
            try {
                new FetchTask(appContext, platform, songId, cacheKey, title, artist, album).run();
            } finally {
                synchronized (PENDING) {
                    PENDING.remove(cacheKey);
                }
            }
        }
    }

    private static final class FetchTask implements Runnable {
        private final Context appContext;
        private final String platform;
        private final String songId;
        private final String cacheKey;
        private final String title;
        private final String artist;
        private final String album;

        FetchTask(Context context, String platform, String songId, String cacheKey, String title, String artist, String album) {
            this.appContext = context == null ? null : context.getApplicationContext();
            this.platform = platform;
            this.songId = songId;
            this.cacheKey = cacheKey;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.album = album == null ? "" : album;
        }

        @Override
        public void run() {
            boolean wordLyrics = appContext != null
                    && PlayerPreferences.isOnlineWordLyricsEnabled(appContext);
            int mode = appContext == null
                    ? PlayerPreferences.COVER_FETCH_MODE_DEFAULT
                    : PlayerPreferences.getCoverFetchMode(appContext);
            boolean isJay = isJayArtist(artist);
            // 全部音源模式：周杰伦即使已有旧封面缓存，也重新走音源（酷狗原版）取图。
            boolean forceJaySource = mode == PlayerPreferences.COVER_FETCH_MODE_ALL_SOURCE
                    && isJay && JAY_SOURCE_FETCHED.add(cacheKey);
            boolean needCover = forceJaySource || !OnlineMedia.hasCover(cacheKey);
            boolean needLyric = !OnlineMedia.hasLyric(cacheKey);
            if (!needLyric) {
                String old = OnlineMedia.getLyricTextByKey(cacheKey);
                if (wordLyrics) {
                    if (old != null && old.indexOf('<') < 0) needLyric = true;
                } else if (old != null && old.indexOf('<') >= 0) {
                    // 关闭逐字歌词后重新拉取普通 LRC，替换缓存里的逐字版本。
                    needLyric = true;
                }
            }
            if (!needCover && !needLyric) {
                Log.d(TAG, "封面与歌词都已在缓存：" + cacheKey);
                return;
            }
            String cover = "";
            String lyric = "";

            if (needCover) {
                boolean platformTried = false;
                if (mode == PlayerPreferences.COVER_FETCH_MODE_BING) {
                    // 全部必应模式：周杰伦用专辑名，其余用歌名+歌手
                    Log.d(TAG, "强制必应封面搜索: " + title + " " + artist
                            + " 专辑优先=" + isJay);
                    cover = fetchBingCover(title, artist, album, isJay);
                } else if (mode == PlayerPreferences.COVER_FETCH_MODE_ALL_SOURCE && isJay) {
                    // 全部音源模式：周杰伦直接走酷狗搜索封面
                    cover = fetchKugouCover(title, artist);
                    Log.d(TAG, "周杰伦酷狗封面=" + cover);
                    if (!isUsableCover(cover)) {
                        cover = fetchBingCover(title, artist, album, true);
                        if (!isUsableCover(cover)) {
                            cover = fetchBingCover(title, artist, album, false);
                        }
                    }
                } else if (mode == PlayerPreferences.COVER_FETCH_MODE_DEFAULT && isJay) {
                    // 默认模式：周杰伦用专辑名必应
                    cover = fetchBingCover(title, artist, album, true);
                    if (!isUsableCover(cover)) {
                        cover = fetchBingCover(title, artist, album, false);
                    }
                } else {
                    // 普通歌曲：默认模式与全部音源模式都走平台接口
                    cover = platformCoverUrl();
                    platformTried = true;
                }
                // 上面的专用来源都没拿到时，统一回退平台直连
                if (!isUsableCover(cover) && !platformTried) {
                    cover = platformCoverUrl();
                }
            }
            
            if (needLyric) {
                try {
                    lyric = "wy".equals(platform)
                            ? lyricText(songId, wordLyrics)
                            : LxMediaPlatforms.lyricText(platform, songId, wordLyrics);
                    if (wordLyrics && (lyric == null || lyric.indexOf('<') < 0)) {
                        // 网易云 yrc / QQ qrc 缺失时，用酷狗 KRC 按歌名+歌手兜底。
                        String krc = LxMediaPlatforms.wordLyricKgByKeyword(title, artist);
                        if (krc != null && krc.length() > 0) {
                            lyric = krc;
                        }
                    }
                    if (lyric != null && lyric.length() > 0 && !Lyrics.isValidLyric(lyric)) {
                        Log.w(TAG, "平台歌词无效（KRC/乱码），尝试降级：platform=" + platform);
                        lyric = "";
                    }
                    Log.d(TAG, "歌词长度=" + (lyric == null ? 0 : lyric.length()) + " platform=" + platform);
                } catch (Exception e) {
                    Log.e(TAG, "取歌词异常 platform=" + platform + " id=" + songId, e);
                }
            }
            
            boolean coverMissing = needCover && !isUsableCover(cover);
            boolean lyricMissing = needLyric && (lyric == null || lyric.length() == 0);

            // 平台直连取不到时，去网易云按歌名搜索。
            // 默认 / 全部音源模式的周杰伦封面已按专用顺序处理，不再用网易云封面。
            boolean exclusiveJay = isJay && mode != PlayerPreferences.COVER_FETCH_MODE_BING;
            boolean allowCoverFallback = !exclusiveJay;
            if (((coverMissing && allowCoverFallback) || lyricMissing) && !"wy".equals(platform)) {
                Log.d(TAG, platform.toUpperCase(Locale.US) + "直连失败，准备降级搜索: " + title + " " + artist);
                if (markFallbackSearched(cacheKey)) {
                    String fallbackId = searchNeteaseId(title, artist);
                    if (fallbackId.length() > 0) {
                        Log.d(TAG, "降级搜索结果：网易云 id=" + fallbackId);
                        if (coverMissing && allowCoverFallback) cover = coverUrl(fallbackId);
                        if (lyricMissing) lyric = lyricText(fallbackId, wordLyrics);
                        coverMissing = needCover && !isUsableCover(cover);
                    } else {
                        Log.w(TAG, "降级搜索没有结果：" + title + " " + artist);
                    }
                }
            }

            // 最后兜底：普通歌曲用歌名+歌手搜索；周杰伦专用模式不再重复。
            if (needCover && coverMissing && !exclusiveJay) {
                try {
                    Log.d(TAG, "平台与降级均无有效封面，改用必应图片搜索：" + title + " " + artist);
                    cover = fetchBingCover(title, artist, album, false);
                } catch (Exception e) {
                    Log.e(TAG, "必应兜底封面异常：" + title, e);
                }
            }

            if (isUsableCover(cover)) {
                OnlineMedia.requestPicture(cacheKey, cover);
            }
            if (lyric != null && lyric.length() > 0) {
                if (Lyrics.isValidLyric(lyric)) {
                    OnlineMedia.putLyricText(cacheKey, lyric);
                } else {
                    Log.w(TAG, "丢弃无效歌词：" + cacheKey);
                }
            }
        }

        /** 平台直连封面（网易云走自带接口，其余平台走 LxMediaPlatforms）。 */
        private String platformCoverUrl() {
            try {
                String url = "wy".equals(platform)
                        ? coverUrl(songId) : LxMediaPlatforms.coverUrl(platform, songId);
                Log.d(TAG, "平台直连封面地址=" + url + " platform=" + platform + " id=" + songId);
                return url;
            } catch (Exception e) {
                Log.e(TAG, "取封面异常 platform=" + platform + " id=" + songId, e);
                return "";
            }
        }
    }

    /**
     * 全部音源模式：用歌名+歌手搜索酷狗，逐条排除 Live / DJ / 翻唱后取原版封面。
     * Image 里的 {size} 替换成 400。
     */
    private static String fetchKugouCover(String title, String artist) {
        String name = title == null ? "" : title.trim();
        String singer = artist == null ? "" : artist.trim();
        String keyword = name;
        if (singer.length() > 0) {
            keyword = name.length() > 0 ? name + " " + singer : singer;
        }
        if (keyword.length() == 0) {
            return "";
        }
        HttpURLConnection connection = null;
        InputStream stream = null;
        try {
            String url = "https://songsearch.kugou.com/song_search_v2?keyword="
                    + URLEncoder.encode(keyword, "UTF-8") + "&page=1&pagesize=20";
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            connection.setRequestProperty("Referer", "https://www.kugou.com/");
            connection.setRequestProperty("Accept-Encoding", "identity");
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                Log.w(TAG, "酷狗封面搜索 HTTP " + status + "：" + keyword);
                return "";
            }
            stream = connection.getInputStream();
            String text = readText(stream);
            JSONObject root = new JSONObject(text);
            JSONObject data = root.optJSONObject("data");
            JSONArray lists = data == null ? null : data.optJSONArray("lists");
            if (lists == null || lists.length() == 0) {
                return "";
            }
            JSONObject first = null;
            String targetTitle = normalizeCoverText(name);
            String targetSinger = normalizeCoverText(singer);
            for (int i = 0; i < lists.length(); i++) {
                JSONObject item = lists.optJSONObject(i);
                if (item == null) continue;
                String songName = item.optString("SongName", "");
                String albumName = item.optString("AlbumName", "");
                if (LxSong.isSuspiciousVersion(songName, albumName)) continue;
                if (!targetTitle.equals(normalizeCoverText(songName))) continue;
                String itemSinger = normalizeCoverText(item.optString("SingerName", ""));
                if (targetSinger.length() > 0 && itemSinger.length() > 0
                        && !itemSinger.contains(targetSinger)
                        && !targetSinger.contains(itemSinger)) {
                    continue;
                }
                first = item;
                break;
            }
            String image = first == null ? "" : first.optString("Image", "").trim();
            if (image.length() == 0 && isJayArtist(singer)) {
                image = fetchKugouAlbumCover(name, singer);
            }
            if (image.length() == 0) {
                return "";
            }
            image = image.replace("{size}", "400");
            Log.d(TAG, "酷狗封面 URL: " + image);
            return isUsableCover(image) ? image : "";
        } catch (Exception e) {
            Log.w(TAG, "酷狗封面搜索失败：" + keyword, e);
            return "";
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

    /** 酷狗歌曲没有原版时，用专辑搜索兜底取周杰伦的专辑封面。 */
    private static String fetchKugouAlbumCover(String title, String artist) {
        String keyword = title == null ? "" : title.trim();
        if (keyword.length() == 0) return "";
        if (artist != null && artist.trim().length() > 0) {
            keyword = keyword + " " + artist.trim();
        }
        HttpURLConnection connection = null;
        InputStream stream = null;
        try {
            String url = "https://songsearch.kugou.com/album_search?keyword="
                    + URLEncoder.encode(keyword, "UTF-8") + "&page=1&pagesize=20";
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            connection.setRequestProperty("Referer", "https://www.kugou.com/");
            connection.setRequestProperty("Accept-Encoding", "identity");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return "";
            stream = connection.getInputStream();
            JSONObject data = new JSONObject(readText(stream)).optJSONObject("data");
            JSONArray lists = data == null ? null : data.optJSONArray("lists");
            if (lists == null) return "";
            String targetArtist = normalizeCoverText(artist);
            for (int i = 0; i < lists.length(); i++) {
                JSONObject item = lists.optJSONObject(i);
                if (item == null) continue;
                if (LxSong.isSuspiciousVersion(item.optString("albumname", ""), "")) continue;
                String singer = normalizeCoverText(item.optString("singer", ""));
                if (targetArtist.length() > 0 && singer.length() > 0
                        && !singer.contains(targetArtist) && !targetArtist.contains(singer)) {
                    continue;
                }
                String image = item.optString("img", "").trim();
                image = image.replace("{size}", "400").replace("{siz}", "400");
                if (isUsableCover(image)) return image;
            }
        } catch (Exception e) {
            Log.w(TAG, "酷狗专辑封面搜索失败：" + keyword, e);
        } finally {
            if (stream != null) try { stream.close(); } catch (Exception ignored) {}
            if (connection != null) connection.disconnect();
        }
        return "";
    }

    // ================== 必应图片抓取 ==================

    private static boolean isJayArtist(String artist) {
        if (artist == null) return false;
        String lower = artist.toLowerCase(Locale.US);
        return artist.contains("周杰伦") || artist.contains("周杰倫")
                || lower.contains("jay chou") || lower.contains("jaychou");
    }

    private static String normalizeCoverText(String value) {
        String text = value == null ? "" : value;
        StringBuilder builder = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                builder.append(Character.toLowerCase(c));
            }
        }
        return builder.toString();
    }

    private static boolean isUsableCover(String cover) {
        if (cover == null) return false;
        String value = cover.trim();
        if (value.length() < BING_MIN_URL_LENGTH) return false;
        if (!value.startsWith("http")) return false;
        String lower = value.toLowerCase(Locale.US);
        String[] blocked = { "default", "no_img", "noimage", "nopic", "placeholder",
                "black.jpg", "blank", "empty" };
        for (int i = 0; i < blocked.length; i++) {
            if (lower.indexOf(blocked[i]) >= 0) return false;
        }
        return true;
    }

    /**
     * 必应封面搜索。
     *
     * @param albumOnly 为 {@code true} 时只用「专辑名」作关键词（周杰伦用专辑名更准，
     *                  避免搜歌名出 MV 截图）；为 {@code false} 时用「歌名+歌手(+专辑)」。
     */
    private static String fetchBingCover(String title, String artist, String album, boolean albumOnly) {
        String keyword;
        if (albumOnly) {
            keyword = album == null ? "" : album.trim();
            if (keyword.contains("未知") || keyword.contains("<unknown>")) {
                keyword = "";
            }
        } else {
            keyword = title == null ? "" : title.trim();
            if (artist != null && artist.trim().length() > 0) {
                keyword = keyword.length() == 0 ? artist.trim() : keyword + " " + artist.trim();
            }
            // 拼接专辑名，提高搜到原版专辑封面的概率，避免搜到单曲封面或MV截图
            if (album != null && album.trim().length() > 0 && !album.contains("未知") && !album.contains("<unknown>")) {
                keyword += " " + album.trim();
            }
        }
        if (keyword.length() == 0) return "";

        HttpURLConnection connection = null;
        InputStream stream = null;
        try {
            String url = "https://cn.bing.com/images/search?q=" + URLEncoder.encode(keyword, "UTF-8");
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(BING_TIMEOUT_MS);
            connection.setReadTimeout(BING_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", BING_UA);
            connection.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
            
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                Log.w(TAG, "必应图片搜索 HTTP " + status + "： " + keyword);
                return "";
            }
            stream = connection.getInputStream();
            String html = readText(stream);
            String cover = firstBingImage(html);
            Log.d(TAG, "必应封面：keyword=" + keyword + " url=" + cover);
            return cover;
        } catch (Throwable error) {
            Log.w(TAG, "必应封面搜索失败： " + keyword, error);
            return "";
        } finally {
            closeQuietly(stream);
            if (connection != null) connection.disconnect();
        }
    }

    /** 兼容旧签名：默认用「歌名+歌手」搜索（非专辑优先）。 */
    private static String fetchBingCover(String title, String artist, String album) {
        return fetchBingCover(title, artist, album, false);
    }

    private static String firstBingImage(String html) {
        if (html == null || html.length() == 0) return "";
        Matcher matcher = BING_MURL.matcher(html);
        while (matcher.find()) {
            String candidate = decodeHtml(matcher.group(1));
            if (candidate == null) continue;
            candidate = candidate.trim();
            if (candidate.length() < BING_MIN_URL_LENGTH) continue;
            if (!candidate.startsWith("http")) continue;
            if (candidate.indexOf("bing.net/th") >= 0 || candidate.indexOf("th?id=") >= 0) continue;
            String lower = candidate.toLowerCase(Locale.US);
            if (lower.indexOf("logo") >= 0 || lower.indexOf("placeholder") >= 0) continue;
            return candidate;
        }
        return "";
    }

    private static String decodeHtml(String value) {
        if (value == null) return "";
        return value.replace("\\u0026", "&").replace("\\/", "/")
                .replace("&amp;", "&").replace("&#38;", "&").replace("&quot;", "\"");
    }

    // ================== 平台接口 & 工具方法 ==================

    private static String coverUrl(String songId) {
        String url = "https://music.163.com/api/song/detail/?id=" + songId + "&ids=%5B" + songId + "%5D";
        JSONObject root = readJson(url);
        if (root == null) return "";
        JSONArray songs = root.optJSONArray("songs");
        if (songs == null || songs.length() == 0) return "";
        JSONObject song = songs.optJSONObject(0);
        if (song == null) return "";
        JSONObject album = song.optJSONObject("album");
        String pic = album == null ? "" : album.optString("picUrl", "");
        return pic == null ? "" : pic.trim();
    }

    private static String lyricText(String songId) {
        return lyricText(songId, false);
    }

    private static String lyricText(String songId, boolean wordLyrics) {
        String url = "https://music.163.com/api/song/lyric?os=pc&id=" + songId
                + "&lv=-1&kv=-1&tv=-1" + (wordLyrics ? "&yv=-1&ytv=-1" : "");
        JSONObject root = readJson(url);
        if (root == null) return "";
        String translation = objectText(root.optJSONObject("tlyric"), "lyric");
        if (wordLyrics) {
            String yrc = objectText(root.optJSONObject("yrc"), "lyric");
            String converted = convertWordLyric(yrc, true);
            if (converted.length() > 0 && converted.indexOf('<') >= 0) {
                return merge(converted, translation);
            }
        }
        String lyric = objectText(root.optJSONObject("lrc"), "lyric");
        if (lyric.length() == 0) return "";
        return merge(lyric, translation);
    }

    /** 把 yrc/qrc 的 [开始,时长](偏移,时长,..)文字 转成标准逐字 LRC。 */
    static String convertWordLyric(String raw) {
        return convertWordLyric(raw, false);
    }

    /**
     * @param absoluteOffsets true 表示逐字偏移是绝对毫秒（网易云 yrc）；
     *                        false 表示相对行首（酷狗 KRC / QQ QRC）。
     */
    static String convertWordLyric(String raw, boolean absoluteOffsets) {
        if (raw == null) return "";
        String text = raw.trim();
        if (text.startsWith("<") && text.contains("CDATA[")) {
            int start = text.indexOf("CDATA[") + 6;
            int end = text.indexOf("]]>", start);
            if (end > start) text = text.substring(start, end);
        }
        StringBuilder out = new StringBuilder(text.length() + 32);
        String[] lines = text.replace("\r", "\n").split("\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.length() == 0) continue;
            if (!line.startsWith("[")) continue;
            int headerEnd = line.indexOf(']');
            if (headerEnd <= 1) continue;
            String[] header = line.substring(1, headerEnd).split(",");
            long lineStart;
            long lineDuration = 0L;
            try {
                lineStart = Long.parseLong(header[0].trim());
                if (header.length > 1) {
                    lineDuration = Long.parseLong(header[1].trim());
                }
            } catch (Exception e) {
                continue;
            }
            String body = line.substring(headerEnd + 1);
            StringBuilder converted = new StringBuilder();
            converted.append('[').append(formatTime(lineStart)).append(']');
            int cursor = 0;
            boolean hasWord = false;
            while (cursor < body.length()) {
                int openParen = body.indexOf('(', cursor);
                int openAngle = body.indexOf('<', cursor);
                int open;
                char closer;
                if (openParen < 0 && openAngle < 0) {
                    converted.append(body.substring(cursor));
                    break;
                } else if (openParen < 0) {
                    open = openAngle;
                    closer = '>';
                } else if (openAngle < 0 || openParen < openAngle) {
                    open = openParen;
                    closer = ')';
                } else {
                    open = openAngle;
                    closer = '>';
                }
                converted.append(body.substring(cursor, open));
                int close = body.indexOf(closer, open + 1);
                if (close < 0) {
                    converted.append(body.substring(open));
                    break;
                }
                String token = body.substring(open + 1, close);
                String[] parts = token.split(",");
                long offset = 0L;
                try {
                    offset = Long.parseLong(parts[0].trim());
                } catch (Exception ignored) {
                }
                long wordTime = absoluteOffsets ? offset : lineStart + offset;
                converted.append('<').append(formatTime(wordTime)).append('>');
                hasWord = true;
                cursor = close + 1;
            }
            if (!hasWord && converted.length() <= 2) continue;
            // 行尾标记：告诉 Lyrics 这一句真正的结束时间，间奏不会继续擦拭最后一句。
            if (lineDuration > 0L) {
                converted.append('[').append(formatTime(lineStart + lineDuration))
                        .append(']');
            }
            out.append(converted).append('\n');
        }
        return out.toString().trim();
    }

    private static String formatTime(long ms) {
        if (ms < 0) ms = 0;
        long minutes = ms / 60000L;
        long seconds = (ms % 60000L) / 1000L;
        long centis = (ms % 1000L) / 10L;
        return String.format(Locale.US, "%02d:%02d.%02d", minutes, seconds, centis);
    }

    private static String objectText(JSONObject object, String name) {
        if (object == null) return "";
        String text = object.optString(name, "");
        return text == null ? "" : text.trim();
    }

    static String merge(String lyric, String translation) {
        if (translation == null || translation.length() == 0) return lyric;
        Map<String, String> byStamp = new HashMap<String, String>();
        String[] transLines = translation.split("\n");
        for (int i = 0; i < transLines.length; i++) {
            String line = transLines[i].trim();
            if (line.length() == 0) continue;
            String stamp = leadingStamps(line);
            if (stamp.length() > 0) byStamp.put(stamp, line);
        }
        if (byStamp.isEmpty()) return lyric;
        StringBuilder builder = new StringBuilder(lyric.length() + translation.length());
        String[] lines = lyric.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.length() == 0) continue;
            builder.append(line).append('\n');
            String extra = byStamp.get(leadingStamps(line));
            if (extra != null) builder.append(extra).append('\n');
        }
        return builder.toString();
    }

    private static String leadingStamps(String line) {
        int index = 0;
        while (index < line.length() && line.charAt(index) == '[') {
            int close = line.indexOf(']', index);
            if (close < 0) break;
            index = close + 1;
        }
        return index == 0 ? "" : line.substring(0, index);
    }

    private static JSONObject readJson(String url) {
        String body = read(url);
        if (body == null || body.length() == 0) {
            Log.w(TAG, "返回为空：" + url);
            return null;
        }
        try {
            return new JSONObject(body);
        } catch (Exception e) {
            Log.e(TAG, "JSON 解析失败：" + url, e);
            return null;
        }
    }

    private static String read(String url) {
        HttpURLConnection connection = null;
        InputStream stream = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", UA);
            connection.setRequestProperty("Referer", "https://music.163.com/");
            connection.setRequestProperty("Cookie", "appver=2.0.2; os=pc; osver=8.10.90");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) return null;
            stream = connection.getInputStream();
            String text = readText(stream);
            
            if (text != null && text.length() > 2 && (text.charAt(0) == 0x1F) && (text.charAt(1) == 0x8B)) {
                return "";
            }
            return text;
        } catch (Exception e) {
            Log.e(TAG, "请求失败：" + url, e);
            return null;
        } finally {
            closeQuietly(stream);
            if (connection != null) connection.disconnect();
        }
    }

    private static String readText(InputStream stream) {
        if (stream == null) return "";
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int total = 0;
            while (true) {
                int count = stream.read(chunk);
                if (count <= 0) break;
                total += count;
                if (total > MAX_BYTES) return "";
                buffer.write(chunk, 0, count);
            }
            return decodeText(buffer.toByteArray());
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 平台正文/歌词的统一解码：先按 UTF-8 解；替换符（U+FFFD）占比明显偏高时
     * 再用 GBK 解一遍，取乱码更少的结果。QQ / 酷狗等接口偶尔直接返回 GBK。
     *
     * <p>KRC 是加密/二进制歌词格式，不能当文本显示；检测到 krc 文件头直接返回空串。</p>
     */
    static String decodeText(byte[] data) {
        if (data == null || data.length == 0) {
            return "";
        }
        if (isKrcBytes(data)) {
            return "";
        }
        String utf8 = new String(data, UTF8);
        int badUtf8 = countReplacement(utf8);
        if (badUtf8 == 0) {
            return stripBom(utf8);
        }
        // 少量坏字节（例如正文里夹了一个非法字节）仍优先保留 UTF-8，避免误切 GBK
        int threshold = Math.max(2, utf8.length() / 50);
        if (badUtf8 < threshold) {
            return stripBom(utf8);
        }
        String gbk = new String(data, GBK);
        int badGbk = countReplacement(gbk);
        if (badGbk < badUtf8) {
            return stripBom(gbk);
        }
        // 两种编码都大量乱码：宁可当空文本，也不要显示一堆 �
        return "";
    }

    /** KRC 文件头是二进制 {@code krc1}；部分接口会把它 base64 后再返回。 */
    static boolean isKrcBytes(byte[] data) {
        if (data == null) return false;
        int offset = 0;
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF
                && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            offset = 3;
        }
        return data.length >= offset + 4
                && (data[offset] == 'k' || data[offset] == 'K')
                && (data[offset + 1] == 'r' || data[offset + 1] == 'R')
                && (data[offset + 2] == 'c' || data[offset + 2] == 'C')
                && data[offset + 3] == '1';
    }

    private static int countReplacement(String text) {
        if (text == null) return 0;
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\uFFFD') count++;
        }
        return count;
    }

    private static String stripBom(String text) {
        if (text != null && text.length() > 0 && text.charAt(0) == '\uFEFF') {
            return text.substring(1);
        }
        return text == null ? "" : text;
    }

    private static void closeQuietly(InputStream stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static final Set<String> FALLBACK_SEARCHED = new HashSet<String>();
    private static boolean markFallbackSearched(String cacheKey) {
        if (cacheKey == null || cacheKey.length() == 0) return false;
        synchronized (FALLBACK_SEARCHED) {
            return FALLBACK_SEARCHED.add(cacheKey);
        }
    }

    private static String searchNeteaseId(String title, String artist) {
        if (title == null || title.length() == 0) return "";
        String keyword = artist == null || artist.length() == 0 ? title : title + " " + artist;
        String url = "https://music.163.com/api/search/get/web?s=" + encode(keyword) + "&type=1&limit=1&offset=0";
        JSONObject root = readJson(url);
        if (root == null) return "";
        JSONObject result = root.optJSONObject("result");
        JSONArray songs = result == null ? null : result.optJSONArray("songs");
        if (songs == null || songs.length() == 0) return "";
        JSONObject first = songs.optJSONObject(0);
        if (first == null) return "";
        return first.optString("id", "").trim();
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Exception e) {
            return value == null ? "" : value;
        }
    }
}