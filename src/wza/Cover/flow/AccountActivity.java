package wza.Cover.flow;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 「自建服务器账号」界面：注册 / 登录 / 上传备份 / 从服务器恢复 / 退出登录。
 *
 * <p>服务端由旧安卓手机上的 KSWeb 提供（PHP + MySQL），接口见 {@link AccountClient}。
 * 界面全部用代码搭建，避免为一个二级页面再加一套 layout/字符串资源；配色沿用
 * 设置页的 MD3 浅色主题，外层是 {@link ThemedActivity}，所以主题色与液态玻璃样式会自动跟随。
 *
 * <p>所有网络请求都在后台线程，结果回主线程刷新；令牌过期（HTTP 401）会清掉本地登录状态
 * 并提示重新登录。
 */
public class AccountActivity extends ThemedActivity implements View.OnClickListener {

    private static final int ID_UPLOAD_FULL = 1001;
    private static final int ID_UPLOAD_SETTINGS = 1002;
    private static final int ID_REFRESH = 1003;
    private static final int ID_LOGOUT = 1004;
    private static final int ID_DISCOVER = 1005;
    private static final int ID_MANUAL = 1006;
    private static final int ID_ADVANCED = 1007;
    private static final int ID_REFRESH_ALL = 1008;
    private static final int REQUEST_AVATAR = 2101;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private EditText serverInput;
    private EditText userInput;
    private EditText passwordInput;
    private EditText codeInput;
    private LinearLayout serverEditGroup;
    private LinearLayout codeGroup;
    private TextView serverValue;
    private Button discoverButton;
    private Button manualButton;
    private LinearLayout loginGroup;
    private LinearLayout accountGroup;
    private LinearLayout backupList;
    private TextView accountInfo;
    private TextView statusView;
    private TextView emptyBackups;
    private Switch autoSyncSwitch;
    private Button loginButton;
    private Button registerButton;
    private Button testButton;
    private LinearLayout authRow;
    private ImageView avatarView;
    private Uri pendingAvatarUri;
    private TextView pendingAvatarName;
    private AlertDialog authDialog;

