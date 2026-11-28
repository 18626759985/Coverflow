package wza.Cover.flow;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;
import android.util.Log;

import java.util.Locale;

/**
 * 一条 LX 音源的搜索结果。
 *
 * <p>音源返回的字段各家不同，这里兼容常见的几种命名，并且保留原始 JSON：
 * 取播放地址时要把整条信息原样回传给音源脚本（{@code musicInfo}），
 * 少一个字段音源就可能无法解析。</p>
 */
public final class LxSong {

    /** 日志标签：排查「id 带平台前缀 / 缺少 hash」导致的解析失败时用。 */
    private static final String TAG = "LxSong";
    /** 平台前缀：用于把 {@code wy_123456} 这类 id 还原成 {@code 123456}。 */
    private static final String[] ID_PREFIXES = {
            "wy", "tx", "kg", "kw", "mg", "netease", "qq", "kugou", "kuwo", "migu", "163"
    };
    /** 音源返回的原始条目，取播放地址时原样回传。 */
    public final JSONObject info;
    /**
     * 对齐 LX 规范的 {@code musicInfo}：平台代号与 {@code hash / songmid / copyrightId / songId}
     * 等字段被提到**顶层**。
     *
     * <p>导入的 .lxmc 里这些字段常被包在 {@code meta} 之下（例如酷狗歌曲
     * {@code {"id":"kg_327856","meta":{"hash":"6E44…"}}}），而音源脚本只读顶层字段；
     * 不摊平就会报「缺少酷狗歌曲 hash」。取播放地址时应把本对象交给音源。 </p>
     */
    public final JSONObject musicInfo;
    public final String title;
    public final String artist;
    public final String album;
    /** 平台代号（wy / tx / kg / kw / mg）。 */
    public final String source;
    /** 平台内的歌曲标识（酷狗为 hash、QQ 为 songmid、酷我为 rid…）；拿不到时为空串。 */
    public final String songId;
    /** 酷狗等平台的音频 hash（已从 meta / meta.qualitys 里取到）。 */
    public final String hash;
    /** QQ 音乐的 songmid（已从 meta 里取到）。 */
    public final String songmid;
    /** 咪咕等平台的版权 id。 */
    public final String copyrightId;
    /** 时长（毫秒）；音源没给时为 0。 */
    public final long durationMs;

    public LxSong(JSONObject info) {
        this.info = info;
        this.musicInfo = normalize(info);
        this.title = firstNonEmpty(musicInfo, "name", "title", "songName");
        this.artist = firstNonEmpty(musicInfo, "singer", "artist", "author", "singerName");
        this.album = firstNonEmpty(musicInfo, "albumName", "album", "albumTitle");
        this.durationMs = parseDuration(musicInfo);
        this.source = firstNonEmpty(musicInfo, "source", "sourceId", "platform");
        this.hash = pick(musicInfo, "hash");
        this.songmid = pick(musicInfo, "songmid");
        this.copyrightId = pick(musicInfo, "copyrightId");
        String id = songmid.length() > 0 ? songmid : hash;
        if (id.length() == 0) {
            id = copyrightId;
        }
        if (id.length() == 0) {
            id = firstNonEmpty(musicInfo, "songId", "rid", "id");
        }
        this.songId = id;
    }

    /** 是否是 DJ / Live / 翻唱等同名替代版本。 */
    public static boolean isSuspiciousVersion(String title, String album) {
        String text = ((title == null ? "" : title) + " "
                + (album == null ? "" : album)).toLowerCase(java.util.Locale.US);
        String[] markers = {"dj", "remix", "live", "cover", "翻唱", "伴奏",
                "片段", "试听", "抖音", "热播", "女声版", "男声版", "纯音乐"};
        for (int i = 0; i < markers.length; i++) {
            if (text.contains(markers[i])) return true;
        }
        return false;
    }

    /** 列表项文案：曲名 + 艺术家（+ 时长）。 */
    public String label(Context context) {
        String name = title.length() == 0 ? context.getString(R.string.unknown_title) : title;
        String author = artist.length() == 0 ? context.getString(R.string.unknown_artist) : artist;
        if (durationMs <= 0L) {
            return name + " · " + author;
        }
        long totalSeconds = durationMs / 1000L;
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        String time = minutes + ":" + (seconds < 10L ? "0" + seconds : String.valueOf(seconds));
        return name + " · " + author + "  (" + time + ")";
    }

