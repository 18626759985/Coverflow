package wza.Cover.flow;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;

/**
 * 基于 MediaPlayer 的本地音乐播放器（含音频焦点与播放进度回调）。
 */
public class MusicPlayer {

    public interface Callback {
        void onTrackChanged(Track track, int index);

        void onPlayStateChanged(boolean playing);

        void onProgress(long positionMs, long durationMs);

        void onError(String message);

        /** 实际音频时长明显短于歌单标注时长（通常是会员试听片段）。 */
        void onPreviewPlaybackDetected();
        /**
         * 播放结束、准备自动续播之前询问宿主。
         * <p>返回 {@code true} 表示宿主已经接管这次「切到下一首」，播放器不要再自行打开下一首；
         * 例如从 LX 歌单导入的曲目只有歌曲标识，必须先由音源解析出可播放地址。
         * 返回 {@code false} 时沿用播放器自己的 {@code next()}（含连续失败上限保护）。</p>
         */
        boolean onAutoAdvance();

        /**
         * 打开 / 播放失败，准备自动跳过之前询问宿主。
         *
         * <p>歌单导入曲目播放的是解析出来的直链，直链失效（403 / 过期）时下一首若仍是
         * {@code lxmc://} 标识，播放器直接打开必然再次失败，几首之后就会误判「整张歌单
         * 都坏了」而停止。宿主可以在收到本回调后先解析下一首，再交给播放器打开。</p>
         *
         * @param failedIndex 打开失败曲目在播放列表中的下标
         * @return {@code true} 表示宿主已接管；{@code false} 时沿用播放器自己的失败跳过
         */
        boolean onPlaybackFailed(int failedIndex);
    }

    private static final long PROGRESS_INTERVAL_MS = 400L;
    private static final long RESTART_THRESHOLD_MS = 3000L;

    private final Context context;
    private final Callback callback;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AudioManager audioManager;
    private final AudioAttributes audioAttributes;
    private final AudioFocusRequest focusRequest;
    private final ProgressTask progressTask = new ProgressTask();
    /** 连续打开失败的最大次数：整库都打不开时若一直自动跳过，会在极短时间内反复创建 / 释放 MediaPlayer、不断起线程读歌词并刷通知，界面因此卡死。 */
    private static final int MAX_CONSECUTIVE_FAILURES = 5;
    /** 自动跳过前的轻微延时：避免同一个消息循环里连环重试。 */
    private static final long FAILURE_SKIP_DELAY_MS = 150L;
    /**
     * 打开文件的单线程执行器：setDataSource / prepareAsync 属于阻塞操作（content:// 是同步 binder 调用、还要探测格式），放在主线程会让界面无响应。
     */
    private final java.util.concurrent.ExecutorService openExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    /** 每次 open 递增：后台打开任务据此判断自己操作的播放器是否已被替换。 */
    private volatile int openGeneration;
    private final PreparedListener preparedListener = new PreparedListener();
    private final CompletionListener completionListener = new CompletionListener();
    private final ErrorListener errorListener = new ErrorListener();
    private final FocusListener focusListener = new FocusListener();
    private final SkipFailedTask skipFailedTask = new SkipFailedTask();

    private List<Track> playlist = new ArrayList<Track>();
    private MediaPlayer player;
    private MediaPlayer crossfadePlayer;
    private Track crossfadeTrack;
    private int crossfadeIndex = -1;
    private boolean crossfadePreparing;
    private boolean crossfading;
    private long crossfadeStart;
    private int crossfadeDurationMs;
    private int crossfadeGeneration;
    private float crossfadeFromGain = 1f;
    private float crossfadeToGain = 1f;
    private final FadeTask fadeTask = new FadeTask();
    private Track currentTrack;
    private int currentIndex = -1;
    private boolean prepared;
    private boolean playing;
    private boolean autoPlayPending;
    private boolean resumeOnFocusGain;
    private volatile boolean released;
    /** 连续打开失败次数：用于「整张歌单都打不开」时停止自动跳过。 */
    private int failureCount;
    /** 最近一次打开是否要求自动播放（失败跳过时沿用同一期望）。 */
    private boolean playRequested;
    /** 当前曲目是否已经因分段读取失败回退到普通直链。 */
    private boolean directFallbackAttempted;
    /** 回退直链后要恢复的播放位置。 */
    private long directFallbackSeekMs;
    /** 播放进度长时间不前进时的恢复计数，避免同一首无限重建播放器。 */
    private int stallRecoveryCount;
    private long lastProgressPosition = -1L;
    private int stalledProgressTicks;

