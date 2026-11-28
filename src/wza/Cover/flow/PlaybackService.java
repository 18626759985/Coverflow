package wza.Cover.flow;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;

/**
 * 前台播放服务：持有 MediaSession 与「正在播放」通知。
 *
 * <p>它的存在让系统把本应用识别为一个音乐播放器：通知栏 / 锁屏 / 快捷设置的媒体控制、
 * 音乐类应用分类（appCategory=audio）、耳机与蓝牙按键的接管；同时以前台服务运行，
 * 避免后台播放时进程被回收。</p>
 *
 * <p>解码播放仍在 {@link MainActivity} 的 MusicPlayer 中完成，双方通过 {@link PlaybackLink}
 * 通信：Activity 调用 {@link #publish} 上报状态，服务把系统转发的控制指令回调给 Activity。</p>
 */
public class PlaybackService extends Service {

    public static final String ACTION_PUBLISH = "wza.Cover.flow.action.PUBLISH";
    public static final String ACTION_TOGGLE = "wza.Cover.flow.action.TOGGLE";
    public static final String ACTION_NEXT = "wza.Cover.flow.action.NEXT";
    public static final String ACTION_PREVIOUS = "wza.Cover.flow.action.PREVIOUS";
    public static final String ACTION_SEEK = "wza.Cover.flow.action.SEEK";
    public static final String ACTION_STOP = "wza.Cover.flow.action.STOP";

    private static final String EXTRA_TRACK_ID = "track_id";
    private static final String EXTRA_TITLE = "title";
    private static final String EXTRA_ARTIST = "artist";
    private static final String EXTRA_ALBUM = "album";
    private static final String EXTRA_ALBUM_ID = "album_id";
    private static final String EXTRA_URI = "uri";
    private static final String EXTRA_POSITION = "position";
    private static final String EXTRA_DURATION = "duration";
    private static final String EXTRA_PLAYING = "playing";
    /** 本次上报是否要求把服务前台化（播放中为 true，见 startForegroundCompat）。 */
    private static final String EXTRA_FOREGROUND = "foreground";

    private static final String CHANNEL_ID = "coverflow_playback";
    private static final int NOTIFICATION_ID = 1001;

    private static final int REQUEST_CONTENT = 10;
    private static final int REQUEST_PREVIOUS = 11;
    private static final int REQUEST_TOGGLE = 12;
    private static final int REQUEST_NEXT = 13;
    private static final int REQUEST_STOP = 14;
    private static final String ACTION_REFRESH = "wza.Cover.flow.PlaybackService.REFRESH";
    private static final String EXTRA_ONLINE = "online";
    private static final String EXTRA_IMPORTED = "imported";

    /** 通知大图的最大边长：超过 1MB 的 Bitmap 无法跨进程传递，这里先缩小。 */
    private static final int NOTIFICATION_ART_SIZE = 256;

    private MediaSession session;
    private NotificationManager notificationManager;
    private CoverArtLoader artLoader;
    private Track currentTrack;
    private boolean playing;
    private long positionMs;
    private long durationMs;
    private boolean foregroundStarted;
    /** 系统是否以 startForegroundService 方式启动了本服务（此时必须尽快前台化）。 */
    private boolean foregroundRequested;
    private Bitmap notificationArt;
    private long notificationArtTrackId = Long.MIN_VALUE;

    // ------------------------------------------------------------------ 供 Activity 调用

    /**
     * 上报当前播放状态。Activity 在换曲、播放/暂停、拖动进度后调用，
     * 服务据此刷新通知栏与 MediaSession。
     */
    public static void publish(Context context, Track track, boolean playing, long positionMs, long durationMs) {
        if (context == null || track == null) {
            return;
        }
        Intent intent = new Intent(context, PlaybackService.class);
        intent.setAction(ACTION_PUBLISH);
        intent.putExtra(EXTRA_TRACK_ID, track.id);
        intent.putExtra(EXTRA_TITLE, track.title);
        intent.putExtra(EXTRA_ARTIST, track.artist);
        intent.putExtra(EXTRA_ALBUM, track.album);
        intent.putExtra(EXTRA_ALBUM_ID, track.albumId);
        intent.putExtra(EXTRA_URI, track.uri == null ? null : track.uri.toString());
        intent.putExtra(EXTRA_ONLINE, track.online || track.imported);
        intent.putExtra(EXTRA_IMPORTED, track.imported);
        intent.putExtra(EXTRA_POSITION, positionMs);
        intent.putExtra(EXTRA_DURATION, durationMs);
        intent.putExtra(EXTRA_PLAYING, playing);
        intent.putExtra(EXTRA_FOREGROUND, playing);
        startServiceIntent(context, intent, playing);
    }

    /** 在线封面晚到或用户替换封面后刷新通知大图。 */
    public static void refreshCover(Context context) {
        if (context == null) return;
        Intent intent = new Intent(context, PlaybackService.class);
        intent.setAction(ACTION_REFRESH);
        try { context.startService(intent); } catch (RuntimeException ignored) {}
    }

