package wza.Cover.flow;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 本地音乐库扫描（MediaStore.Audio）。
 */
public final class MusicLibrary {

    /**
     * MediaPlayer 无法解码的容器 / 编码：扫描阶段直接排除，
     * 否则这些文件会出现在封面流里，点开只会弹出「无法播放该音频文件」。
     */
    private static final Set<String> UNSUPPORTED_EXTENSIONS = new HashSet<String>(Arrays.asList(
            "ape", "wv", "tta", "dsf", "dff", "mpc", "tak", "wma", "asf", "ac3", "dts", "mka",
            "ra", "rm", "mid", "midi", "xmf", "mxmf", "imy", "rtttl", "smf"));

    private static final Set<String> UNSUPPORTED_MIME_TYPES = new HashSet<String>(Arrays.asList(
            "audio/x-ape", "audio/ape", "audio/x-wavpack", "audio/x-tta", "audio/x-musepack",
            "audio/x-ms-wma", "audio/x-wma", "audio/ac3", "audio/x-ac3", "audio/eac3",
            "audio/vnd.dts", "audio/x-dts", "audio/x-matroska", "audio/midi", "audio/sp-midi",
            "audio/x-midi", "audio/x-pn-realaudio", "audio/x-gsm"));

    private static final long MIN_DURATION_MS = 1000L;

    private MusicLibrary() {
    }

    /** 扫描全部本地音乐。 */
    public static List<Track> scan(Context context) {
        return scan(context, null);
    }

    /** 列出某个文件夹里的全部歌曲（不应用单曲显示规则，供歌曲管理界面使用）。 */
    public static List<Track> songsInFolder(Context context, String folder) {
        List<String> folders = new ArrayList<String>();
        folders.add(folder == null ? "" : folder);
        return scan(context, folders, false);
    }

    /** 封面流实际可见的完整曲库：本地扫描 + 本次在线歌曲 + 已启用在线歌单。 */
    public static List<Track> coverFlowTracks(Context context) {
        List<Track> found = new ArrayList<Track>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        List<String> folders = PlayerPreferences.isFolderFilterEnabled(context)
                ? PlayerPreferences.getFolders(context) : null;
        appendTracks(found, scan(context, folders), seen);
        appendTracks(found, MainActivity.onlineTracksSnapshot(), seen);
        if (PlayerPreferences.isPlaylistIncluded(context)) {
            appendTracks(found, LxPlaylist.tracks(context), seen);
        }
        return found;
    }

    private static void appendTracks(List<Track> target, List<Track> extra,
            java.util.Set<String> seen) {
        if (extra == null) return;
        for (Track track : extra) {
            String key = track.uri == null ? "" : track.uri.toString();
            if (key.length() > 0 && !seen.add(key)) continue;
            target.add(track);
        }
    }

    /**
     * 扫描本地音乐。
     *
     * @param folders 只保留这些文件夹中的曲目；为 null 表示不限制（扫描全部），
     *                空集合表示不扫描任何文件夹
     */
    public static List<Track> scan(Context context, List<String> folders) {
        return scan(context, folders, true);
    }

