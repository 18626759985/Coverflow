package wza.Cover.flow;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * 「关于」二级界面：显示应用名、版本号、开发者邮箱。
 * 点击邮箱地址唤出系统邮件客户端，点击关闭返回。
 */
public class AboutActivity extends Activity {

    public static final String APP_VERSION = "4.4.54";
    private static final String SHARE_ID = "a95925287eba4";
    private static final String SHARE_URL = "https://drive.uc.cn/s/a95925287eba4?public=1";
    private static final String TOKEN_URL =
            "https://pc-api.uc.cn/1/clouddrive/share/sharepage/token?pr=UCBrowser&fr=pc";
    private static final String DETAIL_URL =
            "https://pc-api.uc.cn/1/clouddrive/share/sharepage/v2/detail?pr=UCBrowser&fr=pc";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private boolean checkingUpdate;
    private boolean changelogLoading;
    private Button updateButton;
    private Button changelogButton;
    private Button tutorialButton;
    private static final String CHANGELOG_URL =
            "https://raw.githubusercontent.com/18626759985/CoverFlazw/main/CHANGELOG.md";

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LanguageManager.wrap(GlobalBackground.wrap(newBase)));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (PlayerPreferences.getDesignStyle(this)
                == PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS) {
            setTheme(R.style.SettingsThemeGlass);
        }
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);
        GlassStyle.apply(this);

        TextView appName = findViewById(R.id.about_app_name);
        TextView version = findViewById(R.id.about_version);
        TextView developer = findViewById(R.id.about_developer);
        TextView feedback = findViewById(R.id.about_feedback);
        View close = findViewById(R.id.about_close);
        updateButton = findViewById(R.id.btn_check_update);
        changelogButton = findViewById(R.id.btn_about_changelog);
        tutorialButton = findViewById(R.id.btn_about_tutorial);

        appName.setText(R.string.app_name);
        // 版本号用常量，本项目构建流程不生成 BuildConfig
        version.setText(getString(R.string.about_app_version, APP_VERSION));
        developer.setText(R.string.about_developer);
        feedback.setText(R.string.about_feedback);

        ClickHandler handler = new ClickHandler();
        feedback.setOnClickListener(handler);
        close.setOnClickListener(handler);
        updateButton.setOnClickListener(handler);
        changelogButton.setOnClickListener(handler);
        tutorialButton.setOnClickListener(handler);
    }

    /** 关于界面的点击处理：点邮箱唤起邮件客户端，点关闭返回。 */
    private final class ClickHandler implements View.OnClickListener {
        @Override
        public void onClick(View view) {
            int id = view.getId();
            if (id == R.id.about_feedback) {
                Intent intent = new Intent(Intent.ACTION_SENDTO);
                intent.setData(Uri.parse("mailto:vvzan@qq.com"));
                // 只有真的能处理邮件 intent 时才跳，避免闪退
                if (intent.resolveActivity(getPackageManager()) != null) {
                    startActivity(intent);
                }
            } else if (id == R.id.btn_check_update) {
                checkForUpdates();
            } else if (id == R.id.btn_about_changelog) {
                showChangelog();
            } else if (id == R.id.btn_about_tutorial) {
                showTextDialog(R.string.about_tutorial, getString(R.string.about_tutorial_text));
            } else {
                finish();
            }
        }
    }

    /** 从 GitHub 读取最新更新日志，只在内存中展示，不写入本地文件。 */
    private void showChangelog() {
        if (changelogLoading) return;
        changelogLoading = true;
        if (changelogButton != null) changelogButton.setEnabled(false);
        Toast.makeText(this, R.string.about_changelog_loading, Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String text = null;
                String error = null;
                HttpURLConnection connection = null;
                InputStream input = null;
                try {
                    connection = (HttpURLConnection) new URL(CHANGELOG_URL).openConnection();
                    connection.setConnectTimeout(15000);
                    connection.setReadTimeout(30000);
                    connection.setInstanceFollowRedirects(true);
                    connection.setRequestProperty("User-Agent", "CoverFlazw-Changelog");
                    int status = connection.getResponseCode();
                    input = status >= 200 && status < 300
                            ? connection.getInputStream() : connection.getErrorStream();
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    byte[] chunk = new byte[8192];
                    int read;
                    while (input != null && (read = input.read(chunk)) > 0) {
                        buffer.write(chunk, 0, read);
                    }
                    String body = new String(buffer.toByteArray(), "UTF-8").trim();
                    if (status < 200 || status >= 300) {
                        error = "HTTP " + status;
                    } else if (body.length() == 0) {
                        error = "文件为空";
                    } else {
                        text = body;
                    }
                } catch (Exception e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    if (input != null) try { input.close(); } catch (Exception ignored) {}
                    if (connection != null) connection.disconnect();
                }
                final String content = text;
                final String failure = error;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        changelogLoading = false;
                        if (changelogButton != null) changelogButton.setEnabled(true);
                        if (isFinishing() || isDestroyed()) return;
                        if (failure != null) {
                            Toast.makeText(AboutActivity.this,
                                    getString(R.string.about_changelog_failed, failure),
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        showChangelogDialog(content);
                    }
                });
            }
        }).start();
    }

    private void showChangelogDialog(String text) {
        showTextDialog(R.string.about_changelog, text);
    }

    private void showTextDialog(int titleRes, String text) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(24, 16, 24, 8);
        TextView content = new TextView(this);
        content.setText(text);
        content.setTextSize(14f);
        content.setTextColor(getColor(R.color.md3_text_primary));
        content.setTextIsSelectable(true);
        content.setLineSpacing(5f, 1f);
        box.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this)
                .setTitle(titleRes)
                .setView(scroll)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void checkForUpdates() {
        if (checkingUpdate) return;
        checkingUpdate = true;
        updateButton.setEnabled(false);
        updateButton.setText(R.string.about_checking_update);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String latestVersion = null;
                String error = null;
                UpdateChecker.UpdateInfo info = null;
                try {
                    info = UpdateChecker.fetchLatestInfo(
                            PlayerPreferences.getUcToken(AboutActivity.this));
                    latestVersion = info == null ? null : info.version;
                    if (latestVersion == null || latestVersion.length() == 0) {
                        error = "没有找到更新文件";
                    }
                } catch (Exception e) {
                    error = e.getMessage();
                    if (error == null || error.length() == 0) {
                        error = e.getClass().getSimpleName();
                    }
                }
                final String latest = latestVersion;
                final String failure = error;
                final UpdateChecker.UpdateInfo found = info;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        checkingUpdate = false;
                        updateButton.setEnabled(true);
                        updateButton.setText(R.string.about_check_update);
                        if (failure != null) {
                            Toast.makeText(AboutActivity.this,
                                    getString(R.string.about_check_update_failed, failure),
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (compareVersion(latest, APP_VERSION) > 0) {
                            if (PlayerPreferences.isInAppUpdate(AboutActivity.this)
                                    && PlayerPreferences.getUcToken(AboutActivity.this).length() > 0) {
                                UpdateChecker.offerUpdate(AboutActivity.this, found);
                            } else {
                                Toast.makeText(AboutActivity.this,
                                        getString(R.string.about_new_version, latest),
                                        Toast.LENGTH_LONG).show();
                                openSharePage();
                            }
                        } else {
                            Toast.makeText(AboutActivity.this,
                                    R.string.about_latest_version,
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        }).start();
    }

    private void openSharePage() {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(SHARE_URL));
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this,
                    getString(R.string.about_check_update_failed, "无法打开浏览器"),
                    Toast.LENGTH_SHORT).show();
        }
    }

    /** 读取 UC 分享目录，返回其中版本号最高的 CoverFlazw-*.apk。 */
    private String fetchLatestVersion() throws Exception {
        JSONObject tokenBody = new JSONObject();
        tokenBody.put("pwd_id", SHARE_ID);
        tokenBody.put("passcode", "");
        tokenBody.put("support_visit_limit_private_share", true);
        JSONObject tokenRoot = new JSONObject(postJson(TOKEN_URL, tokenBody.toString()));
        JSONObject tokenData = tokenRoot.optJSONObject("data");
        if (tokenData == null) {
            throw new Exception(tokenRoot.optString("message", "分享信息读取失败"));
        }
        String stoken = tokenData.optString("stoken", "");
        if (stoken.length() == 0) {
            throw new Exception("分享令牌为空");
        }

        JSONArray rootList = fetchList(stoken, "0");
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
        JSONArray files = folderFid.length() > 0 ? fetchList(stoken, folderFid) : rootList;

        String bestVersion = null;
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
            if (bestVersion == null || compareVersion(version, bestVersion) > 0) {
                bestVersion = version;
            }
        }
        return bestVersion;
    }

    private JSONArray fetchList(String stoken, String pdirFid) throws Exception {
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
        JSONObject root = new JSONObject(postJson(DETAIL_URL, body.toString()));
        JSONObject data = root.optJSONObject("data");
        JSONObject detail = data == null ? null : data.optJSONObject("detail_info");
        JSONArray list = detail == null ? null : detail.optJSONArray("list");
        if (list == null) {
            throw new Exception(root.optString("message", "文件列表读取失败"));
        }
        return list;
    }

    private static String versionFromApkName(String name) {
        String lower = name.toLowerCase(Locale.US);
        int start = lower.indexOf("coverflazw-");
        if (start < 0) return "";
        int end = lower.lastIndexOf(".apk");
        if (end <= start) return "";
        return name.substring(start + "coverflazw-".length(), end).trim();
    }

    /** 比较 4.4.14 与 4.4.9；返回 >0 表示 newer 更新。 */
    private static int compareVersion(String newer, String current) {
        String[] left = newer == null ? new String[0] : newer.split("\\.");
        String[] right = current == null ? new String[0] : current.split("\\.");
        int count = Math.max(left.length, right.length);
        for (int i = 0; i < count; i++) {
            int l = parseVersionPart(i < left.length ? left[i] : "0");
            int r = parseVersionPart(i < right.length ? right[i] : "0");
            if (l != r) return l > r ? 1 : -1;
        }
        return 0;
    }

    private static int parseVersionPart(String value) {
        int result = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') break;
            result = result * 10 + (c - '0');
        }
        return result;
    }

    private static String postJson(String url, String body) throws Exception {
        HttpURLConnection connection = null;
        InputStream input = null;
        OutputStream output = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(12000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("User-Agent", USER_AGENT);
            connection.setRequestProperty("Origin", "https://drive.uc.cn");
            connection.setRequestProperty("Referer", "https://drive.uc.cn/");
            byte[] payload = body.getBytes("UTF-8");
            connection.setFixedLengthStreamingMode(payload.length);
            output = connection.getOutputStream();
            output.write(payload);
            output.flush();
            int status = connection.getResponseCode();
            input = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            if (input == null) return "";
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            return new String(buffer.toByteArray(), "UTF-8");
        } finally {
            if (output != null) try { output.close(); } catch (Exception ignored) {}
            if (input != null) try { input.close(); } catch (Exception ignored) {}
            if (connection != null) connection.disconnect();
        }
    }
}