    public MusicPlayer(Context context, Callback callback) {
        this.context = context.getApplicationContext();
        this.callback = callback;
        this.audioManager = (AudioManager) this.context.getSystemService(Context.AUDIO_SERVICE);
        this.audioAttributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
        this.focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(audioAttributes)
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(focusListener)
                .build();
    }

    public void setPlaylist(List<Track> tracks) {
        playlist = tracks == null ? new ArrayList<Track>() : tracks;
        if (currentIndex >= playlist.size()) {
            currentIndex = -1;
            currentTrack = null;
        }
    }

    /**
     * 重新排列播放列表后同步当前曲目的下标（不打断正在播放的音频）。
     * 只在调用方传入的 index 确实指向当前曲目时使用。
     */
    public void syncIndex(int index) {
        if (index < 0 || index >= playlist.size()) {
            return;
        }
        currentIndex = index;
        currentTrack = playlist.get(index);
    }

    /**
     * 当前曲目已从播放列表里被移除（例如被「歌曲筛选」筛掉）时调用：
     * 停止播放、释放解码器并清空当前曲目。
     *
     * <p>必须清空，否则 currentIndex 会指向列表里另一首歌（按「下一首」跳到的
     * 曲目与界面上显示的完全不相干）。
     */
    public void dropCurrentTrack() {
        if (released) {
            return;
        }
        cancelCrossfade();
        pause();
        releasePlayer();
        currentIndex = -1;
        currentTrack = null;
        notifyTrackChanged();
    }

    public void play(List<Track> tracks, int index) {
        if (tracks != null && tracks != playlist) {
            playlist = tracks;
            currentIndex = -1;
            currentTrack = null;
        }
        if (playlist.isEmpty()) {
            return;
        }
        failureCount = 0;
        open(index, true);
    }

    public void toggle() {
        if (released) {
            return;
        }
        if (player == null || !prepared) {
            // 正在加载时用户按暂停：取消自动播放，不要重新发起一次会自动开播的打开。
            if (autoPlayPending || playRequested) {
                autoPlayPending = false;
                playRequested = false;
                openGeneration++;
                releasePlayer();
                notifyPlayState(false);
                return;
            }
            if (!playlist.isEmpty()) {
                failureCount = 0;
                open(currentIndex < 0 ? 0 : currentIndex, true);
            }
            return;
        }
        if (playing) {
            pause();
        } else {
            start();
        }
    }

    public void next() {
        if (playlist.isEmpty()) {
            return;
        }
        int index = currentIndex + 1;
        if (index >= playlist.size() || index < 0) {
            index = 0;
        }
        open(index, true);
    }

    public void previous() {
        if (playlist.isEmpty()) {
            return;
        }
        cancelCrossfade();
        if (prepared && getPositionMs() > RESTART_THRESHOLD_MS) {
            seekTo(0);
            return;
        }
        int index = currentIndex - 1;
        if (index < 0) {
            index = playlist.size() - 1;
        }
        open(index, true);
    }

    public void seekTo(int positionMs) {
        if (player != null && prepared) {
            try {
                player.seekTo(positionMs);
            } catch (IllegalStateException ignored) {
            }
        }
    }

    public boolean isPlaying() {
        return playing;
    }

    public boolean hasTrack() {
        return currentTrack != null;
    }

    public Track getCurrentTrack() {
        return currentTrack;
    }

    public int getCurrentIndex() {
        return currentIndex;
    }

    public long getPositionMs() {
        if (player != null && prepared) {
            try {
                return player.getCurrentPosition();
            } catch (IllegalStateException e) {
                return 0L;
            }
        }
        return 0L;
    }

