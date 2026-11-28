package wza.Cover.flow;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * 把在线歌曲下载到本机，供「在线搜索」界面长按歌曲时使用。
 *
 * <p>保存位置与索引方式：</p>
 * <ul>
 *     <li><b>Android 10 及以上</b>：写入 MediaStore 的 {@code Music/CoverFlow}
 *         （先以 {@code IS_PENDING = 1} 占位，写完再置 0）。这样文件不需要任何存储权限，
 *         并且会立即出现在系统媒体库里，重扫曲库后就是一首正式的本地曲目；</li>
 *     <li><b>Android 9 及以下</b>：优先写公共 Music 目录并通知媒体扫描；没有写权限时
 *         退回应用私有目录 —— 文件仍在本地，但不会自动进入媒体库，调用方需要把它
 *         自行加入播放列表。</li>
 * </ul>
 *
 * <p>下载走独立的 HTTP 连接，音源返回的地址可以是任意 http(s) 直链；进度回调在
 * 后台线程发生，界面需要自行切回主线程。</p>
 */
public final class LxDownloader {

    /** 下载进度回调（在后台线程调用）。 */
    public interface Progress {
        /**
         * @param downloaded 已下载字节数
         * @param total      总字节数，服务器没有给出时为 -1
         */
        void onProgress(long downloaded, long total);
    }

    /** 下载结果。 */
    public static final class Result {
        /** 给用户看的位置说明（如 {@code Music/CoverFlow} 或文件的绝对路径）。 */
        public final String location;
        /** 只写进了应用私有目录时的文件；已进入媒体库时为 null。 */
        public final File file;
        /** 本地媒体 URI（content:// 或 file://）；失败时为 null。 */
        public final Uri uri;
        /** 本地文件绝对路径（媒体库写入时可能为 null）。 */
        public final String path;

        Result(String location, File file, Uri uri, String path) {
            this.location = location;
            this.file = file;
            this.uri = uri;
            this.path = path;
        }
    }

    /** 下载目录名（MediaStore 里的相对路径与旧系统的子目录都用它）。 */
    public static final String SUB_FOLDER = "CoverFlow";

    private static final int TIMEOUT_MS = 20000;
    private static final int BUFFER_SIZE = 16 * 1024;
    /** 进度上报的间隔，避免每一小块都刷一次界面。 */
    private static final long PROGRESS_STEP = 512L * 1024L;
    /** 部分音源不带 UA 会被拒绝，这里给一个常见的移动端 UA 兜底。 */
    private static final String DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private LxDownloader() {
    }

    /**
     * 下载一首在线歌曲并保存到本机。
     *
     * @param title    歌曲名（用于文件名与媒体库的 TITLE 列）
     * @param artist   歌手（用于文件名与媒体库的 ARTIST 列）
     * @param album    专辑（用于媒体库的 ALBUM 列，可为空）
     * @param url      音源解析出来的播放地址
     * @param progress 进度回调，可为 null
     * @return 保存结果（位置说明 + 是否需要自行加入播放列表）
     */
    public static Result download(Context context, String title, String artist, String album,
                                  String url, Progress progress) throws Exception {
        return download(context, title, artist, album, url, progress, SUB_FOLDER);
    }

