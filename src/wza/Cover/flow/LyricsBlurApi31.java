package wza.Cover.flow;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;

import java.util.HashMap;
import java.util.Map;

/**
 * Android 12+ 的 RenderEffect 模糊。单独成类，避免低版本加载 RenderEffect。
 */
final class LyricsBlurApi31 {

    private static final Map<Integer, RenderEffect> EFFECTS =
            new HashMap<Integer, RenderEffect>();

    private LyricsBlurApi31() {
    }

    static void draw(Canvas canvas, Bitmap bitmap, float left, float top,
                     Paint paint, int alpha, float radius) {
        paint.setAlpha(alpha);
        if (radius <= 0f || !canvas.isHardwareAccelerated()) {
            canvas.drawBitmap(bitmap, left, top, paint);
            return;
        }
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        RenderNode node = new RenderNode("lyrics-blur");
        node.setPosition(0, 0, width, height);
        RecordingCanvas recording = node.beginRecording(width, height);
        recording.drawBitmap(bitmap, 0f, 0f, paint);
        node.endRecording();
        node.setRenderEffect(effectFor(radius));
        canvas.save();
        canvas.translate(left, top);
        canvas.drawRenderNode(node);
        canvas.restore();
    }

    private static RenderEffect effectFor(float radius) {
        int key = Math.max(1, Math.round(radius));
        RenderEffect effect = EFFECTS.get(Integer.valueOf(key));
        if (effect == null) {
            effect = RenderEffect.createBlurEffect(key, key, Shader.TileMode.CLAMP);
            EFFECTS.put(Integer.valueOf(key), effect);
        }
        return effect;
    }
}