    public long getDurationMs() {
        if (player != null && prepared) {
            try {
                long duration = player.getDuration();
                if (duration > 0L) {
                    return duration;
                }
            } catch (IllegalStateException ignored) {
            }
        }
        return currentTrack == null ? 0L : currentTrack.durationMs;
    }

    public void release() {
        released = true;
        cancelCrossfade();
        handler.removeCallbacksAndMessages(null);
        // 在途的后台打开任务随之作废（generation 不匹配会自行退出），执行器一并终止
        openGeneration++;
        openExecutor.shutdownNow();
        releasePlayer();
        abandonFocus();
    }

    // ------------------------------------------------------------------ 内部实现

    private void open(int index, boolean autoplay) {
        open(index, autoplay, false, 0L);
    }

    private void open(int index, boolean autoplay, boolean directFallback, long seekMs) {
        if (released || playlist.isEmpty()) {
            return;
        }
        if (!directFallback) {
            directFallbackAttempted = false;
            directFallbackSeekMs = 0L;
            stallRecoveryCount = 0;
        } else {
            directFallbackSeekMs = Math.max(0L, seekMs);
        }
        lastProgressPosition = -1L;
        stalledProgressTicks = 0;
        cancelCrossfade();
        if (index < 0) {
            index = 0;
        }
        if (index >= playlist.size()) {
            index = playlist.size() - 1;
        }
        currentIndex = index;
        currentTrack = playlist.get(index);
        autoPlayPending = autoplay;
        playRequested = autoplay;
        releasePlayer();
        handler.removeCallbacks(progressTask);
        MediaPlayer mediaPlayer = new MediaPlayer();
        // 先把实例交给 player 字段：setDataSource / prepareAsync 失败时也要能回收，
        // 否则每遇到一个坏文件就泄漏一个解码器，累积几次后连正常音乐也无法播放。
        player = mediaPlayer;
        try {
            mediaPlayer.setAudioAttributes(audioAttributes);
            mediaPlayer.setOnPreparedListener(preparedListener);
            mediaPlayer.setOnCompletionListener(completionListener);
            mediaPlayer.setOnErrorListener(errorListener);
        } catch (RuntimeException e) {
            failOpen();
            return;
        }
        final Track track = currentTrack;
        final int generation = ++openGeneration;
        notifyTrackChanged();
        notifyPlayState(false);
        // setDataSource 对 content:// 是同步 binder 调用，prepareAsync 之前还要探测格式，
        // 两者都耗时：放到后台线程执行，主线程才不会卡住（界面无响应、onPrepared 回调
        // 也送不到，表现就是「点了播放却没有声音」）。
        openExecutor.execute(new OpenTask(mediaPlayer, track, generation, directFallback));
    }

    /**
     * 打开失败：先释放半初始化的播放器（避免解码器泄漏），
     * 再走统一的失败处理 —— 可能自动跳到下一首。
     */
    private void failOpen() {
        releasePlayer();
        notifyError();
    }

    private void start() {
        if (released || player == null || !prepared) {
            return;
        }
        requestFocus();
        applyVolume(player, currentTrack, 1f);
        try {
            player.start();
        } catch (IllegalStateException e) {
            notifyError();
            return;
        }
        playing = true;
        notifyPlayState(true);
        scheduleProgress();
    }

    private void pause() {
        // 用户主动暂停后不能保留「焦点恢复时继续播放」的状态，否则后台收到
        // 一次迟到的 AUDIOFOCUS_GAIN 会把已经暂停的歌曲重新开始。
        resumeOnFocusGain = false;
        autoPlayPending = false;
        playRequested = false;
        cancelCrossfade();
        if (player != null && prepared) {
            try {
                if (player.isPlaying()) {
                    player.pause();
                }
            } catch (IllegalStateException ignored) {
            }
        }
        playing = false;
        handler.removeCallbacks(progressTask);
        notifyPlayState(false);
    }

    private void releasePlayer() {
        MediaPlayer mediaPlayer = player;
        player = null;
        prepared = false;
        if (mediaPlayer != null) {
            try {
                mediaPlayer.reset();
            } catch (IllegalStateException ignored) {
            }
            try {
                mediaPlayer.release();
            } catch (IllegalStateException ignored) {
            }
        }
    }

