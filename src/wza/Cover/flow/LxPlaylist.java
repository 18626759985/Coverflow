package wza.Cover.flow;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * LX 歌单（{@code .lxmc}）的导入与持久化。
 *
 * <p>洛雪音乐导出的歌单文件里只有歌曲的元信息（歌名、歌手、专辑、平台与平台内的歌曲 id），
 * <b>没有可直接播放的地址</b>。因此这里把它存成一份「待解析」的歌单：
 * 导入后这些曲目会以 {@link Track#imported} 标记并入封面流，与本地歌曲一同显示；
 * 真正播放时再由 {@link LxEngine} 把歌曲标识解析成 http(s) 直链
 * （见 {@code MainActivity#playAtIndex(int)}）。</p>
 *
 * <p>解析是容错的：{@code .lxmc} 在不同版本里可能是一个数组、也可能包在
 * {@code data/songs/list} 之类的字段中，甚至是 base64 编码过的 JSON。这里会递归遍历整份
 * JSON，把所有「像一首歌」的对象收集出来，因此不必依赖某一版的固定结构。</p>
 */
public final class LxPlaylist {

    /** 歌单存储用的偏好文件名（与音源文件分开存放）。 */
    private static final String PREFS = "coverflow_lx_playlist";
    private static final String KEY_SONGS = "songs";
    /** 歌单存储目录名（位于 files/ 下）：每份歌单一个文件。 */
    private static final String DIR_NAME = "playlists";
    /** 歌单文件的扩展名。 */
    private static final String FILE_SUFFIX = ".json";
    /** 导入曲目的 uri 协议：播放前需要先解析成 http(s)。 */
    public static final String SCHEME = "lxmc";
    /** {@link #addSongToPlaylist} 的返回值：已加入、已存在、失败、歌单已满。 */
    public static final int ADD_RESULT_ADDED = 1;
    public static final int ADD_RESULT_EXISTS = 0;
    public static final int ADD_RESULT_FAILED = -1;
    public static final int ADD_RESULT_FULL = -2;
    /** 单个歌单文件的大小上限，避免误选大文件把内存吃满。 */
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    /** 单次导入的歌曲数量上限。 */
    private static final int MAX_SONGS = 2000;

    /** 拆包（zip / 压缩 / base64）的最大嵌套层数。 */
    private static final int MAX_DEPTH = 3;
    /** JSON 递归遍历的最大深度（歌单本身可能嵌得比较深）。 */
    private static final int MAX_JSON_DEPTH = 12;
    /** 打印「遍历节点」日志的深度上限：只记录浅层，避免刷屏。 */
    private static final int LOG_DEPTH = 2;
    /** 打印「收集到歌曲」日志的条数上限。 */
    private static final int MAX_LOG_ENTRIES = 20;

    /** 导入过程的日志标签：`adb logcat -s LxPlaylist` 可看到逐层遍历与判定结果。 */
    private static final String TAG = "LxPlaylist";
    /** 歌单内容变化版本号：主界面据此重新合并导入曲目（包括下载后改为本地路径）。 */
    private static int contentVersion;
    /** 解析后的歌单列表缓存：避免每次取一首歌的 musicInfo 都重新扫描并解析全部歌单文件。 */
    private static int cachedPlaylistVersion = -1;
    private static List<Playlist> cachedPlaylists;
    private static int cachedEntryVersion = -1;
    private static List<Entry> cachedAllEntries;
    private static Map<String, Entry> cachedEntryIndex;

    private LxPlaylist() {
    }

    /** 歌单里的一首歌（元信息 + 音源需要的原始条目）。 */
    public static final class Entry {
        /** 原始条目：解析播放地址时原样回传给音源脚本。 */
        public final JSONObject info;
        /**
         * 摊平后的 musicInfo（hash / songmid / copyrightId 等字段在顶层）：
         * 取播放地址时交给音源的就是它，原始条目的字段藏在 meta 里。
         */
        public final JSONObject musicInfo;
        /** 去重用的键：平台 + 平台内 id（无法判断时退化为「歌名|歌手」）。 */
        public final String key;
        public final String title;
        public final String artist;
        public final String album;
        public final String source;
        public final String songId;
        public final long durationMs;

        Entry(JSONObject info) {
            LxSong song = new LxSong(info);
            this.info = info;
            this.musicInfo = song.musicInfo;
            this.title = song.title;
            this.artist = song.artist;
            this.album = song.album;
            this.durationMs = song.durationMs;
            this.source = song.source.length() > 0 ? song.source : normalizeSource(song.platform());
            // 先用「只出现在具体歌曲上」的强 id，再退到通用 id
            String id = audioId(info);
            if (id.length() == 0) {
                id = genericId(info);
            }
            // .lxmc 的 id 常带平台前缀（"wy_123456"）：剥离后才能交给音源解析地址，
            // 也才能让「wy_123456」与「123456」被判成同一首去重。
            id = LxSong.stripPrefix(id);
            // 歌单里没有平台 id 时退回用歌名当标识：地址里仍能还原出这首歌，
            // 解析播放地址时也不会因为「没有 id」而直接失败。
            this.songId = id.length() > 0 ? id : (title + "|" + artist);
            this.key = buildKey(source, this.songId, title, artist);
        }

        /** 变成封面流里的一首曲目（负数 id、临时 {@code lxmc://} 地址）。
         *
         * <p>如果这首已经下载，把本地 URI/路径写进 {@code resolvedUrl}；
         * 播放时优先使用本地文件，不再请求在线音源。</p> */
        public Track toTrack(Context context) {
            String name = title.length() == 0 ? context.getString(R.string.unknown_title) : title;
            String author = artist.length() == 0 ? context.getString(R.string.unknown_artist) : artist;
            // 掩掉符号位再取模：stableId 可能为负，直接取模会让 id 变成正数（与本地曲目撞车）
            long trackId = -100000L - ((stableId(toUri().toString()) & 0x7FFFFFFFFFFFFFFFL) % 900000L);
            Track track = new Track(trackId, name, author, album, -1L, durationMs, toUri(),
                    context.getString(R.string.lx_playlist_folder), true, true);
            String localPath = info.optString("localPath", "").trim();
            String localUri = info.optString("localUri", "").trim();
            if (localPath.length() > 0) {
                track.resolvedUrl = localPath;
            } else if (localUri.length() > 0) {
                track.resolvedUrl = localUri;
            }
            return track;
        }

        /** 是否已经下载到本地。 */
        public boolean isDownloaded() {
            return info.optString("localPath", "").length() > 0
                    || info.optString("localUri", "").length() > 0;
        }

        /** 这首歌在播放列表里的临时地址：{@code lxmc://song/<平台>/<id>}。 */
        Uri toUri() {
            return Uri.parse(SCHEME + "://song/" + Uri.encode(source) + "/" + Uri.encode(songId));
        }
    }

    // ------------------------------------------------------------------ 解析

    /**
     * 解析 {@code .lxmc} 文本，返回其中的全部歌曲（已按 {@link Entry#key} 去重）。
     * 无法解析时返回空列表。
     */
    public static List<Entry> parse(String text) {
        if (text == null) {
            return new ArrayList<Entry>();
        }
        return parseBytes(text.getBytes());
    }

    private static Object readJson(String text) {
        if (text == null || text.length() == 0) {
            return null;
        }
        char first = text.charAt(0);
        try {
            if (first == '[') {
                return new JSONArray(text);
            }
            if (first == '{') {
                return new JSONObject(text);
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    private static String decodeBase64(String text) {
        try {
            byte[] bytes = Base64.decode(text, Base64.DEFAULT);
            if (bytes == null || bytes.length == 0) {
                return null;
            }
            return new String(bytes, "UTF-8");
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 递归遍历整份 JSON，收集所有「像一首歌」的对象（最多 {@link #MAX_SONGS} 首）。 */
    private static void collect(Object node, Map<String, Entry> out, int depth, String path) {
        if (node == null || depth > MAX_JSON_DEPTH || out.size() >= MAX_SONGS) {
            return;
        }
        if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length() && out.size() < MAX_SONGS; i++) {
                collect(array.opt(i), out, depth + 1, path + "[" + i + "]");
            }
            return;
        }
        if (!(node instanceof JSONObject)) {
            return;
        }
        JSONObject object = (JSONObject) node;
        // 关键：只有「内部不再装着一组歌曲」的叶子节点才算一首歌。
        // 歌单根节点往往也带 name / id（例如 {"name":"我的歌单","id":"xx","songs":[...]}），
        // 以前会被直接判成一首歌，于是整份歌单只导入了 1 首。
        if (looksLikeSong(object) && !containsSongs(object, 0)) {
            Entry entry = new Entry(object);
            if (entry.key.length() > 0 && !out.containsKey(entry.key)) {
                out.put(entry.key, entry);
                logCollected(path, object, out.size());
            } else {
                Log.d(TAG, "重复歌曲已跳过：" + path + " key=" + entry.key);
            }
            return;
        }
        JSONArray names = object.names();
        if (names == null) {
            return;
        }
        if (depth <= LOG_DEPTH) {
            Log.d(TAG, "遍历节点 " + path + " keys=" + namesOf(object)
                    + (looksLikeSong(object) ? "（内部还有歌曲，继续向下）" : ""));
        }
        for (int i = 0; i < names.length() && out.size() < MAX_SONGS; i++) {
            String name = names.optString(i, "");
            collect(object.opt(name), out, depth + 1, path + "." + name);
        }
    }

    /**
     * 判断一个对象是不是「一首歌」。
     *
     * <p>比之前严格：除了歌名，还必须能定位到具体的音频 —— 有平台内的强 id
     * （songmid / hash / songId / musicId / copyrightId …），或带直链
     * （url / playUrl），或者「有平台代号 + 任意 id」。只有 {@code name + id}
     * 的父节点（歌单本身、账号信息等）不再被当成歌曲。</p>
     */
    private static boolean looksLikeSong(JSONObject object) {
        if (object == null || !hasTitle(object)) {
            return false;
        }
        if (audioId(object).length() > 0) {
            return true;
        }
        if (firstNonEmpty(object, "url", "playUrl", "src", "fileUrl").length() > 0) {
            return true;
        }
        // 洛雪歌单里常见的写法：{"name":"歌名","source":"wy","id":123}
        if (hasPlatform(object) && genericId(object).length() > 0) {
            return true;
        }
        // 最后兜底：有歌名 + 歌手的老式条目（没有 id / 直链）也收下，
        // 父级容器由 containsSongs 拦在外面，不会被误判成一首歌。
        return firstNonEmpty(object, "singer", "artist", "author", "singerName").length() > 0;
    }

    /** 这个对象内部是否还装着一组歌曲（歌单根节点、列表容器）。 */
    private static boolean containsSongs(JSONObject object, int depth) {
        if (object == null || depth > 3) {
            return false;
        }
        JSONArray names = object.names();
        if (names == null) {
            return false;
        }
        // 父节点自己的 id：如果子节点是「同一首歌」（id 相同，例如 meta 里的副本），
        // 就不能据此把父节点判成容器，否则这首歌本身会被漏掉。
        String parentId = audioId(object);
        for (int i = 0; i < names.length(); i++) {
            Object value = object.opt(names.optString(i, ""));
            if (value instanceof JSONArray) {
                JSONArray array = (JSONArray) value;
                for (int j = 0; j < array.length(); j++) {
                    Object item = array.opt(j);
                    if (item instanceof JSONObject && isDifferentSong((JSONObject) item, parentId)) {
                        return true;
                    }
                }
            } else if (value instanceof JSONObject) {
                JSONObject child = (JSONObject) value;
                if (isDifferentSong(child, parentId) && !containsSongs(child, depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 子节点是否是「另一首歌」：像歌，且 id 与父节点不同。 */
    private static boolean isDifferentSong(JSONObject child, String parentId) {
        if (!looksLikeSong(child)) {
            return false;
        }
        String childId = audioId(child);
        return parentId.length() == 0 || !parentId.equals(childId);
    }

    /** 歌名是否非空。 */
    private static boolean hasTitle(JSONObject object) {
        return firstNonEmpty(object, "name", "title", "songName").length() > 0;
    }

    /** 平台代号是否非空（source / sourceId / platform）。 */
    private static boolean hasPlatform(JSONObject object) {
        return firstNonEmpty(object, "source", "sourceId", "platform").length() > 0;
    }

    /** 平台内的强 id：这些字段只出现在「具体的一首歌」上。 */
    private static String audioId(JSONObject object) {
        String id = firstNonEmpty(object, "songmid", "songMid", "songId", "musicId",
                "copyrightId", "hash", "sqFileHash", "hqFileHash", "fileHash");
        if (id.length() == 0) {
            id = firstNonEmpty(object, "metadata_id", "metadataId", "media_mid", "mediaMid",
                    "mid", "rid");
        }
        if (id.length() == 0) {
            // 导入的歌单把酷狗的 hash、QQ 的 songId 等都放在 meta 里（例如
            // {"id":"kg_327856","meta":{"hash":"6E44…"}}），这里一并取到；
            // 取不到就会退化成「歌名|歌手」当标识，多首歌可能被去重成一首。
            JSONObject meta = object.optJSONObject("meta");
            if (meta != null) {
                id = firstNonEmpty(meta, "hash", "fileHash", "songmid", "songMid", "mid",
                        "media_mid", "metadata_id", "songId", "rid", "copyrightId");
            }
        }
        return id;
    }

    /** 通用 id：父节点（歌单本身）也常带，单独出现不足以判定为歌曲。 */
    private static String genericId(JSONObject object) {
        return firstNonEmpty(object, "id", "songid", "songId");
    }

    /** 对象的键名摘要（日志用，最多 8 个）。 */
    private static String namesOf(JSONObject object) {
        JSONArray names = object.names();
        if (names == null) {
            return "{}";
        }
        StringBuilder builder = new StringBuilder("{");
        int limit = Math.min(names.length(), 8);
        for (int i = 0; i < limit; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(names.optString(i, ""));
        }
        if (names.length() > limit) {
            builder.append(",…");
        }
        return builder.append('}').toString();
    }

    /** 打印一条「收集到歌曲」的日志（只记前 {@link #MAX_LOG_ENTRIES} 条，避免刷屏）。 */
    private static void logCollected(String path, JSONObject object, int total) {
        if (total > MAX_LOG_ENTRIES || !Log.isLoggable(TAG, Log.DEBUG)) {
            return;
        }
        Log.d(TAG, "收集到歌曲 #" + total + " 路径=" + path
                + " 歌名=" + firstNonEmpty(object, "name", "title", "songName")
                + " 平台=" + firstNonEmpty(object, "source", "sourceId", "platform")
                + " id=" + audioId(object));
    }

    // ------------------------------------------------------------------ 存储
    /** 一个已导入的歌单（每次导入都是一份独立歌单）。 */
    public static final class Playlist {
        public final long id;
        public final String name;
        public final long importedAt;
        public final List<Entry> entries;

        Playlist(long id, String name, long importedAt, List<Entry> entries) {
            this.id = id;
            this.name = name;
            this.importedAt = importedAt;
            this.entries = entries;
        }

        public int songCount() {
            return entries.size();
        }
    }

    /** 歌单存储目录：{@code files/playlists}，每份歌单一个文件。 */
    private static File dir(Context context) {
        File directory = new File(context.getApplicationContext().getFilesDir(), DIR_NAME);
        if (!directory.exists()) {
            directory.mkdirs();
        }
        return directory;
    }

    /** 全部已导入的歌单，按导入时间倒序（最新导入的排在最前）。 */
    public static List<Playlist> playlists(Context context) {
        migrateLegacy(context);
        if (cachedPlaylistVersion == contentVersion && cachedPlaylists != null) {
            return new ArrayList<Playlist>(cachedPlaylists);
        }
        List<Playlist> result = new ArrayList<Playlist>();
        File[] files = dir(context).listFiles();
        if (files == null) {
            cachedPlaylistVersion = contentVersion;
            cachedPlaylists = result;
            return result;
        }
        for (int i = 0; i < files.length; i++) {
            Playlist playlist = readPlaylist(files[i]);
            if (playlist != null) {
                result.add(playlist);
            }
        }
        Collections.sort(result, new PlaylistOrder());
        cachedPlaylistVersion = contentVersion;
        cachedPlaylists = result;
        return new ArrayList<Playlist>(result);
    }

    /** 排序：导入时间新的在前；同一毫秒内按 id 倒序。 */
    private static final class PlaylistOrder implements Comparator<Playlist> {
        @Override
        public int compare(Playlist first, Playlist second) {
            if (first.importedAt != second.importedAt) {
                return first.importedAt > second.importedAt ? -1 : 1;
            }
            if (first.id == second.id) {
                return 0;
            }
            return first.id > second.id ? -1 : 1;
        }
    }

    /**
     * 全部歌单的歌曲汇总（跨歌单按 {@link Entry#key} 去重，保持导入顺序）。
     */
    public static List<Entry> load(Context context) {
        return load(context, false);
    }

    /**
     * 参与封面流的歌单：按「选择要扫描的文件夹」里对每一份歌单的勾选过滤。
     *
     * <p>新导入的歌单默认勾选，只有被用户主动取消勾选的歌单才不显示。</p>
     */
    public static List<Playlist> enabledPlaylists(Context context) {
        List<Playlist> all = playlists(context);
        List<Playlist> result = new ArrayList<Playlist>(all.size());
        for (int i = 0; i < all.size(); i++) {
            Playlist playlist = all.get(i);
            if (PlayerPreferences.isPlaylistEnabled(context, playlist.id)) {
                result.add(playlist);
            }
        }
        return result;
    }

    /**
     * @param onlyEnabled true 时只汇总已在「选择要扫描的文件夹」里勾选的歌单（封面流用）
     */
    private static List<Entry> load(Context context, boolean onlyEnabled) {
        if (!onlyEnabled && cachedEntryVersion == contentVersion && cachedAllEntries != null) {
            return new ArrayList<Entry>(cachedAllEntries);
        }
        List<Playlist> lists = onlyEnabled ? enabledPlaylists(context) : playlists(context);
        Map<String, Entry> merged = new LinkedHashMap<String, Entry>();
        for (int i = 0; i < lists.size(); i++) {
            List<Entry> entries = lists.get(i).entries;
            for (int j = 0; j < entries.size() && merged.size() < MAX_SONGS; j++) {
                Entry entry = entries.get(j);
                if (!merged.containsKey(entry.key)) {
                    merged.put(entry.key, entry);
                }
            }
        }
        List<Entry> result = new ArrayList<Entry>(merged.values());
        if (!onlyEnabled) {
            cachedEntryVersion = contentVersion;
            cachedAllEntries = result;
            cachedEntryIndex = merged;
        }
        return new ArrayList<Entry>(result);
    }

    /** 读取一份歌单文件；文件损坏或不是歌单时返回 null。 */
    private static Playlist readPlaylist(File file) {
        if (file == null || !file.isFile() || !file.getName().endsWith(FILE_SUFFIX)) {
            return null;
        }
        String text = readText(file);
        if (text.length() == 0) {
            return null;
        }
        try {
            JSONObject root = new JSONObject(text);
            long id = root.optLong("id", idOf(file));
            long importedAt = root.optLong("importedAt", id);
            String name = root.optString("name", "");
            JSONArray songs = root.optJSONArray("songs");
            List<Entry> entries = new ArrayList<Entry>();
            if (songs != null) {
                for (int i = 0; i < songs.length(); i++) {
                    JSONObject info = songs.optJSONObject(i);
                    if (info != null) {
                        entries.add(new Entry(info));
                    }
                }
            }
            return new Playlist(id, name, importedAt, entries);
        } catch (Exception e) {
            Log.w(TAG, "歌单文件损坏，已忽略：" + file.getName(), e);
            return null;
        }
    }

    /** 由文件名（{@code <id>.json}）还原歌单 id。 */
    private static long idOf(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }
        try {
            return Long.parseLong(name);
        } catch (Exception e) {
            return 0L;
        }
    }

    /** 读文本文件；读不到时返回空串。 */
    private static String readText(File file) {
        InputStream stream = null;
        try {
            stream = new FileInputStream(file);
            byte[] bytes = readStream(stream, MAX_BYTES * 4);
            return bytes.length == 0 ? "" : new String(bytes, "UTF-8");
        } catch (Exception e) {
            Log.w(TAG, "读取歌单文件失败：" + file.getName(), e);
            return "";
        } finally {
            closeQuietly(stream);
        }
    }

    /** 写一份歌单文件（UTF-8 JSON）。 */
    private static boolean writePlaylist(File file, long id, String name, long importedAt,
                                       List<Entry> entries) {
        JSONArray songs = new JSONArray();
        for (int i = 0; i < entries.size(); i++) {
            songs.put(entries.get(i).info);
        }
        JSONObject root = new JSONObject();
        OutputStream stream = null;
        try {
            root.put("format", 1);
            root.put("id", id);
            root.put("name", name == null ? "" : name);
            root.put("importedAt", importedAt);
            root.put("songs", songs);
            stream = new FileOutputStream(file);
            stream.write(root.toString().getBytes("UTF-8"));
            stream.flush();
            return true;
        } catch (Exception e) {
            Log.w(TAG, "写歌单失败：" + file.getName(), e);
            file.delete();
            return false;
        } finally {
            closeQuietly(stream);
        }
    }

    /**
     * 旧版本把所有歌曲存在一个偏好键里：首次读取时迁移成一份歌单文件，
     * 让升级后的用户不会丢掉已导入的歌单。
     */
    private static void migrateLegacy(Context context) {
        SharedPreferences prefs = prefs(context);
        String raw = prefs.getString(KEY_SONGS, "");
        if (raw == null || raw.length() == 0) {
            return;
        }
        List<Entry> entries = new ArrayList<Entry>();
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject info = array.optJSONObject(i);
                if (info != null) {
                    entries.add(new Entry(info));
                }
            }
        } catch (Exception ignored) {
            // 旧数据损坏：直接丢弃，不影响其它功能
        }
        prefs.edit().remove(KEY_SONGS).apply();
        if (entries.isEmpty()) {
            return;
        }
        createPlaylist(context, entries, context.getString(R.string.lx_playlist_legacy_name));
    }

    /** 参与封面流的导入曲目数量（只统计已勾选的歌单）。 */
    public static int count(Context context) {
        return load(context, true).size();
    }

    /** 全部歌单的歌曲总数（不区分勾选状态，列表展示用）。 */
    public static int totalCount(Context context) {
        return load(context, false).size();
    }

    /** 已勾选歌单的歌曲在封面流里的曲目形式（没有导入过或全部取消勾选时为空列表）。 */
    public static List<Track> tracks(Context context) {
        List<Entry> entries = load(context, true);
        List<Track> tracks = new ArrayList<Track>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            tracks.add(entries.get(i).toTrack(context));
        }
        return tracks;
    }

    /**
     * 导入一份歌单文本：每次导入都会生成一份新的歌单。
     *
     * @return 本次导入的歌曲数量
     */
    public static int importText(Context context, String text) {
        return createPlaylist(context, parse(text), "");
    }

    /** 从其它平台链接导入时同时写入歌单名称。 */
    public static int importText(Context context, String text, String name) {
        return createPlaylist(context, parse(text), name);
    }

    /**
     * 导入一份歌单文件内容（字节）：纯 JSON、base64、gzip / zlib 压缩、zip 压缩包都能识别。
     *
     * @return 本次导入的歌曲数量
     */
    public static int importBytes(Context context, byte[] data) {
        return createPlaylist(context, parseBytes(data), playlistName(data));
    }

    /**
     * 把解析出的歌曲写成一份新的歌单：多次导入互不覆盖，各自独立。
     *
     * @return 写入的歌曲数量，失败时为 0
     */
    private static int createPlaylist(Context context, List<Entry> parsed, String name) {
        if (parsed == null || parsed.isEmpty()) {
            return 0;
        }
        Map<String, Entry> unique = new LinkedHashMap<String, Entry>();
        for (int i = 0; i < parsed.size() && unique.size() < MAX_SONGS; i++) {
            Entry entry = parsed.get(i);
            if (!unique.containsKey(entry.key)) {
                unique.put(entry.key, entry);
            }
        }
        List<Entry> entries = new ArrayList<Entry>(unique.values());
        if (entries.isEmpty()) {
            return 0;
        }
        long now = System.currentTimeMillis();
        long id = now;
        File file = new File(dir(context), id + FILE_SUFFIX);
        while (file.exists()) {
            id++;
            file = new File(dir(context), id + FILE_SUFFIX);
        }
        String label = name == null ? "" : name.trim();
        if (label.length() == 0) {
            label = context.getString(R.string.lx_playlist_default_name,
                    playlists(context).size() + 1);
        }
        if (!writePlaylist(file, id, label, now, entries)) {
            return 0;
        }
        contentVersion++;
        Log.d(TAG, "已保存歌单「" + label + "」：" + entries.size() + " 首 → " + file.getName());
        return entries.size();
    }

    /**
     * 新建一份空白歌单。
     *
     * @return 新歌单；写入失败返回 {@code null}
     */
    public static Playlist createEmptyPlaylist(Context context, String name) {
        if (context == null) {
            return null;
        }
        long now = System.currentTimeMillis();
        long id = now;
        File file = new File(dir(context), id + FILE_SUFFIX);
        while (file.exists()) {
            id++;
            file = new File(dir(context), id + FILE_SUFFIX);
        }
        String label = name == null ? "" : name.trim();
        if (label.length() == 0) {
            label = context.getString(R.string.lx_playlist_default_name,
                    playlists(context).size() + 1);
        }
        List<Entry> entries = new ArrayList<Entry>();
        if (!writePlaylist(file, id, label, now, entries)) {
            return null;
        }
        contentVersion++;
        Log.d(TAG, "已新建空白歌单「" + label + "」id=" + id);
        return new Playlist(id, label, now, entries);
    }

    /**
     * 把一首在线搜索/导入的歌曲加入指定歌单。
     *
     * @return {@link #ADD_RESULT_ADDED}、{@link #ADD_RESULT_EXISTS}、
     *         {@link #ADD_RESULT_FULL} 或 {@link #ADD_RESULT_FAILED}
     */
    public static int addSongToPlaylist(Context context, long playlistId, JSONObject info) {
        if (context == null || info == null) {
            return ADD_RESULT_FAILED;
        }
        File file = new File(dir(context), playlistId + FILE_SUFFIX);
        Playlist playlist = readPlaylist(file);
        if (playlist == null) {
            return ADD_RESULT_FAILED;
        }
        if (playlist.entries.size() >= MAX_SONGS) {
            return ADD_RESULT_FULL;
        }
        Entry entry = new Entry(info);
        if (entry.title.length() == 0 || entry.key.length() == 0) {
            return ADD_RESULT_FAILED;
        }
        for (int i = 0; i < playlist.entries.size(); i++) {
            if (entry.key.equals(playlist.entries.get(i).key)) {
                return ADD_RESULT_EXISTS;
            }
        }
        playlist.entries.add(entry);
        if (!writePlaylist(file, playlist.id, playlist.name, playlist.importedAt,
                playlist.entries)) {
            return ADD_RESULT_FAILED;
        }
        contentVersion++;
        Log.d(TAG, "已向歌单「" + playlist.name + "」添加：" + entry.title);
        return ADD_RESULT_ADDED;
    }

    /**
     * 批量把歌曲加入另一份歌单：只读写一次文件，避免逐首添加时重复 IO。
     *
     * @return {@code {added, exists, failed, full}} 四项计数
     */
    public static int[] addSongsToPlaylist(Context context, long playlistId, List<Entry> songs) {
        int[] result = new int[] {0, 0, 0, 0};
        if (context == null || songs == null || songs.isEmpty()) {
            result[2] = songs == null ? 0 : songs.size();
            return result;
        }
        File file = new File(dir(context), playlistId + FILE_SUFFIX);
        Playlist playlist = readPlaylist(file);
        if (playlist == null) {
            result[2] = songs.size();
            return result;
        }
        Set<String> keys = new HashSet<String>();
        for (int i = 0; i < playlist.entries.size(); i++) {
            keys.add(playlist.entries.get(i).key);
        }
        List<Entry> addedEntries = new ArrayList<Entry>();
        for (int i = 0; i < songs.size(); i++) {
            Entry entry = songs.get(i);
            if (entry == null || entry.title.length() == 0 || entry.key.length() == 0) {
                result[2]++;
                continue;
            }
            if (playlist.entries.size() + addedEntries.size() >= MAX_SONGS) {
                result[3]++;
                continue;
            }
            if (!keys.add(entry.key)) {
                result[1]++;
                continue;
            }
            addedEntries.add(entry);
            result[0]++;
        }
        if (!addedEntries.isEmpty()) {
            playlist.entries.addAll(addedEntries);
            if (!writePlaylist(file, playlist.id, playlist.name, playlist.importedAt,
                    playlist.entries)) {
                result[2] += result[0];
                result[0] = 0;
            } else {
                contentVersion++;
                Log.d(TAG, "已向歌单「" + playlist.name + "」批量添加 " + result[0] + " 首");
            }
        }
        return result;
    }

    /**
     * 重命名一份歌单；只改名字，歌曲与导入时间保持不变。
     */
    public static boolean renamePlaylist(Context context, long playlistId, String name) {
        if (context == null) {
            return false;
        }
        String label = name == null ? "" : name.trim();
        if (label.length() == 0) {
            return false;
        }
        File file = new File(dir(context), playlistId + FILE_SUFFIX);
        Playlist playlist = readPlaylist(file);
        if (playlist == null) {
            return false;
        }
        if (label.equals(playlist.name)) {
            return true;
        }
        if (!writePlaylist(file, playlist.id, label, playlist.importedAt, playlist.entries)) {
            return false;
        }
        Log.d(TAG, "已重命名歌单 id=" + playlist.id + " → 「" + label + "」");
        return true;
    }

    /** 取指定 id 的歌单；不存在时返回 {@code null}。 */
    public static Playlist getPlaylist(Context context, long id) {
        if (context == null) {
            return null;
        }
        List<Playlist> lists = playlists(context);
        for (int i = 0; i < lists.size(); i++) {
            if (lists.get(i).id == id) return lists.get(i);
        }
        return null;
    }

    /** 歌单内容版本号；每次写入/删除都会变化。 */
    public static int contentVersion() {
        return contentVersion;
    }

    /** 高级恢复复制歌单文件后调用，清掉列表与歌曲索引缓存。 */
    public static void invalidate() {
        contentVersion++;
    }

    /** 从歌单里批量删除歌曲；只移除记录，不删除已下载文件。 */
    public static int removeEntries(Context context, long playlistId, Set<String> keys) {
        if (context == null || keys == null || keys.isEmpty()) {
            return 0;
        }
        File file = new File(dir(context), playlistId + FILE_SUFFIX);
        Playlist playlist = readPlaylist(file);
        if (playlist == null) {
            return 0;
        }
        int removed = 0;
        for (int i = playlist.entries.size() - 1; i >= 0; i--) {
            Entry entry = playlist.entries.get(i);
            if (keys.contains(entry.key)) {
                playlist.entries.remove(i);
                removed++;
            }
        }
        if (removed > 0) {
            writePlaylist(file, playlist.id, playlist.name, playlist.importedAt,
                    playlist.entries);
            contentVersion++;
        }
        return removed;
    }

    /** 把下载完成的本地 URI / 路径写进歌单条目，播放时不再请求在线地址。 */
    public static boolean setEntryLocal(Context context, long playlistId, String entryKey,
            String localUri, String localPath) {
        if (context == null || entryKey == null) {
            return false;
        }
        File file = new File(dir(context), playlistId + FILE_SUFFIX);
        Playlist playlist = readPlaylist(file);
        if (playlist == null) {
            return false;
        }
        for (int i = 0; i < playlist.entries.size(); i++) {
            Entry entry = playlist.entries.get(i);
            if (!entryKey.equals(entry.key)) {
                continue;
            }
            try {
                if (localUri != null && localUri.length() > 0) {
                    entry.info.put("localUri", localUri);
                }
                if (localPath != null && localPath.length() > 0) {
                    entry.info.put("localPath", localPath);
                }
            } catch (Exception e) {
                return false;
            }
            if (writePlaylist(file, playlist.id, playlist.name, playlist.importedAt,
                    playlist.entries)) {
                contentVersion++;
                return true;
            }
            return false;
        }
        return false;
    }

    /**
     * 把一份歌单导出为洛雪音乐可导入的 {@code playListPart_v2} JSON。
     *
     * @return 纯 JSON 文本；歌单不存在时返回 {@code null}
     */
    public static String exportLxmc(Context context, long playlistId) {
        Playlist playlist = getPlaylist(context, playlistId);
        if (playlist == null || context == null) {
            return null;
        }
        try {
            JSONObject root = new JSONObject();
            root.put("type", "playListPart_v2");
            JSONObject data = new JSONObject();
            String playlistName = playlist.name == null ? "" : playlist.name.trim();
            if (playlistName.length() == 0) {
                playlistName = "CoverFlow 导出歌单";
            }
            data.put("name", playlistName);
            data.put("id", "local_" + playlist.id);
            data.put("source", "local");
            JSONArray list = new JSONArray();
            for (int i = 0; i < playlist.entries.size(); i++) {
                Entry entry = playlist.entries.get(i);
                // 只导出能在洛雪里重新解析的网络歌曲；纯本地条目没有平台标识
                Track track = entry.toTrack(context);
                if (!track.online && !track.imported) {
                    continue;
                }
                String source = normalizeSource(entry.source);
                if (source.length() == 0) {
                    source = normalizeSource(entry.musicInfo.optString("source", ""));
                }
                if (!isExportSource(source)) {
                    continue;
                }
                String title = entry.title == null ? "" : entry.title.trim();
                String singer = entry.artist == null ? "" : entry.artist.trim();
                String songId = entry.songId == null ? "" : entry.songId.trim();
                // 没有平台强 id（只退化成「歌名|歌手」）的条目不导出
                if (title.length() == 0 || songId.length() == 0 || songId.indexOf('|') >= 0) {
                    continue;
                }

                String songmid = entry.musicInfo.optString("songmid", "").trim();
                if (songmid.length() == 0) {
                    songmid = entry.musicInfo.optString("songId", "").trim();
                }
                if (songmid.length() == 0 && !"kg".equals(source)) {
                    songmid = songId;
                }
                String hash = entry.musicInfo.optString("hash", "").trim();
                if (hash.length() == 0 && "kg".equals(source)) {
                    hash = songId;
                }
                // 洛雪必需：酷狗必须有 hash，其它平台必须有 songmid
                if ("kg".equals(source)) {
                    if (hash.length() == 0) {
                        continue;
                    }
                } else if (songmid.length() == 0) {
                    continue;
                }
                // 网易云 id 必须是纯数字，避免导出后无法定位
                if ("wy".equals(source) && !isDigits(songmid)) {
                    continue;
                }

                JSONObject item = new JSONObject();
                item.put("id", source + "_" + songId);
                item.put("name", title);
                item.put("singer", singer);
                item.put("source", source);
                item.put("interval", formatInterval(entry.durationMs));

                JSONObject meta = new JSONObject();
                JSONObject rawMeta = entry.info.optJSONObject("meta");
                if (rawMeta != null) {
                    JSONArray names = rawMeta.names();
                    if (names != null) {
                        for (int k = 0; k < names.length(); k++) {
                            String key = names.optString(k, "");
                            Object value = key.length() == 0 ? null : rawMeta.opt(key);
                            if (value != null) {
                                meta.put(key, value);
                            }
                        }
                    }
                }
                if (songmid.length() > 0) {
                    meta.put("songmid", songmid);
                    meta.put("songId", songmid);
                }
                if (entry.album != null && entry.album.length() > 0) {
                    meta.put("albumName", entry.album);
                }
                if (hash.length() > 0) {
                    meta.put("hash", hash);
                }
                String copyrightId = entry.musicInfo.optString("copyrightId", "").trim();
                if (copyrightId.length() > 0) {
                    meta.put("copyrightId", copyrightId);
                }
                String albumId = entry.musicInfo.optString("albumId", "").trim();
                if (albumId.length() == 0) {
                    albumId = entry.info.optString("album_id", "").trim();
                }
                if (albumId.length() > 0) {
                    meta.put("albumId", albumId);
                }
                String mediaMid = entry.musicInfo.optString("media_mid", "").trim();
                if (mediaMid.length() == 0) {
                    mediaMid = entry.musicInfo.optString("mediaMid", "").trim();
                }
                if (mediaMid.length() > 0) {
                    meta.put("media_mid", mediaMid);
                }
                item.put("meta", meta);
                list.put(item);
            }
            if (list.length() == 0) {
                return null;
            }
            data.put("list", list);
            root.put("data", data);
            return root.toString();
        } catch (Exception e) {
            Log.w(TAG, "导出歌单失败 id=" + playlistId, e);
            return null;
        }
    }

    private static boolean isExportSource(String source) {
        return "wy".equals(source) || "tx".equals(source) || "kg".equals(source)
                || "kw".equals(source) || "mg".equals(source);
    }

    private static boolean isDigits(String value) {
        if (value == null || value.length() == 0) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /** 毫秒 → {@code mm:ss}。 */
    private static String formatInterval(long durationMs) {
        long totalSeconds = Math.max(0L, durationMs / 1000L);
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds);
    }

    /** 删除一份歌单（只移除导入记录，不会删除已下载到本地的文件）。 */
    public static boolean removePlaylist(Context context, long id) {
        File file = new File(dir(context), id + FILE_SUFFIX);
        boolean removed = file.isFile() && file.delete();
        if (removed) {
            contentVersion++;
            Log.d(TAG, "已删除歌单 id=" + id);
        }
        return removed;
    }

    /** 清空全部已导入的歌单。 */
    public static void clear(Context context) {
        File[] files = dir(context).listFiles();
        if (files != null) {
            for (int i = 0; i < files.length; i++) {
                files[i].delete();
            }
        }
        contentVersion++;
        prefs(context).edit().remove(KEY_SONGS).apply();
    }

    /** 读取歌单文件时的字节上限。 */
    public static int maxBytes() {
        return MAX_BYTES;
    }

    /** 从歌单文件里取歌单名（取不到时返回空串，由调用方生成默认名）。 */
    private static String playlistName(byte[] data) {
        return nameFromRoot(rootOf(data, 0));
    }

    /** 拆包（文本 / base64 / 压缩 / zip）后取最外层的 JSON 根对象。 */
    private static Object rootOf(byte[] data, int depth) {
        if (data == null || data.length == 0 || depth > MAX_DEPTH) {
            return null;
        }
        String text = decodeText(data);
        if (text != null) {
            Object root = readJson(text);
            if (root != null) {
                return root;
            }
            byte[] raw = decodeBase64Bytes(text);
            if (raw != null) {
                Object decoded = rootOf(raw, depth + 1);
                if (decoded != null) {
                    return decoded;
                }
            }
        }
        byte[] inflated = inflate(data);
        if (inflated != null && inflated.length > 0) {
            Object root = rootOf(inflated, depth + 1);
            if (root != null) {
                return root;
            }
        }
        return zipRoot(data, depth);
    }

    /** zip 容器：取第一个能解析成 JSON 的条目。 */
    private static Object zipRoot(byte[] data, int depth) {
        if (!isZip(data)) {
            return null;
        }
        ZipInputStream zip = null;
        try {
            zip = new ZipInputStream(new ByteArrayInputStream(data));
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                byte[] content = readStream(zip, MAX_BYTES);
                Object root = rootOf(content, depth + 1);
                if (root != null) {
                    return root;
                }
            }
        } catch (Exception ignored) {
            // 不是 zip 或条目损坏：交给上层继续尝试其它容器
        } finally {
            closeQuietly(zip);
        }
        return null;
    }

    /** 根节点里的歌单名：只有容器（不是单曲）才取，避免把歌名当成歌单名。 */
    private static String nameFromRoot(Object root) {
        if (!(root instanceof JSONObject)) {
            return "";
        }
        JSONObject object = (JSONObject) root;
        if (looksLikeSong(object)) {
            return "";
        }
        return firstNonEmpty(object, "name", "title", "playlistName", "listName",
                "sheetName", "playlistname");
    }

    // ------------------------------------------------------------------ 播放辅助

    /** 是否是「从 LX 歌单导入、播放前需要解析地址」的曲目。 */
    public static boolean isPlaylistTrack(Track track) {
        return track != null && track.imported;
    }

    /**
     * 从 {@code lxmc://song/<平台>/<id>} 取出平台代号（wy / tx / kg / kw / mg）。
     *
     * <p>歌单条目里偶尔不写 {@code source}，取封面 / 歌词时用它兜底。</p>
     */
    public static String platformOf(Track track) {
        if (track == null || track.uri == null || !SCHEME.equals(track.uri.getScheme())) {
            return "";
        }
        List<String> segments = track.uri.getPathSegments();
        if (segments == null || segments.size() < 2) {
            return "";
        }
        return normalizeSource(segments.get(0));
    }

    /** 取出某首导入曲目的原始条目（解析播放地址时回传给音源）；找不到时返回 null。 */
    public static JSONObject infoFor(Context context, Track track) {
        if (track == null || track.uri == null) {
            return null;
        }
        String key = keyFromUri(track.uri);
        if (key.length() == 0) {
            return null;
        }
        List<Entry> entries = load(context);
        if (cachedEntryVersion != contentVersion || cachedEntryIndex == null) {
            cachedEntryVersion = contentVersion;
            cachedEntryIndex = new LinkedHashMap<String, Entry>();
            for (int i = 0; i < entries.size(); i++) {
                cachedEntryIndex.put(entries.get(i).key, entries.get(i));
            }
        }
        Entry entry = cachedEntryIndex.get(key);
        if (entry != null) {
            JSONObject musicInfo = entry.musicInfo;
            Log.d(TAG, "解析前原始条目 key=" + key + " data=" + entry.info);
            Log.d(TAG, "解析前剥离后 key=" + key
                    + " id=" + LxSong.stripPrefix(musicInfo.optString("id", ""))
                    + " songmid=" + LxSong.stripPrefix(musicInfo.optString("songmid", ""))
                    + " hash=" + LxSong.stripPrefix(musicInfo.optString("hash", ""))
                    + " musicInfo=" + musicInfo);
            return musicInfo;
        }
        return null;
    }

    /**
     * 解析成功后把导入曲目换成可播放的在线曲目（保留 id、标题等信息，带着
     * {@link Track#imported} 标记）。
     *
     * <p>播放直链只存进 {@link Track#resolvedUrl}，<b>不替换</b>原始的
     * {@code lxmc://} uri：歌单标识要留着，否则同一首歌再次播放时
     * {@link #infoFor(Context, Track)} 无法定位歌单条目，会提示
     * 「歌单里已找不到这首歌曲的信息」。</p>
     */
    public static Track resolvedTrack(Track source, String url) {
        if (source == null || url == null || url.length() == 0) {
            return source;
        }
        Uri uri;
        try {
            uri = Uri.parse(url);
        } catch (Exception e) {
            return source;
        }
        if (uri.getScheme() == null) {
            return source;
        }
        Track resolved = new Track(source.id, source.title, source.artist, source.album,
                source.albumId, source.durationMs, source.uri, source.folder, true, true);
        resolved.resolvedUrl = url;
        return resolved;
    }

    /** 从 {@code lxmc://song/<平台>/<id>} 还原出 {@link Entry#key}。 */
    private static String keyFromUri(Uri uri) {
        if (uri == null || !SCHEME.equals(uri.getScheme())) {
            return "";
        }
        List<String> segments = uri.getPathSegments();
        if (segments == null || segments.size() < 2) {
            return "";
        }
        String source = segments.get(0);
        String id = segments.get(1);
        return buildKey(normalizeSource(source), id, "", "");
    }

    // ------------------------------------------------------------------ 工具

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String buildKey(String source, String id, String title, String artist) {
        if (id != null && id.length() > 0) {
            return source + "#" + id;
        }
        return "t#" + title + "|" + artist;
    }

    /**
     * 由地址算出稳定的 64 位散列（FNV-1a），用于生成曲目的负数 id。
     *
     * <p>{@code String.hashCode()} 只有 32 位，上千首歌时取模到 90 万很容易撞车，
     * 撞车会让两首歌共用同一个 id（定位、去重都会错），所以改用 64 位散列。<\/p>
     */
    private static long stableId(String text) {
        long hash = 0xCBF29CE484222325L;
        if (text != null) {
            for (int i = 0; i < text.length(); i++) {
                hash ^= text.charAt(i);
                hash *= 0x100000001B3L;
            }
        }
        return hash;
    }

    /** 平台代号统一成 LX 音源认识的写法（网易云 wx/wy 等差异一并处理）。 */
    private static String normalizeSource(String source) {
        String value = source == null ? "" : source.trim().toLowerCase();
        if ("netease".equals(value)) {
            return "wy";
        }
        if ("qq".equals(value)) {
            return "tx";
        }
        if ("migu".equals(value)) {
            return "mg";
        }
        if ("kugou".equals(value)) {
            return "kg";
        }
        if ("kuwo".equals(value)) {
            return "kw";
        }
        if ("tencent".equals(value)) {
            return "tx";
        }
        if ("163".equals(value)) {
            return "wy";
        }
        return value;
    }

    private static String firstNonEmpty(JSONObject object, String first, String second) {
        String value = pick(object, first);
        return value.length() == 0 ? pick(object, second) : value;
    }

    private static String firstNonEmpty(JSONObject object, String first, String second, String third) {
        String value = firstNonEmpty(object, first, second);
        return value.length() == 0 ? pick(object, third) : value;
    }

    private static String firstNonEmpty(JSONObject object, String first, String second, String third,
                                        String fourth) {
        String value = firstNonEmpty(object, first, second, third);
        return value.length() == 0 ? pick(object, fourth) : value;
    }

    private static String firstNonEmpty(JSONObject object, String first, String second, String third,
                                        String fourth, String fifth) {
        String value = firstNonEmpty(object, first, second, third, fourth);
        return value.length() == 0 ? pick(object, fifth) : value;
    }

    private static String firstNonEmpty(JSONObject object, String first, String second, String third,
                                        String fourth, String fifth, String sixth) {
        String value = firstNonEmpty(object, first, second, third, fourth, fifth);
        return value.length() == 0 ? pick(object, sixth) : value;
    }

    private static String firstNonEmpty(JSONObject object, String first, String second, String third,
                                        String fourth, String fifth, String sixth, String seventh) {
        String value = firstNonEmpty(object, first, second, third, fourth, fifth, sixth);
        return value.length() == 0 ? pick(object, seventh) : value;
    }

    private static String firstNonEmpty(JSONObject object, String first, String second, String third,
                                        String fourth, String fifth, String sixth, String seventh,
                                        String eighth) {
        String value = firstNonEmpty(object, first, second, third, fourth, fifth, sixth, seventh);
        return value.length() == 0 ? pick(object, eighth) : value;
    }

    private static String firstNonEmpty(JSONObject object, String first, String second, String third,
                                        String fourth, String fifth, String sixth, String seventh,
                                        String eighth, String ninth) {
        String value = firstNonEmpty(object, first, second, third, fourth, fifth, sixth, seventh, eighth);
        return value.length() == 0 ? pick(object, ninth) : value;
    }

    private static String firstNonEmpty(JSONObject object, String first, String second, String third,
                                        String fourth, String fifth, String sixth, String seventh,
                                        String eighth, String ninth, String tenth) {
        String value = firstNonEmpty(object, first, second, third, fourth, fifth, sixth, seventh,
                eighth, ninth);
        return value.length() == 0 ? pick(object, tenth) : value;
    }

    private static String pick(JSONObject object, String key) {
        if (object == null || key == null) {
            return "";
        }
        String value = object.optString(key, "");
        return value == null ? "" : value.trim();
    }

    /**
     * 解析 {@code .lxmc} 文件内容（字节），返回其中的全部歌曲。
     *
     * <p>洛雪音乐不同版本导出的容器不一样：纯 JSON、base64 包一层 JSON、gzip / zlib 压缩的
     * JSON、装着 JSON 的 zip。这里逐层尝试，直到解析出歌曲为止。</p>
     */
    public static List<Entry> parseBytes(byte[] data) {
        Map<String, Entry> result = new LinkedHashMap<String, Entry>();
        collectBytes(data, result, 0);
        return new ArrayList<Entry>(result.values());
    }

    /** 递归拆包：文本 JSON → base64 → gzip / zlib → zip，最多嵌套 {@link #MAX_DEPTH} 层。 */
    private static void collectBytes(byte[] data, Map<String, Entry> out, int depth) {
        if (data == null || data.length == 0 || depth > MAX_DEPTH || out.size() >= MAX_SONGS) {
            return;
        }
        String text = decodeText(data);
        if (text != null) {
            Object root = readJson(text);
            if (root != null) {
                Log.d(TAG, "JSON 解析成功，开始遍历：" + text.length() + " 字符");
                collect(root, out, 0, "$");
                Log.d(TAG, "JSON 遍历完成，收集到 " + out.size() + " 首");
                return;
            }
            String decoded = decodeBase64(text);
            if (decoded != null) {
                collectBytes(decoded.getBytes(), out, depth + 1);
                if (out.size() > 0) {
                    return;
                }
            }
            byte[] raw = decodeBase64Bytes(text);
            if (raw != null) {
                collectBytes(raw, out, depth + 1);
                if (out.size() > 0) {
                    return;
                }
            }
        }
        byte[] inflated = inflate(data);
        if (inflated != null && inflated.length > 0) {
            collectBytes(inflated, out, depth + 1);
            if (out.size() > 0) {
                return;
            }
        }
        collectZip(data, out, depth);
    }

    /** zip 容器：逐个条目按同样规则拆包。 */
    private static void collectZip(byte[] data, Map<String, Entry> out, int depth) {
        if (!isZip(data)) {
            return;
        }
        ZipInputStream zip = null;
        try {
            zip = new ZipInputStream(new ByteArrayInputStream(data));
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory() || out.size() >= MAX_SONGS) {
                    continue;
                }
                byte[] content = readStream(zip, MAX_BYTES);
                if (content.length > 0) {
                    collectBytes(content, out, depth + 1);
                }
            }
        } catch (Exception ignored) {
            // 不是 zip 或条目损坏：忽略，界面会给出诊断信息
        } finally {
            closeQuietly(zip);
        }
    }

    /** 读满一个流（最多 limit 字节）；读不到时返回空数组。 */
    private static byte[] readStream(InputStream stream, int limit) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int total = 0;
        try {
            int read;
            while ((read = stream.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
                total += read;
                if (total >= limit) {
                    break;
                }
            }
        } catch (Exception ignored) {
            return new byte[0];
        }
        return buffer.toByteArray();
    }

    /** gzip / zlib 解压；不是压缩数据时返回 null。 */
    private static byte[] inflate(byte[] data) {
        if (!isCompressed(data)) {
            return null;
        }
        InputStream stream = null;
        try {
            boolean gzip = (data[0] & 0xFF) == 0x1F && (data[1] & 0xFF) == 0x8B;
            stream = gzip
                    ? new GZIPInputStream(new ByteArrayInputStream(data))
                    : new InflaterInputStream(new ByteArrayInputStream(data));
            byte[] result = readStream(stream, MAX_BYTES);
            return result.length == 0 ? null : result;
        } catch (Exception ignored) {
            return null;
        } finally {
            closeQuietly(stream);
        }
    }

    /** 是否是 gzip / zlib 压缩数据的文件头。 */
    private static boolean isCompressed(byte[] data) {
        if (data == null || data.length < 2) {
            return false;
        }
        int first = data[0] & 0xFF;
        int second = data[1] & 0xFF;
        if (first == 0x1F && second == 0x8B) {
            return true;
        }
        return first == 0x78 && (second == 0x01 || second == 0x5E
                || second == 0x9C || second == 0xDA);
    }

    /** 是否是 zip 压缩包（文件头是 PK）。 */
    private static boolean isZip(byte[] data) {
        if (data == null || data.length < 4) {
            return false;
        }
        return (data[0] & 0xFF) == 0x50 && (data[1] & 0xFF) == 0x4B
                && ((data[2] & 0xFF) == 0x03 || (data[2] & 0xFF) == 0x05);
    }

    /** 前 512 字节里出现 NUL 就当二进制处理。 */
    private static boolean isBinary(byte[] data) {
        int limit = Math.min(512, data.length);
        for (int i = 0; i < limit; i++) {
            if (data[i] == 0) {
                return true;
            }
        }
        return false;
    }

    /** 把字节解成文本（识别 UTF-8 / UTF-16 BOM）；二进制或压缩数据返回 null。 */
    private static String decodeText(byte[] data) {
        if (data == null || data.length == 0) {
            return null;
        }
        int offset = 0;
        String charset = "UTF-8";
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF
                && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            offset = 3;
        } else if (data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            offset = 2;
            charset = "UTF-16LE";
        } else if (data.length >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
            offset = 2;
            charset = "UTF-16BE";
        } else if (isZip(data) || isCompressed(data) || isBinary(data)) {
            return null;
        }
        try {
            return new String(data, offset, data.length - offset, charset).trim();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static byte[] decodeBase64Bytes(String text) {
        try {
            byte[] bytes = Base64.decode(text, Base64.DEFAULT);
            return bytes == null || bytes.length == 0 ? null : bytes;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 导入失败时的诊断信息：大小 + 开头字节 + 判断出的容器类型。 */
    public static String describe(byte[] data) {
        if (data == null || data.length == 0) {
            return "空文件";
        }
        StringBuilder builder = new StringBuilder();
        builder.append("文件 ").append(data.length).append(" 字节，开头 ");
        int count = Math.min(8, data.length);
        for (int i = 0; i < count; i++) {
            builder.append(String.format("%02X ", data[i] & 0xFF));
        }
        String text = decodeText(data);
        if (text != null && text.length() > 0) {
            String head = text.length() > 60 ? text.substring(0, 60) : text;
            builder.append("（文本：").append(head.replace('\n', ' ')).append("）");
        } else if (isZip(data)) {
            builder.append("（zip 压缩包）");
        } else if (isCompressed(data)) {
            builder.append("（gzip / zlib 压缩数据）");
        }
        return builder.toString();
    }

    /** 关闭流，忽略异常。 */
    private static void closeQuietly(InputStream stream) {
        if (stream == null) {
            return;
        }
        try {
            stream.close();
        } catch (Exception ignored) {
        }
    }

    /** 关闭输出流，忽略异常。 */
    private static void closeQuietly(OutputStream stream) {
        if (stream == null) {
            return;
        }
        try {
            stream.close();
        } catch (Exception ignored) {
        }
    }
}