    /** 音源里标识平台的字段（部分音源叫 source，部分叫 sourceId）。 */
    public String platform() {
        return source;
    }

    /**
     * 把导入 / 搜索得到的条目摊平成 LX 音源认识的 {@code musicInfo}。
     *
     * <p>原始条目原样保留（含 {@code meta}），并把 {@code meta} 里的
     * {@code hash / songId / mid / albumName / qualitys} 提升到顶层；
     * 平台代号统一成 {@code wy / tx / kg / kw / mg}。</p>
     */
    public static JSONObject normalize(JSONObject raw) {
        JSONObject out = new JSONObject();
        if (raw == null) {
            return out;
        }
        copyInto(raw, out);
        JSONObject meta = raw.optJSONObject("meta");
        String source = normalizeSource(firstNonEmpty(raw, "source", "sourceId", "platform"));
        if (source.length() == 0 && meta != null) {
            source = normalizeSource(firstNonEmpty(meta, "source", "sourceId", "platform"));
        }
        // 平台代号必须覆盖：.lxmc 里可能写成 "netease" / "qq"，而音源脚本只认 wy / tx / kw / kg / mg，
        // 原样传过去会被判定成「不支持的音乐源」，这是非酷狗平台全部播放失败的另一半原因。
        if (source.length() > 0) {
            overwrite(out, "source", source);
        }
        putIfEmpty(out, "name", metaValue(raw, meta, "name", "title", "songName"));
        putIfEmpty(out, "singer", metaValue(raw, meta, "singer", "artist", "author", "singerName"));
        putIfEmpty(out, "albumName", metaValue(raw, meta, "albumName", "album", "albumTitle"));
        String hash = hashOf(raw, meta);
        putIfEmpty(out, "hash", hash);
        String mid = metaValue(raw, meta, "songmid", "songMid", "mid", "media_mid", "mediaMid");
        if (mid.length() == 0 && hash.length() > 0 && ("kg".equals(source) || "kw".equals(source))) {
            mid = hash;
        }
        putIfEmpty(out, "songmid", mid);
        putIfEmpty(out, "copyrightId", metaValue(raw, meta, "copyrightId", "copyright_id"));
        putIfEmpty(out, "songId", metaValue(raw, meta, "songId", "musicId", "metadata_id", "metadataId"));
        if (meta != null) {
            putIfEmpty(out, "albumId", metaValue(meta, null, "albumId", "album_id"));
            JSONObject types = qualityHashes(meta);
            if (types != null) {
                try {
                    out.put("_types", types);
                } catch (Exception ignored) {
                    // 键冲突时忽略：不影响播放地址解析
                }
            }
        }
        // 剥离平台前缀并补齐平台字段：.lxmc 里的 id 常写成 "wy_123456"
        cleanIds(out, source);
        return out;
    }