    private void notifyTrackChanged() {
        if (callback != null) {
            callback.onTrackChanged(currentTrack, currentIndex);
        }
    }

    private void notifyPlayState(boolean isPlaying) {
        if (callback != null) {
            callback.onPlayStateChanged(isPlaying);
        }
    }

    private void notifyError() {
        playing = false;
        handler.removeCallbacks(progressTask);
        if (callback != null) {
            // 失败后先同步一次「暂停」状态：随后可能还要解析下一首，
            // 期间界面上不应继续显示播放中的按钮。
            callback.onPlayStateChanged(false);
        }
        // 先问宿主：下一首若是歌单导入曲目，必须由宿主先解析出直链；
        // 播放器直接打开 lxmc:// 只会连续失败，最后误停整条播放链。
        if (playlist.size() > 1 && callback != null
                && callback.onPlaybackFailed(currentIndex)) {
            failureCount = 0;
            return;
        }
        // 坏文件 / 设备不支持的格式：自动跳到下一首，避免整张歌单卡在一个文件上
        // 但只允许连续失败 MAX_CONSECUTIVE_FAILURES 次：整库都打不开时若一直跳过，
        // 会在极短时间内反复创建播放器、不断起线程读歌词并刷通知，界面会卡死。
        if (playlist.size() > 1 && failureCount < MAX_CONSECUTIVE_FAILURES) {
            failureCount++;
            handler.removeCallbacks(skipFailedTask);
            handler.postDelayed(skipFailedTask, FAILURE_SKIP_DELAY_MS);
            return;
        }
        failureCount = 0;
        if (callback != null) {
            callback.onError(context.getString(R.string.error_playback));
        }
    }

    private void scheduleProgress() {
        handler.removeCallbacks(progressTask);
        handler.postDelayed(progressTask, PROGRESS_INTERVAL_MS);
    }

    /** 应用整体音量百分比与当前曲目的平衡增益。 */
    private float volumeFor(Track track) {
        if (track == null) return VolumeBalance.overall(context);
        float gain = VolumeBalance.gain(context, track,
                new VolumeBalance.Listener() {
                    @Override
                    public void onGainReady(Track readyTrack, float readyGain) {
                        if (readyTrack == currentTrack && player != null) {
                            applyVolume(player, currentTrack, 1f);
                        }
                    }
                });
        return Math.max(0f, Math.min(1f, VolumeBalance.overall(context) * gain));
    }

    private void applyVolume(MediaPlayer mediaPlayer, Track track, float factor) {
        if (mediaPlayer == null) return;
        float volume = Math.max(0f, Math.min(1f, volumeFor(track) * factor));
        try {
            mediaPlayer.setVolume(volume, volume);
        } catch (IllegalStateException ignored) {
        }
    }

    /** 设置里的整体音量变化后，立即刷新当前播放音量。 */
    public void refreshVolume() {
        if (player != null && prepared) {
            applyVolume(player, currentTrack, 1f);
        }
    }

    /** 自然播放临近结尾时预开下一首，并按设置时长交叉淡出 / 淡入。 */
    private void maybeStartCrossfade(long position, long duration) {
        if (crossfading || crossfadePreparing
                || !PlayerPreferences.isCrossfadeEnabled(context)) {
            return;
        }
        int seconds = PlayerPreferences.getCrossfadeSeconds(context);
        if (seconds <= 0 || duration <= 1000L || playlist.size() <= 1) {
            return;
        }
        long remaining = duration - position;
        long fadeMs = seconds * 1000L;
        if (remaining > fadeMs + 800L || remaining < 200L) {
            return;
        }
        int next = currentIndex + 1;
        if (next >= playlist.size() || next < 0) next = 0;
        if (next == currentIndex) return;
        Track nextTrack = playlist.get(next);
        // 歌单导入曲目需要宿主先解析直链；已经解析过的可以预开。
        if (LxPlaylist.isPlaylistTrack(nextTrack)
                && (nextTrack.resolvedUrl == null || nextTrack.resolvedUrl.length() == 0)) {
            return;
        }

        crossfadePreparing = true;
        crossfadeIndex = next;
        crossfadeTrack = nextTrack;
        final int generation = ++crossfadeGeneration;
        final MediaPlayer mediaPlayer = new MediaPlayer();
        crossfadePlayer = mediaPlayer;
        try {
            mediaPlayer.setAudioAttributes(audioAttributes);
            mediaPlayer.setOnPreparedListener(new CrossfadePreparedListener(mediaPlayer, generation));
            mediaPlayer.setOnErrorListener(new CrossfadeErrorListener(mediaPlayer, generation));
        } catch (RuntimeException e) {
            cancelCrossfade();
            return;
        }
        openExecutor.execute(new CrossfadeOpenTask(mediaPlayer, nextTrack, generation));
    }

