package wza.Cover.flow;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 每日自动备份及开机后恢复定时。 */
public class AutoBackupReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(final Context context, Intent intent) {
        if (intent != null && Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            AutoBackupScheduler.schedule(context);
            return;
        }
        final PendingResult pending = goAsync();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AutoBackupScheduler.runNow(context);
                } finally {
                    pending.finish();
                }
            }
        }).start();
    }
}
