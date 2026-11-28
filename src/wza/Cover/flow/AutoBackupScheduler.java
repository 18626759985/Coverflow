package wza.Cover.flow;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/** 每日自动备份：AlarmManager 触发，本地保存，并在配置了 WebDAV 时上传。 */
public final class AutoBackupScheduler {

    static final String ACTION_RUN = "wza.Cover.flow.AUTO_BACKUP_RUN";
    private static final long INTERVAL_MS = 24L * 60L * 60L * 1000L;

    private AutoBackupScheduler() {
    }

    public static void schedule(Context context) {
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) return;
        PendingIntent pending = pendingIntent(context);
        manager.cancel(pending);
        boolean webDav = WebDavSettings.isAutoNormal(context)
                || WebDavSettings.isAutoAdvanced(context);
        boolean account = ServerAccount.isLoggedIn(context) && ServerAccount.isAutoSync(context);
        if (!webDav && !account) {
            return;
        }
        manager.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + INTERVAL_MS, INTERVAL_MS, pending);
    }

    private static PendingIntent pendingIntent(Context context) {
        Intent intent = new Intent(context, AutoBackupReceiver.class);
        intent.setAction(ACTION_RUN);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(context, 0, intent, flags);
    }

    /** 立即执行一次，供接收器或调试使用。 */
    public static void runNow(Context context) {
        String date = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
        File dir = new File(context.getFilesDir(), "auto_backups");
        boolean normal = WebDavSettings.isAutoNormal(context);
        boolean advanced = WebDavSettings.isAutoAdvanced(context);
        if (normal) {
            try {
                byte[] data = SettingsBackup.create(context).getBytes("UTF-8");
                writeLocal(new File(dir, "settings_" + date + ".txt"), data);
                if (WebDavClient.hasConfig(context)) {
                    WebDavClient.put(context, "settings_" + date + ".txt", data,
                            "text/plain; charset=utf-8");
                }
            } catch (Exception ignored) {
            }
        }
        if (advanced) {
            try {
                Set<String> categories = new LinkedHashSet<String>();
                for (String id : AdvancedBackup.CATEGORY_IDS) categories.add(id);
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                AdvancedBackup.backup(context, categories, buffer);
                byte[] data = buffer.toByteArray();
                writeLocal(new File(dir, "advanced_" + date + ".tar.gz"), data);
                if (WebDavClient.hasConfig(context)) {
                    WebDavClient.put(context, "advanced_" + date + ".tar.gz", data,
                            "application/gzip");
                }
            } catch (Exception ignored) {
            }
        }
        // 登录了自建服务器账号且开了自动同步：每天随自动备份把全量数据传上去
        if (ServerAccount.isLoggedIn(context) && ServerAccount.isAutoSync(context)) {
            try {
                Set<String> categories = new LinkedHashSet<String>();
                for (String id : AdvancedBackup.CATEGORY_IDS) categories.add(id);
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                AdvancedBackup.backup(context, categories, buffer);
                AccountClient.upload(context, "advanced", "自动同步 " + date,
                        buffer.toByteArray());
            } catch (Exception ignored) {
            }
        }
    }

    private static void writeLocal(File file, byte[] data) throws Exception {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        FileOutputStream output = null;
        try {
            output = new FileOutputStream(file);
            output.write(data);
            output.flush();
        } finally {
            if (output != null) try { output.close(); } catch (Exception ignored) {}
        }
    }
}