    private void startCrossfadePlayback(MediaPlayer mediaPlayer) {
        if (released || !crossfadePreparing || mediaPlayer != crossfadePlayer) {
            releaseCrossfadePlayer();
            return;
        }
        crossfadePreparing = false;
        crossfading = true;
        crossfadeFromGain = volumeFor(currentTrack);
        crossfadeToGain = volumeFor(crossfadeTrack);
        try {
            mediaPlayer.setVolume(0f, 0f);
            mediaPlayer.start();
        } catch (IllegalStateException e) {
            cancelCrossfade();
            return;
        }
        long position = getPositionMs();
        long duration = getDurationMs();
        long remaining = Math.max(250L, duration - position);
        long configured = PlayerPreferences.getCrossfadeSeconds(context) * 1000L;
        crossfadeDurationMs = (int) Math.min(configured, remaining);
        crossfadeStart = android.os.SystemClock.uptimeMillis();
        MediaPlayer old = player;
        if (old != null) {
            old.setOnCompletionListener(null);
        }
        handler.removeCallbacks(fadeTask);
        handler.post(fadeTask);
    }

    private void finishCrossfade() {
        handler.removeCallbacks(fadeTask);
        if (!crossfading || crossfadePlayer == null) {
            return;
        }
        MediaPlayer finished = crossfadePlayer;
        crossfadePlayer = null;
        MediaPlayer old = player;
        player = finished;
        prepared = true;
        playing = true;
        autoPlayPending = false;
        currentIndex = crossfadeIndex;
        currentTrack = crossfadeTrack;
        crossfadeIndex = -1;
        crossfadeTrack = null;
        crossfading = false;
        failureCount = 0;
        try {
            finished.setVolume(crossfadeToGain, crossfadeToGain);
        } catch (IllegalStateException ignored) {
        }
        if (old != null) {
            try {
                old.setOnCompletionListener(null);
                old.pause();
            } catch (IllegalStateException ignored) {
            }
            try {
                old.release();
            } catch (IllegalStateException ignored) {
            }
        }
        notifyTrackChanged();
        notifyPlayState(true);
        long duration = 0L;
        try {
            duration = finished.getDuration();
        } catch (IllegalStateException ignored) {
        }
        if (callback != null) {
            callback.onProgress(0L, duration);
        }
        scheduleProgress();
    }

    /** 取消预开 / 正在进行的交叉淡化；手动切歌和暂停都会走这里。 */
    private void cancelCrossfade() {
        crossfadeGeneration++;
        crossfadePreparing = false;
        crossfading = false;
        handler.removeCallbacks(fadeTask);
        releaseCrossfadePlayer();
        crossfadeIndex = -1;
        crossfadeTrack = null;
        if (player != null) {
            player.setOnCompletionListener(completionListener);
        }
    }

    private void releaseCrossfadePlayer() {
        MediaPlayer mediaPlayer = crossfadePlayer;
        crossfadePlayer = null;
        if (mediaPlayer != null) {
            try {
                mediaPlayer.reset();
            } catch (IllegalStateException ignored) {
            }
            try {
                mediaPlayer.release();
            } catch (IllegalStateException ignored) {
            }
        }
    }