    /**
     * 下载到 {@code Music/CoverFlow/<subFolder>}；subFolder 会做文件名安全处理。
     */
    public static Result download(Context context, String title, String artist, String album,
                                  String url, Progress progress, String subFolder) throws Exception {
        if (context == null) {
            throw new Exception("no context");
        }
        if (url == null || url.length() == 0) {
            throw new Exception("empty url");
        }
        String scheme = Uri.parse(url).getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            // 只处理直链：content:// 之类无法跨进程重复读取，音源也不会返回这类地址
            throw new Exception("unsupported scheme: " + scheme);
        }
        String folder = safeFolderName(subFolder);
        String extension = guessExtension(url);
        String fileName = buildFileName(title, artist, extension);
        String mimeType = mimeOf(extension);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Uri uri = saveToMediaStore(context, folder, fileName, mimeType,
                    title, artist, album, url, progress);
            return new Result(locationOf(folder), null, uri, null);
        }
        return saveToPublicMusic(context, folder, fileName, mimeType,
                title, artist, album, url, progress);
    }

    private static String safeFolderName(String name) {
        String value = name == null ? "" : name.trim();
        StringBuilder builder = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?'
                    || c == '"' || c == '<' || c == '>' || c == '|') {
                builder.append('_');
            } else {
                builder.append(c);
            }
        }
        String safe = builder.toString().trim();
        return safe.length() == 0 ? SUB_FOLDER : safe;
    }

    private static String locationOf(String folder) {
        return SUB_FOLDER.equals(folder) ? "Music/" + SUB_FOLDER
                : "Music/" + SUB_FOLDER + "/" + folder;
    }

    // ------------------------------------------------------------------ 新系统

    /** Android 10+：写 MediaStore（{@code IS_PENDING} 占位，写完再公开）。 */
    private static Uri saveToMediaStore(Context context, String folder, String fileName,
                                        String mimeType, String title, String artist, String album,
                                        String url, Progress progress) throws Exception {
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Audio.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Audio.Media.MIME_TYPE, mimeType);
        String relative = SUB_FOLDER.equals(folder)
                ? Environment.DIRECTORY_MUSIC + "/" + SUB_FOLDER
                : Environment.DIRECTORY_MUSIC + "/" + SUB_FOLDER + "/" + folder;
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, relative);
        values.put(MediaStore.Audio.Media.IS_MUSIC, 1);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        putIfNotEmpty(values, MediaStore.Audio.Media.TITLE, title);
        putIfNotEmpty(values, MediaStore.Audio.Media.ARTIST, artist);
        putIfNotEmpty(values, MediaStore.Audio.Media.ALBUM, album);

        Uri target = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values);
        if (target == null) {
            throw new Exception("cannot create media entry");
        }
        try {
            copy(url, resolver.openOutputStream(target), progress);
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(target, done, null, null);
            return target;
        } catch (Exception e) {
            // 失败时把占位的媒体库条目删掉，避免留下 0 字节的残影
            try {
                resolver.delete(target, null, null);
            } catch (Exception ignored) {
            }
            throw e;
        }
    }

    // ------------------------------------------------------------------ 旧系统

    /** Android 9-：优先写公共 Music 目录（并通知媒体扫描），无权限时退回应用私有目录。 */
    private static Result saveToPublicMusic(Context context, String folder, String fileName,
                                            String mimeType, String title, String artist, String album,
                                            String url, Progress progress) throws Exception {
        File publicDir = new File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                SUB_FOLDER);
        if (!SUB_FOLDER.equals(folder)) {
            publicDir = new File(publicDir, folder);
        }
        File target = new File(publicDir, fileName);
        try {
            if (!publicDir.exists() && !publicDir.mkdirs()) {
                throw new Exception("cannot create " + publicDir.getAbsolutePath());
            }
            copyToFile(url, target, progress);
            // 通知媒体扫描，让系统媒体库收录这个文件（重扫曲库后即可播放）
            MediaScannerConnection.scanFile(context,
                    new String[]{target.getAbsolutePath()}, new String[]{mimeType}, null);
            return new Result(locationOf(folder), null, Uri.fromFile(target),
                    target.getAbsolutePath());
        } catch (Exception e) {
            // 没有写公共目录的权限：退回应用私有目录，文件仍保存在本机
            File privateDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC);
            if (privateDir == null) {
                throw e;
            }
            if (!SUB_FOLDER.equals(folder)) {
                privateDir = new File(privateDir, folder);
            }
            File privateFile = new File(privateDir, fileName);
            copyToFile(url, privateFile, progress);
            return new Result(privateFile.getAbsolutePath(), privateFile,
                    Uri.fromFile(privateFile), privateFile.getAbsolutePath());
        }
    }

    // ------------------------------------------------------------------ 下载实现

    private static void copyToFile(String url, File target, Progress progress) throws Exception {
        OutputStream output = null;
        try {
            output = new FileOutputStream(target);
            copy(url, output, progress);
        } catch (Exception e) {
            // 写失败时删掉半截文件，避免媒体库里出现无法播放的残片
            try {
                if (target.exists() && !target.delete()) {
                    target.deleteOnExit();
                }
            } catch (Exception ignored) {
            }
            throw e;
        } finally {
            closeQuietly(output);
        }
    }

    /** 打开连接并把响应正文原样写进 {@code output}（不关闭 output 之外的资源由这里负责）。 */
    private static void copy(String url, OutputStream output, Progress progress) throws Exception {
        if (output == null) {
            throw new Exception("cannot open output");
        }
        HttpURLConnection connection = null;
        InputStream input = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", DEFAULT_USER_AGENT);
            int status = connection.getResponseCode();
            if (status >= 400) {
                throw new Exception("HTTP " + status);
            }
            long total = contentLength(connection);
            input = new BufferedInputStream(connection.getInputStream(), BUFFER_SIZE);
            byte[] buffer = new byte[BUFFER_SIZE];
            long downloaded = 0L;
            long lastReport = 0L;
            while (true) {
                int read = input.read(buffer);
                if (read <= 0) {
                    break;
                }
                output.write(buffer, 0, read);
                downloaded += read;
                if (progress != null && downloaded - lastReport >= PROGRESS_STEP) {
                    lastReport = downloaded;
                    progress.onProgress(downloaded, total);
                }
            }
            output.flush();
            if (progress != null) {
                progress.onProgress(downloaded, total);
            }
            if (downloaded <= 0L) {
                throw new Exception("empty response");
            }
        } finally {
            closeQuietly(input);
            closeQuietly(output);
            if (connection != null) {
                try {
                    connection.disconnect();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static long contentLength(HttpURLConnection connection) {
        try {
            String header = connection.getHeaderField("Content-Length");
            if (header != null && header.length() > 0) {
                return Long.parseLong(header.trim());
            }
        } catch (Exception ignored) {
        }
        return -1L;
    }

    // ------------------------------------------------------------------ 小工具

    private static void putIfNotEmpty(ContentValues values, String key, String value) {
        if (value != null && value.trim().length() > 0) {
            values.put(key, value.trim());
        }
    }

    /** 「歌名 - 歌手.扩展名」，去掉文件系统不允许的字符。 */
    private static String buildFileName(String title, String artist, String extension) {
        String name = safeName(title);
        String singer = safeName(artist);
        String base;
        if (name.length() == 0 && singer.length() == 0) {
            base = "coverflow_" + System.currentTimeMillis();
        } else if (singer.length() == 0 || singer.equals(name)) {
            base = name;
        } else if (name.length() == 0) {
            base = singer;
        } else {
            base = name + " - " + singer;
        }
        return base + "." + extension;
    }

    private static String safeName(String text) {
        if (text == null) {
            return "";
        }
        String value = text.trim();
        StringBuilder builder = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean illegal = c == '/' || c == '\\' || c == ':' || c == '*'
                    || c == '?' || c == '"' || c == '<' || c == '>' || c == '|' || c < 0x20;
            builder.append(illegal ? '_' : c);
        }
        String result = builder.toString().trim();
        // 太长的文件名会被部分文件系统拒绝
        if (result.length() > 60) {
            result = result.substring(0, 60).trim();
        }
        return result;
    }

    /** 从地址猜测音频扩展名（只看路径部分，忽略查询串）；猜不出时按 mp3 处理。 */
    private static String guessExtension(String url) {
        String path = url;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        int dot = path.lastIndexOf('.');
        if (dot > 0 && dot < path.length() - 1) {
            String extension = path.substring(dot + 1).toLowerCase(Locale.US);
            if ("mp3".equals(extension) || "m4a".equals(extension) || "aac".equals(extension)
                    || "flac".equals(extension) || "wav".equals(extension)
                    || "ogg".equals(extension) || "opus".equals(extension)) {
                return extension;
            }
        }
        return "mp3";
    }

    private static String mimeOf(String extension) {
        if ("m4a".equals(extension)) {
            return "audio/mp4";
        }
        if ("aac".equals(extension)) {
            return "audio/aac";
        }
        if ("flac".equals(extension)) {
            return "audio/flac";
        }
        if ("wav".equals(extension)) {
            return "audio/x-wav";
        }
        if ("ogg".equals(extension)) {
            return "audio/ogg";
        }
        if ("opus".equals(extension)) {
            return "audio/opus";
        }
        return "audio/mpeg";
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
