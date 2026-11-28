package wza.Cover.flow;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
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

/** 把 B站 MV 的 MP4 下载到 Movies/CoverFlow。 */
final class MvDownloader {

    static final class Result {
        final String location;

        Result(String location) {
            this.location = location;
        }
    }

    private static final String FOLDER = "CoverFlow";
    private static final String UA =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private MvDownloader() {
    }

    static Result download(Context context, String title, String artist, String url)
            throws Exception {
        if (url == null || url.length() == 0) throw new Exception("empty url");
        String name = safe(title + "_" + artist + "_MV") + ".mp4";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = context.getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            values.put(MediaStore.Video.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_MOVIES + "/" + FOLDER);
            values.put(MediaStore.Video.Media.IS_PENDING, 1);
            Uri target = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (target == null) throw new Exception("cannot create video entry");
            try {
                copy(url, resolver.openOutputStream(target));
                ContentValues done = new ContentValues();
                done.put(MediaStore.Video.Media.IS_PENDING, 0);
                resolver.update(target, done, null, null);
                return new Result("Movies/" + FOLDER);
            } catch (Exception e) {
                try { resolver.delete(target, null, null); } catch (Exception ignored) {}
                throw e;
            }
        }
        File base = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES);
        File dir = new File(base, FOLDER);
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("cannot create video folder");
        File target = new File(dir, name);
        OutputStream output = null;
        try {
            output = new FileOutputStream(target);
            copy(url, output);
            return new Result(target.getAbsolutePath());
        } catch (Exception e) {
            target.delete();
            throw e;
        } finally {
            close(output);
        }
    }

    private static void copy(String url, OutputStream output) throws Exception {
        if (output == null) throw new Exception("cannot open output");
        HttpURLConnection connection = null;
        InputStream input = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(60000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", UA);
            connection.setRequestProperty("Referer", "https://www.bilibili.com/");
            connection.setRequestProperty("Accept", "*/*");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new Exception("HTTP " + status);
            input = new BufferedInputStream(connection.getInputStream(), 16 * 1024);
            byte[] buffer = new byte[16 * 1024];
            int read;
            long total = 0L;
            while ((read = input.read(buffer)) > 0) {
                output.write(buffer, 0, read);
                total += read;
            }
            output.flush();
            if (total <= 0L) throw new Exception("empty video");
        } finally {
            close(input);
            close(output);
            if (connection != null) connection.disconnect();
        }
    }

    private static String safe(String value) {
        String text = value == null ? "MV" : value.trim();
        text = text.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        if (text.length() == 0) text = "MV";
        return text.length() > 80 ? text.substring(0, 80) : text;
    }

    private static void close(java.io.Closeable closeable) {
        if (closeable != null) try { closeable.close(); } catch (Exception ignored) {}
    }
}