    private final class FadeTask implements Runnable {
        @Override
        public void run() {
            if (!crossfading || crossfadePlayer == null) return;
            long elapsed = android.os.SystemClock.uptimeMillis() - crossfadeStart;
            float progress = crossfadeDurationMs <= 0
                    ? 1f : Math.min(1f, elapsed / (float) crossfadeDurationMs);
            MediaPlayer old = player;
            try {
                if (old != null) {
                    old.setVolume(crossfadeFromGain * (1f - progress),
                            crossfadeFromGain * (1f - progress));
                }
                crossfadePlayer.setVolume(crossfadeToGain * progress,
                        crossfadeToGain * progress);
            } catch (IllegalStateException ignored) {
            }
            if (progress >= 1f) {
                finishCrossfade();
            } else {
                handler.postDelayed(this, 50L);
            }
        }
    }

    private final class CrossfadeOpenTask implements Runnable {
        private final MediaPlayer mediaPlayer;
        private final Track track;
        private final int generation;

        CrossfadeOpenTask(MediaPlayer mediaPlayer, Track track, int generation) {
            this.mediaPlayer = mediaPlayer;
            this.track = track;
            this.generation = generation;
        }

        @Override
        public void run() {
            try {
                applyTrackSource(mediaPlayer, track);
                synchronized (MusicPlayer.this) {
                    if (generation != crossfadeGeneration || mediaPlayer != crossfadePlayer
                            || !crossfadePreparing || released) {
                        return;
                    }
                    mediaPlayer.prepareAsync();
                }
            } catch (Exception e) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (generation == crossfadeGeneration) cancelCrossfade();
                    }
                });
            }
        }
    }

    private final class CrossfadePreparedListener implements MediaPlayer.OnPreparedListener {
        private final MediaPlayer mediaPlayer;
        private final int generation;

        CrossfadePreparedListener(MediaPlayer mediaPlayer, int generation) {
            this.mediaPlayer = mediaPlayer;
            this.generation = generation;
        }

        @Override
        public void onPrepared(MediaPlayer mp) {
            if (generation != crossfadeGeneration || mp != crossfadePlayer) {
                try { mp.release(); } catch (Exception ignored) {}
                return;
            }
            startCrossfadePlayback(mp);
        }
    }

    private final class CrossfadeErrorListener implements MediaPlayer.OnErrorListener {
        private final MediaPlayer mediaPlayer;
        private final int generation;

        CrossfadeErrorListener(MediaPlayer mediaPlayer, int generation) {
            this.mediaPlayer = mediaPlayer;
            this.generation = generation;
        }

        @Override
        public boolean onError(MediaPlayer mp, int what, int extra) {
            if (generation == crossfadeGeneration) {
                cancelCrossfade();
            } else {
                try { mp.release(); } catch (Exception ignored) {}
            }
            return true;
        }
    }

    private void applyTrackSource(MediaPlayer mediaPlayer, Track track) throws Exception {
        applyTrackSource(mediaPlayer, track, false);
    }

    private void applyTrackSource(MediaPlayer mediaPlayer, Track track, boolean directFallback)
            throws Exception {
        String resolved = track.resolvedUrl;
        String source = resolved != null && resolved.length() > 0
                ? resolved : (track.uri == null ? "" : track.uri.toString());
        boolean onlineHttp = (source.startsWith("http://") || source.startsWith("https://"));
        if (onlineHttp && !directFallback
                && PlayerPreferences.isSegmentRenderingEnabled(context)) {
            SegmentMediaDataSource segmentSource = new SegmentMediaDataSource(source);
            if (segmentSource.isUsable()) {
                mediaPlayer.setDataSource(segmentSource);
                return;
            }
            // 服务器不支持 Range 或无法确定大小时，分段数据源会让播放器无法起播，
            // 直接回退普通 HTTP 直链。
            segmentSource.close();
            mediaPlayer.setDataSource(source);
            return;
        }
        if (resolved != null && resolved.length() > 0) {
            if (resolved.startsWith("content://") || resolved.startsWith("file://")) {
                mediaPlayer.setDataSource(context, Uri.parse(resolved));
            } else {
                mediaPlayer.setDataSource(resolved);
            }
        } else {
            mediaPlayer.setDataSource(context, track.uri);
        }
    }

    private void requestFocus() {
        if (audioManager != null) {
            audioManager.requestAudioFocus(focusRequest);
        }
    }

    private void abandonFocus() {
        if (audioManager != null) {
            try {
                audioManager.abandonAudioFocusRequest(focusRequest);
            } catch (Exception ignored) {
            }
        }
    }

    private final class ProgressTask implements Runnable {
        @Override
        public void run() {
            if (!playing || player == null || !prepared) {
                return;
            }
            long position;
            long duration;
            try {
                position = player.getCurrentPosition();
                duration = player.getDuration();
            } catch (IllegalStateException e) {
                return;
            }
            // 网络/解码停滞时 MediaPlayer 可能既不报错也不完成，界面仍显示播放。
            // 连续约 5 秒进度不前进就从当前位置恢复一次。
            if (lastProgressPosition >= 0L
                    && position <= lastProgressPosition + 80L
                    && position >= lastProgressPosition - 1000L
                    && duration > 0L && position < duration - 1000L) {
                stalledProgressTicks++;
                if (stalledProgressTicks >= 25) {
                    stalledProgressTicks = 0;
                    if (recoverStalledPlayback(position)) return;
                }
            } else {
                stalledProgressTicks = 0;
            }
            lastProgressPosition = position;
            if (callback != null) {
                callback.onProgress(position, duration);
            }
            maybeStartCrossfade(position, duration);
            handler.postDelayed(this, PROGRESS_INTERVAL_MS);
        }
    }

    private boolean recoverStalledPlayback(long position) {
        if (released || currentTrack == null || !isOnlineHttpTrack(currentTrack)) {
            return false;
        }
        if (stallRecoveryCount >= 2) {
            notifyError();
            return true;
        }
        stallRecoveryCount++;
        directFallbackAttempted = true;
        open(currentIndex, true, true, position);
        return true;
    }

    private final class PreparedListener implements MediaPlayer.OnPreparedListener {
        @Override
        public void onPrepared(MediaPlayer mediaPlayer) {
            if (mediaPlayer != player) {
                return;                  // 过期回调：已经切到别的曲目
            }
            long actualDuration = 0L;
            try {
                actualDuration = mediaPlayer.getDuration();
            } catch (IllegalStateException ignored) {
            }
            long expectedDuration = currentTrack == null ? 0L : currentTrack.durationMs;
            if (expectedDuration > 60000L && actualDuration > 0L
                    && actualDuration < 60000L
                    && actualDuration < expectedDuration - 15000L) {
                // 会员曲目会返回 30 秒试听文件；metadata 仍写着完整时长。
                // 不要起播这个片段，交给宿主切换完整音源。
                prepared = false;
                autoPlayPending = false;
                playRequested = false;
                releasePlayer();
                if (callback != null) callback.onPreviewPlaybackDetected();
                return;
            }
            failureCount = 0;
            prepared = true;
            if (directFallbackSeekMs > 0L) {
                try {
                    mediaPlayer.seekTo((int) Math.min(Integer.MAX_VALUE, directFallbackSeekMs));
                } catch (IllegalStateException ignored) {
                }
                directFallbackSeekMs = 0L;
            }
            applyVolume(mediaPlayer, currentTrack, 1f);
            if (callback != null) {
                long duration = 0L;
                try {
                    duration = mediaPlayer.getDuration();
                } catch (IllegalStateException ignored) {
                }
                callback.onProgress(0L, duration);
            }
            if (autoPlayPending) {
                autoPlayPending = false;
                start();
            }
        }
    }

    private final class CompletionListener implements MediaPlayer.OnCompletionListener {
        @Override
        public void onCompletion(MediaPlayer mediaPlayer) {
            if (mediaPlayer != player) {
                return;                  // 过期回调：已经切到别的曲目
            }
            if (crossfading) {
                finishCrossfade();
                return;
            }
            if (crossfadePreparing) {
                cancelCrossfade();
            }
            playing = false;
            handler.removeCallbacks(progressTask);
            // 先问宿主：导入曲目只有歌曲标识，需要先解析出播放地址，由宿主接管这次切歌
            if (callback != null && callback.onAutoAdvance()) {
                return;
            }
            if (playlist.size() > 1) {
                next();
                return;
            }
            notifyPlayState(false);
            if (callback != null) {
                long duration = getDurationMs();
                callback.onProgress(duration, duration);
            }
            seekTo(0);
        }
    }

    private final class ErrorListener implements MediaPlayer.OnErrorListener {
        @Override
        public boolean onError(MediaPlayer mediaPlayer, int what, int extra) {
            if (mediaPlayer != player) {
                // 已经切到别的曲目：忽略旧实例的错误回调
                return true;
            }
            // 分段数据源在长音频中段读取失败时不要直接停住：回退普通直链并继续原位置。
            if (!directFallbackAttempted && isOnlineHttpTrack(currentTrack)) {
                directFallbackAttempted = true;
                final int index = currentIndex;
                long position = 0L;
                try {
                    position = mediaPlayer.getCurrentPosition();
                } catch (IllegalStateException ignored) {
                }
                final long seek = position;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        open(index, true, true, seek);
                    }
                });
                return true;
            }
            notifyError();
            return true;
        }
    }

    private static boolean isOnlineHttpTrack(Track track) {
        if (track == null) return false;
        String source = track.resolvedUrl != null && track.resolvedUrl.length() > 0
                ? track.resolvedUrl : (track.uri == null ? "" : track.uri.toString());
        return source.startsWith("http://") || source.startsWith("https://");
    }

    /**
     * 在后台线程完成 setDataSource 与 prepareAsync。
     *
     * <p>content:// 的 setDataSource 是同步 binder 调用，prepareAsync 之前还要探测格式，
     * 两者都可能耗时或抛异常（文件被删、格式不支持、权限不足），所以统一放到执行器里跑；
     * 失败结果回到主线程交给 {@link #failOpen()}，并用 generation 判断这次打开是否已过期。
     * </p>
     */
    private final class OpenTask implements Runnable {

        private final MediaPlayer mediaPlayer;
        private final Track track;
        private final int generation;
        private final boolean directFallback;

        OpenTask(MediaPlayer mediaPlayer, Track track, int generation) {
            this(mediaPlayer, track, generation, false);
        }

        OpenTask(MediaPlayer mediaPlayer, Track track, int generation, boolean directFallback) {
            this.mediaPlayer = mediaPlayer;
            this.track = track;
            this.generation = generation;
            this.directFallback = directFallback;
        }

        @Override
        public void run() {
            try {
                applyTrackSource(mediaPlayer, track, directFallback);
                synchronized (MusicPlayer.this) {
                    if (generation != openGeneration || player != mediaPlayer || released) {
                        return;      // 期间已经切歌或释放：不要去动别人的播放器
                    }
                    mediaPlayer.prepareAsync();
                }
            } catch (Exception e) {
                handler.post(new OpenFailedTask(generation));
            }
        }
    }

    /** 后台打开失败：回到主线程走统一的失败处理（可能跳到下一首）。 */
    private final class OpenFailedTask implements Runnable {

        private final int generation;

        OpenFailedTask(int generation) {
            this.generation = generation;
        }

        @Override
        public void run() {
            if (generation != openGeneration || released) {
                return;              // 已经切到别的曲目了，这次失败不需要处理
            }
            failOpen();
        }
    }

    /** 打开失败后跳到下一首（异步执行，避免在 catch 中同步递归）。 */
    private final class SkipFailedTask implements Runnable {
        @Override
        public void run() {
            if (released || playlist.isEmpty()) {
                return;
            }
            int index = currentIndex + 1;
            if (index >= playlist.size() || index < 0) {
                index = 0;
            }
            open(index, playRequested);
        }
    }

    private final class FocusListener implements AudioManager.OnAudioFocusChangeListener {
        @Override
        public void onAudioFocusChange(int focusChange) {
            if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false;
                    start();
                }
            } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                boolean wasPlaying = playing;
                pause();
                resumeOnFocusGain = wasPlaying;
            } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
                resumeOnFocusGain = false;
                if (playing) {
                    pause();
                    abandonFocus();
                }
            }
        }
    }
}
