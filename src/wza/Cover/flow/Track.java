package wza.Cover.flow;

import android.content.Context;
import android.net.Uri;

/**
 * 一首本地音频（MediaStore 中的一条 Audio 记录）。
 */
public final class Track {

    public final long id;
    public final String title;
    public final String artist;
    public final String album;
    public final long albumId;
    public final long durationMs;
    public final Uri uri;
    public final String folder;
    /**
     * 是否为「在线曲目」（LX 音源搜索后添加的歌曲）：用负数 id 与 http(s) 地址，
     * 且不参与「歌曲筛选」—— 用户刚刚主动添加的歌不该被筛选条件立刻藏起来。
     */
    public final boolean online;
    /**
     * 是否为「从 LX 歌单（.lxmc）导入的曲目」：同样不参与歌曲筛选，
     * 但播放前需要先由 LX 音源把歌单里的歌曲标识解析成可播放地址。
     */
    public boolean imported;
    /** 从在线歌手 / 专辑目录临时列出的歌曲（不在当前播放列表中，点击后转到在线搜索）。 */
    public boolean catalog;

    /**
     * 已解析出的在线播放直链（http/https）。
     *
     * <p>歌单导入曲目解析成功后填上，同时 {@link #uri} 仍保留原始的
     * {@code lxmc://} 标识 —— 播放时用直链，定位歌单条目用 lxmc uri，
     * 两者互不覆盖。为空表示尚未解析。</p>
     */
    public String resolvedUrl;

    public Track(long id, String title, String artist, String album, long albumId, long durationMs, Uri uri, String folder) {
        this(id, title, artist, album, albumId, durationMs, uri, folder, false);
    }

    /** 全字段构造：{@code online} 为 true 时表示在线曲目。 */
    public Track(long id, String title, String artist, String album, long albumId, long durationMs, Uri uri, String folder, boolean online) {
        this.id = id;
        this.title = title;
        this.artist = artist;
        this.album = album;
        this.albumId = albumId;
        this.durationMs = durationMs;
        this.uri = uri;
        this.folder = folder;
        this.online = online;
    }

    /** 全字段构造：{@code imported = true} 表示从 LX 歌单导入，播放前需要解析播放地址。 */
    public Track(long id, String title, String artist, String album, long albumId, long durationMs, Uri uri, String folder, boolean online, boolean imported) {
        this(id, title, artist, album, albumId, durationMs, uri, folder, online);
        this.imported = imported;
    }

    /**
     * 专辑名是否可用。未标注专辑的文件会被 MediaStore 归入同一个「未知专辑」桶
     * （albumId 也相同），这类曲目不能按专辑维度共用封面。
     */
    public boolean hasKnownAlbum() {
        if (album == null) {
            return false;
        }
        String name = album.trim();
        return name.length() > 0 && !"<unknown>".equalsIgnoreCase(name);
    }

    /** 生成封面占位图时使用的稳定散列值（同一专辑/标题总是得到同一配色）。 */
    public int paletteSeed() {
        String seed = (album == null ? "" : album) + "|" + (title == null ? "" : title);
        return Math.abs(seed.hashCode());
    }

    /** 文字类型：无法判断（标题、作者与专辑里都没有可识别的文字）。 */
    public static final int SCRIPT_UNKNOWN = 0;
    /** 文字类型：以中日韩文字为主。 */
    public static final int SCRIPT_CHINESE = 1;
    /** 文字类型：以拉丁字母为主。 */
    public static final int SCRIPT_LATIN = 2;

    /**
     * 曲目的文字语言：标题权重 2、作者与专辑各 1 票，分别统计中日韩文字与拉丁字母的个数，
     * 谁多算谁；打平或两边都没有文字时为 {@link #SCRIPT_UNKNOWN}。
     *
     * <p>用来实现设置里的「歌曲筛选」（只听中文歌 / 只听英文歌）。判定只看元数据，
     * 不读音频内容，因此扫描时就能完成，不会拖慢曲库扫描。
     */
    public int script() {
        int cjk = countChars(title, true) * 2 + countChars(artist, true) + countChars(album, true);
        int latin = countChars(title, false) * 2 + countChars(artist, false) + countChars(album, false);
        if (cjk == latin) {
            return SCRIPT_UNKNOWN;
        }
        return cjk > latin ? SCRIPT_CHINESE : SCRIPT_LATIN;
    }

    /**
     * 该曲目是否通过「歌曲筛选」（取值见 {@link PlayerPreferences#SONG_FILTER_ALL} 等）。
     * 判定不出语言的曲目只在「全部」模式下出现。
     */
    public boolean matchesSongFilter(Context context, int filter) {
        if (filter == PlayerPreferences.SONG_FILTER_ARTIST) {
            String wanted = PlayerPreferences.getSongFilterArtist(context)
                    .trim().toLowerCase(java.util.Locale.ROOT);
            return wanted.length() > 0 && artist != null
                    && artist.toLowerCase(java.util.Locale.ROOT).contains(wanted);
        }
        if (filter == PlayerPreferences.SONG_FILTER_AI) {
            return PlayerPreferences.getAiFilterIds(context)
                    .contains(String.valueOf(id));
        }
        if (online) {
            return true;
        }
        if (filter == PlayerPreferences.SONG_FILTER_CHINESE) {
            return script() == SCRIPT_CHINESE;
        }
        if (filter == PlayerPreferences.SONG_FILTER_ENGLISH) {
            return script() == SCRIPT_LATIN;
        }
        return true;
    }

    /** 统计文本里中日韩文字（cjk = true）或拉丁字母（cjk = false）的个数。 */
    private static int countChars(String text, boolean cjk) {
        if (text == null) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean matched;
            if (cjk) {
                matched = (c >= 0x3040 && c <= 0x30FF)
                        || (c >= 0x3400 && c <= 0x4DBF)
                        || (c >= 0x4E00 && c <= 0x9FFF)
                        || (c >= 0xAC00 && c <= 0xD7AF)
                        || (c >= 0xF900 && c <= 0xFAFF);
            } else {
                matched = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
            }
            if (matched) {
                count++;
            }
        }
        return count;
    }
}