    private volatile boolean busy;
    private volatile boolean discovering;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildContent());
        refreshUi();
        // 没保存过服务器地址就先自动在局域网里找，用户不用填 IP
        if (!ServerAccount.isLoggedIn(this) && ServerAccount.getServerUrl(this).length() == 0) {
            autoDiscover();
        }
        AutoBackupScheduler.schedule(this);
    }

    // ------------------------------------------------------------------
    // 界面搭建
    // ------------------------------------------------------------------

    private View buildContent() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(getColorCompat(R.color.md3_background));
        root.setPadding(dp(16), dp(16), dp(16), dp(16));

        TextView title = new TextView(this);
        title.setText("账号管理");
        title.setTextColor(getColorCompat(R.color.md3_text_primary));
        title.setTextSize(24);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title);

        TextView desc = new TextView(this);
        desc.setText("管理自建服务器账号，或使用高级备份 / 恢复。");
        desc.setTextColor(getColorCompat(R.color.md3_text_secondary));
        desc.setTextSize(12);
        desc.setPadding(0, dp(6), 0, 0);
        root.addView(desc);

        Button advanced = new Button(this);
        advanced.setText("高级备份 / 恢复");
        advanced.setId(ID_ADVANCED);
        advanced.setOnClickListener(this);
        LinearLayout.LayoutParams advancedParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        advancedParams.topMargin = dp(10);
        root.addView(advanced, advancedParams);

        TextView accountTitle = new TextView(this);
        accountTitle.setText("自建服务器账号");
        accountTitle.setTextColor(getColorCompat(R.color.md3_text_primary));
        accountTitle.setTextSize(16);
        accountTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        accountTitle.setPadding(0, dp(14), 0, 0);
        root.addView(accountTitle);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollParams.topMargin = dp(10);
        root.addView(scroll, scrollParams);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_md3_card);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        scroll.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addLabel(card, "服务器");
        serverValue = new TextView(this);
        serverValue.setText("正在查找局域网里的服务器…");
        serverValue.setTextColor(getColorCompat(R.color.md3_text_primary));
        serverValue.setTextSize(13);
        card.addView(serverValue);

        LinearLayout serverRow = new LinearLayout(this);
        serverRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams serverRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        serverRowParams.topMargin = dp(8);
        card.addView(serverRow, serverRowParams);
        discoverButton = addRowButton(serverRow, "自动查找服务器", 0);
        manualButton = addRowButton(serverRow, "手动填写地址", dp(8));
        discoverButton.setId(ID_DISCOVER);
        manualButton.setId(ID_MANUAL);
        discoverButton.setOnClickListener(this);
        manualButton.setOnClickListener(this);

        serverEditGroup = new LinearLayout(this);
        serverEditGroup.setOrientation(LinearLayout.VERTICAL);
        serverEditGroup.setVisibility(View.GONE);
        card.addView(serverEditGroup);
        serverInput = addInput(serverEditGroup, "http://192.168.1.23:8080/coverflow/api.php", false);
        addHint(serverEditGroup, "只填到 /coverflow 也行，会自动补 /api.php；一般不需要手动填");

        loginGroup = new LinearLayout(this);
        loginGroup.setOrientation(LinearLayout.VERTICAL);
        loginGroup.setVisibility(View.GONE);
        card.addView(loginGroup);
        addLabel(loginGroup, "账号");
        userInput = addInput(loginGroup, "3-32 位中文、字母、数字或下划线", false);
        addLabel(loginGroup, "密码");
        passwordInput = addInput(loginGroup, "至少 6 位", true);
        codeGroup = new LinearLayout(this);
        codeGroup.setOrientation(LinearLayout.VERTICAL);
        codeGroup.setVisibility(View.GONE);
        loginGroup.addView(codeGroup);
        addLabel(codeGroup, "邀请码（服务器开启了邀请码才需要）");
        codeInput = addInput(codeGroup, "服务器端设置的邀请码", false);

        // 三个按钮：测试连接 / 注册 / 登录
        LinearLayout buttonRow = new LinearLayout(this);
        buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(16);
        card.addView(buttonRow, rowParams);
        testButton = addRowButton(buttonRow, "测试连接", 0);
        registerButton = addRowButton(buttonRow, "注册", dp(8));
        loginButton = addRowButton(buttonRow, "登录", dp(8));
        testButton.setOnClickListener(this);
        registerButton.setOnClickListener(this);
        loginButton.setOnClickListener(this);
        authRow = buttonRow;

        accountGroup = new LinearLayout(this);
        accountGroup.setOrientation(LinearLayout.VERTICAL);
        card.addView(accountGroup);

        avatarView = new ImageView(this);
        avatarView.setVisibility(View.GONE);
        avatarView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatarView.setBackgroundResource(R.drawable.bg_cover_rounded);
        LinearLayout.LayoutParams avatarParams =
                new LinearLayout.LayoutParams(dp(72), dp(72));
        avatarParams.topMargin = dp(6);
        accountGroup.addView(avatarView, avatarParams);

        accountInfo = new TextView(this);
        accountInfo.setTextColor(getColorCompat(R.color.md3_text_primary));
        accountInfo.setTextSize(13);
        accountGroup.addView(accountInfo);

        Button uploadFull = addButton(accountGroup, "上传高级备份到服务器", dp(14));
        uploadFull.setId(ID_UPLOAD_FULL);
        uploadFull.setOnClickListener(this);
        Button uploadSettings = addButton(accountGroup, "只上传设置", dp(8));
        uploadSettings.setId(ID_UPLOAD_SETTINGS);
        uploadSettings.setOnClickListener(this);
        Button restoreAdvanced = addButton(accountGroup, "从服务器恢复高级备份", dp(8));
        restoreAdvanced.setId(ID_REFRESH);
        restoreAdvanced.setOnClickListener(this);
        Button refresh = addButton(accountGroup, "刷新备份列表", dp(8));
        refresh.setId(ID_REFRESH_ALL);
        refresh.setOnClickListener(this);

        TextView listTitle = new TextView(this);
        listTitle.setText("服务器备份（点「恢复」还原）");
        listTitle.setTextColor(getColorCompat(R.color.md3_text_primary));
        listTitle.setTextSize(13);
        listTitle.setPadding(0, dp(16), 0, 0);
        accountGroup.addView(listTitle);

        emptyBackups = new TextView(this);
        emptyBackups.setText("还没有备份，先点上面的「上传」");
        emptyBackups.setTextColor(getColorCompat(R.color.md3_text_secondary));
        emptyBackups.setTextSize(12);
        emptyBackups.setPadding(0, dp(6), 0, 0);
        accountGroup.addView(emptyBackups);

        backupList = new LinearLayout(this);
        backupList.setOrientation(LinearLayout.VERTICAL);
        accountGroup.addView(backupList);

        autoSyncSwitch = new Switch(this);
        autoSyncSwitch.setText("每日自动备份时同步到服务器");
        autoSyncSwitch.setTextColor(getColorCompat(R.color.md3_text_primary));
        autoSyncSwitch.setPadding(0, dp(14), 0, 0);
        autoSyncSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                ServerAccount.setAutoSync(AccountActivity.this, isChecked);
                AutoBackupScheduler.schedule(AccountActivity.this);
                Toast.makeText(AccountActivity.this,
                        isChecked ? "已开启：每天自动备份时上传到服务器" : "已关闭自动同步",
                        Toast.LENGTH_SHORT).show();
            }
        });
        accountGroup.addView(autoSyncSwitch);

        Button logout = addButton(accountGroup, "退出登录", dp(14));
        logout.setId(ID_LOGOUT);
        logout.setBackgroundResource(R.drawable.bg_md3_button_outlined);
        logout.setTextColor(getColorCompat(R.color.md3_primary));
        logout.setOnClickListener(this);

        statusView = new TextView(this);
        statusView.setTextColor(getColorCompat(R.color.md3_text_primary));
        statusView.setTextSize(13);
        statusView.setPadding(0, dp(18), 0, 0);
        statusView.setText("未登录：先测试连接，再注册或登录");
        card.addView(statusView);

        Button close = new Button(this);
        close.setText("关闭");
        close.setBackgroundResource(R.drawable.bg_md3_button_outlined);
        close.setTextColor(getColorCompat(R.color.md3_primary));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                finish();
            }
        });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        closeParams.topMargin = dp(12);
        root.addView(close, closeParams);
        return root;
    }

    private void addLabel(LinearLayout parent, String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(getColorCompat(R.color.md3_text_secondary));
        label.setTextSize(12);
        label.setPadding(0, dp(12), 0, dp(4));
        parent.addView(label);
    }

    private void addHint(LinearLayout parent, String text) {
        TextView hint = new TextView(this);
        hint.setText(text);
        hint.setTextColor(getColorCompat(R.color.md3_text_secondary));
        hint.setTextSize(11);
        hint.setPadding(0, dp(4), 0, 0);
        parent.addView(hint);
    }

    private EditText addInput(LinearLayout parent, String hint, boolean password) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setSingleLine(true);
        input.setTextSize(14);
        input.setBackgroundResource(R.drawable.bg_md3_field);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (password) {
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        } else {
            input.setInputType(InputType.TYPE_CLASS_TEXT);
        }
        parent.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return input;
    }

    private Button addRowButton(LinearLayout row, String text, int marginStart) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(13);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        params.setMarginStart(marginStart);
        row.addView(button, params);
        return button;
    }

    private Button addButton(LinearLayout parent, String text, int marginTop) {
        Button button = new Button(this);
        button.setText(text);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = marginTop;
        parent.addView(button, params);
        return button;
    }

    // ------------------------------------------------------------------
    // 点击分发
    // ------------------------------------------------------------------

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == ID_DISCOVER) {
            autoDiscover();
        } else if (id == ID_ADVANCED) {
            startActivity(new android.content.Intent(this, BackupActivity.class));
        } else if (id == ID_MANUAL) {
            boolean show = serverEditGroup.getVisibility() != View.VISIBLE;
            serverEditGroup.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) {
                serverInput.requestFocus();
            }
        } else if (id == testButton.getId()) {
            testConnection();
        } else if (id == registerButton.getId()) {
            register();
        } else if (id == loginButton.getId()) {
            login();
        } else if (id == ID_UPLOAD_FULL) {
            uploadFullBackup();
        } else if (id == ID_UPLOAD_SETTINGS) {
            uploadSettingsOnly();
        } else if (id == ID_REFRESH) {
            loadBackups(true, true);
        } else if (id == ID_REFRESH_ALL) {
            loadBackups(true, false);
        } else if (id == ID_LOGOUT) {
            logout();
        }
    }

    // ------------------------------------------------------------------
    // 账号操作
    // ------------------------------------------------------------------

    private String serverUrl() {
        return serverInput.getText().toString();
    }

    private void rememberServer() {
        try {
            ServerAccount.setServerUrl(this, AccountClient.normalizeBase(serverUrl()));
        } catch (Exception ignored) {
        }
    }

    private void testConnection() {
        final String url = serverUrl();
        if (!ensureServer()) {
            return;
        }
        rememberServer();
        submit("正在连接服务器…", new Action() {
            @Override
            public void run() throws Exception {
                final JSONObject info = AccountClient.ping(url);
                final String message = "连接成功：" + info.optString("name")
                        + " v" + info.optString("version");
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        applyServerInfo(info);
                        serverValue.setText("服务器可用：" + info.optString("name"));
                        postStatus(message, false);
                    }
                });
            }
        });
    }

    /** 在局域网里自动找服务端：不用用户填 IP。 */
    private void autoDiscover() {
        if (discovering) {
            return;
        }
        discovering = true;
        discoverButton.setEnabled(false);
        serverValue.setText("正在局域网里查找服务器…");
        statusView.setText("正在查找服务器（约 5-10 秒）…");
        LanDiscovery.start(this, new LanDiscovery.Listener() {
            @Override
            public void onProgress(final int scanned, final int total) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (!ServerAccount.isLoggedIn(AccountActivity.this)) {
                            serverValue.setText("正在查找… 已扫描 " + scanned + "/" + total);
                        }
                    }
                });
            }

            @Override
            public void onFound(final String apiUrl, final JSONObject info) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        serverInput.setText(apiUrl);
                        rememberServer();
                        applyServerInfo(info);
                        serverValue.setText("已找到：" + apiUrl);
                        statusView.setText("服务器已就绪：输入账号密码，点「注册」或「登录」");
                    }
                });
            }

            @Override
            public void onFinished(final boolean found, final String message) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        discovering = false;
                        discoverButton.setEnabled(true);
                        if (!found) {
                            serverValue.setText("没有自动找到服务器");
                            statusView.setText(message);
                            serverEditGroup.setVisibility(View.VISIBLE);
                        }
                    }
                });
            }
        });
    }

    /** 服务器说需要邀请码时，才把邀请码输入框放出来。 */
    private void applyServerInfo(JSONObject info) {
        if (info == null) return;
        codeGroup.setVisibility(info.optBoolean("need_code", false) ? View.VISIBLE : View.GONE);
    }

    /** 校验当前填写的服务器地址，没必要让用户面对 normalize 的异常。 */
    private boolean ensureServer() {
        try {
            AccountClient.normalizeBase(serverUrl());
            return true;
        } catch (Exception e) {
            statusView.setText("还没有服务器地址：点「自动查找服务器」，或展开「手动填写地址」");
            return false;
        }
    }

    private void register() {
        showAuthDialog(true);
    }

    private void login() {
        showAuthDialog(false);
    }

    /** 点击注册 / 登录后才弹出账号密码输入，不再常驻主界面。 */
    private void showAuthDialog(final boolean isRegister) {
        if (!ensureServer()) return;
        pendingAvatarUri = null;
        pendingAvatarName = null;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(8));
        final EditText user = new EditText(this);
        user.setHint("账号（3-32 位中文、字母、数字或下划线）");
        user.setSingleLine(true);
        box.addView(user);
        final EditText password = new EditText(this);
        password.setHint("密码（至少 6 位）");
        password.setSingleLine(true);
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(password);
        final EditText code = new EditText(this);
        code.setHint("邀请码（服务器开启时才需要）");
        code.setSingleLine(true);
        if (isRegister) box.addView(code);

        if (isRegister) {
            final TextView avatarName = new TextView(this);
            avatarName.setText("头像（可选）");
            avatarName.setTextColor(getColorCompat(R.color.md3_text_secondary));
            avatarName.setPadding(0, dp(10), 0, 0);
            box.addView(avatarName);
            Button pickAvatar = new Button(this);
            pickAvatar.setText("选择头像图片");
            pickAvatar.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    pendingAvatarName = avatarName;
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("image/*");
                    startActivityForResult(intent, REQUEST_AVATAR);
                }
            });
            box.addView(pickAvatar);
        }

        authDialog = new AlertDialog.Builder(this)
                .setTitle(isRegister ? "注册账号" : "登录账号")
                .setView(box)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(isRegister ? "注册" : "登录",
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                String name = user.getText().toString().trim();
                                String pass = password.getText().toString();
                                if (!checkCredentials(name, pass)) return;
                                if (isRegister) {
                                    doRegister(name, pass, code.getText().toString().trim());
                                } else {
                                    doLogin(name, pass);
                                }
                            }
                        })
                .create();
        authDialog.show();
    }

    private void doRegister(final String user, final String password, final String code) {
        submit("正在注册…", new Action() {
            @Override
            public void run() throws Exception {
                AccountClient.register(AccountActivity.this, serverUrl(), user, password, code);
                if (pendingAvatarUri != null) {
                    try {
                        byte[] avatar = readUri(pendingAvatarUri);
                        if (avatar != null && avatar.length > 0) {
                            AccountClient.uploadAvatar(AccountActivity.this, avatar);
                        }
                    } catch (Exception ignored) {
                        // 头像上传失败不应影响注册与初始备份。
                    }
                }
                try {
                    Set<String> categories = new LinkedHashSet<String>();
                    for (String id : AdvancedBackup.CATEGORY_IDS) categories.add(id);
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    AdvancedBackup.backup(AccountActivity.this, categories, buffer);
                    AccountClient.upload(AccountActivity.this, "advanced", "注册初始备份",
                            buffer.toByteArray());
                    postStatus("注册成功，已登录并上传初始备份", true);
                } catch (Exception e) {
                    postStatus("注册成功，已登录；初始备份上传失败：" + e.getMessage(), true);
                }
            }
        });
    }

    private void doLogin(final String user, final String password) {
        submit("正在登录…", new Action() {
            @Override
            public void run() throws Exception {
                AccountClient.login(AccountActivity.this, serverUrl(), user, password);
                postStatus("登录成功", true);
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        promptRestoreIfAny();
                    }
                });
            }
        });
    }

    private byte[] readUri(Uri uri) throws Exception {
        InputStream input = getContentResolver().openInputStream(uri);
        if (input == null) return null;
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
            return output.toByteArray();
        } finally {
            input.close();
        }
    }

    private void loadAvatar() {
        if (avatarView == null || !ServerAccount.isLoggedIn(this)) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final byte[] data = AccountClient.fetchAvatar(AccountActivity.this);
                    if (data == null || data.length == 0) return;
                    final android.graphics.Bitmap bitmap =
                            BitmapFactory.decodeByteArray(data, 0, data.length);
                    if (bitmap == null) return;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            avatarView.setImageBitmap(bitmap);
                            avatarView.setVisibility(View.VISIBLE);
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        }).start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_AVATAR && resultCode == RESULT_OK && data != null) {
            pendingAvatarUri = data.getData();
            if (pendingAvatarName != null) {
                pendingAvatarName.setText(pendingAvatarUri == null
                        ? "头像（可选）" : "已选择头像");
            }
        }
    }

    private boolean checkCredentials(String user, String password) {
        if (user.length() < 3 || user.length() > 32
                || !user.matches("[A-Za-z0-9_\\u4e00-\\u9fa5]+")) {
            statusView.setText("账号需为 3-32 位中文、字母、数字或下划线");
            return false;
        }
        if (password.length() < 6) {
            statusView.setText("密码至少 6 位");
            return false;
        }
        return true;
    }

    private void logout() {
        new AlertDialog.Builder(this)
                .setMessage("退出登录后不会删除服务器上的备份，下次登录还能继续用。确定退出？")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("退出", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        AccountClient.logout(AccountActivity.this);
                        refreshUi();
                        statusView.setText("已退出登录");
                    }
                })
                .show();
    }

    // ------------------------------------------------------------------
    // 备份操作
    // ------------------------------------------------------------------

    private void uploadFullBackup() {
        if (!requireLogin()) return;
        submit("正在打包全部数据并上传…", new Action() {
            @Override
            public void run() throws Exception {
                Set<String> categories = new LinkedHashSet<String>();
                for (String id : AdvancedBackup.CATEGORY_IDS) {
                    categories.add(id);
                }
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                AdvancedBackup.backup(AccountActivity.this, categories, buffer);
                AccountClient.upload(AccountActivity.this, "advanced", "全量备份",
                        buffer.toByteArray());
                postStatus("完整数据已上传到服务器（" + buffer.size() / 1024 + " KB）", true);
            }
        });
    }

    private void uploadSettingsOnly() {
        if (!requireLogin()) return;
        submit("正在上传设置…", new Action() {
            @Override
            public void run() throws Exception {
                byte[] data = SettingsBackup.create(AccountActivity.this).getBytes("UTF-8");
                AccountClient.upload(AccountActivity.this, "normal", "设置",
                        data);
                postStatus("设置已上传到服务器", true);
            }
        });
    }

    private void loadBackups(final boolean showStatus) {
        loadBackups(showStatus, false);
    }

    private void loadBackups(final boolean showStatus, final boolean onlyAdvanced) {
        if (!ServerAccount.isLoggedIn(this)) {
            return;
        }
        if (busy && !showStatus) return;
        final String before = showStatus ? "正在读取服务器备份…" : null;
        if (before != null) {
            if (busy) {
                Toast.makeText(this, "正在处理，请稍候", Toast.LENGTH_SHORT).show();
                return;
            }
            busy = true;
            statusView.setText(before);
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<AccountClient.BackupItem> items =
                            AccountClient.list(AccountActivity.this);
                    if (onlyAdvanced) {
                        for (int i = items.size() - 1; i >= 0; i--) {
                            if (!items.get(i).isAdvanced()) items.remove(i);
                        }
                    }
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            showBackupItems(items);
                            if (showStatus) {
                                statusView.setText(items.isEmpty()
                                        ? "服务器上还没有备份"
                                        : "已加载 " + items.size() + " 份服务器备份");
                            }
                        }
                    });
                } catch (Exception e) {
                    final String message = describe(e);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            statusView.setText(message);
                            if (isAuthError(e)) refreshUi();
                        }
                    });
                } finally {
                    busy = false;
                }
            }
        }).start();
    }

    private void showBackupItems(List<AccountClient.BackupItem> items) {
        backupList.removeAllViews();
        emptyBackups.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        for (int i = 0; i < items.size(); i++) {
            final AccountClient.BackupItem item = items.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(10), 0, 0);

            TextView info = new TextView(this);
            info.setText(item.createdAt + "　" + item.typeLabel()
                    + "　" + sizeText(item.size)
                    + (item.label.length() == 0 ? "" : "　" + item.label));
            info.setTextColor(getColorCompat(R.color.md3_text_primary));
            info.setTextSize(12);
            row.addView(info);

            LinearLayout buttons = new LinearLayout(this);
            buttons.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            buttonParams.topMargin = dp(4);
            row.addView(buttons, buttonParams);

            Button restore = addRowButton(buttons, "恢复", 0);
            restore.setTextSize(12);
            restore.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    confirmRestore(item);
                }
            });
            Button delete = addRowButton(buttons, "删除", dp(8));
            delete.setTextSize(12);
            delete.setBackgroundResource(R.drawable.bg_md3_button_outlined);
            delete.setTextColor(getColorCompat(R.color.md3_primary));
            delete.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    confirmDelete(item);
                }
            });
            backupList.addView(row);
        }
    }

    private void confirmRestore(final AccountClient.BackupItem item) {
        new AlertDialog.Builder(this)
                .setMessage("将用服务器上这份备份（" + item.createdAt + "）覆盖当前"
                        + (item.isAdvanced() ? "全部数据" : "设置") + "，确定继续？")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("恢复", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        restore(item);
                    }
                })
                .show();
    }

    private void restore(final AccountClient.BackupItem item) {
        submit("正在从服务器下载并恢复…", new Action() {
            @Override
            public void run() throws Exception {
                byte[] data = AccountClient.download(AccountActivity.this, item.id);
                if (item.isAdvanced()) {
                    AdvancedBackup.restore(AccountActivity.this,
                            new ByteArrayInputStream(data));
                    postStatus("完整数据已恢复，返回播放器界面后生效", false);
                } else {
                    String text = new String(data, "UTF-8");
                    int count = SettingsBackup.restore(AccountActivity.this, text);
                    SettingsBackup.restoreFolders(AccountActivity.this, text);
                    postStatus("已恢复 " + count + " 项设置，返回播放器界面后生效", false);
                }
            }
        });
    }

    private void confirmDelete(final AccountClient.BackupItem item) {
        new AlertDialog.Builder(this)
                .setMessage("删除服务器上的这份备份？（不可恢复）")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        submit("正在删除…", new Action() {
                            @Override
                            public void run() throws Exception {
                                AccountClient.delete(AccountActivity.this, item.id);
                                postStatus("已删除", true);
                            }
                        });
                    }
                })
                .show();
    }

    /** 登录成功后如果服务器已有备份，直接问用户要不要立即恢复。 */
    private void promptRestoreIfAny() {
        if (isFinishing() || isDestroyed()) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<AccountClient.BackupItem> items;
                try {
                    items = AccountClient.list(AccountActivity.this);
                } catch (Exception e) {
                    return;
                }
                if (items.isEmpty()) return;
                final AccountClient.BackupItem newest = items.get(0);
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        new AlertDialog.Builder(AccountActivity.this)
                                .setTitle("发现服务器备份")
                                .setMessage("服务器上有 " + items.size() + " 份备份，最新一份是 "
                                        + newest.createdAt + "（" + newest.typeLabel() + "）。"
                                        + "要现在恢复吗？")
                                .setNegativeButton("以后再说", null)
                                .setPositiveButton("立即恢复", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        restore(newest);
                                    }
                                })
                                .show();
                    }
                });
            }
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 登录状态可能在服务器端会话或自动同步后变化，回到页面时重新读取本地凭证。
        if (statusView != null) refreshUi();
    }

    // ------------------------------------------------------------------
    // 状态刷新与工具
    // ------------------------------------------------------------------

    private void refreshUi() {
        boolean logged = ServerAccount.isLoggedIn(this);
        loginGroup.setVisibility(View.GONE);
        authRow.setVisibility(logged ? View.GONE : View.VISIBLE);
        accountGroup.setVisibility(logged ? View.VISIBLE : View.GONE);
        serverInput.setEnabled(!logged);
        userInput.setEnabled(!logged);
        passwordInput.setEnabled(!logged);
        codeInput.setEnabled(!logged);
        autoSyncSwitch.setChecked(ServerAccount.isAutoSync(this));
        if (logged) {
            accountInfo.setText("当前账号：" + ServerAccount.getNickname(this)
                    + "\n服务器：" + ServerAccount.getServerUrl(this));
            accountInfo.setPadding(0, dp(4), 0, 0);
            loadAvatar();
            loadBackups(false);
        } else {
            avatarView.setVisibility(View.GONE);
            avatarView.setImageDrawable(null);
            backupList.removeAllViews();
            String saved = ServerAccount.getServerUrl(this);
            if (saved.length() > 0) {
                if (serverInput.getText().length() == 0) {
                    serverInput.setText(saved);
                }
                if (serverValue != null && serverValue.getText().toString().startsWith("正在")) {
                    serverValue.setText("上次使用的服务器：" + saved);
                }
            }
        }
    }

    private boolean requireLogin() {
        if (ServerAccount.isLoggedIn(this)) return true;
        Toast.makeText(this, "请先登录账号", Toast.LENGTH_SHORT).show();
        return false;
    }

    private void submit(final String busyText, final Action action) {
        if (busy) {
            Toast.makeText(this, "正在处理，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }
        busy = true;
        statusView.setText(busyText);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    action.run();
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            statusView.setText(describe(e));
                            if (isAuthError(e)) refreshUi();
                        }
                    });
                } finally {
                    busy = false;
                }
            }
        }).start();
    }

    private void postStatus(final String message, final boolean refresh) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) return;
                statusView.setText(message);
                Toast.makeText(AccountActivity.this, message, Toast.LENGTH_SHORT).show();
                if (refresh) refreshUi();
            }
        });
    }

    private static boolean isAuthError(Exception e) {
        return e instanceof AccountClient.ApiException
                && ((AccountClient.ApiException) e).status == 401;
    }

    private String describe(Exception e) {
        if (e instanceof AccountClient.ApiException) {
            AccountClient.ApiException api = (AccountClient.ApiException) e;
            if (api.status == 401) {
                ServerAccount.clearToken(this);
                return "登录已失效，请重新登录";
            }
            return api.getMessage();
        }
        if (e instanceof IllegalArgumentException) {
            String raw = e.getMessage();
            if ("header".equals(raw) || "empty".equals(raw)) {
                return "服务器上的备份文件格式不正确，无法恢复";
            }
            return raw == null ? "参数不正确" : raw;
        }
        String message = e.getMessage();
        if (message == null || message.length() == 0) {
            message = e.getClass().getSimpleName();
        }
        if (e instanceof java.net.UnknownHostException) {
            return "找不到服务器地址，请检查 IP 和端口";
        }
        if (e instanceof java.net.SocketTimeoutException) {
            return "连接超时，请确认旧手机的 KSWeb 正在运行";
        }
        if (e instanceof java.net.ConnectException) {
            return "连接被拒绝，请检查端口和 Wi-Fi 是否同一个";
        }
        return "操作失败：" + message;
    }

    private static String sizeText(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        return String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private int getColorCompat(int resId) {
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            return getColor(resId);
        }
        return getResources().getColor(resId);
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** 后台线程里执行的动作，允许抛任意异常。 */
    private interface Action {
        void run() throws Exception;
    }
}
