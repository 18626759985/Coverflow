package wza.Cover.flow;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 在线曲目的封面与歌词缓存。
 *
 * <p>在线歌曲没有本地文件，没法像本地曲目那样从标签里读内嵌封面与歌词；
 * 这两样只能由 LX 音源脚本提供（{@code pic} / {@code lyric} 两个动作）。
 * 搜索结果被加入播放列表时，搜索界面会把它们取回来存进这里，之后
 * {@link CoverArtLoader} 与 {@link LyricsReader} 就能像读本地文件一样取用。</p>
 *
 * <p>键是「歌名 | 艺术家」（小写、去首尾空格），因此把在线歌下载到本地、
 * 重新扫描曲库之后，同一首歌仍然能命中这里的封面与歌词。</p>
 */
public final class OnlineMedia {

    /** 封面或歌词到达后的回调：让界面重绘封面、重新读取歌词。 */
    public interface Listener {
        void onOnlineMediaReady(String key);
    }

    private static final int TIMEOUT_MS = 12000;
    private static final int MAX_IMAGE_BYTES = 4 * 1024 * 1024;
    private static final int MAX_LYRIC_CHARS = 200 * 1024;
    /** 同时保留的在线封面张数：在线歌单可能几十首，缓存足够避免来回滑动重下。 */
    private static final int MAX_COVERS = 40;
    /** logcat 标签：排查「在线歌没有封面」时过滤 OnlineMedia 即可。 */
    private static final String TAG = "OnlineMedia";

    private static final Map<String, Bitmap> COVERS = new CoverCache();
    private static final Map<String, String> LYRICS = new LinkedHashMap<String, String>();
    private static final Set<String> PENDING_COVERS = new HashSet<String>();
    private static final Set<String> LOCAL_LOADING = new HashSet<String>();
    private static final Set<String> LOCAL_MISSING = new HashSet<String>();
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(4);
    private static final ExecutorService LOCAL_EXECUTOR = Executors.newFixedThreadPool(2);
    private static final android.os.Handler MAIN =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private static Listener listener;
    /** 本地封面目录需要 Context；由封面加载器 / 媒体抓取器初始化。 */
    private static Context appContext;

    /** 封面缓存：LRU，最多保留 MAX_COVERS 张（命名类：本项目不使用匿名类）。 */
    private static final class CoverCache extends LinkedHashMap<String, Bitmap> {
        /** LinkedHashMap 可序列化，静态内部类需要显式声明序列化版本号。 */
        private static final long serialVersionUID = 1L;
        CoverCache() {
            super(16, 0.75f, true);
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
            return size() > MAX_COVERS;
        }
    }

    private OnlineMedia() {
    }

    /** 设置应用 Context，供本地已下载封面查盘使用。 */
    public static void init(Context context) {
        if (context != null) {
            appContext = context.getApplicationContext();
        }
    }

    /** 设置回调；界面销毁时传 null，避免持有已销毁的 Activity。 */
    public static void setListener(Listener value) {
        listener = value;
    }

    /** 曲目的缓存键；标题与艺术家都为空时返回空串（该曲目无法缓存）。 */
    public static String key(Track track) {
        return track == null ? "" : key(track.title, track.artist);
    }

    /** 由标题与艺术家算缓存键：小写、去首尾空格，避免大小写差异导致命中不到。 */
    public static String key(String title, String artist) {
        String name = title == null ? "" : title.trim().toLowerCase(Locale.US);
        String author = artist == null ? "" : artist.trim().toLowerCase(Locale.US);
        if (name.length() == 0 && author.length() == 0) {
            return "";
        }
        return name + "|" + author;
    }

    /** 已取回的封面位图；没有则返回 null。磁盘封面异步加载，不阻塞取图线程。 */
    public static Bitmap getCover(Track track) {
        String cacheKey = key(track);
        if (cacheKey.length() == 0) {
            return null;
        }
        synchronized (COVERS) {
            Bitmap cached = COVERS.get(cacheKey);
            if (cached != null) {
                return cached;
            }
        }
        requestLocalCover(cacheKey);
        return null;
    }

    /** 后台读取本地封面缓存；同一 key 只排一次。 */
    private static void requestLocalCover(final String cacheKey) {
        synchronized (LOCAL_MISSING) {
            if (LOCAL_MISSING.contains(cacheKey)) {
                return;
            }
        }
        synchronized (LOCAL_LOADING) {
            if (!LOCAL_LOADING.add(cacheKey)) {
                return;
            }
        }
        LOCAL_EXECUTOR.execute(new LocalCoverLoadTask(cacheKey));
    }

