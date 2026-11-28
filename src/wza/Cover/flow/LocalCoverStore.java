package wza.Cover.flow;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 歌单歌曲下载到本地的封面。
 *
 * <p>文件按 {@link OnlineMedia#key(String, String)} 命名，封面加载与在线取图都先查这里，
 * 命中后不会再请求线上封面。下载时按调用方选择的分辨率居中裁成正方形并保存 JPEG。</p>
 */
final class LocalCoverStore {

    private static final String TAG = "LocalCover";
    private static final String DIR = "playlist_covers";
    private static final int MEMORY_CACHE_SIZE = 32;
    private static final int MAX_DISK_FILES = 512;
    private static final long MAX_DISK_BYTES = 96L * 1024L * 1024L;

    private static final Map<String, Bitmap> MEMORY =
            new LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
                private static final long serialVersionUID = 1L;

                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
                    return size() > MEMORY_CACHE_SIZE;
                }
            };

    private LocalCoverStore() {
    }

    static File file(Context context, String cacheKey) {
        if (context == null || cacheKey == null || cacheKey.length() == 0) {
            return null;
        }
        File dir = new File(context.getFilesDir(), DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            return null;
        }
        return new File(dir, fileName(cacheKey));
    }

    static boolean has(Context context, String cacheKey) {
        synchronized (MEMORY) {
            Bitmap cached = MEMORY.get(cacheKey);
            if (cached != null && !cached.isRecycled()) {
                return true;
            }
        }
        File file = file(context, cacheKey);
        return file != null && file.isFile() && file.length() > 0;
    }

    static Bitmap load(Context context, String cacheKey, int targetSize) {
        if (cacheKey == null || cacheKey.length() == 0) {
            return null;
        }
        synchronized (MEMORY) {
            Bitmap cached = MEMORY.get(cacheKey);
            if (cached != null && !cached.isRecycled()) {
                return cached;
            }
        }
        File file = file(context, cacheKey);
        if (file == null || !file.isFile()) {
            return null;
        }
        int size = targetSize <= 0 ? 720 : targetSize;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (bitmap == null) {
            return null;
        }
        Bitmap squared = square(bitmap, size);
        if (squared == null) {
            return null;
        }
        if (squared != bitmap) {
            bitmap.recycle();
        }
        synchronized (MEMORY) {
            MEMORY.put(cacheKey, squared);
        }
        return squared;
    }

    static void clear(Context context) {
        synchronized (MEMORY) {
            MEMORY.clear();
        }
        File dir = context == null ? null : new File(context.getFilesDir(), DIR);
        File[] files = dir == null ? null : dir.listFiles();
        if (files != null) {
            for (int i = 0; i < files.length; i++) {
                files[i].delete();
            }
        }
    }

    static boolean save(Context context, String cacheKey, Bitmap bitmap, int size) {
        if (context == null || cacheKey == null || cacheKey.length() == 0 || bitmap == null) {
            return false;
        }
        int target = size <= 0 ? 500 : size;
        Bitmap squared = square(bitmap, target);
        if (squared == null) {
            return false;
        }
        File file = file(context, cacheKey);
        if (file == null) {
            return false;
        }
        File temp = new File(file.getParentFile(), file.getName() + ".tmp");
        OutputStream stream = null;
        boolean written = false;
        try {
            stream = new FileOutputStream(temp);
            if (!squared.compress(Bitmap.CompressFormat.JPEG, 92, stream)) {
                return false;
            }
            stream.flush();
            written = true;
        } catch (Exception e) {
            Log.w(TAG, "封面写入临时文件失败：" + file.getName(), e);
            return false;
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (Exception ignored) {
                }
            }
            if (!written) {
                temp.delete();
            }
        }
        if (file.exists() && !file.delete()) {
            temp.delete();
            return false;
        }
        if (!temp.renameTo(file)) {
            temp.delete();
            return false;
        }
        synchronized (MEMORY) {
            MEMORY.put(cacheKey, squared);
        }
        trimDiskCache(file.getParentFile());
        OnlineMedia.onLocalCoverSaved(cacheKey);
        Log.d(TAG, "封面已保存：" + file.getName() + " " + target + "x" + target);
        return true;
    }

    /** 封面磁盘缓存上限：超过 512 个文件或 96MB 时从最旧的文件开始清理。 */
    private static void trimDiskCache(File directory) {
        if (directory == null) {
            return;
        }
        File[] files = directory.listFiles();
        if (files == null || files.length <= MAX_DISK_FILES) {
            return;
        }
        Arrays.sort(files, new Comparator<File>() {
            @Override
            public int compare(File left, File right) {
                return Long.compare(left.lastModified(), right.lastModified());
            }
        });
        long total = 0L;
        for (int i = 0; i < files.length; i++) {
            total += files[i].length();
        }
        for (int i = 0; i < files.length
                && (files.length - i > MAX_DISK_FILES || total > MAX_DISK_BYTES); i++) {
            long size = files[i].length();
            if (files[i].delete()) {
                total -= size;
            }
        }
    }

    private static Bitmap square(Bitmap source, int size) {
        if (source == null || size <= 0) {
            return null;
        }
        int width = source.getWidth();
        int height = source.getHeight();
        if (width <= 0 || height <= 0) {
            return null;
        }
        int side = Math.min(width, height);
        Bitmap cropped = source;
        if (width != height) {
            cropped = Bitmap.createBitmap(source, (width - side) / 2, (height - side) / 2,
                    side, side);
        }
        Bitmap scaled = cropped;
        if (cropped.getWidth() != size || cropped.getHeight() != size) {
            scaled = Bitmap.createScaledBitmap(cropped, size, size, true);
        }
        if (cropped != source && cropped != scaled) {
            cropped.recycle();
        }
        return scaled;
    }

    private static String fileName(String cacheKey) {
        try {
            return UUID.nameUUIDFromBytes(cacheKey.getBytes("UTF-8")) + ".jpg";
        } catch (Exception e) {
            return Integer.toHexString(cacheKey.hashCode()) + ".jpg";
        }
    }
}
