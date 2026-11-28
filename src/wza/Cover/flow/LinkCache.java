package wza.Cover.flow;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.LruCache;

import org.json.JSONObject;

import java.util.Locale;

/**
 * 在线歌曲播放直链的三级缓存前两级：
 * 1. 内存 LruCache（平台_ID_音质 -> URL）
 * 2. SharedPreferences 持久化（URL + 时间戳）
 *
 * <p>第三级实时回源由 MainActivity / LxEngine 负责，解析成功后写回这里。
 * 直链默认 30 分钟过期，避免长期使用已失效地址。</p>
 */
public final class LinkCache {

    private static final String PREFS = "coverflow_link_cache";
    private static final String PREFIX = "link_";
    public static final long TTL_MS = 30L * 60L * 1000L;

    private static final LruCache<String, Entry> MEMORY = new LruCache<String, Entry>(256) {
        @Override
        protected int sizeOf(String key, Entry value) {
            return value == null || value.url == null ? 0 : value.url.length();
        }
    };

    public static final class Entry {
        public final String url;
        public final long savedAt;

        Entry(String url, long savedAt) {
            this.url = url == null ? "" : url;
            this.savedAt = savedAt;
        }

        boolean valid() {
            return url.length() > 0 && System.currentTimeMillis() - savedAt < TTL_MS;
        }
    }

    private LinkCache() {
    }

    public static String key(JSONObject info, String quality) {
        if (info == null) return "";
        String platform = LxMediaFetcher.platform(info.optString("source",
                info.optString("platform", info.optString("sourceId", ""))));
        String id = LxMediaFetcher.songId(info);
        if (id.length() == 0) {
            id = info.optString("id", "");
        }
        String q = quality == null ? "320k" : quality.trim().toLowerCase(Locale.ROOT);
        if (platform.length() == 0 || id.length() == 0) return "";
        return platform + "_" + id + "_" + q;
    }

    public static String get(Context context, JSONObject info, String quality) {
        String key = key(info, quality);
        if (key.length() == 0) return "";
        Entry memory = MEMORY.get(key);
        if (memory != null && memory.valid()) {
            return memory.url;
        }
        if (memory != null) MEMORY.remove(key);
        try {
            String raw = prefs(context).getString(PREFIX + key, "");
            if (raw.length() == 0) return "";
            JSONObject saved = new JSONObject(raw);
            Entry entry = new Entry(saved.optString("url", ""),
                    saved.optLong("savedAt", 0L));
            if (!entry.valid()) {
                prefs(context).edit().remove(PREFIX + key).apply();
                return "";
            }
            MEMORY.put(key, entry);
            return entry.url;
        } catch (Exception e) {
            return "";
        }
    }

    public static void put(Context context, JSONObject info, String quality, String url) {
        if (url == null || url.length() == 0) return;
        String key = key(info, quality);
        if (key.length() == 0) return;
        long now = System.currentTimeMillis();
        Entry entry = new Entry(url, now);
        MEMORY.put(key, entry);
        try {
            JSONObject saved = new JSONObject();
            saved.put("url", url);
            saved.put("savedAt", now);
            prefs(context).edit().putString(PREFIX + key, saved.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static void remove(Context context, JSONObject info, String quality) {
        String key = key(info, quality);
        if (key.length() == 0) return;
        MEMORY.remove(key);
        prefs(context).edit().remove(PREFIX + key).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