    /** LocalCoverStore 写入新封面后清除“无磁盘封面”标记。 */
    static void onLocalCoverSaved(String cacheKey) {
        if (cacheKey == null) {
            return;
        }
        synchronized (LOCAL_MISSING) {
            LOCAL_MISSING.remove(cacheKey);
        }
    }

    private static final class LocalCoverLoadTask implements Runnable {
        private final String cacheKey;

        LocalCoverLoadTask(String cacheKey) {
            this.cacheKey = cacheKey;
        }

        @Override
        public void run() {
            Bitmap bitmap = LocalCoverStore.load(appContext, cacheKey, 720);
            synchronized (LOCAL_LOADING) {
                LOCAL_LOADING.remove(cacheKey);
            }
            if (bitmap == null) {
                synchronized (LOCAL_MISSING) {
                    LOCAL_MISSING.add(cacheKey);
                }
                return;
            }
            synchronized (COVERS) {
                COVERS.put(cacheKey, bitmap);
            }
            synchronized (LOCAL_MISSING) {
                LOCAL_MISSING.remove(cacheKey);
            }
            notifyReady(cacheKey);
        }
    }

    /** 是否已经有该键的封面（下载中或已完成）。 */
    public static boolean hasCover(String cacheKey) {
        if (cacheKey == null || cacheKey.length() == 0) {
            return false;
        }
        if (LocalCoverStore.has(appContext, cacheKey)) {
            return true;
        }
        synchronized (COVERS) {
            if (COVERS.get(cacheKey) != null) {
                return true;
            }
        }
        synchronized (PENDING_COVERS) {
            return PENDING_COVERS.contains(cacheKey);
        }
    }

    /** 已取回的歌词原文（LRC 或纯文本）；没有则返回 null。 */
    public static String getLyricText(Track track) {
        String cacheKey = key(track);
        if (cacheKey.length() == 0) {
            return null;
        }
        synchronized (LYRICS) {
            return LYRICS.get(cacheKey);
        }
    }

    /** 按缓存键读取歌词，供逐字歌词开关判断是否需要重新抓取。 */
    public static String getLyricTextByKey(String cacheKey) {
        if (cacheKey == null || cacheKey.length() == 0) return null;
        synchronized (LYRICS) {
            return LYRICS.get(cacheKey);
        }
    }

    /** 清掉指定缓存键的歌词，供逐字歌词开关切换后强制重抓。 */
    public static void removeLyric(String cacheKey) {
        if (cacheKey == null || cacheKey.length() == 0) return;
        synchronized (LYRICS) {
            LYRICS.remove(cacheKey);
        }
    }

    /** 是否已经有该键的歌词。 */
    public static boolean hasLyric(String cacheKey) {
        if (cacheKey == null || cacheKey.length() == 0) {
            return false;
        }
        synchronized (LYRICS) {
            String text = LYRICS.get(cacheKey);
            return text != null && text.length() > 0;
        }
    }

    /** 存歌词原文；空文本直接忽略（音源没给歌词时不要覆盖已有内容）。 */
    public static void putLyricText(String cacheKey, String text) {
        if (cacheKey == null || cacheKey.length() == 0 || text == null) {
            return;
        }
        String value = text.trim();
        if (value.length() == 0) {
            return;
        }
        // KRC / 乱码文本不进入缓存，否则播放时会被当成正常歌词显示
        if (!Lyrics.isValidLyric(value)) {
            Log.w("OnlineMedia", "丢弃无效歌词：" + cacheKey);
            return;
        }
        if (value.length() > MAX_LYRIC_CHARS) {
            value = value.substring(0, MAX_LYRIC_CHARS);
        }
        boolean changed;
        synchronized (LYRICS) {
            String old = LYRICS.get(cacheKey);
            // 开启在线逐字歌词时，普通 LRC 不能覆盖已有的逐字版本。
            if (appContext != null
                    && PlayerPreferences.isOnlineWordLyricsEnabled(appContext)
                    && old != null && old.indexOf('<') >= 0
                    && value.indexOf('<') < 0) {
                return;
            }
            changed = !value.equals(old);
            LYRICS.put(cacheKey, value);
        }
        if (changed) {
            notifyReady(cacheKey);
        }
    }

    /**
     * 后台下载音源给出的封面地址并存进缓存。
     *
     * <p>同一张封面只下载一次：已缓存或正在下载时直接返回。</p>
     */
    public static void requestPicture(final String cacheKey, final String url) {
        if (cacheKey == null || cacheKey.length() == 0
                || url == null || url.length() == 0) {
            return;
        }
        if (LocalCoverStore.has(appContext, cacheKey)) {
            return;
        }
        synchronized (COVERS) {
            if (COVERS.get(cacheKey) != null) {
                return;
            }
        }
        synchronized (PENDING_COVERS) {
            if (!PENDING_COVERS.add(cacheKey)) {
                return;
            }
        }
        final String target = url.trim();
        EXECUTOR.execute(new PictureTask(cacheKey, target));
    }