    /**
     * 剥离 id 里的平台前缀：{@code wy_123456} → {@code 123456}、{@code tx-88} → {@code 88}。
     *
     * <p>只有分隔符（{@code _} 或 {@code -}）之前确实是平台代号时才剥离，
     * 正常的酷狗 hash（如 {@code 6E44CE19…}）不会被误改。</p>
     */
    static String stripPrefix(String value) {
        if (value == null) {
            return "";
        }
        String text = value.trim();
        if (text.length() == 0) {
            return "";
        }
        int cut = -1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '_' || c == '-') {
                cut = i;
                break;
            }
        }
        if (cut <= 0 || cut >= text.length() - 1) {
            return text;
        }
        String head = text.substring(0, cut).toLowerCase(Locale.ROOT);
        for (int i = 0; i < ID_PREFIXES.length; i++) {
            if (ID_PREFIXES[i].equals(head)) {
                String tail = text.substring(cut + 1).trim();
                return tail.length() == 0 ? text : tail;
            }
        }
        return text;
    }
    /**
     * 把 {@code id / songmid / songId / rid / copyrightId / hash} 覆盖成「剥离前缀后」的值，
     * 并按平台补齐：网易云 / QQ / 酷我必须有 {@code songmid}，酷狗必须有 {@code hash}。
     */
    private static void cleanIds(JSONObject out, String source) {
        String rawId = pick(out, "id");
        String id = stripPrefix(rawId);
        String songmid = stripPrefix(firstNonEmpty(out, "songmid", "songMid", "mid"));
        String mediaMid = stripPrefix(firstNonEmpty(out, "media_mid", "mediaMid"));
        String songId = stripPrefix(firstNonEmpty(out, "songId", "musicId"));
        String metadataId = stripPrefix(firstNonEmpty(out, "metadata_id", "metadataId"));
        String rid = stripPrefix(pick(out, "rid"));
        String copyrightId = stripPrefix(pick(out, "copyrightId"));
        String hash = stripPrefix(pick(out, "hash"));
        if (songmid.length() == 0) {
            songmid = mediaMid;
        }
        if (songId.length() == 0) {
            songId = metadataId;
        }
        if ("wy".equals(source) || "tx".equals(source) || "kw".equals(source)) {
            if (songmid.length() == 0) {
                songmid = id;
            }
            if (id.length() == 0) {
                id = songmid;
            }
        }
        if ("kg".equals(source) && hash.length() == 0) {
            hash = songmid.length() > 0 ? songmid : id;
        }
        if (id.length() > 0) {
            overwrite(out, "id", id);
        }
        if (songmid.length() > 0) {
            overwrite(out, "songmid", songmid);
        }
        if (songId.length() > 0) {
            overwrite(out, "songId", songId);
        }
        if (rid.length() > 0) {
            overwrite(out, "rid", rid);
        }
        if (copyrightId.length() > 0) {
            overwrite(out, "copyrightId", copyrightId);
        }
        if (hash.length() > 0) {
            overwrite(out, "hash", hash);
        }
        if (!rawId.equals(id)) {
            Log.d(TAG, "剥离平台前缀 id: " + rawId + " -> " + id + "（平台 " + source + "）");
        }
    }
    /** 无条件写入（与 {@link #putIfEmpty} 相反：用于覆盖带前缀的旧值）。 */
    private static void overwrite(JSONObject object, String key, String value) {
        if (object == null || key == null || value == null || value.length() == 0) {
            return;
        }
        try {
            object.put(key, value);
        } catch (Exception ignored) {
            // 写不进去就保持原样
        }
    }
    /** 依次在顶层与 {@code meta} 里取第一个非空值。 */
    private static String metaValue(JSONObject raw, JSONObject meta, String... keys) {
        String value = firstNonEmpty(raw, keys);
        if (value.length() == 0 && meta != null) {
            value = firstNonEmpty(meta, keys);
        }
        return value;
    }

    /** 可变参数版的取值：按顺序返回第一个非空字段。 */
    private static String firstNonEmpty(JSONObject object, String... keys) {
        if (object == null || keys == null) {
            return "";
        }
        for (int i = 0; i < keys.length; i++) {
            String value = pick(object, keys[i]);
            if (value.length() > 0) {
                return value;
            }
        }
        return "";
    }

    /** 把原始条目的顶层字段复制到输出对象。 */
    private static void copyInto(JSONObject from, JSONObject to) {
        JSONArray names = from.names();
        if (names == null) {
            return;
        }
        for (int i = 0; i < names.length(); i++) {
            String key = names.optString(i, "");
            if (key.length() == 0) {
                continue;
            }
            try {
                to.put(key, from.opt(key));
            } catch (Exception ignored) {
                // 单个字段写不进去不应影响整首歌
            }
        }
    }

    /** 只在目标字段为空时写入。 */
    private static void putIfEmpty(JSONObject object, String key, String value) {
        if (object == null || value == null || value.length() == 0) {
            return;
        }
        if (pick(object, key).length() > 0) {
            return;
        }
        try {
            object.put(key, value);
        } catch (Exception ignored) {
            // 写不进去就保持原样
        }
    }

    /** hash：顶层 → meta.hash → meta.qualitys[].hash（酷狗歌单的 hash 就在 meta 里）。 */
    private static String hashOf(JSONObject raw, JSONObject meta) {
        String hash = firstNonEmpty(raw, "hash", "fileHash", "FileHash", "SQFileHash", "HQFileHash");
        if (hash.length() == 0 && meta != null) {
            hash = firstNonEmpty(meta, "hash", "fileHash", "FileHash", "SQFileHash", "HQFileHash");
        }
        if (hash.length() == 0 && meta != null) {
            hash = firstQualityHash(meta.optJSONArray("qualitys"));
        }
        if (hash.length() == 0) {
            // 少数歌单把 qualitys 放在顶层而不是 meta 里
            hash = firstQualityHash(raw.optJSONArray("qualitys"));
        }
        return hash;
    }

    /** meta.qualitys：优先 128k，其次任意带 hash 的条目。 */
    private static String firstQualityHash(JSONArray qualitys) {
        if (qualitys == null) {
            return "";
        }
        String fallback = "";
        for (int i = 0; i < qualitys.length(); i++) {
            JSONObject item = qualitys.optJSONObject(i);
            if (item == null) {
                continue;
            }
            String hash = firstNonEmpty(item, "hash", "fileHash");
            if (hash.length() == 0) {
                continue;
            }
            if ("128k".equalsIgnoreCase(pick(item, "type"))) {
                return hash;
            }
            if (fallback.length() == 0) {
                fallback = hash;
            }
        }
        return fallback;
    }

    /** 各音质对应的 hash：部分音源读 {@code info._types}。 */
    private static JSONObject qualityHashes(JSONObject meta) {
        JSONArray qualitys = meta.optJSONArray("qualitys");
        if (qualitys == null || qualitys.length() == 0) {
            return null;
        }
        JSONObject types = new JSONObject();
        for (int i = 0; i < qualitys.length(); i++) {
            JSONObject item = qualitys.optJSONObject(i);
            if (item == null) {
                continue;
            }
            String type = pick(item, "type");
            String hash = firstNonEmpty(item, "hash", "fileHash");
            if (type.length() == 0 || hash.length() == 0) {
                continue;
            }
            JSONObject one = new JSONObject();
            try {
                one.put("hash", hash);
                types.put(type, one);
            } catch (Exception ignored) {
                // 单个音质失败不影响其它音质
            }
        }
        return types.length() == 0 ? null : types;
    }

    /** 平台代号统一成 LX 音源认识的写法。 */
    private static String normalizeSource(String source) {
        String value = source == null ? "" : source.trim().toLowerCase(Locale.ROOT);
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
        return value;
    }

    private static String firstNonEmpty(JSONObject object, String first, String second, String third) {
        String value = pick(object, first);
        if (value.length() == 0) {
            value = pick(object, second);
        }
        if (value.length() == 0) {
            value = pick(object, third);
        }
        return value;
    }

    private static String firstNonEmpty(JSONObject object, String first, String second,
                                        String third, String fourth) {
        String value = firstNonEmpty(object, first, second, third);
        if (value.length() == 0) {
            value = pick(object, fourth);
        }
        return value;
    }

    private static String pick(JSONObject object, String key) {
        if (object == null || key == null) {
            return "";
        }
        String value = object.optString(key, "");
        return value == null ? "" : value.trim();
    }

    /** 时长：音源可能给秒、也可能给毫秒，还会给 "03:45" 这样的文本。 */
    private static long parseDuration(JSONObject object) {
        Object value = object == null ? null : object.opt("interval");
        if (value == null) {
            value = object == null ? null : object.opt("duration");
        }
        if (value instanceof Number) {
            long raw = ((Number) value).longValue();
            if (raw <= 0L) {
                return 0L;
            }
            // 大于 10000 认为是毫秒，否则按秒处理
            return raw > 10000L ? raw : raw * 1000L;
        }
        if (value instanceof String) {
            String text = ((String) value).trim();
            if (text.length() == 0) {
                return 0L;
            }
            int colon = text.indexOf(':');
            if (colon > 0) {
                try {
                    int minutes = Integer.parseInt(text.substring(0, colon).trim());
                    int seconds = Integer.parseInt(text.substring(colon + 1).trim());
                    return (minutes * 60L + seconds) * 1000L;
                } catch (NumberFormatException ignored) {
                    return 0L;
                }
            }
            try {
                long raw = Long.parseLong(text);
                return raw > 10000L ? raw : raw * 1000L;
            } catch (NumberFormatException ignored) {
                return 0L;
            }
        }
        return 0L;
    }
}
