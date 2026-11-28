package wza.Cover.flow;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * LX 音源脚本管理：支持多个用户音源，并始终保留内置音源。
 *
 * <p>音源按列表顺序尝试，列表最后至少有一项内置音源。用户导入的文件复制到
 * {@code files/lx_sources/}，不依赖原文件或存储权限。</p>
 */
public final class LxSource {

    private static final String PREFS = "coverflow_lx";
    private static final java.util.Map<Integer, Long> COOLDOWN =
            new java.util.HashMap<Integer, Long>();
    private static final java.util.Map<Integer, Integer> FAILURES =
            new java.util.HashMap<Integer, Integer>();
    private static final String KEY_NAME = "source_name";
    private static final String KEY_SOURCES = "sources";
    private static final String LEGACY_FILE_NAME = "lx_source.js";
    private static final String DIR_NAME = "lx_sources";
    private static final int MIN_BYTES = 32;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final String BUNDLED_ASSET = "lx_sources.zip";
    private static final String KEY_BUNDLED_DONE = "bundled_sources_v2";
    private static int sourceVersion;

    /** 音源列表版本：导入、删除、排序、启用/禁用变化时递增。 */
    public static int version() {
        return sourceVersion;
    }

    /** 高级备份：导出音源列表（文件本身由备份归档单独携带）。 */
    public static String exportList(Context context) {
        JSONArray array = new JSONArray();
        List<Source> sources = list(context);
        try {
            for (Source source : sources) {
                JSONObject item = new JSONObject();
                item.put("id", source.id);
                item.put("name", source.name);
                item.put("file", source.file == null ? "" : source.file.getName());
                item.put("enabled", source.enabled);
                array.put(item);
            }
        } catch (Exception ignored) {
        }
        return array.toString();
    }

