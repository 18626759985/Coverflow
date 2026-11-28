package wza.Cover.flow;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** UC 网盘账号文件与分享链接的基础接口。 */
public final class UcDriveApi {

    private static final String API_BASE = "https://pc-api.uc.cn";
    private static final String TOKEN_URL =
            API_BASE + "/1/clouddrive/share/sharepage/token?pr=UCBrowser&fr=pc";
    private static final String SHARE_DETAIL_URL =
            API_BASE + "/1/clouddrive/share/sharepage/v2/detail?pr=UCBrowser&fr=pc";
    private static final String FILE_SORT_URL =
            API_BASE + "/1/clouddrive/file/sort?pr=UCBrowser&fr=pc";
    private static final String DOWNLOAD_URL =
            API_BASE + "/1/clouddrive/file/download?entry=ft&fr=pc&pr=UCBrowser";
    private static final String FILE_URL =
            API_BASE + "/1/clouddrive/file?pr=UCBrowser&fr=pc";
    private static final String UPLOAD_PRE_URL =
            API_BASE + "/1/clouddrive/file/upload/pre?pr=UCBrowser&fr=pc";
    private static final String UPLOAD_HASH_URL =
            API_BASE + "/1/clouddrive/file/update/hash?pr=UCBrowser&fr=pc";
    private static final String UPLOAD_AUTH_URL =
            API_BASE + "/1/clouddrive/file/upload/auth?pr=UCBrowser&fr=pc";
    private static final String UPLOAD_FINISH_URL =
            API_BASE + "/1/clouddrive/file/upload/finish?pr=UCBrowser&fr=pc";
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) uc-cloud-drive/2.5.20"
                    + " Chrome/100.0.4896.160 Electron/18.3.5.4-b478491100"
                    + " Safari/537.36 Channel/pckk_other_ch";
    private static final String BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    private UcDriveApi() {
    }

    public static final class Entry {
        public String fid = "";
        public String fidToken = "";
        public String name = "";
        public boolean dir;
        public long size;
        public String parent = "";
    }

    public static final class Direct {
        public String url = "";
        public String cookie = "";
    }

    public static final class ShareSession {
        public String shareId = "";
        public String passcode = "";
        public String stoken = "";
    }

    public static ShareSession openShare(String shareUrl, String passcode, String token)
            throws Exception {
        String shareId = shareIdFromUrl(shareUrl);
        if (shareId.length() == 0) throw new Exception("无法识别 UC 分享链接");
        JSONObject body = new JSONObject();
        body.put("pwd_id", shareId);
        body.put("passcode", passcode == null ? "" : passcode);
        body.put("support_visit_limit_private_share", true);
        JSONObject root = new JSONObject(postJson(TOKEN_URL, body.toString(), token));
        JSONObject data = root.optJSONObject("data");
        if (data == null) throw new Exception(root.optString("message", "分享信息读取失败"));
        ShareSession session = new ShareSession();
        session.shareId = shareId;
        session.passcode = passcode == null ? "" : passcode;
        session.stoken = data.optString("stoken", "");
        if (session.stoken.length() == 0) throw new Exception("分享令牌为空");
        return session;
    }

    public static List<Entry> listShare(ShareSession session, String pdirFid, String token)
            throws Exception {
        JSONObject body = new JSONObject();
        body.put("pwd_id", session.shareId);
        body.put("stoken", session.stoken);
        body.put("pdir_fid", pdirFid == null ? "0" : pdirFid);
        body.put("force", 0);
        body.put("_page", 1);
        body.put("_size", 100);
        body.put("_fetch_total", 1);
        body.put("_sort", "file_type:asc,file_name:asc");
        body.put("ver", 2);
        JSONObject root = new JSONObject(postJson(SHARE_DETAIL_URL, body.toString(), token));
        JSONObject data = root.optJSONObject("data");
        JSONObject detail = data == null ? null : data.optJSONObject("detail_info");
        JSONArray array = detail == null ? null : detail.optJSONArray("list");
        if (array == null) throw new Exception(root.optString("message", "分享目录读取失败"));
        JSONObject tokenInfo = data.optJSONObject("token_info");
        String nextStoken = tokenInfo == null ? "" : tokenInfo.optString("stoken", "");
        if (nextStoken.length() > 0) session.stoken = nextStoken;
        return parseEntries(array, true);
    }

    public static List<Entry> listPersonal(String pdirFid, String token) throws Exception {
        if (token == null || token.trim().length() == 0) throw new Exception("请先填写 UC Cookie / Token");
        String url = FILE_SORT_URL + "&pdir_fid=" + encode(pdirFid == null ? "0" : pdirFid)
                + "&_page=1&_size=100&_fetch_total=1"
                + "&_sort=" + encode("file_type:asc,file_name:asc");
        JSONObject root = new JSONObject(getText(url, token));
        JSONObject data = root.optJSONObject("data");
        JSONArray array = data == null ? null : data.optJSONArray("list");
        if (array == null) throw new Exception(root.optString("message", "网盘目录读取失败"));
        return parseEntries(array, false);
    }

    public static Direct personalDownload(String fid, String token) throws Exception {
        if (token == null || token.trim().length() == 0) throw new Exception("请先填写 UC Cookie / Token");
        JSONObject body = new JSONObject();
        body.put("fids", new JSONArray().put(fid));
        return download(body, token);
    }

    /** 在个人网盘指定目录下新建文件夹，返回新目录 fid。 */
    public static String createFolder(String pdirFid, String name, String token) throws Exception {
        if (token == null || token.trim().length() == 0) throw new Exception("请先填写 UC Cookie / Token");
        JSONObject body = new JSONObject();
        body.put("pdir_fid", pdirFid == null || pdirFid.length() == 0 ? "0" : pdirFid);
        body.put("file_name", name == null ? "" : name.trim());
        body.put("dir_path", "");
        body.put("dir_init_lock", false);
        JSONObject root = new JSONObject(postJson(FILE_URL, body.toString(), token));
        if (root.optInt("code", -1) != 0) {
            throw new Exception(root.optString("message", "新建文件夹失败"));
        }
        JSONObject data = root.optJSONObject("data");
        return data == null ? "" : data.optString("fid", "");
    }

    /**
     * 上传单个文件到个人网盘。返回服务端任务 id 或 file id；上传流程失败时抛异常。
     */
    public static String uploadFile(String pdirFid, String fileName, String mime,
            java.io.File file, String token) throws Exception {
        if (token == null || token.trim().length() == 0) throw new Exception("请先填写 UC Cookie / Token");
        if (file == null || !file.isFile()) throw new Exception("本地文件不存在");
        String name = fileName == null || fileName.trim().length() == 0
                ? file.getName() : fileName.trim();
        String contentType = mime == null || mime.length() == 0
                ? "application/octet-stream" : mime;
        String md5 = digest(file, "MD5");
        String sha1 = digest(file, "SHA1");

        JSONObject pre = new JSONObject();
        pre.put("ccp_hash_update", true);
        pre.put("parallel_upload", true);
        pre.put("pdir_fid", pdirFid == null || pdirFid.length() == 0 ? "0" : pdirFid);
        pre.put("dir_name", "");
        pre.put("size", file.length());
        pre.put("file_name", name);
        pre.put("format_type", contentType);
        pre.put("l_updated_at", file.lastModified());
        pre.put("l_created_at", file.lastModified());
        JSONObject preRoot = new JSONObject(postJson(UPLOAD_PRE_URL, pre.toString(), token));
        JSONObject data = preRoot.optJSONObject("data");
        if (preRoot.optInt("code", -1) != 0 || data == null) {
            throw new Exception(preRoot.optString("message", "预上传失败"));
        }
        String taskId = data.optString("task_id", "");
        String uploadId = data.optString("upload_id", "");
        String objKey = data.optString("obj_key", "");
        String bucket = data.optString("bucket", "");
        // UC 的预上传可能不返回 bucket；默认使用官方 ul-zb。
        if (bucket.length() == 0) bucket = "ul-zb";
        String authInfo = data.optString("auth_info", "");
        if (taskId.length() == 0 || objKey.length() == 0) {
            throw new Exception(preRoot.optString("message", "上传任务创建失败"));
        }

        JSONObject hash = new JSONObject();
        hash.put("md5", md5);
        hash.put("sha1", sha1);
        hash.put("task_id", taskId);
        JSONObject hashRoot = new JSONObject(postJson(UPLOAD_HASH_URL, hash.toString(), token));
        JSONObject hashData = hashRoot.optJSONObject("data");
        if (hashRoot.optInt("code", -1) == 0 && hashData != null
                && hashData.optBoolean("finish", false)) {
            return taskId;
        }

        String ossDate = new java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'",
                java.util.Locale.US).format(new java.util.Date());
        String authKey = "";
        if (authInfo.length() > 0) {
            String resource = "/" + bucket + "/" + objKey;
            if (uploadId.length() > 0) resource += "?partNumber=1&uploadId=" + uploadId;
            String authMeta = "PUT\n\n" + contentType + "\n" + ossDate
                    + "\nx-oss-date:" + ossDate
                    + "\nx-oss-user-agent:aliyun-sdk-js/6.6.1 Chrome 98.0.4758.80 on Windows 10 64-bit\n"
                    + resource;
            JSONObject authBody = new JSONObject();
            authBody.put("auth_info", authInfo);
            authBody.put("auth_meta", authMeta);
            authBody.put("task_id", taskId);
            JSONObject authRoot = new JSONObject(postJson(UPLOAD_AUTH_URL, authBody.toString(), token));
            JSONObject authData = authRoot.optJSONObject("data");
            if (authRoot.optInt("code", -1) == 0 && authData != null) {
                authKey = authData.optString("auth_key", "");
            }
        }

        String uploadUrl = data.optString("upload_url", "");
        String uploadHost = uploadUrl;
        if (uploadHost.startsWith("https://")) uploadHost = uploadHost.substring(8);
        else if (uploadHost.startsWith("http://")) uploadHost = uploadHost.substring(7);
        if (uploadHost.startsWith("//")) uploadHost = uploadHost.substring(2);
        while (uploadHost.endsWith("/")) {
            uploadHost = uploadHost.substring(0, uploadHost.length() - 1);
        }
        if (uploadHost.length() == 0) {
            uploadUrl = "https://" + bucket + ".pds.uc.cn/" + objKey;
        } else {
            // 官方协议：bucket + "." + upload_url 的域名部分 + "/" + obj_key。
            if (!uploadHost.startsWith(bucket + ".")) {
                uploadHost = bucket + "." + uploadHost;
            }
            uploadUrl = "https://" + uploadHost + "/" + objKey;
        }
        if (uploadId.length() > 0 && uploadUrl.indexOf("uploadId=") < 0) {
            uploadUrl += (uploadUrl.indexOf('?') >= 0 ? "&" : "?")
                    + "partNumber=1&uploadId=" + encode(uploadId);
        }
        HttpURLConnection put = (HttpURLConnection) new URL(uploadUrl).openConnection();
        put.setConnectTimeout(20000);
        put.setReadTimeout(60000);
        put.setRequestMethod("PUT");
        put.setDoOutput(true);
        put.setFixedLengthStreamingMode(file.length());
        put.setRequestProperty("Content-Type", contentType);
        put.setRequestProperty("Content-MD5", contentMd5(md5));
        put.setRequestProperty("x-oss-date", ossDate);
        put.setRequestProperty("x-oss-user-agent",
                "aliyun-sdk-js/6.6.1 Chrome 98.0.4758.80 on Windows 10 64-bit");
        if (authKey.length() > 0) put.setRequestProperty("Authorization", authKey);
        InputStream input = null;
        OutputStream output = null;
        try {
            input = new java.io.FileInputStream(file);
            output = put.getOutputStream();
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
            output.flush();
            int status = put.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new Exception("上传失败：HTTP " + status);
            }
        } finally {
            if (input != null) try { input.close(); } catch (Exception ignored) {}
            if (output != null) try { output.close(); } catch (Exception ignored) {}
            put.disconnect();
        }

        JSONObject finish = new JSONObject();
        finish.put("task_id", taskId);
        finish.put("obj_key", objKey);
        JSONObject finishRoot = new JSONObject(postJson(UPLOAD_FINISH_URL, finish.toString(), token));
        if (finishRoot.optInt("code", -1) != 0) {
            throw new Exception(finishRoot.optString("message", "上传完成确认失败"));
        }
        return taskId;
    }

    private static String contentMd5(String hexMd5) throws Exception {
        byte[] bytes = new byte[hexMd5.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(
                    hexMd5.substring(i * 2, i * 2 + 2), 16);
        }
        return android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP);
    }

    private static String digest(java.io.File file, String algorithm) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance(algorithm);
        InputStream input = new java.io.FileInputStream(file);
        byte[] buffer = new byte[64 * 1024];
        int read;
        try {
            while ((read = input.read(buffer)) > 0) md.update(buffer, 0, read);
        } finally {
            input.close();
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }

    public static Direct shareDownload(ShareSession session, Entry entry, String token)
            throws Exception {
        JSONObject body = new JSONObject();
        body.put("fids", new JSONArray().put(entry.fid));
        body.put("pwd_id", session.shareId);
        body.put("stoken", session.stoken);
        body.put("fids_token", new JSONArray().put(entry.fidToken));
        return download(body, token);
    }

    private static Direct download(JSONObject body, String token) throws Exception {
        HttpURLConnection connection = open(DOWNLOAD_URL, token);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        OutputStream output = null;
        try {
            byte[] payload = body.toString().getBytes("UTF-8");
            connection.setFixedLengthStreamingMode(payload.length);
            output = connection.getOutputStream();
            output.write(payload);
            output.flush();
            int status = connection.getResponseCode();
            String pugs = findPugs(connection);
            InputStream input = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            JSONObject root = new JSONObject(readText(input));
            if (status < 200 || status >= 300) {
                throw new Exception(root.optString("message", "HTTP " + status));
            }
            JSONArray data = root.optJSONArray("data");
            JSONObject item = data == null ? null : data.optJSONObject(0);
            if (item == null) throw new Exception(root.optString("message", "下载直链为空"));
            Direct direct = new Direct();
            direct.url = item.optString("download_url", "");
            direct.cookie = pugs;
            if (direct.url.length() == 0) throw new Exception("下载直链为空");
            return direct;
        } finally {
            if (output != null) try { output.close(); } catch (Exception ignored) {}
            connection.disconnect();
        }
    }

    private static List<Entry> parseEntries(JSONArray array, boolean shared) {
        List<Entry> result = new ArrayList<Entry>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            Entry entry = new Entry();
            entry.fid = item.optString("fid", "");
            entry.fidToken = shared ? item.optString("share_fid_token", "") : "";
            entry.name = item.optString("file_name", "");
            entry.dir = item.optBoolean("dir", false);
            entry.size = item.optLong("size", 0L);
            entry.parent = item.optString("pdir_fid", "0");
            if (entry.name.length() == 0) entry.name = entry.fid;
            result.add(entry);
        }
        return result;
    }

    public static String shareIdFromUrl(String shareUrl) {
        if (shareUrl == null) return "";
        String url = shareUrl.trim();
        int index = url.indexOf("/s/");
        if (index >= 0) {
            String rest = url.substring(index + 3);
            int end = rest.length();
            for (int i = 0; i < rest.length(); i++) {
                char c = rest.charAt(i);
                if (c == '?' || c == '#' || c == '/') {
                    end = i;
                    break;
                }
            }
            return rest.substring(0, end).trim();
        }
        return "";
    }

    public static String passcodeFromUrl(String shareUrl) {
        if (shareUrl == null) return "";
        String[] keys = {"pwd=", "passcode=", "password="};
        for (String key : keys) {
            int index = shareUrl.indexOf(key);
            if (index >= 0) {
                String rest = shareUrl.substring(index + key.length());
                int end = rest.length();
                for (int i = 0; i < rest.length(); i++) {
                    char c = rest.charAt(i);
                    if (c == '&' || c == '#') {
                        end = i;
                        break;
                    }
                }
                return rest.substring(0, end).trim();
            }
        }
        return "";
    }

    private static String postJson(String url, String body, String token) throws Exception {
        HttpURLConnection connection = open(url, token);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        OutputStream output = null;
        try {
            byte[] payload = body.getBytes("UTF-8");
            connection.setFixedLengthStreamingMode(payload.length);
            output = connection.getOutputStream();
            output.write(payload);
            output.flush();
            int status = connection.getResponseCode();
            InputStream input = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            return readText(input);
        } finally {
            if (output != null) try { output.close(); } catch (Exception ignored) {}
            connection.disconnect();
        }
    }

    private static String getText(String url, String token) throws Exception {
        HttpURLConnection connection = open(url, token);
        try {
            int status = connection.getResponseCode();
            InputStream input = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            return readText(input);
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection open(String url, String token) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent",
                token != null && token.trim().length() > 0 ? BROWSER_UA : UA);
        connection.setRequestProperty("Origin", "https://drive.uc.cn");
        connection.setRequestProperty("Referer", "https://drive.uc.cn/");
        connection.setRequestProperty("Sec-Ch-Ua", "\"Not=A?Brand\";v=\"99\", \"Chromium\";v=\"100\", \"Google Chrome\";v=\"100\"");
        if (token != null && token.trim().length() > 0) {
            connection.setRequestProperty("Cookie", token.trim());
        }
        return connection;
    }

    private static String findPugs(HttpURLConnection connection) {
        for (java.util.Map.Entry<String, List<String>> entry
                : connection.getHeaderFields().entrySet()) {
            if (entry.getKey() == null || !"Set-Cookie".equalsIgnoreCase(entry.getKey())) continue;
            for (String value : entry.getValue()) {
                if (value == null) continue;
                String first = value.split(";", 2)[0].trim();
                if (first.startsWith("__pugs=") && first.length() > "__pugs=".length()) {
                    return first;
                }
            }
        }
        return "";
    }

    private static String readText(InputStream input) throws Exception {
        if (input == null) return "";
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = input.read(chunk)) > 0) buffer.write(chunk, 0, read);
        return new String(buffer.toByteArray(), "UTF-8");
    }

    private static String encode(String value) throws Exception {
        return URLEncoder.encode(value == null ? "" : value, "UTF-8").replace("+", "%20");
    }
}
