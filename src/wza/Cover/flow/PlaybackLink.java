package wza.Cover.flow;

/**
 * 通知栏 / 锁屏 / 耳机按键等「外部播放控制」与 Activity 内 MusicPlayer 之间的桥。
 *
 * <p>{@link PlaybackService} 收到系统转发的媒体按键或通知按钮点击后，通过本类把动作
 * 交给当前存活的 {@link MainActivity}；Activity 销毁时解绑，服务侧调用变成空操作。</p>
 */
public final class PlaybackLink {

    /** 由 Activity 实现的播放控制接口，回调都在主线程执行。 */
    public interface Handler {
        void onToggleRequested();

        void onSkipNextRequested();

        void onSkipPreviousRequested();

        void onSeekRequested(long positionMs);

        void onStopRequested();
    }

    private static Handler handler;

    private PlaybackLink() {
    }

    public static synchronized void attach(Handler newHandler) {
        handler = newHandler;
    }

    public static synchronized void detach(Handler oldHandler) {
        if (handler == oldHandler) {
            handler = null;
        }
    }

    public static synchronized boolean isAttached() {
        return handler != null;
    }

    /** 播放 / 暂停切换（通知按钮与耳机按键共用）。 */
    public static void toggle() {
        Handler target = handler;
        if (target != null) {
            target.onToggleRequested();
        }
    }

    public static void skipNext() {
        Handler target = handler;
        if (target != null) {
            target.onSkipNextRequested();
        }
    }

    public static void skipPrevious() {
        Handler target = handler;
        if (target != null) {
            target.onSkipPreviousRequested();
        }
    }

    public static void seekTo(long positionMs) {
        Handler target = handler;
        if (target != null) {
            target.onSeekRequested(positionMs);
        }
    }

    /** 通知被划掉或系统要求停止：暂停播放并收起通知。 */
    public static void stop() {
        Handler target = handler;
        if (target != null) {
            target.onStopRequested();
        }
    }
}
