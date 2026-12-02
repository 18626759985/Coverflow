package wza.Cover.flow;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.Locale;

/** 检测 UC 分享目录中的最新 CoverFlazw APK，并支持凭 token 在软件内下载安装。 */
public final class UpdateChecker {

    public static final String SHARE_URL = "https://drive.uc.cn/s/a95925287eba4?public=1";
    private static final String SHARE_ID = "a95925287eba4";
    private static final String TOKEN_URL =
            "https://pc-api.uc.cn/1/clouddrive/share/sharepage/token?pr=UCBrowser&fr=pc";
    private static final String DETAIL_URL =
            "https://pc-api.uc.cn/1/clouddrive/share/sharepage/v2/detail?pr=UCBrowser&fr=pc";
    private static final String DOWNLOAD_URL =
            "https://pc-api.uc.cn/1/clouddrive/file/download?entry=ft&fr=pc&pr=UCBrowser";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final String UC_DRIVE_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) uc-cloud-drive/2.5.20"
                    + " Chrome/100.0.4896.160 Electron/18.3.5.4-b478491100"
                    + " Safari/537.36 Channel/pckk_other_ch";
    private static final String GUEST_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) uc-cloud-drive/2.5.20"
                    + " Chrome/100.0.4896.160 Electron/18.3.5.4-b478491100"
                    + " Safari/537.36 Channel/pckk_other_ch";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private UpdateChecker() {
    }

    static final class UpdateInfo {
        String version = "";
        String fileName = "";
        String fid = "";
        String fidToken = "";
        String stoken = "";
    }

    /** 打开软件时自动检测；只在发现新版本时弹窗，错误或无更新都静默。 */
    public static void autoCheck(final Activity activity) {
        if (activity == null || !PlayerPreferences.isAutoCheckUpdate(activity)) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                UpdateInfo info = null;
                try {
                    info = fetchLatestInfo(PlayerPreferences.getUcToken(activity));
                } catch (Exception ignored) {
                }
                if (info == null || info.version.length() == 0
                        || compareVersion(info.version, AboutActivity.APP_VERSION) <= 0) {
                    return;
                }
                final UpdateInfo found = info;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        offerUpdate(activity, found);
                    }
                });
            }
        }).start();
    }

    static void offerUpdate(final Activity activity, final UpdateInfo info) {
        boolean inApp = PlayerPreferences.isInAppUpdate(activity)
                && PlayerPreferences.getUcToken(activity).length() > 0;
        new AlertDialog.Builder(activity)
                .setTitle(R.string.about_check_update)
                .setMessage(activity.getString(inApp
                        ? R.string.update_in_app_confirm : R.string.update_available_confirm,
                        info.version))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(inApp ? R.string.update_download_install
                                : R.string.update_open_browser,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                if (PlayerPreferences.isInAppUpdate(activity)
                                        && PlayerPreferences.getUcToken(activity).length() > 0) {
                                    downloadAndInstall(activity, info);
                                } else {
                                    openBrowser(activity);
                                }
                            }
                        })
                .show();
    }

    public static void openBrowser(Context context) {
        try {
            context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(SHARE_URL)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(context, R.string.update_no_browser, Toast.LENGTH_SHORT).show();
        }
    }

    /** 软件内更新：取 UC 直链，下载 APK，再交给系统安装器。 */
    static void downloadAndInstall(final Activity activity, final UpdateInfo info) {
        final String token = PlayerPreferences.getUcToken(activity);
        if (token.length() == 0) {
            openBrowser(activity);
            return;
        }
        final ProgressDialog progress = new ProgressDialog(activity);
        progress.setMessage(activity.getString(R.string.update_downloading));
        progress.setCancelable(false);
        progress.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                try {
                    DirectLink direct = resolveDirectLink(info, token);
                    if (direct == null || direct.url.length() == 0) {
                        throw new Exception("没有获取到 UC 下载直链");
                    }
                    File target = UpdateFileProvider.file(activity);
                    downloadFile(direct.url, direct.cookie, token, target);
                    final File apk = target;
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (progress.isShowing()) progress.dismiss();
                            install(activity, apk);
                        }
                    });
                    return;
                } catch (Exception e) {
                    error = e.getMessage();
                    if (error == null || error.length() == 0) {
                        error = e.getClass().getSimpleName();
                    }
                }
                final String message = error;
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (progress.isShowing()) progress.dismiss();
                        Toast.makeText(activity,
                                activity.getString(R.string.update_download_failed, message),
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    private static void install(Activity activity, File apk) {
        if (!apk.isFile() || apk.length() == 0) {
            Toast.makeText(activity, R.string.update_download_failed,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        Uri uri = UpdateFileProvider.uri();
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            activity.startActivity(intent);
            Toast.makeText(activity, R.string.update_install_opened,
                    Toast.LENGTH_SHORT).show();
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, R.string.update_install_failed,
                    Toast.LENGTH_LONG).show();
        }
    }

    static UpdateInfo fetchLatestInfo(String token) throws Exception {
        JSONObject tokenBody = new JSONObject();
        tokenBody.put("pwd_id", SHARE_ID);
        tokenBody.put("passcode", "");
        tokenBody.put("support_visit_limit_private_share", true);
        JSONObject tokenRoot = new JSONObject(postJson(TOKEN_URL, tokenBody.toString(), token));
        JSONObject tokenData = tokenRoot.optJSONObject("data");
        if (tokenData == null) throw new Exception(tokenRoot.optString("message", "分享信息读取失败"));
        String stoken = tokenData.optString("stoken", "");
        if (stoken.length() == 0) throw new Exception("分享令牌为空");

        ListResult rootResult = fetchList(stoken, "0", token);
        JSONArray rootList = rootResult.list;
        String latestStoken = rootResult.stoken;
        String folderFid = "";
        for (int i = 0; i < rootList.length(); i++) {
            JSONObject item = rootList.optJSONObject(i);
            if (item == null || !item.optBoolean("dir")) continue;
            String name = item.optString("file_name", "").toLowerCase(Locale.US);
            if (name.contains("coverflazw")) {
                folderFid = item.optString("fid", "");
                break;
            }
        }
        ListResult filesResult = folderFid.length() > 0
                ? fetchList(stoken, folderFid, token) : rootResult;
        JSONArray files = filesResult.list;
        String downloadStoken = filesResult.stoken.length() > 0
                ? filesResult.stoken : latestStoken;
        UpdateInfo best = null;
        for (int i = 0; i < files.length(); i++) {
            JSONObject item = files.optJSONObject(i);
            if (item == null || item.optBoolean("dir")) continue;
            String name = item.optString("file_name", "");
            if (!name.toLowerCase(Locale.US).endsWith(".apk")) continue;
            String version = versionFromApkName(name);
            JSONObject apkInfo = item.optJSONObject("apk_info");
            if (apkInfo != null) {
                String declared = apkInfo.optString("version_name", "");
                if (declared.length() > 0) version = declared;
            }
            if (version == null || version.length() == 0) continue;
            if (best == null || compareVersion(version, best.version) > 0) {
                UpdateInfo info = new UpdateInfo();
                info.version = version;
                info.fileName = name;
                info.fid = item.optString("fid", "");
                info.fidToken = item.optString("share_fid_token", "");
                info.stoken = downloadStoken.length() > 0 ? downloadStoken : stoken;
                best = info;
            }
        }
        return best;
    }

    private static final class ListResult {
        final JSONArray list;
        final String stoken;

        ListResult(JSONArray list, String stoken) {
            this.list = list;
            this.stoken = stoken == null ? "" : stoken;
        }
    }

    private static ListResult fetchList(String stoken, String pdirFid, String token) throws Exception {
        JSONObject body = new JSONObject();
        body.put("pwd_id", SHARE_ID);
        body.put("stoken", stoken);
        body.put("pdir_fid", pdirFid);
        body.put("force", 0);
        body.put("_page", 1);
        body.put("_size", 100);
        body.put("_fetch_total", 1);
        body.put("_sort", "file_type:asc,file_name:asc");
        body.put("ver", 2);
        JSONObject root = new JSONObject(postJson(DETAIL_URL, body.toString(), token));
        JSONObject data = root.optJSONObject("data");
        JSONObject detail = data == null ? null : data.optJSONObject("detail_info");
        JSONArray list = detail == null ? null : detail.optJSONArray("list");
        if (list == null) throw new Exception(root.optString("message", "文件列表读取失败"));
        JSONObject tokenInfo = data.optJSONObject("token_info");
        String nextStoken = tokenInfo == null ? "" : tokenInfo.optString("stoken", "");
        return new ListResult(list, nextStoken);
    }

    private static final class DirectLink {
        final String url;
        final String cookie;

        DirectLink(String url, String cookie) {
            this.url = url;
            this.cookie = cookie;
        }
    }

    private static DirectLink resolveDirectLink(UpdateInfo info, String token) throws Exception {
        try {
            return resolveDirectLinkOnce(info, token);
        } catch (Exception first) {
            String message = first.getMessage();
            if (token != null && token.length() > 0 && message != null
                    && message.contains("HTTP 403")) {
                // 登录 Cookie 失效时公共分享仍可按游客方式取直链。
                return resolveDirectLinkOnce(info, "");
            }
            throw first;
        }
    }

    private static DirectLink resolveDirectLinkOnce(UpdateInfo info, String token) throws Exception {
        if (info.fid.length() == 0 || info.fidToken.length() == 0) {
            throw new Exception("缺少分享文件标识");
        }
        JSONObject body = new JSONObject();
        body.put("fids", new JSONArray().put(info.fid));
        body.put("pwd_id", SHARE_ID);
        body.put("stoken", info.stoken);
        body.put("fids_token", new JSONArray().put(info.fidToken));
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
            String text = readText(input);
            if (status < 200 || status >= 300) {
                throw new Exception("取直链失败：HTTP " + status + " " + text);
            }
            JSONObject root = new JSONObject(text);
            JSONObject item = root.optJSONArray("data") == null
                    ? null : root.optJSONArray("data").optJSONObject(0);
            if (item == null) throw new Exception(root.optString("message", "下载直链为空"));
            String url = item.optString("download_url", "");
            if (url.length() == 0) throw new Exception("下载直链为空");
            return new DirectLink(url, pugs);
        } finally {
            if (output != null) try { output.close(); } catch (Exception ignored) {}
            connection.disconnect();
        }
    }

    private static void downloadFile(String url, String pugs, String token, File target)
            throws Exception {
        target.getParentFile().mkdirs();
        String tokenCookie = token == null ? "" : token.trim();
        String pugsCookie = pugs == null ? "" : pugs.trim();
        String[] cookies = new String[]{
                pugsCookie.length() > 0 && tokenCookie.length() > 0
                        ? pugsCookie + "; " + tokenCookie
                        : (tokenCookie.length() > 0 ? tokenCookie : pugsCookie),
                pugsCookie,
                ""
        };
        Exception last = null;
        for (int attempt = 0; attempt < cookies.length; attempt++) {
            HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(60000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", attempt == 0
                    ? "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                            + " (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
                    : GUEST_UA);
            connection.setRequestProperty("Referer", "https://drive.uc.cn/");
            connection.setRequestProperty("Origin", "https://drive.uc.cn");
            connection.setRequestProperty("Accept", "*/*");
            if (cookies[attempt].length() > 0) {
                connection.setRequestProperty("Cookie", cookies[attempt]);
            }
            InputStream input = null;
            FileOutputStream output = null;
            try {
                int status = connection.getResponseCode();
                if (status >= 200 && status < 300) {
                    input = connection.getInputStream();
                    output = new FileOutputStream(target);
                    byte[] chunk = new byte[32 * 1024];
                    int read;
                    while ((read = input.read(chunk)) > 0) output.write(chunk, 0, read);
                    output.flush();
                    return;
                }
                String body = readText(connection.getErrorStream());
                last = new Exception("下载失败：HTTP " + status
                        + (body.length() == 0 ? "" : " " + body));
                if (status != 401 && status != 403) break;
            } catch (Exception e) {
                last = e;
            } finally {
                if (input != null) try { input.close(); } catch (Exception ignored) {}
                if (output != null) try { output.close(); } catch (Exception ignored) {}
                connection.disconnect();
            }
        }
        target.delete();
        throw last == null ? new Exception("下载失败") : last;
    }

    private static String findPugs(HttpURLConnection connection) {
        for (java.util.Map.Entry<String, List<String>> entry
                : connection.getHeaderFields().entrySet()) {
            if (entry.getKey() == null
                    || !"Set-Cookie".equalsIgnoreCase(entry.getKey())) continue;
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

    private static int compareVersion(String newer, String current) {
        String[] left = newer == null ? new String[0] : newer.split("\\.");
        String[] right = current == null ? new String[0] : current.split("\\.");
        int count = Math.max(left.length, right.length);
        for (int i = 0; i < count; i++) {
            int l = parse(i < left.length ? left[i] : "0");
            int r = parse(i < right.length ? right[i] : "0");
            if (l != r) return l > r ? 1 : -1;
        }
        return 0;
    }

    private static int parse(String value) {
        int result = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') break;
            result = result * 10 + (c - '0');
        }
        return result;
    }

    private static String versionFromApkName(String name) {
        String lower = name.toLowerCase(Locale.US);
        int start = lower.indexOf("coverflazw-");
        if (start < 0) return "";
        int end = lower.lastIndexOf(".apk");
        if (end <= start) return "";
        return name.substring(start + "coverflazw-".length(), end).trim();
    }

    private static HttpURLConnection open(String url, String cookie) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        boolean loggedIn = cookie != null && cookie.trim().length() > 0;
        connection.setRequestProperty("User-Agent", loggedIn ? USER_AGENT : UC_DRIVE_UA);
        connection.setRequestProperty("Accept", "application/json, text/plain, */*");
        connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
        connection.setRequestProperty("Origin", "https://drive.uc.cn");
        connection.setRequestProperty("Referer", "https://drive.uc.cn/");
        connection.setRequestProperty("Sec-Ch-Ua",
                "\"Not=A?Brand\";v=\"99\", \"Chromium\";v=\"100\", \"Google Chrome\";v=\"100\"");
        if (loggedIn) {
            connection.setRequestProperty("Cookie", cookie.trim());
        }
        return connection;
    }

    private static String postJson(String url, String body, String cookie) throws Exception {
        HttpURLConnection connection = open(url, cookie);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        OutputStream output = null;
        InputStream input = null;
        try {
            byte[] payload = body.getBytes("UTF-8");
            connection.setFixedLengthStreamingMode(payload.length);
            output = connection.getOutputStream();
            output.write(payload);
            output.flush();
            int status = connection.getResponseCode();
            input = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            return readText(input);
        } finally {
            if (output != null) try { output.close(); } catch (Exception ignored) {}
            if (input != null) try { input.close(); } catch (Exception ignored) {}
            connection.disconnect();
        }
    }

    private static String readText(InputStream input) throws Exception {
        if (input == null) return "";
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = input.read(chunk)) > 0) buffer.write(chunk, 0, read);
        return new String(buffer.toByteArray(), "UTF-8");
    }

    /** 供关于页复用：返回最新版本号。 */
    static String fetchLatestVersion() throws Exception {
        UpdateInfo info = fetchLatestInfo("");
        return info == null ? null : info.version;
    }
}
