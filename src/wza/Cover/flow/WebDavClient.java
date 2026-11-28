package wza.Cover.flow;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/** 极简 WebDAV 客户端：MKCOL / PUT / GET，够备份文件使用。 */
public final class WebDavClient {

    private WebDavClient() {
    }

    public static final class Config {
        public final String baseUrl;
        public final String username;
        public final String password;
        public final String directory;

        Config(String baseUrl, String username, String password, String directory) {
            this.baseUrl = baseUrl;
            this.username = username;
            this.password = password;
            this.directory = directory;
        }
    }

    public static Config load(Context context) {
        return new Config(
                WebDavSettings.getUrl(context),
                WebDavSettings.getUsername(context),
                WebDavSettings.getPassword(context),
                WebDavSettings.getDirectory(context));
    }

    public static boolean hasConfig(Context context) {
        String url = WebDavSettings.getUrl(context);
        return url != null && url.trim().length() > 0;
    }

    public static void put(Context context, String fileName, byte[] data, String contentType)
            throws Exception {
        Config config = load(context);
        int status = putOnce(config, fileName, data, contentType);
        if (status >= 200 && status < 300) return;
        // 某些 WebDAV 服务不允许 MKCOL（例如返回 405 / 参数错误），
        // 先直接 PUT；只有目录确实不存在时才尝试建目录，且建目录失败不覆盖原始 PUT 结果。
        if (status == 404 || status == 409) {
            try {
                ensureDirectory(config);
            } catch (Exception ignored) {
            }
            status = putOnce(config, fileName, data, contentType);
            if (status >= 200 && status < 300) return;
            // 目录创建被服务端拒绝时，最后回退到 WebDAV 根目录，保证备份本身能落盘。
            Config rootConfig = new Config(config.baseUrl, config.username,
                    config.password, "");
            status = putOnce(rootConfig, fileName, data, contentType);
            if (status >= 200 && status < 300) return;
        }
        throw new Exception("WebDAV 上传失败：HTTP " + status);
    }

    private static int putOnce(Config config, String fileName, byte[] data, String contentType)
            throws Exception {
        HttpURLConnection connection = open(config, fileName, "PUT");
        connection.setRequestProperty("Content-Type", contentType);
        connection.setFixedLengthStreamingMode(data == null ? 0 : data.length);
        OutputStream output = null;
        try {
            output = connection.getOutputStream();
            if (data != null) output.write(data);
            output.flush();
            return connection.getResponseCode();
        } finally {
            if (output != null) try { output.close(); } catch (Exception ignored) {}
            connection.disconnect();
        }
    }

    public static byte[] get(Context context, String fileName) throws Exception {
        Config config = load(context);
        byte[] data = getOnce(config, fileName);
        if (data != null) return data;
        // 备份可能因服务端不支持 MKCOL 而落在根目录。
        Config rootConfig = new Config(config.baseUrl, config.username, config.password, "");
        data = getOnce(rootConfig, fileName);
        if (data != null) return data;
        throw new Exception("WebDAV 下载失败：文件不存在");
    }

    private static byte[] getOnce(Config config, String fileName) throws Exception {
        HttpURLConnection connection = open(config, fileName, "GET");
        InputStream input = null;
        try {
            int status = connection.getResponseCode();
            if (status == 404 || status == 409) return null;
            if (status < 200 || status >= 300) {
                throw new Exception("WebDAV 下载失败：HTTP " + status);
            }
            input = connection.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) > 0) buffer.write(chunk, 0, read);
            return buffer.toByteArray();
        } finally {
            if (input != null) try { input.close(); } catch (Exception ignored) {}
            connection.disconnect();
        }
    }

    private static void ensureDirectory(Config config) throws Exception {
        String base = trimSlash(config.baseUrl);
        ensureCollection(config, base + "/");
        String dir = config.directory == null ? "" : config.directory.trim();
        if (dir.length() == 0) return;
        // 用户可能把远程目录也写进了 WebDAV 地址；避免 CoverFlazw/CoverFlazw 重复。
        if (base.toLowerCase(java.util.Locale.US)
                .endsWith("/" + dir.toLowerCase(java.util.Locale.US))) {
            return;
        }
        String[] parts = dir.split("/");
        String current = base;
        for (String part : parts) {
            if (part == null || part.trim().length() == 0) continue;
            current = current + "/" + encode(part.trim());
            ensureCollection(config, current + "/");
        }
    }

    private static void ensureCollection(Config config, String url) throws Exception {
        HttpURLConnection connection = openAbsolute(config, url, "MKCOL");
        try {
            int status = connection.getResponseCode();
            // 已存在（405）、无权限但父目录可用（403 由后续 PUT 报错）、成功都继续。
            if (status != 201 && status != 200 && status != 405 && status != 301
                    && status != 302 && status != 403) {
                throw new Exception("WebDAV 目录创建失败：HTTP " + status);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection open(Config config, String fileName, String method)
            throws Exception {
        String base = trimSlash(config.baseUrl);
        String dir = config.directory == null ? "" : config.directory.trim();
        StringBuilder url = new StringBuilder(base);
        if (dir.length() > 0
                && !base.toLowerCase(java.util.Locale.US)
                        .endsWith("/" + dir.toLowerCase(java.util.Locale.US))) {
            String[] parts = dir.split("/");
            for (String part : parts) {
                if (part != null && part.trim().length() > 0) {
                    url.append('/').append(encode(part.trim()));
                }
            }
        }
        url.append('/').append(encode(fileName));
        return openAbsolute(config, url.toString(), method);
    }

    private static HttpURLConnection openAbsolute(Config config, String url, String method)
            throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestMethod(method);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "CoverFlazw-WebDAV");
        if (config.username != null && config.username.length() > 0) {
            String raw = config.username + ":" + (config.password == null ? "" : config.password);
            String encoded = android.util.Base64.encodeToString(
                    raw.getBytes("UTF-8"), android.util.Base64.NO_WRAP);
            connection.setRequestProperty("Authorization", "Basic " + encoded);
        }
        return connection;
    }

    private static String trimSlash(String url) {
        String value = url == null ? "" : url.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static String encode(String value) throws Exception {
        return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
    }
}