    /** 高级恢复：文件已复制到 lx_sources/ 后，按备份列表重建音源顺序与启用状态。 */
    public static void importList(Context context, String json) {
        if (json == null || json.length() == 0) return;
        List<Source> result = new ArrayList<Source>();
        File dir = directory(context);
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String fileName = new File(item.optString("file", "")).getName();
                File file = new File(dir, fileName);
                if (!file.isFile() || file.length() < MIN_BYTES) continue;
                Source source = new Source(item.optString("id", fileName),
                        item.optString("name", fileName), file, false);
                source.enabled = item.optBoolean("enabled", true);
                result.add(source);
            }
        } catch (Exception ignored) {
        }
        save(context, result);
        cachedCustomText = null;
    }

    private static String cachedCustomPath;
    private static long cachedCustomModified;
    private static long cachedCustomLength;
    private static String cachedCustomText;

    private LxSource() {
    }

    public static final class Source {
        public final String id;
        public final String name;
        public final File file;
        public final boolean builtIn;
        public boolean enabled = true;

        Source(String id, String name, File file, boolean builtIn) {
            this.id = id;
            this.name = name;
            this.file = file;
            this.builtIn = builtIn;
        }

        public long size(Context context) {
            return file == null ? 0L : file.length();
        }
    }

    public static List<Source> list(Context context) {
        return load(context);
    }

    public static int count(Context context) {
        return list(context).size();
    }

    public static Source get(Context context, int index) {
        List<Source> sources = list(context);
        if (index < 0 || index >= sources.size()) {
            return null;
        }
        return sources.get(index);
    }

    /** 读取指定位置的音源正文。 */
    public static String readSource(Context context, int index) {
        List<Source> sources = list(context);
        if (sources.isEmpty()) {
            return null;
        }
        if (index < 0) {
            index = 0;
        }
        if (index >= sources.size()) {
            index = sources.size() - 1;
        }
        Source source = sources.get(index);
        if (source.builtIn) {
            return null;
        }
        if (source.file == null || source.file.length() < MIN_BYTES) {
            return null;
        }
        String path = source.file.getAbsolutePath();
        long modified = source.file.lastModified();
        long length = source.file.length();
        if (cachedCustomText != null && path.equals(cachedCustomPath)
                && modified == cachedCustomModified && length == cachedCustomLength) {
            return cachedCustomText;
        }
        FileInputStream stream = null;
        try {
            stream = new FileInputStream(source.file);
            String text = readAll(stream, MAX_BYTES);
            cachedCustomPath = path;
            cachedCustomModified = modified;
            cachedCustomLength = length;
            cachedCustomText = text;
            return text;
        } catch (Exception e) {
            return null;
        } finally {
            closeQuietly(stream);
        }
    }

    /** 兼容旧调用：读取列表第一个音源。 */
    public static String readSource(Context context) {
        return readSource(context, 0);
    }

    public static boolean hasSource(Context context) {
        return count(context) > 0;
    }

    public static boolean isCustom(Context context) {
        List<Source> sources = list(context);
        for (Source source : sources) {
            if (!source.builtIn && source.file != null && source.file.length() >= MIN_BYTES) {
                return true;
            }
        }
        return false;
    }

    public static boolean isBuiltIn(Context context) {
        Source first = get(context, 0);
        return first != null && first.builtIn;
    }

    public static String sourceName(Context context) {
        Source first = get(context, 0);
        return first == null
                ? context.getString(R.string.lx_source_builtin_name) : first.name;
    }

    public static long sourceSize(Context context) {
        Source first = get(context, 0);
        return first == null ? 0L : first.size(context);
    }

    public static String importFrom(Context context, Uri uri) {
        if (uri == null) {
            return context.getString(R.string.lx_source_pick_failed);
        }
        InputStream input = null;
        OutputStream output = null;
        File dir = directory(context);
        if (!dir.exists() && !dir.mkdirs()) {
            return context.getString(R.string.lx_source_pick_failed);
        }
        File target = new File(dir, "lx_source_" + System.currentTimeMillis() + ".js");
        File temp = new File(dir, target.getName() + ".tmp");
        try {
            input = context.getContentResolver().openInputStream(uri);
            if (input == null) {
                return context.getString(R.string.lx_source_pick_failed);
            }
            output = new FileOutputStream(temp);
            byte[] buffer = new byte[8192];
            int total = 0;
            while (true) {
                int read = input.read(buffer);
                if (read <= 0) {
                    break;
                }
                total += read;
                if (total > MAX_BYTES) {
                    closeQuietly(output);
                    output = null;
                    temp.delete();
                    return context.getString(R.string.lx_source_too_large);
                }
                output.write(buffer, 0, read);
            }
            closeQuietly(output);
            output = null;
            if (total < MIN_BYTES) {
                temp.delete();
                return context.getString(R.string.lx_source_too_small);
            }
            if (!temp.renameTo(target)) {
                temp.delete();
                return context.getString(R.string.lx_source_pick_failed);
            }
            List<Source> sources = load(context);
            // 新导入的音源放在最前面，成为默认首选。
            sources.add(0, new Source(target.getName(),
                    displayName(uri), target, false));
            save(context, sources);
            SharedPreferences prefs = prefs(context);
            prefs.edit().putString(KEY_NAME, displayName(uri)).apply();
            return null;
        } catch (Exception e) {
            temp.delete();
            return e.getMessage() == null
                    ? context.getString(R.string.lx_source_pick_failed) : e.getMessage();
        } finally {
            closeQuietly(input);
            closeQuietly(output);
        }
    }

    /** 清除所有用户音源，保留内置音源。 */
    public static void clear(Context context) {
        List<Source> sources = load(context);
        List<Source> keep = new ArrayList<Source>();
        for (Source source : sources) {
            if (source.builtIn || source.id.startsWith("bundled_")) {
                keep.add(source);
            } else if (source.file != null) {
                source.file.delete();
            }
        }
        save(context, keep);
        new File(context.getFilesDir(), LEGACY_FILE_NAME).delete();
        prefs(context).edit().remove(KEY_NAME).apply();
    }

    public static boolean move(Context context, int from, int to) {
        List<Source> sources = load(context);
        if (from < 0 || from >= sources.size() || to < 0 || to >= sources.size() || from == to) {
            return false;
        }
        Source source = sources.remove(from);
        sources.add(to, source);
        save(context, sources);
        return true;
    }


    /** 音源连续失败 2 次后冷却 30 秒。 */
    public static void recordFailure(Context context, int index) {
        int count = FAILURES.containsKey(index) ? FAILURES.get(index) + 1 : 1;
        FAILURES.put(index, count);
        if (count >= 2) {
            COOLDOWN.put(index, System.currentTimeMillis() + 30000L);
            FAILURES.put(index, 0);
        }
    }

    public static void clearFailures(Context context, int index) {
        FAILURES.remove(index);
        COOLDOWN.remove(index);
    }

    public static boolean isCooling(Context context, int index) {
        Long until = COOLDOWN.get(index);
        if (until == null) return false;
        if (until <= System.currentTimeMillis()) {
            COOLDOWN.remove(index);
            return false;
        }
        return true;
    }

    public static boolean isEnabled(Context context, int index) {
        Source source = get(context, index);
        return source == null || source.enabled;
    }

    public static boolean setEnabled(Context context, int index, boolean enabled) {
        List<Source> sources = load(context);
        if (index < 0 || index >= sources.size()) {
            return false;
        }
        sources.get(index).enabled = enabled;
        save(context, sources);
        return true;
    }

    /** 删除指定音源；内置音源不可删除。 */
    public static boolean remove(Context context, int index) {
        List<Source> sources = load(context);
        if (index < 0 || index >= sources.size()) {
            return false;
        }
        Source source = sources.get(index);
        if (source.builtIn || source.id.startsWith("bundled_")) {
            return false;
        }
        if (source.file != null) {
            source.file.delete();
        }
        sources.remove(index);
        save(context, sources);
        return true;
    }

    private static List<Source> load(Context context) {
        List<Source> result = new ArrayList<Source>();
        SharedPreferences prefs = prefs(context);
        if (!prefs.getBoolean(KEY_BUNDLED_DONE, false)) {
            ensureBundledSources(context, prefs);
        }
        String json = prefs.getString(KEY_SOURCES, null);
        if (json == null) {
            // 解压标记可能已经写入，但源列表尚未落盘：强制重新解压并恢复。
            if (prefs.getBoolean(KEY_BUNDLED_DONE, false)) {
                prefs.edit().remove(KEY_BUNDLED_DONE).commit();
                ensureBundledSources(context, prefs);
                return load(context);
            }
            migrateLegacy(context, result);
            save(context, result);
            return result;
        }
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null || item.optBoolean("builtin", false)) {
                    continue;
                }
                File file = new File(item.optString("file", ""));
                if (file.isFile() && file.length() >= MIN_BYTES) {
                    Source source = new Source(item.optString("id", file.getName()),
                            item.optString("name", file.getName()), file, false);
                    source.enabled = item.optBoolean("enabled", true);
                    result.add(source);
                }
            }
        } catch (Exception ignored) {
            result.clear();
        }
        if (result.isEmpty()) {
            migrateLegacy(context, result);
        }
        boolean hasBundled = false;
        for (Source source : result) {
            if (source.id.startsWith("bundled_")) {
                hasBundled = true;
                break;
            }
        }
        if (!hasBundled && prefs.getBoolean(KEY_BUNDLED_DONE, false)) {
            // 默认音源被删除或文件损坏：重新解压一次。
            prefs.edit().remove(KEY_BUNDLED_DONE).apply();
            return load(context);
        }
        return result;
    }

    /** 首次安装/升级时从 APK 的 zip 中解出四个默认音源。 */
    private static void ensureBundledSources(Context context, SharedPreferences prefs) {
        File dir = directory(context);
        if (!dir.exists() && !dir.mkdirs()) {
            return;
        }
        List<Source> bundled = new ArrayList<Source>();
        ZipInputStream zip = null;
        try {
            zip = new ZipInputStream(new java.io.BufferedInputStream(
                    context.getAssets().open(BUNDLED_ASSET)), Charset.forName("UTF-8"));
            ZipEntry entry;
            int index = 0;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    zip.closeEntry();
                    continue;
                }
                String name = new File(entry.getName()).getName();
                if (!name.toLowerCase().endsWith(".js")) {
                    zip.closeEntry();
                    continue;
                }
                File target = new File(dir, name);
                File temp = new File(dir, name + ".tmp");
                FileOutputStream output = null;
                try {
                    output = new FileOutputStream(temp);
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = zip.read(buffer)) > 0) {
                        output.write(buffer, 0, read);
                    }
                    output.flush();
                } finally {
                    closeQuietly(output);
                }
                zip.closeEntry();
                if (target.exists()) target.delete();
                if (temp.length() < MIN_BYTES || !temp.renameTo(target)) {
                    temp.delete();
                    continue;
                }
                String display = name.substring(0, name.length() - 3);
                bundled.add(new Source("bundled_" + index, display, target, false));
                index++;
            }
        } catch (Exception ignored) {
        } finally {
            closeQuietly(zip);
        }
        if (bundled.isEmpty()) {
            return;
        }
        List<Source> result = new ArrayList<Source>(bundled);
        // 保留用户此前导入的自定义音源，移除旧的内置音源。
        String oldJson = prefs.getString(KEY_SOURCES, null);
        if (oldJson != null) {
            try {
                JSONArray old = new JSONArray(oldJson);
                for (int i = 0; i < old.length(); i++) {
                    JSONObject item = old.optJSONObject(i);
                    if (item == null || item.optBoolean("builtin", false)) continue;
                    String oldId = item.optString("id", "");
                    // 旧版本解压出来的默认音源由本次 zip 替换，不当作自定义音源保留。
                    if (oldId.startsWith("bundled_")) continue;
                    File file = new File(item.optString("file", ""));
                    if (!file.isFile() || file.length() < MIN_BYTES) continue;
                    boolean exists = false;
                    for (Source source : result) {
                        if (source.file != null && source.file.getAbsolutePath()
                                .equals(file.getAbsolutePath())) {
                            exists = true;
                            break;
                        }
                    }
                    if (!exists) {
                        result.add(new Source(item.optString("id", file.getName()),
                                item.optString("name", file.getName()), file, false));
                    }
                }
            } catch (Exception ignored) {
            }
        }
        save(context, result);
        prefs.edit().putBoolean(KEY_BUNDLED_DONE, true).commit();
    }

    private static void migrateLegacy(Context context, List<Source> result) {
        File legacy = new File(context.getFilesDir(), LEGACY_FILE_NAME);
        if (legacy.isFile() && legacy.length() >= MIN_BYTES) {
            result.add(new Source("legacy",
                    prefs(context).getString(KEY_NAME, LEGACY_FILE_NAME), legacy, false));
        }
    }

    private static void save(Context context, List<Source> sources) {
        JSONArray array = new JSONArray();
        for (Source source : sources) {
            JSONObject item = new JSONObject();
            try {
                item.put("id", source.id);
                item.put("name", source.name);
                item.put("builtin", source.builtIn);
                item.put("enabled", source.enabled);
                item.put("file", source.file == null ? "" : source.file.getAbsolutePath());
                array.put(item);
            } catch (Exception ignored) {
            }
        }
        prefs(context).edit().putString(KEY_SOURCES, array.toString()).commit();
        sourceVersion++;
    }

    private static File directory(Context context) {
        return new File(context.getFilesDir(), DIR_NAME);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String readBuiltIn(Context context) {
        return null;
    }

    private static String readAll(InputStream stream, int limit) throws java.io.IOException {
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int total = 0;
        while (true) {
            int read = stream.read(chunk);
            if (read <= 0) {
                break;
            }
            total += read;
            if (total > limit) {
                break;
            }
            buffer.write(chunk, 0, read);
        }
        return new String(buffer.toByteArray(), "UTF-8");
    }

    private static String displayName(Uri uri) {
        String segment = null;
        try {
            segment = uri.getLastPathSegment();
        } catch (RuntimeException ignored) {
        }
        if (segment == null || segment.length() == 0) {
            return "lx_source.js";
        }
        int slash = segment.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < segment.length()) {
            segment = segment.substring(slash + 1);
        }
        return segment.length() > 64 ? segment.substring(segment.length() - 64) : segment;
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