    /** 清空缓存（切换音源、清空播放列表时调用）。 */
    public static void clear() {
        clearCovers();
        synchronized (LYRICS) {
            LYRICS.clear();
        }
    }

    /** 只清封面缓存，封面来源模式变化后强制重新取图。 */
    public static void clearCovers() {
        synchronized (COVERS) {
            COVERS.clear();
        }
        synchronized (PENDING_COVERS) {
            PENDING_COVERS.clear();
        }
        LocalCoverStore.clear(appContext);
    }

    private static void notifyReady(final String cacheKey) {
        if (listener == null) {
            return;
        }
        // 回调可能在下载线程上发生：交给主线程处理，界面直接操作控件
        MAIN.post(new NotifyTask(cacheKey));
    }

    /** 后台下载一张封面并写入缓存（命名类：本项目不使用匿名表达式）。 */
    private static final class PictureTask implements Runnable {
        private final String cacheKey;
        private final String url;

        PictureTask(String cacheKey, String url) {
            this.cacheKey = cacheKey;
            this.url = url;
        }

        @Override
        public void run() {
            Bitmap bitmap = download(url);
            synchronized (PENDING_COVERS) {
                PENDING_COVERS.remove(cacheKey);
            }
            if (bitmap == null) {
                return;
            }
            synchronized (COVERS) {
                COVERS.put(cacheKey, bitmap);
            }
            // 自动写入本地封面缓存：下次启动直接命中磁盘，不再重新下载。
            LocalCoverStore.save(appContext, cacheKey, bitmap, 720);
            synchronized (LOCAL_MISSING) {
                LOCAL_MISSING.remove(cacheKey);
            }
            notifyReady(cacheKey);
        }
    }

    /** 把「封面/歌词就绪」的通知切回主线程。 */
    private static final class NotifyTask implements Runnable {
        private final String cacheKey;

        NotifyTask(String cacheKey) {
            this.cacheKey = cacheKey;
        }

        @Override
        public void run() {
            Listener current = listener;
            if (current != null) {
                current.onOnlineMediaReady(cacheKey);
            }
        }
    }
    /** 下载并解码封面；任何失败都返回 null（调用方会继续用占位封面）。 */
    static Bitmap download(String url) {
        if (url != null && url.startsWith("data:")) {
            return decodeDataUri(url);
        }
        HttpURLConnection connection = null;
        InputStream stream = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                            + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
            // 部分 CDN 会校验来源，带上 Referer 更稳
            connection.setRequestProperty("Referer", "https://music.163.com/");
            int status = connection.getResponseCode();
            Log.d(TAG, "封面下载 HTTP " + status + " " + url);
            if (status < 200 || status >= 300) {
                return null;
            }
            stream = connection.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int total = 0;
            while (true) {
                int read = stream.read(chunk);
                if (read <= 0) {
                    break;
                }
                total += read;
                if (total > MAX_IMAGE_BYTES) {
                    return null;
                }
                buffer.write(chunk, 0, read);
            }
            byte[] data = buffer.toByteArray();
            if (data.length == 0) {
                Log.w(TAG, "封面内容为空：" + url);
                return null;
            }
            Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (bitmap == null) {
                Log.e(TAG, "封面解码失败，字节数=" + data.length + " url=" + url);
            } else {
                Log.d(TAG, "封面解码成功 " + bitmap.getWidth() + "x" + bitmap.getHeight()
                        + " url=" + url);
            }
            return bitmap;
        } catch (Exception e) {
            Log.e(TAG, "封面下载失败：" + url, e);
            return null;
        } catch (OutOfMemoryError e) {
            Log.e(TAG, "封面过大：" + url, e);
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

    /** 解码 data:image/...;base64,... 形式的内联封面（插件可以直接返回这种地址）。 */
    private static Bitmap decodeDataUri(String uri) {
        int comma = uri.indexOf(',');
        if (comma < 0) {
            return null;
        }
        String meta = uri.substring(5, comma);
        if (meta.indexOf("base64") < 0) {
            return null;
        }
        try {
            byte[] data = android.util.Base64.decode(uri.substring(comma + 1),
                    android.util.Base64.DEFAULT);
            if (data.length == 0 || data.length > MAX_IMAGE_BYTES) {
                return null;
            }
            return BitmapFactory.decodeByteArray(data, 0, data.length);
        } catch (Exception e) {
            return null;
        }
    }
}
