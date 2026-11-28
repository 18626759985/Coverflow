package wza.Cover.flow;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 歌曲音量平衡：分析本地音频前段 PCM 的平均响度，缓存每首歌的衰减增益。
 * 只做衰减，避免削波；在线歌曲没有本地 PCM 时只应用整体音量百分比。
 */
public final class VolumeBalance {

    private static final String PREFS = "coverflow_volume_balance";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_PERCENT = "percent";
    private static final float TARGET_RMS = 0.14f;
    private static final long MAX_ANALYZE_MS = 6000L;
    private static final int MAX_SAMPLES = 48000 * 20;

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Set<String> ANALYZING = new HashSet<String>();

    public interface Listener {
        void onGainReady(Track track, float gain);
    }

    private VolumeBalance() {
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public static int getPercent(Context context) {
        int value = prefs(context).getInt(KEY_PERCENT, 100);
        return value < 0 ? 0 : (value > 100 ? 100 : value);
    }

    public static void setPercent(Context context, int percent) {
        int value = percent < 0 ? 0 : (percent > 100 ? 100 : percent);
        prefs(context).edit().putInt(KEY_PERCENT, value).apply();
    }

    /** 返回该曲目的衰减增益；未分析过时先返回 1，并在后台分析。 */
    public static float gain(Context context, Track track, Listener listener) {
        if (!isEnabled(context) || track == null) return 1f;
        String key = key(track);
        float cached = prefs(context).getFloat("gain_" + key, -1f);
        if (cached >= 0f) return cached;
        if (track.online || track.imported) return 1f;
        analyze(context, track, key, listener);
        return 1f;
    }

    public static float overall(Context context) {
        return isEnabled(context) ? getPercent(context) / 100f : 1f;
    }

    private static void analyze(final Context context, final Track track,
            final String key, final Listener listener) {
        synchronized (ANALYZING) {
            if (!ANALYZING.add(key)) return;
        }
        EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                float rms = measure(context, track);
                float result = 1f;
                if (rms > 0.001f) {
                    result = TARGET_RMS / rms;
                    if (result > 1f) result = 1f;
                    if (result < 0.45f) result = 0.45f;
                    prefs(context).edit().putFloat("gain_" + key, result).apply();
                }
                synchronized (ANALYZING) {
                    ANALYZING.remove(key);
                }
                if (listener != null && rms > 0.001f) {
                    final float gain = result;
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            listener.onGainReady(track, gain);
                        }
                    });
                }
            }
        });
    }

    private static String key(Track track) {
        if (track.uri != null) return String.valueOf(track.uri.hashCode());
        return String.valueOf(track.id);
    }

    private static float measure(Context context, Track track) {
        MediaExtractor extractor = null;
        MediaCodec codec = null;
        try {
            extractor = new MediaExtractor();
            Uri uri = track.uri;
            if (uri == null) return 0f;
            extractor.setDataSource(context, uri, null);
            int audioTrack = -1;
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat candidate = extractor.getTrackFormat(i);
                String mime = candidate.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    audioTrack = i;
                    format = candidate;
                    break;
                }
            }
            if (audioTrack < 0 || format == null) return 0f;
            extractor.selectTrack(audioTrack);
            String mime = format.getString(MediaFormat.KEY_MIME);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, null, null, 0);
            codec.start();

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            long deadline = System.currentTimeMillis() + MAX_ANALYZE_MS;
            double sum = 0d;
            long samples = 0L;
            while (!outputDone && System.currentTimeMillis() < deadline
                    && samples < MAX_SAMPLES) {
                if (!inputDone) {
                    int inIndex = codec.dequeueInputBuffer(10000);
                    if (inIndex >= 0) {
                        ByteBuffer input = codec.getInputBuffer(inIndex);
                        int size = input == null ? -1
                                : extractor.readSampleData(input, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size,
                                    extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                int outIndex = codec.dequeueOutputBuffer(info, 10000);
                if (outIndex >= 0) {
                    ByteBuffer output = codec.getOutputBuffer(outIndex);
                    if (output != null && info.size > 0) {
                        output.position(info.offset);
                        output.limit(info.offset + info.size);
                        java.nio.ShortBuffer pcm = output.asShortBuffer();
                        int count = pcm.remaining();
                        for (int i = 0; i < count && samples < MAX_SAMPLES; i++) {
                            float value = pcm.get() / 32768f;
                            sum += value * value;
                            samples++;
                        }
                    }
                    codec.releaseOutputBuffer(outIndex, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    // 编码器输出格式变化时继续取 PCM。
                }
            }
            if (samples == 0) return 0f;
            return (float) Math.sqrt(sum / samples);
        } catch (Exception ignored) {
            return 0f;
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Exception ignored) {}
                try { codec.release(); } catch (Exception ignored) {}
            }
            if (extractor != null) {
                try { extractor.release(); } catch (Exception ignored) {}
            }
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
