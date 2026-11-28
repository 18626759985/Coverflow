package wza.Cover.flow;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.LruCache;
import android.util.Size;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 封面加载器：优先读取专辑封面 / 内嵌封面，失败时按 HTML 示例的配色生成渐变占位封面，
 * 同时生成卡片下方的倒影（对应 CSS 的 -webkit-box-reflect）。
 */
public class CoverArtLoader {

    public interface OnCoverLoadedListener {
        void onCoverLoaded(Track track);
    }

    private static final int MIN_COVER_SIZE = 448;
    private static final int MAX_COVER_SIZE = 640;
    private static final float REFLECTION_RATIO = 0.65f;
    private static final float REFLECTION_ALPHA = 0.45f;
    private static final int MIN_CACHE_BYTES = 32 * 1024 * 1024;
    private static final int PLACEHOLDER_CACHE_BYTES = 24 * 1024 * 1024;
    private static final Typeface PLACEHOLDER_TITLE_TYPEFACE = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
    private static final Typeface PLACEHOLDER_ARTIST_TYPEFACE = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL);
    private static final int MAX_DECODE_ATTEMPTS = 3;
    private static final int MAX_CACHE_BYTES = 160 * 1024 * 1024;

    private static int cacheBytes() {
        long target = Runtime.getRuntime().maxMemory() / 5L;
        if (target < MIN_CACHE_BYTES) return MIN_CACHE_BYTES;
        if (target > MAX_CACHE_BYTES) return MAX_CACHE_BYTES;
        return (int) target;
    }

    private static final Uri ALBUM_ART_URI = Uri.parse("content://media/external/audio/albumart");

    private static final int[][] PALETTE = new int[][]{
            {0xFF2B2B2B, 0xFF1A1A1A}, {0xFFFF9A9E, 0xFFFECFEF}, {0xFFE74C3C, 0xFFC0392B},
            {0xFF30CFD0, 0xFF330867}, {0xFFFF4D94, 0xFFFF4D94}, {0xFFF6D365, 0xFFFDA085},
            {0xFF667EEA, 0xFF764BA2}, {0xFF43E97B, 0xFF38F9D7}
    };

    private static final class BitmapCache extends LruCache<String, Bitmap> {
        BitmapCache(int maxSizeBytes) { super(maxSizeBytes); }
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value == null ? 0 : value.getByteCount();
        }
    }

    private final Context context;
    private final BitmapCache cache = new BitmapCache(cacheBytes());
    private final BitmapCache placeholderCache = new BitmapCache(PLACEHOLDER_CACHE_BYTES);
    
    private static final int LOCAL_POOL_SIZE = 3; // 稍微增加本地线程数
    private static final int ONLINE_POOL_SIZE = 4;
    private static final int REFLECTION_POOL_SIZE = 3;
    private static final int LOCAL_QUEUE_LIMIT = 50; // 放宽队列限制
    /** 倒影烘焙队列上限：滑动时最多排队这么多张，停稳后可见卡片会重新请求。 */
    private static final int REFLECTION_QUEUE_LIMIT = 40;
    
    public static final int PRIORITY_VISIBLE = 0;
    public static final int PRIORITY_PREFETCH = 1;
    public static final int PRIORITY_IDLE = 2;

    private final java.util.concurrent.PriorityBlockingQueue<Runnable> localQueue = new java.util.concurrent.PriorityBlockingQueue<Runnable>();
    private final java.util.concurrent.PriorityBlockingQueue<Runnable> reflectionQueue = new java.util.concurrent.PriorityBlockingQueue<Runnable>();
    private final java.util.concurrent.atomic.AtomicLong taskSequence = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong reflectionSequence = new java.util.concurrent.atomic.AtomicLong();

    private final java.util.concurrent.ThreadPoolExecutor localExecutor = new java.util.concurrent.ThreadPoolExecutor(
            LOCAL_POOL_SIZE, LOCAL_POOL_SIZE, 30L, java.util.concurrent.TimeUnit.SECONDS, localQueue);

    private final java.util.concurrent.ThreadPoolExecutor onlineExecutor = new java.util.concurrent.ThreadPoolExecutor(
            ONLINE_POOL_SIZE, ONLINE_POOL_SIZE, 30L, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<Runnable>());

    /**
     * 倒影专用执行器：倒影只从已缓存的封面烘焙位图，和在线封面下载完全分离，
     * 避免快速滑动后倒影排在一堆网络封面任务后面。
     */
    private final java.util.concurrent.ThreadPoolExecutor reflectionExecutor = new java.util.concurrent.ThreadPoolExecutor(
            REFLECTION_POOL_SIZE, REFLECTION_POOL_SIZE, 30L, java.util.concurrent.TimeUnit.SECONDS,
            reflectionQueue);

    /**
     * 必应兜底专用执行器（单线程）：必应模式的网络搜索/下载与本地解码（localExecutor）
     * 完全分离，绝不占用本地封面解码线程；本地内嵌封面都没有时才走这里。
     */
    private final java.util.concurrent.ExecutorService bingExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private static final long COVER_RETRY_DELAY_MS = 1500L;
    private static final int MAX_PENDING = 40; // 快速滑动时防止瞬间压入成百上千个任务
    
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Set<String> pending = new HashSet<String>();
    private final Set<String> bingPending = new HashSet<String>();
    private final Map<String, Long> failedAt = new HashMap<String, Long>();
    private final Map<String, Integer> decodeAttempts = new HashMap<String, Integer>();
    private final Set<String> permanentlyFailed = Collections.newSetFromMap(new HashMap<String, Boolean>());
    
    private final int coverSize;
    private float reflectionRatio = REFLECTION_RATIO;
    private float reflectionAlpha = REFLECTION_ALPHA;
    private int reflectionDownscale = 1;
    private OnCoverLoadedListener listener;

    public CoverArtLoader(Context context) {
        this.context = context.getApplicationContext();
        OnlineMedia.init(this.context);
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        int longestEdge = Math.max(metrics.widthPixels, metrics.heightPixels);
        int size = Math.round(longestEdge * 0.30f);
        if (size < MIN_COVER_SIZE) size = MIN_COVER_SIZE;
        if (size > MAX_COVER_SIZE) size = MAX_COVER_SIZE;
        coverSize = size;
    }

    public void setListener(OnCoverLoadedListener listener) { this.listener = listener; }

    /** 只清掉这一首的缓存，其它歌曲继续使用已有线上封面。 */
    public void clearCover(Track track) {
        if (track == null) {
            return;
        }
        String key = coverKey(track);
        cache.remove(key);
        cache.remove(reflectionKey(track));
        placeholderCache.remove(key);
        synchronized (pending) { pending.remove(key); }
        synchronized (failedAt) { failedAt.remove(key); }
        synchronized (permanentlyFailed) { permanentlyFailed.remove(key); }
        synchronized (decodeAttempts) { decodeAttempts.remove(key); }
    }

    public void setReflectionProfile(float ratio, float alpha, int downscale) {
        float newRatio = Math.max(0.1f, Math.min(2f, ratio));
        float newAlpha = Math.max(0.05f, Math.min(1f, alpha));
        int newDownscale = downscale < 1 ? 1 : downscale;
        if (Math.abs(newRatio - reflectionRatio) < 0.005f && Math.abs(newAlpha - reflectionAlpha) < 0.005f && newDownscale == reflectionDownscale) return;
        reflectionRatio = newRatio;
        reflectionAlpha = newAlpha;
        reflectionDownscale = newDownscale;
    }

    public Bitmap getCover(Track track) {
        if (track == null) return null;
        Bitmap cover = cachedCover(track);
        if (cover != null) return cover;
        return placeholderCover(track);
    }

    private Bitmap cachedCover(Track track) {
        String key = coverKey(track);
        long signature = AlbumCoverStore.signature(context, track);
        if (signature != 0L) {
            String overrideKey = key + "@" + signature;
            Bitmap cachedOverride = cache.get(overrideKey);
            if (cachedOverride != null) return cachedOverride;
            Bitmap custom = AlbumCoverStore.getCover(context, track);
            if (custom != null) {
                Bitmap squared = square(custom, coverSize);
                if (squared != null) cache.put(overrideKey, squared);
                return squared == null ? custom : squared;
            }
        }
        Bitmap cover = cache.get(key);
        if (cover != null) return cover;
        if (!track.online && !track.imported) return null;
        // 只查 OnlineMedia 的内存缓存；本地磁盘封面由后台线程异步加载，避免主线程解码造成滑动卡顿。
        Bitmap online = OnlineMedia.getCover(track);
        if (online == null) return null;
        Bitmap squared = square(online, coverSize);
        if (squared != null) cache.put(key, squared);
        return squared;
    }

    private Bitmap placeholderCover(Track track) { return cachePlaceholder(track); }

    private Bitmap cachePlaceholder(Track track) {
        String key = placeholderKey(track);
        Bitmap placeholder = placeholderCache.get(key);
        if (placeholder != null) return placeholder;
        placeholder = createPlaceholder(track);
        if (placeholder != null) placeholderCache.put(key, placeholder);
        return placeholder;
    }

    public Bitmap getCover(Track track, boolean allowReal) {
        if (track == null) return null;
        if (allowReal) {
            Bitmap cover = cachedCover(track);
            if (cover != null) return cover;
        } else {
            Bitmap cached = cache.get(coverKey(track));
            if (cached != null) return cached;
        }
        return placeholderCover(track);
    }

    public Bitmap getReflection(Track track) {
        if (track == null) return null;
        return cache.get(reflectionKey(track));
    }

    public void requestReflection(Track track) {
        if (track == null) return;
        String key = reflectionKey(track);
        if (cache.get(key) != null) return;
        synchronized (pending) { if (!pending.add(key)) return; }
        if (reflectionQueue.size() >= REFLECTION_QUEUE_LIMIT) {
            synchronized (pending) { pending.remove(key); }
            return;
        }
        reflectionExecutor.execute(new ReflectionLoadTask(track, key));
    }

    public void requestCover(Track track) { requestCover(track, false); }

    public void requestCover(Track track, boolean force) {
        if (track == null) return;
        if (AlbumCoverStore.hasCover(context, track)) {
            cachedCover(track);
            return;
        }
        // 在线/歌单曲目只查内存；磁盘封面由 OnlineMedia 后台加载，加载完成后再刷新。
        if ((track.online || track.imported) && OnlineMedia.getCover(track) == null) {
            return;
        }

        String key = coverKey(track);
        // 内存 LRU 命中：直接返回，不再进线程池
        if (cache.get(key) != null) return;
        
        if (!force) {
            synchronized (permanentlyFailed) { if (permanentlyFailed.contains(key)) return; }
        }
        synchronized (pending) { if (pending.contains(key)) return; }
        
        synchronized (failedAt) {
            Long failed = failedAt.get(key);
            if (!force && failed != null && SystemClock.uptimeMillis() - failed < COVER_RETRY_DELAY_MS) return;
        }
        
        // 快速滑动限流：非强制（可视区域）请求在 pending 积压超过阈值时直接丢弃，
        // 防止瞬间向线程池压入成百上千个任务；强制请求（当前卡片/邻居）始终放行
        synchronized (pending) {
            if (!force && pending.size() > MAX_PENDING) return;
            if (!pending.add(key)) return;
        }
        
        if (force) {
            synchronized (permanentlyFailed) { permanentlyFailed.remove(key); }
            synchronized (decodeAttempts) { decodeAttempts.remove(key); }
        }
        
        int priority = force ? PRIORITY_VISIBLE : PRIORITY_IDLE;
        if (track.online) {
            onlineExecutor.execute(new CoverLoadTask(track, priority));
            return;
        }
        
        // 放宽丢弃策略：如果是可视区域请求，无论队列多长都放行
        if (!force && localQueue.size() >= LOCAL_QUEUE_LIMIT) {
            synchronized (pending) { pending.remove(key); }
            return;
        }
        localExecutor.execute(new CoverLoadTask(track, priority));
    }

    public void shutdown() {
        localExecutor.shutdownNow();
        onlineExecutor.shutdownNow();
        reflectionExecutor.shutdownNow();
        bingExecutor.shutdownNow();
    }

    private String coverKey(Track track) { return "c:t" + track.id; }
    private String placeholderKey(Track track) { return "p:" + track.id; }
    private String reflectionKey(Track track) {
        String sourceKey = cache.get(coverKey(track)) != null ? coverKey(track) : placeholderKey(track);
        return reflectionKeyFor(sourceKey);
    }
    private String reflectionKeyFor(String sourceKey) { return "r" + reflectionTag() + ":" + sourceKey; }
    private String reflectionTag() { return Math.round(reflectionRatio * 100f) + "a" + Math.round(reflectionAlpha * 100f) + "d" + reflectionDownscale; }

    // ================== 核心磁盘缓存 ==================

    private File diskFile(Track track) {
        if (track == null) return null;
        File base = context.getCacheDir();
        if (base == null) return null;
        File dir = new File(base, "covers");
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        return new File(dir, "c" + track.id + "_" + coverSize + ".jpg");
    }

    private Bitmap decodeFromDisk(Track track) {
        File file = diskFile(track);
        if (file == null || !file.isFile() || file.length() <= 0L) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            int sample = 1;
            int longest = Math.max(bounds.outWidth, bounds.outHeight);
            while (longest / (sample * 2) >= coverSize) sample *= 2;
            
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inPreferredConfig = Bitmap.Config.RGB_565; // 降内存
            options.inSampleSize = sample;
            return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        } catch (Exception | OutOfMemoryError e) { return null; }
    }

    private void saveToDisk(Track track, Bitmap cover) {
        if (track == null || cover == null || track.online) return;
        File file = diskFile(track);
        if (file == null) return;
        FileOutputStream stream = null;
        try {
            File temp = new File(file.getAbsolutePath() + ".tmp");
            stream = new FileOutputStream(temp);
            cover.compress(Bitmap.CompressFormat.JPEG, 88, stream);
            stream.flush();
            stream.close();
            stream = null;
            if (!temp.renameTo(file)) temp.delete();
        } catch (Exception e) {
            file.delete();
        } finally {
            if (stream != null) try { stream.close(); } catch (Exception ignored) { }
        }
    }

    // ================== 图片解析优化 ==================

    /** 下载网络图片并转为 Bitmap（用于必应模式下的本地封面）。 */
    private Bitmap downloadBitmap(String urlStr) {
        HttpURLConnection conn = null;
        InputStream is = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (conn.getResponseCode() == 200) {
                is = conn.getInputStream();
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inPreferredConfig = Bitmap.Config.RGB_565; // 降内存
                return BitmapFactory.decodeStream(is, null, options);
            }
        } catch (Exception ignored) {
        } finally {
            if (is != null) try { is.close(); } catch (Exception ignored) {}
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    /**
     * 本地歌曲的真实封面解析。调用顺序（磁盘缓存由 CoverLoadTask 在进本方法前先查）：
     * 专辑封面(API<29) → 系统缩略图 loadThumbnail → 内嵌封面 MediaMetadataRetriever
     * → OnlineMedia 缓存。全程零网络请求，绝不会被必应阻塞。
     * 必应模式在以上本地来源全部取不到时，由 CoverLoadTask 提交到独立的
     * bingExecutor 异步兜底（见 submitBingFallback），不占用本地解码线程。
     */
    private Bitmap decodeRealArt(Track track) {
        try {
            Bitmap custom = AlbumCoverStore.getCover(context, track);
            if (custom != null) {
                return square(custom, coverSize);
            }
            synchronized (permanentlyFailed) {
                if (permanentlyFailed.contains(coverKey(track))) return null;
            }
            if (track.online) {
                Bitmap online = OnlineMedia.getCover(track);
                return online == null ? null : square(online, coverSize);
            }
            Bitmap art = null;
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && track.albumId > 0 && track.hasKnownAlbum()) {
                art = decodeAlbumArt(track.albumId);
            }
            if (art == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                art = decodeThumbnail(track);
            }
            if (art == null) {
                art = decodeEmbedded(track);
            }
            if (art == null) {
                art = OnlineMedia.getCover(track);
            }
            if (art == null) return null;
            return square(art, coverSize);
        } catch (Exception | OutOfMemoryError e) { return null; }
    }

    /**
     * 本地歌曲的必应封面：用「歌名+歌手」做关键词，取到图片 URL 后下载为 Bitmap。
     * 只在必应模式下由 {@link #submitBingFallback} 提交到独立的 bingExecutor 执行，
     * 与本地解码线程（localExecutor）完全隔离，绝不阻塞本地封面秒出。
     */
    private Bitmap bingCoverForLocal(Track track) {
        if (track == null) return null;
        String title = track.title == null ? "" : track.title.trim();
        String artist = track.artist == null ? "" : track.artist.trim();
        if (title.length() == 0 && artist.length() == 0) return null;
        try {
            // 复用 LxMediaFetcher 的必应图片搜索（albumOnly=false = 歌名+歌手）
            String url = LxMediaFetcher.searchBingCoverUrl(title, artist, null, false);
            if (url == null || url.length() == 0) return null;
            Bitmap bitmap = downloadBitmap(url);
            if (bitmap == null) return null;
            return square(bitmap, coverSize);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    private Bitmap decodeAlbumArt(long albumId) {
        InputStream stream = null;
        try {
            Uri uri = ContentUris.withAppendedId(ALBUM_ART_URI, albumId);
            stream = context.getContentResolver().openInputStream(uri);
            if (stream == null) return null;
            
            // 优化：先读边界，再采样解码
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            options.inSampleSize = 2; // 专辑封面通常很大，直接降采样
            return BitmapFactory.decodeStream(stream, null, options);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        } finally {
            if (stream != null) try { stream.close(); } catch (Exception ignored) { }
        }
    }

    private Bitmap decodeThumbnail(Track track) {
        try {
            ContentResolver resolver = context.getContentResolver();
            Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, track.id);
            return resolver.loadThumbnail(uri, new Size(coverSize, coverSize), null);
        } catch (Exception | OutOfMemoryError e) { return null; }
    }

    @SuppressWarnings("resource")
    private Bitmap decodeEmbedded(Track track) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, track.uri);
            byte[] picture = retriever.getEmbeddedPicture();
            if (picture == null) return null;
            
            // 核心优化：绝对不能直接 decodeByteArray！
            // 先算边界，再按需采样，强制使用 RGB_565。
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(picture, 0, picture.length, options);
            
            int sample = 1;
            int longest = Math.max(options.outWidth, options.outHeight);
            while (longest / (sample * 2) >= coverSize) sample *= 2;
            
            options.inJustDecodeBounds = false;
            options.inSampleSize = sample;
            options.inPreferredConfig = Bitmap.Config.RGB_565; // 减少一半内存
            
            return BitmapFactory.decodeByteArray(picture, 0, picture.length, options);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        } finally {
            try { retriever.release(); } catch (Throwable ignored) {}
        }
    }

    private static Bitmap square(Bitmap source, int size) {
        if (source == null) return null;
        int width = source.getWidth();
        int height = source.getHeight();
        if (width <= 0 || height <= 0) return null;
        if (width == size && height == size) return source;
        float scale = Math.max((float) size / (float) width, (float) size / (float) height);
        int scaledWidth = Math.max(size, Math.round(width * scale));
        int scaledHeight = Math.max(size, Math.round(height * scale));
        Bitmap scaled = Bitmap.createScaledBitmap(source, scaledWidth, scaledHeight, true);
        Bitmap square = Bitmap.createBitmap(scaled, (scaledWidth - size) / 2, (scaledHeight - size) / 2, size, size);
        if (scaled != source && square != scaled) scaled.recycle();
        return square;
    }

    // ================== 后台任务 ==================

    /**
     * 必应模式的纯异步兜底：本地歌曲在磁盘缓存、专辑封面、系统缩略图、内嵌封面
     * 全部取不到时才调用。提交到独立的 bingExecutor（单线程）请求必应，
     * 拿到图后写入内存缓存 + 磁盘缓存，再回到主线程回调触发卡片重绘；
     * 拿不到则记录失败时间做限速重试。全程不占用本地解码线程。
     */
    private void submitBingFallback(final Track track) {
        if (track == null || track.online) return;
        final String key = coverKey(track);
        synchronized (bingPending) {
            if (!bingPending.add(key)) return; // 已在排队，不重复提交
        }
        try {
            bingExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    Bitmap bing = null;
                    try {
                        bing = bingCoverForLocal(track);
                    } catch (Exception | OutOfMemoryError e) {
                        bing = null;
                    }
                    if (bing != null) {
                        cache.put(key, bing);
                        try { saveToDisk(track, bing); } catch (Exception ignored) { }
                        synchronized (decodeAttempts) { decodeAttempts.remove(key); }
                        synchronized (permanentlyFailed) { permanentlyFailed.remove(key); }
                        synchronized (bingPending) { bingPending.remove(key); }
                        mainHandler.post(new CoverPublishTask(track, key));
                        return;
                    }
                    synchronized (bingPending) { bingPending.remove(key); }
                    synchronized (failedAt) { failedAt.put(key, SystemClock.uptimeMillis()); }
                    Log.d("CoverArt", "必应兜底未取到封面: " + track.title);
                }
            });
        } catch (Exception e) {
            synchronized (bingPending) { bingPending.remove(key); }
        }
    }

    private final class CoverLoadTask implements Runnable, Comparable<CoverLoadTask> {
        private final Track track;
        private final int priority;
        private final long order = taskSequence.incrementAndGet();

        CoverLoadTask(Track track, int priority) {
            this.track = track;
            this.priority = priority;
        }

        @Override
        public int compareTo(CoverLoadTask other) {
            if (priority != other.priority) return priority - other.priority;
            // 同一优先级内后进先出：最新进入视口的请求先解码，已经划过的旧卡片排在后面。
            // 快速滑动 / 连续甩动时，线程始终优先处理用户当前看到的封面。
            return order > other.order ? -1 : (order == other.order ? 0 : 1);
        }

        @Override
        public void run() {
            String key = coverKey(track);
            
            // 1. 优先读磁盘缓存（几十 KB 的 JPEG，极快）
            Bitmap art = track.online ? null : decodeFromDisk(track);
            
            // 2. 如果没有磁盘缓存，再走真实解析（已加采样）
            if (art == null) {
                art = decodeRealArt(track);
                if (art != null && !track.online) {
                    saveToDisk(track, art); // 顺手存盘
                }
            }
            
            Bitmap source;
            if (art != null) {
                source = art;
                cache.put(key, source);
                synchronized (decodeAttempts) { decodeAttempts.remove(key); }
                synchronized (failedAt) { failedAt.remove(key); }
                synchronized (permanentlyFailed) { permanentlyFailed.remove(key); }
            } else {
                source = cachePlaceholder(track);
                int attempts;
                synchronized (decodeAttempts) {
                    attempts = decodeAttempts.getOrDefault(key, 0) + 1;
                    decodeAttempts.put(key, attempts);
                }
                synchronized (failedAt) { failedAt.put(key, SystemClock.uptimeMillis()); }
                if (attempts >= MAX_DECODE_ATTEMPTS) {
                    synchronized (permanentlyFailed) { permanentlyFailed.add(key); }
                }
                // 必应模式：本地来源（磁盘缓存 / 专辑封面 / 缩略图 / 内嵌封面）都没有，
                // 交给独立线程异步兜底请求必应，拿到后回调重绘，不占用本地解码线程
                if (PlayerPreferences.getCoverFetchMode(context)
                        == PlayerPreferences.COVER_FETCH_MODE_BING) {
                    submitBingFallback(track);
                }
            }
            
            // 3. 发布封面（不阻塞倒影）
            mainHandler.post(new CoverPublishTask(track, key));
            
            // 4. 烘焙倒影
            if (source != null) {
                Bitmap reflection = buildReflection(source);
                if (reflection != null) {
                    String sourceKey = art != null ? key : placeholderKey(track);
                    cache.put(reflectionKeyFor(sourceKey), reflection);
                    mainHandler.post(new CoverPublishTask(track, key));
                }
            }
        }
    }

    private final class ReflectionLoadTask implements Runnable, Comparable<ReflectionLoadTask> {
        private final Track track;
        private final String key;
        private final long order = reflectionSequence.incrementAndGet();
        ReflectionLoadTask(Track track, String key) { this.track = track; this.key = key; }
        @Override
        public int compareTo(ReflectionLoadTask other) {
            // 后进先出：最新进入视口的卡片倒影先烘焙，旧卡片排在后面
            return order > other.order ? -1 : (order == other.order ? 0 : 1);
        }
        @Override
        public void run() {
            Bitmap source = getCover(track);
            if (source != null) {
                Bitmap reflection = buildReflection(source);
                if (reflection != null) cache.put(key, reflection);
            }
            mainHandler.post(new CoverPublishTask(track, key));
        }
    }

    private final class CoverPublishTask implements Runnable {
        private final Track track;
        private final String key;
        CoverPublishTask(Track track, String key) { this.track = track; this.key = key; }
        @Override
        public void run() {
            synchronized (pending) { pending.remove(key); }
            OnCoverLoadedListener callback = listener;
            if (callback != null) callback.onCoverLoaded(track);
        }
    }

    // ================== 其他辅助方法 ==================
    
    private Bitmap createPlaceholder(Track track) {
        try {
            // 直接用实际卡片尺寸生成占位图：之前 coverSize / 2（下限 160）导致
            // 卡片在 UI 上把半尺寸位图拉伸放大，文字与渐变严重发虚。
            // 字号与内边距全部按 size 比例计算（见下方 padding / setTextSize），不写死像素。
            int size = coverSize;
            Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            int[] colors = PALETTE[track.paletteSeed() % PALETTE.length];
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setShader(new LinearGradient(0f, 0f, size, size, colors[0], colors[1], Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, size, size, paint);
            paint.setShader(new LinearGradient(0f, size * 0.5f, 0f, size, 0x00000000, 0xB3000000, Shader.TileMode.CLAMP));
            canvas.drawRect(0f, size * 0.5f, size, size, paint);
            paint.setShader(null);
            float padding = size * 0.055f;
            float textWidth = size - padding * 2f;
            Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            titlePaint.setColor(0xFFFFFFFF);
            titlePaint.setTypeface(PLACEHOLDER_TITLE_TYPEFACE);
            titlePaint.setTextSize(size * 0.078f);
            String title = track.title == null || track.title.length() == 0 ? context.getString(R.string.app_name) : track.title;
            canvas.drawText(ellipsize(title, titlePaint, textWidth), padding, size - padding - size * 0.06f, titlePaint);
            Paint artistPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            artistPaint.setColor(0xBFFFFFFF);
            artistPaint.setTypeface(PLACEHOLDER_ARTIST_TYPEFACE);
            artistPaint.setTextSize(size * 0.044f);
            artistPaint.setLetterSpacing(0.14f);
            String artist = track.artist == null || track.artist.length() == 0 ? context.getString(R.string.unknown_artist) : track.artist;
            canvas.drawText(ellipsize(artist.toUpperCase(Locale.US), artistPaint, textWidth), padding, size - padding, artistPaint);
            return bitmap;
        } catch (OutOfMemoryError e) { return null; }
    }

    private Bitmap buildReflection(Bitmap source) {
        if (source == null) return null;
        try {
            int sourceWidth = source.getWidth();
            int sourceHeight = source.getHeight();
            if (sourceWidth <= 0 || sourceHeight <= 0) return null;
            int fullHeight = Math.round(sourceHeight * reflectionRatio);
            if (fullHeight > sourceHeight) fullHeight = sourceHeight;
            if (fullHeight < 1) fullHeight = 1;
            int width = Math.max(1, sourceWidth / reflectionDownscale);
            int height = Math.max(1, fullHeight / reflectionDownscale);
            Bitmap reflection = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(reflection);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            Rect src = new Rect(0, sourceHeight - fullHeight, sourceWidth, sourceHeight);
            Rect dst = new Rect(0, 0, width, height);
            canvas.save();
            canvas.translate(0f, height);
            canvas.scale(1f, -1f);
            canvas.drawBitmap(source, src, dst, paint);
            canvas.restore();
            Paint fade = new Paint(Paint.ANTI_ALIAS_FLAG);
            int topAlpha = Math.round(reflectionAlpha * 255f) << 24 | 0x00FFFFFF;
            fade.setShader(new LinearGradient(0f, 0f, 0f, height, topAlpha, 0x00FFFFFF, Shader.TileMode.CLAMP));
            fade.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            canvas.drawRect(0f, 0f, width, height, fade);
            return reflection;
        } catch (OutOfMemoryError e) { return null; }
    }

    private static String ellipsize(String text, Paint paint, float maxWidth) {
        if (text == null) return "";
        int fits = paint.breakText(text, true, maxWidth, null);
        if (fits >= text.length()) return text;
        if (fits <= 0) return "";
        return text.substring(0, fits) + "…";
    }

    public void preloadNeighbours(java.util.List<Track> tracks, int index) {
        if (tracks == null || tracks.isEmpty() || index < 0 || index >= tracks.size()) return;
        requestCover(tracks.get(index), true);
        if (index > 0) requestCover(tracks.get(index - 1), false);
        if (index + 1 < tracks.size()) requestCover(tracks.get(index + 1), false);
    }
}