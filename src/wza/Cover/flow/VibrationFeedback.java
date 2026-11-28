package wza.Cover.flow;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.View;

/**
 * 全局振动反馈：统一读取开关与强度。
 */
final class VibrationFeedback {

    private static final int TAP_MS = 10;
    private static final int BOUNCE_MS = 22;
    private static final int LONG_PRESS_MS = 32;

    private VibrationFeedback() {
    }

    static void tap(View view) {
        vibrate(view, TAP_MS);
    }

    static void bounce(View view) {
        vibrate(view, BOUNCE_MS);
    }

    static void longPress(View view) {
        vibrate(view, LONG_PRESS_MS);
    }

    static void selection(View view) {
        vibrate(view, BOUNCE_MS);
    }

    private static void vibrate(View view, int durationMs) {
        if (view == null) {
            return;
        }
        Context context = view.getContext();
        if (!PlayerPreferences.isVibrationEnabled(context)) {
            return;
        }
        int strength = PlayerPreferences.getVibrationStrength(context);
        if (strength <= 0) {
            return;
        }
        try {
            Vibrator vibrator;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager manager = (VibratorManager) context.getSystemService(
                        Context.VIBRATOR_MANAGER_SERVICE);
                vibrator = manager == null ? null : manager.getDefaultVibrator();
            } else {
                vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vibrator == null || !vibrator.hasVibrator()) {
                return;
            }
            int amplitude = Math.max(1, Math.round(255f * strength / 100f));
            if (vibrator.hasAmplitudeControl()) {
                vibrator.vibrate(VibrationEffect.createOneShot(durationMs, amplitude));
            } else {
                vibrator.vibrate(VibrationEffect.createOneShot(
                        durationMs, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (Exception ignored) {
            // 某些设备不允许振动时静默失败，不影响界面操作
        }
    }
}
