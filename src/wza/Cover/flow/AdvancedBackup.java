package wza.Cover.flow;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 高级备份：按用户选择的数据分类生成 tar.gz。
 * 普通备份仍然由 {@link SettingsBackup} 输出纯文本，不受这里影响。
 */
public final class AdvancedBackup {

    public static final String SETTINGS = "settings";
    public static final String PLAYLISTS = "playlists";
    public static final String SOURCES = "sources";
    public static final String ROUTING = "routing";
    public static final String AI = "ai";
    public static final String ALBUM_COVERS = "album_covers";
    public static final String ONLINE_COVERS = "online_covers";

    public static final String[] CATEGORY_IDS = {
            SETTINGS, PLAYLISTS, SOURCES, ROUTING, AI,
            ALBUM_COVERS, ONLINE_COVERS
    };

    public static final String SUGGESTED_FILE_NAME = "coverflow_backup.tar.gz";
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private AdvancedBackup() {
    }

    public static String label(Context context, String id) {
        if (SETTINGS.equals(id)) return context.getString(R.string.advanced_backup_settings);
        if (PLAYLISTS.equals(id)) return context.getString(R.string.advanced_backup_playlists);
        if (SOURCES.equals(id)) return context.getString(R.string.advanced_backup_sources);
        if (ROUTING.equals(id)) return context.getString(R.string.advanced_backup_routing);
        if (AI.equals(id)) return context.getString(R.string.advanced_backup_ai);
        if (ALBUM_COVERS.equals(id)) return context.getString(R.string.advanced_backup_album_covers);
        if (ONLINE_COVERS.equals(id)) return context.getString(R.string.advanced_backup_online_covers);
        return id;
    }

    public static void backup(Context context, Set<String> categories, OutputStream output)
            throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
        StringBuilder manifest = new StringBuilder();
        manifest.append("CoverFlow Advanced Backup\n");
        manifest.append("format=1\n");
        for (String id : CATEGORY_IDS) {
            if (categories.contains(id)) {
                manifest.append("category=").append(id).append('\n');
            }
        }
        putText(entries, "manifest.txt", manifest.toString());

        if (categories.contains(SETTINGS)) {
            putText(entries, "settings.txt", SettingsBackup.create(context));
        }
        if (categories.contains(PLAYLISTS)) {
            addDirectory(entries, new File(context.getFilesDir(), "playlists"), "playlists/");
        }
        if (categories.contains(SOURCES)) {
            addDirectory(entries, new File(context.getFilesDir(), "lx_sources"), "sources/");
            putText(entries, "sources.json", LxSource.exportList(context));
        }
        if (categories.contains(ROUTING)) {
            putText(entries, "routing.json", LxRouting.exportRules(context));
            putText(entries, "online.txt",
                    "lx_platform=" + PlayerPreferences.getLxPlatform(context) + "\n"
                            + "lx_quality=" + PlayerPreferences.getLxQuality(context) + "\n");
        }
        if (categories.contains(AI)) {
            putText(entries, "ai.txt",
                    "api=" + PlayerPreferences.getAiApi(context) + "\n"
                            + "key=" + PlayerPreferences.getAiKey(context) + "\n"
                            + "model=" + PlayerPreferences.getAiModel(context) + "\n");
        }
        if (categories.contains(ALBUM_COVERS)) {
            addDirectory(entries, new File(context.getFilesDir(), "album_covers"),
                    "album_covers/");
            putText(entries, "album_covers.json", AlbumCoverStore.exportEntries(context));
        }
        if (categories.contains(ONLINE_COVERS)) {
            addDirectory(entries, new File(context.getFilesDir(), "playlist_covers"),
                    "online_covers/");
        }

