package wza.Cover.flow;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.ImageView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 从网易云搜索歌手并加载歌手头像；失败时保留传入的封面作为占位。
 */
public final class ArtistImageLoader {

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private ArtistImageLoader() {
    }

    public static void load(final ImageView view, final String artist, final Bitmap fallback) {
        if (view == null) {
            return;
        }
        view.setTag(artist == null ? "" : artist);
        view.setImageBitmap(fallback);
        if (artist == null || artist.trim().length() == 0) {
            return;
        }
        final String wanted = artist.trim();
        EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap bitmap = fetch(wanted);
                if (bitmap == null) {
                    return;
                }
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (view.getTag() instanceof String
                                && wanted.equals(view.getTag())) {
                            view.setImageBitmap(bitmap);
                        }
                    }
                });
            }
        });
    }

    private static Bitmap fetch(String artist) {
        HttpURLConnection connection = null;
        InputStream input = null;
        try {
            String keyword = URLEncoder.encode(artist, "UTF-8");
            connection = (HttpURLConnection) new URL(
                    "https://music.163.com/api/search/get/web?type=100&limit=1&s="
                            + keyword).openConnection();
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(12000);
            connection.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                            + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
            connection.setRequestProperty("Referer", "https://music.163.com/");
            input = connection.getInputStream();
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            JSONObject root = new JSONObject(new String(buffer.toByteArray(), "UTF-8"));
            JSONObject result = root.optJSONObject("result");
            JSONArray artists = result == null ? null : result.optJSONArray("artists");
            if (artists == null || artists.length() == 0) {
                return null;
            }
            JSONObject item = artists.optJSONObject(0);
            if (item == null) {
                return null;
            }
            String image = item.optString("img1v1Url", "");
            if (image.length() == 0) {
                image = item.optString("picUrl", "");
            }
            if (image.length() == 0 && item.has("img1v1Id")) {
                image = "https://p1.music.126.net/" + item.optString("img1v1Id") + ".jpg";
            }
            if (image.length() == 0) {
                return null;
            }
            return OnlineMedia.download(image);
        } catch (Exception e) {
            return null;
        } finally {
            if (input != null) try { input.close(); } catch (Exception ignored) {}
            if (connection != null) connection.disconnect();
        }
    }
}
