package wza.Cover.flow;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.CompoundButton;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 「备份／恢复」二级界面。
 *
 * <p>备份：把 {@link SettingsBackup} 生成的全部设置文本交给系统文件选择器保存
 * （{@link Intent#ACTION_CREATE_DOCUMENT}），用户可以放进「文档」、网盘同步目录或 SD 卡，
 * 换新手机后把该文件拷过去即可恢复。
 *
 * <p>恢复：用 {@link Intent#ACTION_OPEN_DOCUMENT} 选中备份文件，解析后写进设置。
 * 恢复只影响设置，不动曲库与封面；返回播放器后由 {@code MainActivity.onResume()} 逐项对比
 * 生效（清屏、简洁界面、集成模式、布局、间距、播放顺序、歌词、文件夹过滤等）。
 *
 * <p>文件读写都在后台线程完成（命名内部类 {@link ExportTask} / {@link ImportTask}），
 * 结果回主线程刷新提示文字。
 */
public class BackupActivity extends ThemedActivity implements View.OnClickListener {

    private static final int REQUEST_CREATE = 1001;
    private static final int REQUEST_OPEN = 1002;
    private static final int REQUEST_ADV_CREATE = 1003;
    private static final int REQUEST_ADV_RESTORE = 1004;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private TextView statusView;
    private TextView webdavSummary;
    private Switch autoNormalSwitch;
    private Switch autoAdvancedSwitch;
    private Set<String> pendingAdvancedCategories = new LinkedHashSet<String>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_backup);

        statusView = (TextView) findViewById(R.id.backup_status);
        webdavSummary = (TextView) findViewById(R.id.webdav_summary);
        autoNormalSwitch = (Switch) findViewById(R.id.switch_auto_normal_backup);
        autoAdvancedSwitch = (Switch) findViewById(R.id.switch_auto_advanced_backup);
        findViewById(R.id.btn_backup_create).setOnClickListener(this);
        findViewById(R.id.btn_backup_restore).setOnClickListener(this);
        findViewById(R.id.btn_backup_advanced).setOnClickListener(this);
        findViewById(R.id.btn_backup_advanced_restore).setOnClickListener(this);
        findViewById(R.id.btn_webdav_settings).setOnClickListener(this);
        findViewById(R.id.btn_backup_close).setOnClickListener(this);
        findViewById(R.id.btn_backup_create).setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View view) {
                uploadNormalToWebDav();
                return true;
            }
        });
        findViewById(R.id.btn_backup_restore).setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View view) {
                restoreNormalFromWebDav();
                return true;
            }
        });
        findViewById(R.id.btn_backup_advanced).setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View view) {
                chooseAdvancedBackup(true);
                return true;
            }
        });
        findViewById(R.id.btn_backup_advanced_restore).setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View view) {
                restoreAdvancedFromWebDav();
                return true;
            }
        });
        autoNormalSwitch.setChecked(WebDavSettings.isAutoNormal(this));
        autoAdvancedSwitch.setChecked(WebDavSettings.isAutoAdvanced(this));
        CompoundButton.OnCheckedChangeListener autoListener =
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        WebDavSettings.setAutoNormal(BackupActivity.this,
                                autoNormalSwitch.isChecked());
                        WebDavSettings.setAutoAdvanced(BackupActivity.this,
                                autoAdvancedSwitch.isChecked());
                        AutoBackupScheduler.schedule(BackupActivity.this);
                    }
                };
        autoNormalSwitch.setOnCheckedChangeListener(autoListener);
        autoAdvancedSwitch.setOnCheckedChangeListener(autoListener);
        updateWebDavSummary();
        AutoBackupScheduler.schedule(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_backup_create) {
            startBackup();
        } else if (id == R.id.btn_backup_restore) {
            startRestore();
        } else if (id == R.id.btn_backup_advanced) {
            chooseAdvancedBackup(false);
        } else if (id == R.id.btn_backup_advanced_restore) {
            startAdvancedRestore();
        } else if (id == R.id.btn_webdav_settings) {
            showWebDavSettings();
        } else if (id == R.id.btn_backup_close) {
            finish();
        }
    }

    /** 高级备份：先勾选分类，再选保存位置。 */
    private void chooseAdvancedBackup(final boolean cloud) {
        final String[] labels = new String[AdvancedBackup.CATEGORY_IDS.length];
        final boolean[] checked = new boolean[labels.length];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = AdvancedBackup.label(this, AdvancedBackup.CATEGORY_IDS[i]);
            checked[i] = true;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.advanced_backup_choose)
                .setMultiChoiceItems(labels, checked,
                        new DialogInterface.OnMultiChoiceClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which, boolean isChecked) {
                                checked[which] = isChecked;
                            }
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                Set<String> categories = new LinkedHashSet<String>();
                                for (int i = 0; i < checked.length; i++) {
                                    if (checked[i]) {
                                        categories.add(AdvancedBackup.CATEGORY_IDS[i]);
                                    }
                                }
                                if (categories.isEmpty()) {
                                    Toast.makeText(BackupActivity.this,
                                            R.string.advanced_backup_choose,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                if (cloud) {
                                    uploadAdvancedToWebDav(categories);
                                } else {
                                    startAdvancedCreate(categories);
                                }
                            }
                        })
                .show();
    }

    private void startAdvancedCreate(Set<String> categories) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/gzip");
        intent.putExtra(Intent.EXTRA_TITLE, AdvancedBackup.SUGGESTED_FILE_NAME);
        pendingAdvancedCategories = new LinkedHashSet<String>(categories);
        try {
            startActivityForResult(intent, REQUEST_ADV_CREATE);
        } catch (RuntimeException e) {
            onFailed(getString(R.string.backup_no_picker));
        }
    }

    private void startAdvancedRestore() {
        new AlertDialog.Builder(this)
                .setMessage(R.string.advanced_backup_restore_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                                intent.addCategory(Intent.CATEGORY_OPENABLE);
                                intent.setType("*/*");
                                try {
                                    startActivityForResult(intent, REQUEST_ADV_RESTORE);
                                } catch (RuntimeException e) {
                                    onFailed(getString(R.string.backup_no_picker));
                                }
                            }
                        })
                .show();
    }

    /** 让用户选择备份文件的保存位置与文件名。 */
    private void startBackup() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TITLE, SettingsBackup.SUGGESTED_FILE_NAME);
        try {
            startActivityForResult(intent, REQUEST_CREATE);
        } catch (RuntimeException e) {
            // 设备上没有可用的文件选择器时给出提示，而不是直接崩掉
            onFailed(getString(R.string.backup_no_picker));
        }
    }

    /** 让用户选择要恢复的备份文件。 */
    private void startRestore() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // 用 */* 而不是 text/plain：部分文件管理器把 .txt 报成 application/octet-stream
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_OPEN);
        } catch (RuntimeException e) {
            onFailed(getString(R.string.backup_no_picker));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (requestCode == REQUEST_CREATE) {
            statusView.setText(R.string.backup_working);
            new Thread(new ExportTask(uri)).start();
        } else if (requestCode == REQUEST_OPEN) {
            statusView.setText(R.string.backup_working);
            new Thread(new ImportTask(uri)).start();
        } else if (requestCode == REQUEST_ADV_CREATE) {
            statusView.setText(R.string.backup_working);
            new Thread(new AdvancedExportTask(uri,
                    new LinkedHashSet<String>(pendingAdvancedCategories))).start();
        } else if (requestCode == REQUEST_ADV_RESTORE) {
            statusView.setText(R.string.backup_working);
            new Thread(new AdvancedImportTask(uri)).start();
        }
    }

    /** 后台线程：把设置文本写入用户选定的文件。 */
    private final class ExportTask implements Runnable {
        private final Uri target;

        ExportTask(Uri target) {
            this.target = target;
        }

        @Override
        public void run() {
            String text = SettingsBackup.create(BackupActivity.this);
            try {
                OutputStream stream = getContentResolver().openOutputStream(target);
                try {
                    stream.write(text.getBytes("UTF-8"));
                    stream.flush();
                } finally {
                    stream.close();
                }
                mainHandler.post(new ResultTask(getString(R.string.backup_exported,
                        displayName(target))));
            } catch (Exception e) {
                mainHandler.post(new ResultTask(getString(R.string.backup_failed, messageOf(e))));
            }
        }
    }

    /** 后台线程：读取备份文件并写进设置。 */
    private final class ImportTask implements Runnable {
        private final Uri source;

        ImportTask(Uri source) {
            this.source = source;
        }

        @Override
        public void run() {
            String text;
            try {
                InputStream stream = getContentResolver().openInputStream(source);
                try {
                    text = new String(readAll(stream), "UTF-8");
                } finally {
                    stream.close();
                }
            } catch (Exception e) {
                mainHandler.post(new ResultTask(getString(R.string.backup_restore_failed,
                        messageOf(e))));
                return;
            }
            try {
                int count = SettingsBackup.restore(BackupActivity.this, text);
                // 文件夹是多项，单独恢复，避免与其它项混在一起
                SettingsBackup.restoreFolders(BackupActivity.this, text);
                // 备份文件里记录了导出时间，一并显示出来便于确认恢复的是哪一份
                String when = SettingsBackup.exportedAt(text);
                String message = when.length() == 0
                        ? getString(R.string.backup_restored, count)
                        : getString(R.string.backup_restored_at, count, when);
                mainHandler.post(new ResultTask(message));
            } catch (IllegalArgumentException e) {
                mainHandler.post(new ResultTask(getString(R.string.backup_invalid_file)));
            } catch (Exception e) {
                mainHandler.post(new ResultTask(getString(R.string.backup_restore_failed,
                        messageOf(e))));
            }
        }
    }

    /** 后台线程：生成高级 tar.gz。 */
    private final class AdvancedExportTask implements Runnable {
        private final Uri target;
        private final Set<String> categories;

        AdvancedExportTask(Uri target, Set<String> categories) {
            this.target = target;
            this.categories = categories;
        }

        @Override
        public void run() {
            try {
                OutputStream stream = getContentResolver().openOutputStream(target);
                try {
                    AdvancedBackup.backup(BackupActivity.this, categories, stream);
                    stream.flush();
                } finally {
                    stream.close();
                }
                mainHandler.post(new ResultTask(getString(R.string.advanced_backup_exported,
                        displayName(target))));
            } catch (Exception e) {
                mainHandler.post(new ResultTask(getString(R.string.backup_failed,
                        messageOf(e))));
            }
        }
    }

    /** 后台线程：恢复高级 tar.gz。 */
    private final class AdvancedImportTask implements Runnable {
        private final Uri source;

        AdvancedImportTask(Uri source) {
            this.source = source;
        }

        @Override
        public void run() {
            try {
                InputStream stream = getContentResolver().openInputStream(source);
                int count;
                try {
                    count = AdvancedBackup.restore(BackupActivity.this, stream);
                } finally {
                    if (stream != null) stream.close();
                }
                mainHandler.post(new ResultTask(getString(R.string.advanced_backup_restored,
                        count)));
            } catch (Exception e) {
                mainHandler.post(new ResultTask(getString(R.string.backup_restore_failed,
                        messageOf(e))));
            }
        }
    }

    /** 回主线程刷新状态文字（界面可能已经关闭，需要先检查）。 */
    private final class ResultTask implements Runnable {
        private final String message;

        ResultTask(String message) {
            this.message = message;
        }

        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            statusView.setText(message);
            Toast.makeText(BackupActivity.this, message, Toast.LENGTH_LONG).show();
        }
    }

    private void updateWebDavSummary() {
        if (!WebDavClient.hasConfig(this)) {
            webdavSummary.setText(R.string.webdav_not_configured);
        } else {
            String dir = WebDavSettings.getDirectory(this);
            webdavSummary.setText(getString(R.string.webdav_configured,
                    WebDavSettings.getUrl(this), dir.length() == 0 ? "/" : dir));
        }
    }

    private void showWebDavSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(8));
        final EditText url = addWebDavInput(box, R.string.webdav_url,
                WebDavSettings.getUrl(this), false);
        final EditText user = addWebDavInput(box, R.string.webdav_username,
                WebDavSettings.getUsername(this), false);
        final EditText password = addWebDavInput(box, R.string.webdav_password,
                WebDavSettings.getPassword(this), true);
        final EditText directory = addWebDavInput(box, R.string.webdav_directory,
                WebDavSettings.getDirectory(this), false);
        new AlertDialog.Builder(this)
                .setTitle(R.string.webdav_settings)
                .setView(box)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                WebDavSettings.save(BackupActivity.this,
                                        url.getText().toString(),
                                        user.getText().toString(),
                                        password.getText().toString(),
                                        directory.getText().toString());
                                updateWebDavSummary();
                                Toast.makeText(BackupActivity.this, R.string.webdav_saved,
                                        Toast.LENGTH_SHORT).show();
                            }
                        })
                .show();
    }

    private EditText addWebDavInput(LinearLayout parent, int hint, String value,
            boolean password) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setText(value == null ? "" : value);
        input.setSingleLine(true);
        if (password) {
            input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        parent.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return input;
    }

    private boolean requireWebDav() {
        if (WebDavClient.hasConfig(this)) return true;
        Toast.makeText(this, R.string.webdav_need_config, Toast.LENGTH_SHORT).show();
        showWebDavSettings();
        return false;
    }

    private void uploadNormalToWebDav() {
        if (!requireWebDav()) return;
        statusView.setText(R.string.webdav_uploading);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] data = SettingsBackup.create(BackupActivity.this).getBytes("UTF-8");
                    WebDavClient.put(BackupActivity.this, SettingsBackup.SUGGESTED_FILE_NAME,
                            data, "text/plain; charset=utf-8");
                    mainHandler.post(new ResultTask(getString(R.string.webdav_uploaded)));
                } catch (Exception e) {
                    mainHandler.post(new ResultTask(getString(R.string.backup_failed,
                            messageOf(e))));
                }
            }
        }).start();
    }

    private void restoreNormalFromWebDav() {
        if (!requireWebDav()) return;
        statusView.setText(R.string.webdav_downloading);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] data = WebDavClient.get(BackupActivity.this,
                            SettingsBackup.SUGGESTED_FILE_NAME);
                    String text = new String(data, "UTF-8");
                    int count = SettingsBackup.restore(BackupActivity.this, text);
                    SettingsBackup.restoreFolders(BackupActivity.this, text);
                    String when = SettingsBackup.exportedAt(text);
                    String message = when.length() == 0
                            ? getString(R.string.backup_restored, count)
                            : getString(R.string.backup_restored_at, count, when);
                    mainHandler.post(new ResultTask(message));
                } catch (Exception e) {
                    mainHandler.post(new ResultTask(getString(R.string.backup_restore_failed,
                            messageOf(e))));
                }
            }
        }).start();
    }

    private void uploadAdvancedToWebDav(final Set<String> categories) {
        if (!requireWebDav()) return;
        statusView.setText(R.string.webdav_uploading);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    AdvancedBackup.backup(BackupActivity.this, categories, buffer);
                    WebDavClient.put(BackupActivity.this, AdvancedBackup.SUGGESTED_FILE_NAME,
                            buffer.toByteArray(), "application/gzip");
                    mainHandler.post(new ResultTask(getString(R.string.webdav_uploaded)));
                } catch (Exception e) {
                    mainHandler.post(new ResultTask(getString(R.string.backup_failed,
                            messageOf(e))));
                }
            }
        }).start();
    }

    private void restoreAdvancedFromWebDav() {
        if (!requireWebDav()) return;
        statusView.setText(R.string.webdav_downloading);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] data = WebDavClient.get(BackupActivity.this,
                            AdvancedBackup.SUGGESTED_FILE_NAME);
                    int count = AdvancedBackup.restore(BackupActivity.this,
                            new ByteArrayInputStream(data));
                    mainHandler.post(new ResultTask(getString(R.string.advanced_backup_restored,
                            count)));
                } catch (Exception e) {
                    mainHandler.post(new ResultTask(getString(R.string.backup_restore_failed,
                            messageOf(e))));
                }
            }
        }).start();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void onFailed(String message) {
        statusView.setText(message);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private static byte[] readAll(InputStream stream) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int read;
        while ((read = stream.read(chunk)) > 0) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    /** 只显示文件名，完整路径太长会把状态文字挤掉。 */
    private static String displayName(Uri uri) {
        String name = uri.getLastPathSegment();
        return name == null || name.length() == 0 ? uri.toString() : name;
    }

    private static String messageOf(Exception e) {
        String message = e.getMessage();
        return message == null || message.length() == 0
                ? e.getClass().getSimpleName() : message;
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
