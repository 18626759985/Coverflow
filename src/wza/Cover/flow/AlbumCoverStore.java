package wza.Cover.flow;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 用户手动上传的专辑封面。按「专辑 + 歌手」保存，找不到时退回「专辑」。
 * 命中后封面加载器不再请求网络或读取内嵌封面。
 */
public final class AlbumCoverStore {

    private static final String PREFS = "coverflow_album_covers";
    private static final String DIR = "album_covers";
    private static final String KEY_ENTRIES = "entries";
    private static final int MAX_EDGE = 1400;

    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(16) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value == null ? 0 : value.getByteCount();
        }
    };

    private AlbumCoverStore() {
    }

    public static final class Cover {
        public final String album;
        public final String artist;
        public final File file;

        Cover(String album, String artist, File file) {
            this.album = album;
            this.artist = artist;
            this.file = file;
        }

        public String key() {
            return cacheKey(album, artist);
        }
    }

    public static List<Cover> list(Context context) {
        List<Cover> covers = new ArrayList<Cover>();
        SharedPreferences prefs = prefs(context);
        try {
            JSONArray array = new JSONArray(prefs.getString(KEY_ENTRIES, "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                File file = new File(new File(context.getFilesDir(), DIR),
                        item.optString("file", ""));
                if (file.isFile()) {
                    covers.add(new Cover(item.optString("album", ""),
                            item.optString("artist", ""), file));
                }
            }
        } catch (Exception ignored) {
        }
        if (covers.isEmpty()) {
            // 兼容旧版只有 key -> 文件名映射的封面。
            for (java.util.Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
                if (KEY_ENTRIES.equals(entry.getKey()) || !(entry.getValue() instanceof String)) {
                    continue;
                }
                File file = new File(new File(context.getFilesDir(), DIR), (String) entry.getValue());
                if (!file.isFile()) continue;
                String key = entry.getKey();
                int split = key.lastIndexOf('|');
                String album = split >= 0 ? key.substring(0, split) : key;
                String artist = split >= 0 ? key.substring(split + 1) : "";
                covers.add(new Cover(album, artist, file));
            }
        }
        return covers;
    }

    public static void delete(Context context, Cover cover) {
        if (cover == null) return;
        if (cover.file != null) cover.file.delete();
        prefs(context).edit().remove(cover.key()).apply();
        removeEntry(context, cover.key());
        CACHE.remove(cover.key());
    }

    private static void removeEntry(Context context, String key) {
        try {
            JSONArray array = new JSONArray(prefs(context).getString(KEY_ENTRIES, "[]"));
            JSONArray kept = new JSONArray();
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String album = item.optString("album", "");
                String artist = item.optString("artist", "");
                if (!cacheKey(album, artist).equals(key)) kept.put(item);
            }
            prefs(context).edit().putString(KEY_ENTRIES, kept.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static void putEntry(Context context, String album, String artist, String fileName) {
        try {
            JSONArray array = new JSONArray(prefs(context).getString(KEY_ENTRIES, "[]"));
            JSONArray kept = new JSONArray();
            String key = cacheKey(album, artist);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String oldKey = cacheKey(item.optString("album", ""),
                        item.optString("artist", ""));
                if (!key.equals(oldKey)) kept.put(item);
            }
            JSONObject item = new JSONObject();
            item.put("album", album);
            item.put("artist", artist);
            item.put("file", fileName);
            kept.put(item);
            prefs(context).edit().putString(KEY_ENTRIES, kept.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static boolean hasCover(Context context, Track track) {
        return findFile(context, track) != null;
    }

    /** 高级备份：导出「专辑 + 歌手 → 文件名」映射。 */
    public static String exportEntries(Context context) {
        return prefs(context).getString(KEY_ENTRIES, "[]");
    }

    /** 高级恢复：封面文件已复制到 album_covers/ 后，恢复映射。 */
    public static void importEntries(Context context, String json) {
        if (json == null) json = "[]";
        try {
            new JSONArray(json);
        } catch (Exception e) {
            return;
        }
        prefs(context).edit().putString(KEY_ENTRIES, json).apply();
        CACHE.evictAll();
    }

    /** 封面文件版本：用于上层封面缓存区分重新上传前后的图片。 */
    public static long signature(Context context, Track track) {
        File file = findFile(context, track);
        return file == null ? 0L : file.lastModified() ^ file.length();
    }

    public static Bitmap getCover(Context context, Track track) {
        if (track == null) {
            return null;
        }
        String key = cacheKey(track.album, track.artist);
        Bitmap cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        File file = findFile(context, track);
        if (file == null) {
            return null;
        }
        Bitmap bitmap = decode(file);
        if (bitmap != null) {
            CACHE.put(key, bitmap);
        }
        return bitmap;
    }

    /** 保存一张专辑封面；专辑名必填，歌手留空表示只按专辑匹配。 */
    public static String save(Context context, String album, String artist, Uri uri) {
        String albumText = album == null ? "" : album.trim();
        if (albumText.length() == 0) {
            return context.getString(R.string.album_cover_album_required);
        }
        if (uri == null) {
            return context.getString(R.string.album_cover_failed);
        }
        String key = cacheKey(albumText, artist);
        File dir = new File(context.getFilesDir(), DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            return context.getString(R.string.album_cover_failed);
        }
        File target = new File(dir, "album_" + Integer.toHexString(key.hashCode()) + ".jpg");
        InputStream input = null;
        FileOutputStream output = null;
        try {
            input = context.getContentResolver().openInputStream(uri);
            Bitmap bitmap = decode(input, MAX_EDGE);
            if (bitmap == null) {
                return context.getString(R.string.album_cover_failed);
            }
            Bitmap square = cropSquare(bitmap, MAX_EDGE);
            output = new FileOutputStream(target);
            square.compress(Bitmap.CompressFormat.JPEG, 92, output);
            output.flush();
            if (square != bitmap) {
                square.recycle();
            }
            prefs(context).edit().putString(key, target.getName()).apply();
            putEntry(context, albumText, artist == null ? "" : artist.trim(), target.getName());
            CACHE.put(key, square.isRecycled() ? decode(target) : square);
            return null;
        } catch (Exception e) {
            target.delete();
            return e.getMessage() == null
                    ? context.getString(R.string.album_cover_failed) : e.getMessage();
        } finally {
            closeQuietly(input);
            closeQuietly(output);
        }
    }

    private static File findFile(Context context, Track track) {
        if (track == null || track.album == null || track.album.trim().length() == 0) {
            return null;
        }
        SharedPreferences prefs = prefs(context);
        String exact = cacheKey(track.album, track.artist);
        String name = prefs.getString(exact, null);
        if (name == null) {
            name = prefs.getString(cacheKey(track.album, ""), null);
        }
        if (name == null) {
            // 精确键不匹配时按专辑名做容错匹配：书名号、空格、常见异体字
            // （例如“萧邦/肖邦”）都会被归一化。
            Cover fuzzy = findFuzzy(context, track);
            if (fuzzy == null) {
                return null;
            }
            prefs.edit().putString(exact, fuzzy.file.getName()).apply();
            return fuzzy.file;
        }
        File file = new File(new File(context.getFilesDir(), DIR), name);
        return file.isFile() ? file : null;
    }

    private static Cover findFuzzy(Context context, Track track) {
        String wanted = albumMatch(track.album);
        if (wanted.length() == 0) return null;
        String wantedArtist = normalize(track.artist);
        Cover fallback = null;
        for (Cover cover : list(context)) {
            String album = albumMatch(cover.album);
            if (album.length() == 0) continue;
            if (!(album.equals(wanted) || album.contains(wanted) || wanted.contains(album))) {
                continue;
            }
            if (wantedArtist.length() > 0 && normalize(cover.artist).length() > 0
                    && !normalize(cover.artist).contains(wantedArtist)
                    && !wantedArtist.contains(normalize(cover.artist))) {
                if (fallback == null) fallback = cover;
                continue;
            }
            return cover;
        }
        return fallback;
    }

    private static String albumMatch(String value) {
        if (value == null) return "";
        String text = normalize(value)
                .replace("萧", "肖")
                .replace("蕭", "肖");
        return text.replaceAll("[\\s《》〈〉「」『』【】\\[\\]()（）·・:：\\-—_]+", "");
    }

    private static String cacheKey(String album, String artist) {
        return normalize(album) + "|" + normalize(artist);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static Bitmap decode(File file) {
        try {
            return BitmapFactory.decodeFile(file.getAbsolutePath());
        } catch (Exception e) {
            return null;
        }
    }

    private static Bitmap decode(InputStream input, int maxEdge) {
        try {
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            byte[] bytes = buffer.toByteArray();
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            int sample = 1;
            while (bounds.outWidth / sample > maxEdge || bounds.outHeight / sample > maxEdge) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        } catch (Exception e) {
            return null;
        }
    }

    private static Bitmap cropSquare(Bitmap source, int maxEdge) {
        int size = Math.min(source.getWidth(), source.getHeight());
        int left = (source.getWidth() - size) / 2;
        int top = (source.getHeight() - size) / 2;
        Bitmap square = Bitmap.createBitmap(source, left, top, size, size);
        if (size > maxEdge) {
            Bitmap scaled = Bitmap.createScaledBitmap(square, maxEdge, maxEdge, true);
            if (scaled != square) {
                square.recycle();
            }
            square = scaled;
        }
        return square;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable != null) {
            try {
                closeable.close();
            } catch (Exception ignored) {
            }
        }
    }
}