    private static List<Track> scan(Context context, List<String> folders, boolean applyExclusions) {
        List<Track> result = new ArrayList<Track>();
        if (context == null) {
            return result;
        }
        Set<String> filter = toFilterSet(folders);
        if (filter != null && filter.isEmpty()) {
            // 显式不选任何文件夹：直接返回空库，不必再遍历 MediaStore
            return result;
        }
        Map<String, Set<String>> excludedCache = new HashMap<String, Set<String>>();
        ContentResolver resolver = context.getContentResolver();
        Uri collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String[] projection = projection();
        String selection = MediaStore.Audio.Media.IS_MUSIC + "!=0 AND "
                + MediaStore.Audio.Media.DURATION + ">" + MIN_DURATION_MS;
        String order = MediaStore.Audio.Media.ALBUM + " COLLATE NOCASE ASC, "
                + MediaStore.Audio.Media.TRACK + " ASC";

        Cursor cursor = null;
        try {
            cursor = resolver.query(collection, projection, selection, null, order);
            if (cursor == null) {
                return result;
            }
            int idColumn = cursor.getColumnIndex(MediaStore.Audio.Media._ID);
            int titleColumn = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE);
            int artistColumn = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST);
            int albumColumn = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM);
            int albumIdColumn = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID);
            int durationColumn = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION);
            int relativeColumn = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH);
            int dataColumn = cursor.getColumnIndex(MediaStore.Audio.Media.DATA);
            if (idColumn < 0) {
                return result;
            }
            int mimeColumn = cursor.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE);
            int nameColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
            while (cursor.moveToNext()) {
                String folder = folderOf(cursor, relativeColumn, dataColumn);
                if (isPlaylistDownloadFolder(folder)) {
                    // 歌单下载文件由歌单条目自己管理，避免在本地曲库重复出现
                    continue;
                }
                if (filter != null && !filter.contains(folder)) {
                    continue;
                }
                if (!isProbablyPlayable(cursor, mimeColumn, nameColumn)) {
                    continue;
                }
                long id = cursor.getLong(idColumn);
                if (applyExclusions && isFolderSongExcluded(context, folder, id, excludedCache)) {
                    continue;
                }
                long albumId = albumIdColumn >= 0 ? cursor.getLong(albumIdColumn) : -1L;
                long duration = durationColumn >= 0 ? cursor.getLong(durationColumn) : 0L;
                String title = titleColumn >= 0 ? cursor.getString(titleColumn) : null;
                String artist = artistColumn >= 0 ? cursor.getString(artistColumn) : null;
                String album = albumColumn >= 0 ? cursor.getString(albumColumn) : null;
                Uri uri = ContentUris.withAppendedId(collection, id);
                result.add(new Track(id, title, artist, album, albumId, duration, uri, folder));
            }
        } catch (Exception e) {
            // 权限被回收或媒体库异常时返回已扫描到的结果
        } finally {
            if (cursor != null) {
                try {
                    cursor.close();
                } catch (Exception ignored) {
                }
            }
        }
        return result;
    }

    /** 列出设备上包含音乐的文件夹，已按名称排序（供设置界面使用）。 */
    public static List<String> folders(Context context) {
        Set<String> found = new HashSet<String>();
        if (context != null) {
            ContentResolver resolver = context.getContentResolver();
            Uri collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            String[] projection = projection();
            String selection = MediaStore.Audio.Media.IS_MUSIC + "!=0 AND "
                    + MediaStore.Audio.Media.DURATION + ">" + MIN_DURATION_MS;
            Cursor cursor = null;
            try {
                cursor = resolver.query(collection, projection, selection, null, null);
                if (cursor != null) {
                    int relativeColumn = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH);
                    int dataColumn = cursor.getColumnIndex(MediaStore.Audio.Media.DATA);
                    int mimeColumn = cursor.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE);
                    int nameColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
                    while (cursor.moveToNext()) {
                        if (!isProbablyPlayable(cursor, mimeColumn, nameColumn)) {
                            continue;
                        }
                        String folder = folderOf(cursor, relativeColumn, dataColumn);
                        if (!isPlaylistDownloadFolder(folder)) {
                            found.add(folder);
                        }
                    }
                }
            } catch (Exception e) {
                // 无权限或媒体库异常时返回已找到的文件夹
            } finally {
                if (cursor != null) {
                    try {
                        cursor.close();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        List<String> result = new ArrayList<String>(found);
        Collections.sort(result);
        return result;
    }

    /** 查询列：API 29 起优先使用 RELATIVE_PATH，旧系统退回文件路径 DATA。 */
    private static String[] projection() {
        List<String> columns = new ArrayList<String>();
        columns.add(MediaStore.Audio.Media._ID);
        columns.add(MediaStore.Audio.Media.TITLE);
        columns.add(MediaStore.Audio.Media.ARTIST);
        columns.add(MediaStore.Audio.Media.ALBUM);
        columns.add(MediaStore.Audio.Media.ALBUM_ID);
        columns.add(MediaStore.Audio.Media.DURATION);
        columns.add(MediaStore.Audio.Media.MIME_TYPE);
        columns.add(MediaStore.MediaColumns.DISPLAY_NAME);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            columns.add(MediaStore.MediaColumns.RELATIVE_PATH);
        } else {
            columns.add(MediaStore.Audio.Media.DATA);
        }
        return columns.toArray(new String[columns.size()]);
    }

    /** 曲目所在文件夹：优先 RELATIVE_PATH，其次文件路径的父目录。 */
    /** 歌单下载子目录：{@code Music/CoverFlow/<歌单名>} 及旧系统的绝对路径。 */
    private static boolean isPlaylistDownloadFolder(String folder) {
        if (folder == null || folder.length() == 0) {
            return false;
        }
        String value = folder.replace('\\', '/');
        return value.startsWith("Music/CoverFlow/")
                || value.contains("/Music/CoverFlow/");
    }

    private static String folderOf(Cursor cursor, int relativeColumn, int dataColumn) {
        if (relativeColumn >= 0) {
            String relative = cursor.getString(relativeColumn);
            if (relative != null && relative.length() > 0) {
                int end = relative.length();
                while (end > 0 && relative.charAt(end - 1) == '/') {
                    end--;
                }
                return relative.substring(0, end);
            }
        }
        if (dataColumn >= 0) {
            String path = cursor.getString(dataColumn);
            if (path != null && path.length() > 0) {
                int slash = path.lastIndexOf('/');
                if (slash > 0) {
                    return path.substring(0, slash);
                }
            }
        }
        return "";
    }

    /**
     * 是否可能在当前设备上正常播放。
     * 只排除「确定无法解码」的格式（APE / WMA / DTS / MIDI 等）；
     * MIME 与扩展名都无法判断时一律保留，避免误伤可以播放的文件。
     */
    private static boolean isProbablyPlayable(Cursor cursor, int mimeColumn, int nameColumn) {
        if (mimeColumn >= 0) {
            String mime = cursor.getString(mimeColumn);
            if (mime != null && UNSUPPORTED_MIME_TYPES.contains(mime.trim().toLowerCase(Locale.US))) {
                return false;
            }
        }
        if (nameColumn >= 0) {
            String extension = extensionOf(cursor.getString(nameColumn));
            if (extension != null && UNSUPPORTED_EXTENSIONS.contains(extension)) {
                return false;
            }
        }
        return true;
    }

    /** 取文件名的扩展名（小写、不含点）；无法判断时返回 null。 */
    private static String extensionOf(String displayName) {
        if (displayName == null) {
            return null;
        }
        int dot = displayName.lastIndexOf('.');
        if (dot < 0 || dot == displayName.length() - 1) {
            return null;
        }
        return displayName.substring(dot + 1).trim().toLowerCase(Locale.US);
    }

    /** 某首歌曲是否被用户在「文件夹歌曲管理」里取消显示。 */
    private static boolean isFolderSongExcluded(Context context, String folder, long id,
            Map<String, Set<String>> cache) {
        String key = folder == null ? "" : folder;
        Set<String> excluded = cache.get(key);
        if (excluded == null) {
            excluded = PlayerPreferences.getExcludedFolderSongs(context, key);
            cache.put(key, excluded);
        }
        return excluded.contains(String.valueOf(id));
    }

    private static Set<String> toFilterSet(List<String> folders) {
        if (folders == null) {
            return null;
        }
        return new HashSet<String>(folders);
    }
}