    /** 结束播放：移除通知并退出前台。 */
    public static void stop(Context context) {
        if (context == null) {
            return;
        }
        Intent intent = new Intent(context, PlaybackService.class);
        intent.setAction(ACTION_STOP);
        try {
            context.startService(intent);
        } catch (RuntimeException ignored) {
            // 服务已结束或处于后台限制中：无需处理
        }
    }

    private static void startServiceIntent(Context context, Intent intent, boolean playing) {
        try {
            if (playing) {
                // 播放中必须走 startForegroundService，否则 Android 8+ 会拒绝前台化
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (RuntimeException ignored) {
            // 后台启动限制等情况下静默失败，播放本身不受影响
        }
    }

    // ------------------------------------------------------------------ 生命周期

    @Override
    public void onCreate() {
        super.onCreate();
        notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        createChannel();
        artLoader = new CoverArtLoader(this);
        artLoader.setListener(new CoverListener());
        session = new MediaSession(this, "coverflow");
        session.setCallback(new SessionCallback());
        session.setActive(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            PlaybackLink.stop();
            shutdown();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE.equals(action)) {
            PlaybackLink.toggle();
            return START_STICKY;
        }
        if (ACTION_NEXT.equals(action)) {
            PlaybackLink.skipNext();
            return START_STICKY;
        }
        if (ACTION_PREVIOUS.equals(action)) {
            PlaybackLink.skipPrevious();
            return START_STICKY;
        }
        if (ACTION_SEEK.equals(action)) {
            PlaybackLink.seekTo(intent.getLongExtra(EXTRA_POSITION, 0L));
            return START_STICKY;
        }
        if (ACTION_PUBLISH.equals(action)) {
            applyPublished(intent);
            return START_STICKY;
        }
        if (ACTION_REFRESH.equals(action)) {
            notificationArt = null;
            notificationArtTrackId = Long.MIN_VALUE;
            showNotification();
            return START_STICKY;
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        if (session != null) {
            session.setActive(false);
            session.release();
            session = null;
        }
        if (artLoader != null) {
            artLoader.shutdown();
            artLoader = null;
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------ 内部实现

    private void applyPublished(Intent intent) {
        durationMs = intent.getLongExtra(EXTRA_DURATION, 0L);
        positionMs = intent.getLongExtra(EXTRA_POSITION, 0L);
        playing = intent.getBooleanExtra(EXTRA_PLAYING, false);
        foregroundRequested = intent.getBooleanExtra(EXTRA_FOREGROUND, false);
        currentTrack = buildTrack(intent);
        if (currentTrack == null) {
            return;
        }
        updateSession();
        artLoader.requestCover(currentTrack);
        showNotification();
    }

    private Track buildTrack(Intent intent) {
        String title = intent.getStringExtra(EXTRA_TITLE);
        if (title == null || title.length() == 0) {
            title = getString(R.string.app_name);
        }
        String rawUri = intent.getStringExtra(EXTRA_URI);
        Uri uri = rawUri == null ? null : Uri.parse(rawUri);
        boolean online = intent.getBooleanExtra(EXTRA_ONLINE, false);
        boolean imported = intent.getBooleanExtra(EXTRA_IMPORTED, false);
        return new Track(intent.getLongExtra(EXTRA_TRACK_ID, -1L), title,
                intent.getStringExtra(EXTRA_ARTIST), intent.getStringExtra(EXTRA_ALBUM),
                intent.getLongExtra(EXTRA_ALBUM_ID, 0L), durationMs, uri, null,
                online, imported);
    }

    private void updateSession() {
        if (session == null || currentTrack == null) {
            return;
        }
        long actions = PlaybackState.ACTION_PLAY
                | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                | PlaybackState.ACTION_SEEK_TO
                | PlaybackState.ACTION_STOP;
        int state = playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(state, positionMs, playing ? 1f : 0f, SystemClock.elapsedRealtime())
                .build());

        MediaMetadata.Builder metadata = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, currentTrack.title)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs);
        if (currentTrack.artist != null && currentTrack.artist.length() > 0) {
            metadata.putString(MediaMetadata.METADATA_KEY_ARTIST, currentTrack.artist);
        }
        if (currentTrack.album != null && currentTrack.album.length() > 0) {
            metadata.putString(MediaMetadata.METADATA_KEY_ALBUM, currentTrack.album);
        }
        if (currentTrack.uri != null) {
            metadata.putString(MediaMetadata.METADATA_KEY_MEDIA_ID, currentTrack.uri.toString());
        }
        session.setMetadata(metadata.build());
    }

    private void showNotification() {
        if (currentTrack == null || session == null) {
            return;
        }
        String subtitle = currentTrack.artist;
        if (subtitle == null || subtitle.length() == 0) {
            subtitle = currentTrack.album;
        }
        String toggleLabel = getString(playing ? R.string.cd_pause : R.string.cd_play);
        int toggleIcon = playing ? R.drawable.ic_pause : R.drawable.ic_play;

        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID);
        builder.setSmallIcon(R.drawable.ic_notification_music);
        Bitmap art = notificationArtFor(currentTrack);
        if (art != null) {
            builder.setLargeIcon(art);
        }
        builder.setContentTitle(currentTrack.title);
        if (subtitle != null && subtitle.length() > 0) {
            builder.setContentText(subtitle);
        }
        builder.setContentIntent(activityIntent());
        builder.setDeleteIntent(serviceIntent(ACTION_STOP, REQUEST_STOP));
        builder.setVisibility(Notification.VISIBILITY_PUBLIC);
        builder.setOnlyAlertOnce(true);
        builder.setShowWhen(false);
        builder.setOngoing(playing);
        builder.addAction(new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_previous),
                getString(R.string.cd_previous),
                serviceIntent(ACTION_PREVIOUS, REQUEST_PREVIOUS)).build());
        builder.addAction(new Notification.Action.Builder(
                Icon.createWithResource(this, toggleIcon), toggleLabel,
                serviceIntent(ACTION_TOGGLE, REQUEST_TOGGLE)).build());
        builder.addAction(new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_next),
                getString(R.string.cd_next),
                serviceIntent(ACTION_NEXT, REQUEST_NEXT)).build());
        builder.setStyle(new Notification.MediaStyle()
                .setMediaSession(session.getSessionToken())
                .setShowActionsInCompactView(0, 1, 2));

        Notification notification = builder.build();
        startForegroundCompat(notification);
    }

    private PendingIntent activityIntent() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.setAction(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        return PendingIntent.getActivity(this, REQUEST_CONTENT, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent serviceIntent(String action, int requestCode) {
        Intent intent = new Intent(this, PlaybackService.class);
        intent.setAction(action);
        return PendingIntent.getService(this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 通知大图：按曲目缓存一份缩小后的封面，避免跨进程传递过大的 Bitmap。 */
    private Bitmap notificationArtFor(Track track) {
        if (notificationArt != null && track.id == notificationArtTrackId) {
            return notificationArt;
        }
        Bitmap source = AlbumCoverStore.getCover(this, track);
        if (source == null) {
            source = OnlineMedia.getCover(track);
        }
        if (source == null && artLoader != null) {
            source = artLoader.getCover(track);
        }
        if (source == null) {
            return null;
        }
        notificationArt = scaleForNotification(source);
        notificationArtTrackId = track.id;
        return notificationArt;
    }

    private Bitmap scaleForNotification(Bitmap source) {
        int width = source.getWidth();
        int height = source.getHeight();
        int longest = Math.max(width, height);
        if (longest <= NOTIFICATION_ART_SIZE || longest <= 0) {
            return source;
        }
        float scale = (float) NOTIFICATION_ART_SIZE / (float) longest;
        int scaledWidth = Math.max(1, Math.round(width * scale));
        int scaledHeight = Math.max(1, Math.round(height * scale));
        return Bitmap.createScaledBitmap(source, scaledWidth, scaledHeight, true);
    }

    private void startForegroundCompat(Notification notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            foregroundStarted = true;
        } catch (RuntimeException ignored) {
            // 前台化被系统拒绝（例如后台启动限制）时退化为普通通知，播放本身不受影响
            if (notificationManager != null) {
                notificationManager.notify(NOTIFICATION_ID, notification);
            }
            // 如果系统是用 startForegroundService 启动本服务的，就要求我们必须尽快调用
            // startForeground；否则系统会在超时后抛出
            // ForegroundServiceDidNotStartInTimeException 让应用直接闪退。
            // 既然前台化失败，这里主动结束服务，避免被系统终止进程。
            if (foregroundRequested) {
                foregroundRequested = false;
                stopSelf();
            }
        }
    }

    private void shutdown() {
        if (session != null) {
            session.setActive(false);
        }
        if (foregroundStarted) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
            foregroundStarted = false;
        }
        stopSelf();
    }

    private void createChannel() {
        if (notificationManager == null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                getString(R.string.notification_channel_playback), NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.notification_channel_playback_desc));
        channel.setShowBadge(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        notificationManager.createNotificationChannel(channel);
    }

    // ------------------------------------------------------------------ 内部类

    /** 系统（通知栏、锁屏、耳机、蓝牙）转发的媒体控制指令。 */
    private final class SessionCallback extends MediaSession.Callback {
        @Override
        public void onPlay() {
            if (!playing) {
                PlaybackLink.toggle();
            }
        }

        @Override
        public void onPause() {
            if (playing) {
                PlaybackLink.toggle();
            }
        }

        @Override
        public void onSkipToNext() {
            PlaybackLink.skipNext();
        }

        @Override
        public void onSkipToPrevious() {
            PlaybackLink.skipPrevious();
        }

        @Override
        public void onSeekTo(long pos) {
            PlaybackLink.seekTo(pos);
        }

        @Override
        public void onStop() {
            PlaybackLink.stop();
            shutdown();
        }
    }

    /** 真实封面在后台解析完成后刷新通知大图。 */
    private final class CoverListener implements CoverArtLoader.OnCoverLoadedListener {
        @Override
        public void onCoverLoaded(Track track) {
            if (currentTrack == null || track == null || track.id != currentTrack.id) {
                return;
            }
            notificationArtTrackId = Long.MIN_VALUE;
            showNotification();
        }
    }
}
