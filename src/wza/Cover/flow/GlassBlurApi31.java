package wza.Cover.flow;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;

import java.util.HashMap;
import java.util.Map;

/**
 * Android 12+ 的 RenderEffect 背景模糊。单独成类，低版本不会加载。
 */
final class GlassBlurApi31 {

    private static final Map<Integer, RenderEffect> EFFECTS =
            new HashMap<Integer, RenderEffect>();

    private GlassBlurApi31() {
    }

    static void draw(Canvas canvas, Bitmap bitmap, int width, int height,
                     float radius, Paint paint) {
        if (bitmap == null || bitmap.isRecycled() || width <= 0 || height <= 0) {
            return;
        }
        RenderNode node = new RenderNode("liquid-glass");
        node.setPosition(0, 0, width, height);
        RecordingCanvas recording = node.beginRecording(width, height);
        Rect src = new Rect();
        float srcRatio = bitmap.getWidth() / (float) bitmap.getHeight();
        float dstRatio = width / (float) height;
        if (srcRatio > dstRatio) {
            int srcWidth = Math.round(bitmap.getHeight() * dstRatio);
            int left = (bitmap.getWidth() - srcWidth) / 2;
            src.set(left, 0, left + srcWidth, bitmap.getHeight());
        } else {
            int srcHeight = Math.round(bitmap.getWidth() / dstRatio);
            int top = (bitmap.getHeight() - srcHeight) / 2;
            src.set(0, top, bitmap.getWidth(), top + srcHeight);
        }
        recording.drawBitmap(bitmap, src, new Rect(0, 0, width, height), paint);
        node.endRecording();
        int key = Math.max(1, Math.round(radius));
        RenderEffect effect = EFFECTS.get(Integer.valueOf(key));
        if (effect == null) {
            effect = RenderEffect.createBlurEffect(key, key, Shader.TileMode.CLAMP);
            EFFECTS.put(Integer.valueOf(key), effect);
        }
        node.setRenderEffect(effect);
        canvas.drawRenderNode(node);
    }
}