        GZIPOutputStream gzip = new GZIPOutputStream(output);
        try {
            TarGz.write(entries, gzip);
        } finally {
            gzip.finish();
            gzip.flush();
        }
    }

    /** 恢复归档中的全部内容；返回实际恢复的项目数量。 */
    public static int restore(Context context, InputStream input) throws Exception {
        Map<String, byte[]> entries;
        GZIPInputStream gzip = new GZIPInputStream(input);
        try {
            entries = TarGz.read(gzip);
        } finally {
            gzip.close();
        }
        int count = 0;
        // 先复制文件，再恢复索引 / JSON 映射，避免映射指向不存在的文件。
        for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
            String name = entry.getKey();
            if (name.startsWith("playlists/")) {
                if (writeUnder(context, "playlists", name.substring("playlists/".length()),
                        entry.getValue())) count++;
            } else if (name.startsWith("sources/")) {
                if (writeUnder(context, "lx_sources", name.substring("sources/".length()),
                        entry.getValue())) count++;
            } else if (name.startsWith("album_covers/")) {
                if (writeUnder(context, "album_covers",
                        name.substring("album_covers/".length()), entry.getValue())) count++;
            } else if (name.startsWith("online_covers/")) {
                if (writeUnder(context, "playlist_covers",
                        name.substring("online_covers/".length()), entry.getValue())) count++;
            }
        }

        if (entries.containsKey("settings.txt")) {
            String text = text(entries.get("settings.txt"));
            SettingsBackup.restore(context, text);
            SettingsBackup.restoreFolders(context, text);
            count++;
        }
        if (entries.containsKey("sources.json")) {
            LxSource.importList(context, text(entries.get("sources.json")));
            count++;
        }
        if (entries.containsKey("routing.json")) {
            LxRouting.importRules(context, text(entries.get("routing.json")));
            count++;
        }
        if (entries.containsKey("online.txt")) {
            Map<String, String> values = parseLines(text(entries.get("online.txt")));
            if (values.containsKey("lx_platform")) {
                PlayerPreferences.setLxPlatform(context, values.get("lx_platform"));
            }
            if (values.containsKey("lx_quality")) {
                PlayerPreferences.setLxQuality(context, values.get("lx_quality"));
            }
            count++;
        }
        if (entries.containsKey("ai.txt")) {
            Map<String, String> values = parseLines(text(entries.get("ai.txt")));
            if (values.containsKey("api")) PlayerPreferences.setAiApi(context, values.get("api"));
            if (values.containsKey("key")) PlayerPreferences.setAiKey(context, values.get("key"));
            if (values.containsKey("model")) PlayerPreferences.setAiModel(context, values.get("model"));
            count++;
        }
        if (entries.containsKey("album_covers.json")) {
            AlbumCoverStore.importEntries(context, text(entries.get("album_covers.json")));
            count++;
        }
        LxPlaylist.invalidate();
        return count;
    }

    private static void addDirectory(Map<String, byte[]> entries, File dir, String prefix) {
        File[] files = dir == null ? null : dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file != null && file.isFile() && file.length() > 0) {
                putFile(entries, prefix + file.getName(), file);
            }
        }
    }

    private static void putFile(Map<String, byte[]> entries, String name, File file) {
        InputStream input = null;
        try {
            input = new FileInputStream(file);
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) > 0) buffer.write(chunk, 0, read);
            entries.put(name, buffer.toByteArray());
        } catch (Exception ignored) {
        } finally {
            if (input != null) try { input.close(); } catch (Exception ignored) {}
        }
    }

    private static void putText(Map<String, byte[]> entries, String name, String text) {
        entries.put(name, (text == null ? "" : text).getBytes(UTF8));
    }

    private static String text(byte[] data) {
        return new String(data == null ? new byte[0] : data, UTF8);
    }

    private static Map<String, String> parseLines(String text) {
        Map<String, String> values = new LinkedHashMap<String, String>();
        if (text == null) return values;
        String[] lines = text.split("\\n");
        for (String line : lines) {
            int separator = line.indexOf('=');
            if (separator > 0) {
                values.put(line.substring(0, separator).trim(),
                        line.substring(separator + 1).trim());
            }
        }
        return values;
    }

    private static boolean writeUnder(Context context, String dirName, String relative,
            byte[] data) throws Exception {
        if (relative == null || relative.length() == 0 || relative.startsWith("/")
                || relative.contains("..") || relative.indexOf('\\') >= 0) {
            return false;
        }
        File base = dirName.length() == 0 ? context.getFilesDir()
                : new File(context.getFilesDir(), dirName);
        if (!base.exists() && !base.mkdirs()) return false;
        File target = new File(base, relative);
        String basePath = base.getCanonicalPath();
        String targetPath = target.getCanonicalPath();
        if (!targetPath.startsWith(basePath + File.separator)) return false;
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) return false;
        FileOutputStream output = null;
        try {
            output = new FileOutputStream(target);
            output.write(data == null ? new byte[0] : data);
            output.flush();
            return true;
        } finally {
            if (output != null) try { output.close(); } catch (Exception ignored) {}
        }
    }

    /** 最小 USTAR 读写器，避免引入第三方 tar 依赖。 */
    static final class TarGz {
        private static final int BLOCK = 512;

        static void write(Map<String, byte[]> entries, OutputStream output) throws IOException {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                writeEntry(output, entry.getKey(), entry.getValue());
            }
            output.write(new byte[BLOCK * 2]);
            output.flush();
        }

        private static void writeEntry(OutputStream output, String name, byte[] data)
                throws IOException {
            byte[] header = new byte[BLOCK];
            byte[] nameBytes = name.getBytes(UTF8);
            int prefixLength = 0;
            if (nameBytes.length > 100) {
                int split = -1;
                for (int i = 0; i < nameBytes.length && i < 255; i++) {
                    if (nameBytes[i] == '/') split = i;
                }
                if (split <= 0) throw new IOException("tar path too long");
                prefixLength = nameBytes.length - split - 1;
                System.arraycopy(nameBytes, split + 1, header, 0,
                        Math.min(100, nameBytes.length - split - 1));
                System.arraycopy(nameBytes, 0, header, 345, Math.min(155, split));
            } else {
                System.arraycopy(nameBytes, 0, header, 0, nameBytes.length);
            }
            putOctal(header, 100, 8, 0644);
            putOctal(header, 108, 8, 0);
            putOctal(header, 116, 8, 0);
            putOctal(header, 124, 12, data == null ? 0 : data.length);
            putOctal(header, 136, 12, System.currentTimeMillis() / 1000L);
            for (int i = 148; i < 156; i++) header[i] = ' ';
            header[156] = '0';
            byte[] magic = "ustar\0".getBytes(UTF8);
            byte[] version = "00".getBytes(UTF8);
            System.arraycopy(magic, 0, header, 257, magic.length);
            System.arraycopy(version, 0, header, 263, version.length);
            int checksum = 0;
            for (int i = 0; i < BLOCK; i++) checksum += header[i] & 0xFF;
            putOctal(header, 148, 8, checksum);
            output.write(header);
            if (data != null && data.length > 0) {
                output.write(data);
                int pad = (BLOCK - (data.length % BLOCK)) % BLOCK;
                if (pad > 0) output.write(new byte[pad]);
            }
        }

        static Map<String, byte[]> read(InputStream input) throws IOException {
            Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
            byte[] header = new byte[BLOCK];
            while (true) {
                int read = readFull(input, header);
                if (read < 0) break;
                boolean empty = true;
                for (int i = 0; i < BLOCK; i++) {
                    if (header[i] != 0) { empty = false; break; }
                }
                if (empty) break;
                String name = readString(header, 0, 100);
                String prefix = readString(header, 345, 155);
                if (prefix.length() > 0) name = prefix + "/" + name;
                long size = readOctal(header, 124, 12);
                int type = header[156] & 0xFF;
                if (type == '0' || type == 0) {
                    if (size > Integer.MAX_VALUE) throw new IOException("tar entry too large");
                    byte[] data = new byte[(int) size];
                    if (size > 0 && readFull(input, data) < 0) break;
                    entries.put(name, data);
                    int pad = (BLOCK - (int) (size % BLOCK)) % BLOCK;
                    if (pad > 0) readFull(input, new byte[pad]);
                } else {
                    int pad = (BLOCK - (int) (size % BLOCK)) % BLOCK;
                    long skip = size + pad;
                    while (skip > 0) {
                        long n = input.skip(skip);
                        if (n <= 0) break;
                        skip -= n;
                    }
                }
            }
            return entries;
        }

        private static int readFull(InputStream input, byte[] buffer) throws IOException {
            int offset = 0;
            while (offset < buffer.length) {
                int read = input.read(buffer, offset, buffer.length - offset);
                if (read < 0) return offset == 0 ? -1 : offset;
                offset += read;
            }
            return offset;
        }

        private static String readString(byte[] data, int offset, int length) {
            int end = offset;
            while (end < offset + length && data[end] != 0) end++;
            return new String(data, offset, end - offset, UTF8);
        }

        private static long readOctal(byte[] data, int offset, int length) {
            long value = 0;
            for (int i = offset; i < offset + length; i++) {
                char c = (char) (data[i] & 0xFF);
                if (c < '0' || c > '7') continue;
                value = value * 8 + (c - '0');
            }
            return value;
        }

        private static void putOctal(byte[] data, int offset, int length, long value) {
            String text = Long.toOctalString(value);
            while (text.length() < length - 1) text = "0" + text;
            if (text.length() > length - 1) text = text.substring(text.length() - (length - 1));
            byte[] bytes = text.getBytes(UTF8);
            System.arraycopy(bytes, 0, data, offset, bytes.length);
            data[offset + length - 1] = 0;
        }
    }
}
