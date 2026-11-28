package wza.Cover.flow;

import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.EditText;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 「网盘」二级菜单：软件内更新、UC Token、账号文件、分享直链。 */
public class NetDiskActivity extends ThemedActivity implements View.OnClickListener {

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Switch inAppUpdateSwitch;
    private TextView tokenStatus;
    private TextView status;
    private EditText shareInput;
    private EditText passcodeInput;
    private boolean updatingSwitch;
    private String currentPersonalFid = "0";
    private String currentPersonalTitle = "/";
    private final List<PersonalDir> personalHistory = new ArrayList<PersonalDir>();
    private AlertDialog fileListDialog;
    private static final int REQUEST_PICK_UPLOAD = 4201;

    private static final class PersonalDir {
        final String fid;
        final String name;

        PersonalDir(String fid, String name) {
            this.fid = fid;
            this.name = name;
        }
    }

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(GlobalBackground.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_netdisk);

        inAppUpdateSwitch = findViewById(R.id.switch_netdisk_in_app_update);
        tokenStatus = findViewById(R.id.netdisk_token_status);
        status = findViewById(R.id.netdisk_status);
        shareInput = findViewById(R.id.netdisk_share_input);
        passcodeInput = findViewById(R.id.netdisk_passcode_input);

        inAppUpdateSwitch.setChecked(PlayerPreferences.isInAppUpdate(this));
        inAppUpdateSwitch.setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(android.widget.CompoundButton buttonView,
                            boolean isChecked) {
                        if (updatingSwitch) return;
                        if (isChecked && PlayerPreferences.getUcToken(NetDiskActivity.this)
                                .length() == 0) {
                            updatingSwitch = true;
                            inAppUpdateSwitch.setChecked(false);
                            updatingSwitch = false;
                            showTokenDialog(true);
                            return;
                        }
                        PlayerPreferences.setInAppUpdate(NetDiskActivity.this, isChecked);
                    }
                });

        findViewById(R.id.btn_netdisk_token).setOnClickListener(this);
        findViewById(R.id.btn_netdisk_account_files).setOnClickListener(this);
        findViewById(R.id.btn_netdisk_upload).setOnClickListener(this);
        findViewById(R.id.btn_netdisk_new_folder).setOnClickListener(this);
        findViewById(R.id.btn_netdisk_backup).setOnClickListener(this);
        findViewById(R.id.btn_netdisk_restore).setOnClickListener(this);
        findViewById(R.id.btn_netdisk_parse_share).setOnClickListener(this);
        findViewById(R.id.btn_netdisk_close).setOnClickListener(this);
        updateTokenStatus();
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_netdisk_token) {
            showTokenDialog(false);
        } else if (id == R.id.btn_netdisk_account_files) {
            openAccountFiles();
        } else if (id == R.id.btn_netdisk_upload) {
            pickUploadFile();
        } else if (id == R.id.btn_netdisk_new_folder) {
            showNewFolderDialog();
        } else if (id == R.id.btn_netdisk_backup) {
            backupToNetdisk();
        } else if (id == R.id.btn_netdisk_restore) {
            restoreFromNetdisk();
        } else if (id == R.id.btn_netdisk_parse_share) {
            parseShare();
        } else if (id == R.id.btn_netdisk_close) {
            finish();
        }
    }

    private void updateTokenStatus() {
        String token = PlayerPreferences.getUcToken(this);
        tokenStatus.setText(token.length() == 0
                ? getString(R.string.settings_uc_token_required)
                : getString(R.string.settings_uc_token_saved));
    }

    private void showTokenDialog(final boolean enableAfter) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(R.string.settings_uc_token_hint);
        input.setText(PlayerPreferences.getUcToken(this));
        input.setSelection(input.length());
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_uc_token)
                .setMessage(R.string.settings_uc_token_hint)
                .setView(input)
                .setNegativeButton(android.R.string.cancel,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                if (enableAfter) {
                                    PlayerPreferences.setInAppUpdate(NetDiskActivity.this, false);
                                    updatingSwitch = true;
                                    inAppUpdateSwitch.setChecked(false);
                                    updatingSwitch = false;
                                }
                            }
                        })
                .setPositiveButton(android.R.string.ok,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                String token = input.getText().toString().trim();
                                if (token.length() == 0) {
                                    Toast.makeText(NetDiskActivity.this,
                                            R.string.settings_uc_token_required,
                                            Toast.LENGTH_SHORT).show();
                                    PlayerPreferences.setInAppUpdate(NetDiskActivity.this, false);
                                    updatingSwitch = true;
                                    inAppUpdateSwitch.setChecked(false);
                                    updatingSwitch = false;
                                    return;
                                }
                                PlayerPreferences.setUcToken(NetDiskActivity.this, token);
                                if (enableAfter) {
                                    PlayerPreferences.setInAppUpdate(NetDiskActivity.this, true);
                                    updatingSwitch = true;
                                    inAppUpdateSwitch.setChecked(true);
                                    updatingSwitch = false;
                                }
                                updateTokenStatus();
                                Toast.makeText(NetDiskActivity.this,
                                        R.string.settings_uc_token_saved,
                                        Toast.LENGTH_SHORT).show();
                            }
                        })
                .show();
    }

    private void openAccountFiles() {
        if (PlayerPreferences.getUcToken(this).length() == 0) {
            showTokenDialog(false);
            return;
        }
        personalHistory.clear();
        loadPersonal("0", "/");
    }

    private void loadPersonal(final String fid, final String title) {
        status.setText(R.string.netdisk_loading);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<UcDriveApi.Entry> entries =
                            UcDriveApi.listPersonal(fid, PlayerPreferences.getUcToken(NetDiskActivity.this));
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            currentPersonalFid = fid;
                            currentPersonalTitle = title;
                            showFileList(entries, title, null);
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            status.setText(getString(R.string.netdisk_failed, messageOf(e)));
                        }
                    });
                }
            }
        }).start();
    }

    private void showNewFolderDialog() {
        if (PlayerPreferences.getUcToken(this).length() == 0) {
            showTokenDialog(false);
            return;
        }
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(R.string.netdisk_folder_name);
        new AlertDialog.Builder(this)
                .setTitle(R.string.netdisk_new_folder)
                .setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String name = input.getText().toString().trim();
                        if (name.length() == 0) {
                            Toast.makeText(NetDiskActivity.this, R.string.netdisk_name_required,
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        status.setText(R.string.netdisk_loading);
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    UcDriveApi.createFolder(currentPersonalFid, name,
                                            PlayerPreferences.getUcToken(NetDiskActivity.this));
                                    mainHandler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            status.setText(getString(
                                                    R.string.netdisk_folder_created, name));
                                            loadPersonal(currentPersonalFid, currentPersonalTitle);
                                        }
                                    });
                                } catch (final Exception e) {
                                    mainHandler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            status.setText(getString(R.string.netdisk_failed,
                                                    messageOf(e)));
                                        }
                                    });
                                }
                            }
                        }).start();
                    }
                })
                .show();
    }

    private void pickUploadFile() {
        if (PlayerPreferences.getUcToken(this).length() == 0) {
            showTokenDialog(false);
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_PICK_UPLOAD);
        } catch (Exception e) {
            Toast.makeText(this, R.string.netdisk_pick_failed, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_UPLOAD || resultCode != RESULT_OK || data == null) {
            return;
        }
        final Uri uri = data.getData();
        if (uri == null) return;
        final String name = displayName(uri);
        final String mime = getContentResolver().getType(uri);
        status.setText(R.string.netdisk_uploading);
        new Thread(new Runnable() {
            @Override
            public void run() {
                File temp = null;
                try {
                    temp = new File(getCacheDir(), "uc_upload_" + System.currentTimeMillis());
                    InputStream input = getContentResolver().openInputStream(uri);
                    if (input == null) throw new Exception(getString(R.string.netdisk_pick_failed));
                    FileOutputStream output = new FileOutputStream(temp);
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    try {
                        while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
                    } finally {
                        input.close();
                        output.close();
                    }
                    UcDriveApi.uploadFile(currentPersonalFid, name, mime, temp,
                            PlayerPreferences.getUcToken(NetDiskActivity.this));
                    final String done = name;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            status.setText(getString(R.string.netdisk_upload_done, done));
                            loadPersonal(currentPersonalFid, currentPersonalTitle);
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            status.setText(getString(R.string.netdisk_failed, messageOf(e)));
                        }
                    });
                } finally {
                    if (temp != null) temp.delete();
                }
            }
        }).start();
    }

    private void backupToNetdisk() {
        final String token = PlayerPreferences.getUcToken(this);
        if (token.length() == 0) {
            showTokenDialog(false);
            return;
        }
        status.setText(R.string.webdav_uploading);
        new Thread(new Runnable() {
            @Override
            public void run() {
                File temp = null;
                try {
                    Set<String> categories = new LinkedHashSet<String>();
                    for (String id : AdvancedBackup.CATEGORY_IDS) categories.add(id);
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    AdvancedBackup.backup(NetDiskActivity.this, categories, buffer);
                    byte[] data = buffer.toByteArray();
                    String name = "CoverFlazw-backup-"
                            + new SimpleDateFormat("yyyyMMdd-HHmmss",
                                    java.util.Locale.US).format(new Date()) + ".tar.gz";
                    temp = new File(getCacheDir(), "netdisk_backup_" + System.currentTimeMillis());
                    FileOutputStream output = new FileOutputStream(temp);
                    output.write(data);
                    output.close();
                    UcDriveApi.uploadFile(currentPersonalFid, name, "application/gzip",
                            temp, token);
                    final String done = name;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            status.setText(getString(R.string.netdisk_backup_done, done));
                            loadPersonal(currentPersonalFid, currentPersonalTitle);
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            status.setText(getString(R.string.netdisk_failed, messageOf(e)));
                        }
                    });
                } finally {
                    if (temp != null) temp.delete();
                }
            }
        }).start();
    }

    private void restoreFromNetdisk() {
        final String token = PlayerPreferences.getUcToken(this);
        if (token.length() == 0) {
            showTokenDialog(false);
            return;
        }
        status.setText(R.string.netdisk_loading);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<UcDriveApi.Entry> entries = UcDriveApi.listPersonal(
                            currentPersonalFid, token);
                    final List<UcDriveApi.Entry> backups = new ArrayList<UcDriveApi.Entry>();
                    for (UcDriveApi.Entry entry : entries) {
                        if (entry.dir) continue;
                        String lower = entry.name.toLowerCase(java.util.Locale.US);
                        if (lower.endsWith(".tar.gz") || lower.endsWith(".txt")) {
                            backups.add(entry);
                        }
                    }
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (backups.isEmpty()) {
                                status.setText(R.string.netdisk_backup_empty);
                                return;
                            }
                            String[] labels = new String[backups.size()];
                            for (int i = 0; i < backups.size(); i++) {
                                labels[i] = backups.get(i).name;
                            }
                            new AlertDialog.Builder(NetDiskActivity.this)
                                    .setTitle(R.string.netdisk_restore)
                                    .setItems(labels, new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dialog, int which) {
                                            restoreNetdiskEntry(backups.get(which), token);
                                        }
                                    })
                                    .setNegativeButton(android.R.string.cancel, null)
                                    .show();
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            status.setText(getString(R.string.netdisk_failed, messageOf(e)));
                        }
                    });
                }
            }
        }).start();
    }

    private void restoreNetdiskEntry(final UcDriveApi.Entry entry, final String token) {
        status.setText(R.string.webdav_downloading);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    UcDriveApi.Direct direct = UcDriveApi.personalDownload(entry.fid, token);
                    byte[] data = downloadDirect(direct, token);
                    String lower = entry.name.toLowerCase(java.util.Locale.US);
                    if (lower.endsWith(".tar.gz")) {
                        AdvancedBackup.restore(NetDiskActivity.this,
                                new ByteArrayInputStream(data));
                    } else {
                        String text = new String(data, "UTF-8");
                        SettingsBackup.restore(NetDiskActivity.this, text);
                        SettingsBackup.restoreFolders(NetDiskActivity.this, text);
                    }
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            status.setText(R.string.netdisk_restore_done);
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            status.setText(getString(R.string.netdisk_failed, messageOf(e)));
                        }
                    });
                }
            }
        }).start();
    }

    private byte[] downloadDirect(UcDriveApi.Direct direct, String token) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(direct.url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(60000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                        + " (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
        connection.setRequestProperty("Referer", "https://drive.uc.cn/");
        String cookie = direct.cookie == null ? "" : direct.cookie;
        if (token != null && token.length() > 0) {
            cookie = cookie.length() > 0 ? cookie + "; " + token : token;
        }
        if (cookie.length() > 0) connection.setRequestProperty("Cookie", cookie);
        try {
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
            InputStream input = connection.getInputStream();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
            input.close();
            return output.toByteArray();
        } finally {
            connection.disconnect();
        }
    }

    private String displayName(Uri uri) {
        String name = "upload";
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri, null, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String value = cursor.getString(index);
                    if (value != null && value.length() > 0) name = value;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        return name;
    }

    private void parseShare() {
        final String url = shareInput.getText().toString().trim();
        if (url.length() == 0) {
            Toast.makeText(this, R.string.netdisk_share_hint, Toast.LENGTH_SHORT).show();
            return;
        }
        final String passcode = passcodeInput.getText().toString().trim().length() > 0
                ? passcodeInput.getText().toString().trim()
                : UcDriveApi.passcodeFromUrl(url);
        status.setText(R.string.netdisk_loading);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final UcDriveApi.ShareSession session = UcDriveApi.openShare(
                            url, passcode, PlayerPreferences.getUcToken(NetDiskActivity.this));
                    final List<UcDriveApi.Entry> entries = UcDriveApi.listShare(
                            session, "0", PlayerPreferences.getUcToken(NetDiskActivity.this));
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            showFileList(entries, getString(R.string.netdisk_share_title), session);
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            status.setText(getString(R.string.netdisk_failed, messageOf(e)));
                        }
                    });
                }
            }
        }).start();
    }

    private void showFileList(final List<UcDriveApi.Entry> entries, final String title,
            final UcDriveApi.ShareSession session) {
        if (fileListDialog != null && fileListDialog.isShowing()) {
            fileListDialog.dismiss();
        }
        final List<UcDriveApi.Entry> items = entries == null
                ? new ArrayList<UcDriveApi.Entry>() : entries;
        final List<String> labels = new ArrayList<String>();
        for (UcDriveApi.Entry entry : items) {
            String suffix = entry.dir ? "  [目录]"
                    : (entry.size > 0 ? "  " + formatSize(entry.size) : "");
            labels.add(entry.name + suffix);
        }
        if (labels.isEmpty()) labels.add(getString(R.string.netdisk_empty));
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(labels.toArray(new String[0]),
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                if (which < 0 || which >= items.size()) return;
                                UcDriveApi.Entry entry = items.get(which);
                                if (entry.dir) {
                                    if (session == null) {
                                        personalHistory.add(new PersonalDir(
                                                currentPersonalFid, currentPersonalTitle));
                                        loadPersonal(entry.fid, entry.name);
                                    } else {
                                        loadShareDir(session, entry.fid, entry.name);
                                    }
                                } else {
                                    downloadFile(entry, session);
                                }
                            }
                        })
                .setNegativeButton(R.string.netdisk_parent, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (session == null) goParentPersonal();
                    }
                });
        if (session == null) {
            builder.setPositiveButton(R.string.netdisk_upload_here,
                    new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            pickUploadFile();
                        }
                    });
            builder.setNeutralButton(R.string.netdisk_new_folder_here,
                    new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            showNewFolderDialog();
                        }
                    });
        } else {
            builder.setNegativeButton(android.R.string.cancel, null);
        }
        fileListDialog = builder.create();
        fileListDialog.show();
    }

    private void goParentPersonal() {
        if (personalHistory.isEmpty()) return;
        PersonalDir parent = personalHistory.remove(personalHistory.size() - 1);
        loadPersonal(parent.fid, parent.name);
    }

    private void loadShareDir(final UcDriveApi.ShareSession session, final String fid,
            final String title) {
        status.setText(R.string.netdisk_loading);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<UcDriveApi.Entry> entries = UcDriveApi.listShare(
                            session, fid, PlayerPreferences.getUcToken(NetDiskActivity.this));
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            showFileList(entries, title, session);
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            status.setText(getString(R.string.netdisk_failed, messageOf(e)));
                        }
                    });
                }
            }
        }).start();
    }

    private void downloadFile(final UcDriveApi.Entry entry,
            final UcDriveApi.ShareSession session) {
        status.setText(R.string.netdisk_downloading);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    UcDriveApi.Direct direct = session == null
                            ? UcDriveApi.personalDownload(entry.fid,
                                    PlayerPreferences.getUcToken(NetDiskActivity.this))
                            : UcDriveApi.shareDownload(session, entry,
                                    PlayerPreferences.getUcToken(NetDiskActivity.this));
                    enqueueDownload(entry.name, direct);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            status.setText(getString(R.string.netdisk_download_started,
                                    entry.name));
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            status.setText(getString(R.string.netdisk_failed, messageOf(e)));
                        }
                    });
                }
            }
        }).start();
    }

    private void enqueueDownload(String name, UcDriveApi.Direct direct) {
        String fileName = name == null ? "download" : name.replace('/', '_').replace('\\', '_');
        DownloadManager manager = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) return;
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(direct.url));
        request.setTitle(fileName);
        request.setDescription("CoverFlazw 网盘下载");
        request.setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
        request.addRequestHeader("Referer", "https://drive.uc.cn/");
        request.addRequestHeader("User-Agent",
                PlayerPreferences.getUcToken(this).length() > 0
                        ? "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                                + " (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
                        : "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                                + " (KHTML, like Gecko) uc-cloud-drive/2.5.20 Chrome/100.0.4896.160");
        String cookie = direct.cookie == null ? "" : direct.cookie;
        String token = PlayerPreferences.getUcToken(this);
        if (token.length() > 0) {
            cookie = cookie.length() > 0 ? cookie + "; " + token : token;
        }
        if (cookie.length() > 0) {
            request.addRequestHeader("Cookie", cookie);
        }
        manager.enqueue(request);
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024L) return (bytes / 1024L) + " KB";
        if (bytes < 1024L * 1024L * 1024L) return (bytes / (1024L * 1024L)) + " MB";
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private static String messageOf(Exception e) {
        String message = e.getMessage();
        return message == null || message.length() == 0
                ? e.getClass().getSimpleName() : message;
    }
}
