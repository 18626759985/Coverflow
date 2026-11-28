package wza.Cover.flow;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * 首次启动时把 assets/default_settings.txt 写入设置。该文件来自 coverflow_settings.txt。
 */
final class DefaultSettings {

    private static final String PREFS = "coverflow_settings";
    private static final String KEY_APPLIED = "default_settings_v389_applied";
    private static final String ASSET = "default_settings.txt";

    private DefaultSettings() {
    }

    static void applyIfNeeded(Context context) {
        SharedPreferences preferences = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (preferences.getBoolean(KEY_APPLIED, false)) {
            return;
        }
        String text = readAsset(context);
        if (text != null && text.length() > 0) {
            try {
                SettingsBackup.restore(context, text);
                SettingsBackup.restoreFolders(context, text);
            } catch (Exception ignored) {
                return;
            }
        }
        preferences.edit().putBoolean(KEY_APPLIED, true).apply();
    }

    private static String readAsset(Context context) {
        AssetManager assets = context.getAssets();
        InputStream stream = null;
        try {
            stream = assets.open(ASSET);
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = stream.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            return new String(buffer.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return null;
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (Exception ignored) {
                }
            }
        }
    }
}
