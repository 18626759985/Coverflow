package wza.Cover.flow;

import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.MediaController;
import android.widget.Toast;
import android.widget.VideoView;

/** 全屏应用内 MV 播放器。 */
public class MvPlayerActivity extends ThemedActivity {

    public static final String EXTRA_URL = "mv_url";

    private VideoView videoView;
    private int savedSystemUi;
    private String videoUrl;
    private int retryCount;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_mv_player);
        MainActivity.pauseMusicForMv();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();

        videoView = (VideoView) findViewById(R.id.mv_video);
        findViewById(R.id.mv_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        videoUrl = getIntent() == null ? "" : getIntent().getStringExtra(EXTRA_URL);
        if (videoUrl == null || videoUrl.length() == 0) {
            Toast.makeText(this, R.string.mv_play_failed, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        MediaController controller = new MediaController(this);
        controller.setAnchorView(videoView);
        videoView.setMediaController(controller);
        videoView.setOnPreparedListener(new android.media.MediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(android.media.MediaPlayer mp) {
                videoView.start();
            }
        });
        videoView.setOnErrorListener(new android.media.MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(android.media.MediaPlayer mp, int what, int extra) {
                if (retryCount < 3) {
                    retryCount++;
                    videoView.stopPlayback();
                    videoView.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing()) {
                                videoView.setVideoURI(Uri.parse(videoUrl));
                                videoView.requestFocus();
                            }
                        }
                    }, 450L);
                    return true;
                }
                Toast.makeText(MvPlayerActivity.this, R.string.mv_play_failed,
                        Toast.LENGTH_SHORT).show();
                finish();
                return true;
            }
        });
        videoView.setVideoURI(Uri.parse(videoUrl));
        videoView.requestFocus();
    }

    private void hideSystemUi() {
        View decor = getWindow().getDecorView();
        savedSystemUi = decor.getSystemUiVisibility();
        int flags = View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
        decor.setSystemUiVisibility(flags);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (videoView != null && videoView.isPlaying()) videoView.pause();
    }

    @Override
    protected void onDestroy() {
        if (videoView != null) {
            try { videoView.stopPlayback(); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }
}
