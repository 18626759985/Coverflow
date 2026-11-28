package wza.Cover.flow;

import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 听歌猜曲：输入任意歌手名，在线获取作品并用在线音源解析音频。 */
public class GuessSongActivity extends ThemedActivity
        implements LxEngine.Listener, View.OnClickListener {

    private static final int ROUND_COUNT = 10;
    private static final long SNIPPET_MS = 12000L;
    private static final long RESOLVE_TIMEOUT_MS = 30000L;
    public static final String EXTRA_SIMPLE_MODE = "simple_mode";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Round> rounds = new ArrayList<Round>();
    private final List<String> allTitles = new ArrayList<String>();
    private final Runnable stopTask = new Runnable() {
        @Override
        public void run() {
            stopPlayback();
        }
    };
    private final Runnable progressTask = new Runnable() {
        @Override
        public void run() {
            if (!simpleMode || player == null) return;
            try {
                int position = player.getCurrentPosition();
                if (progressBar != null) progressBar.setProgress(position);
            } catch (IllegalStateException ignored) {
            }
            mainHandler.postDelayed(this, 300L);
        }
    };
    private final Runnable resolveTimeoutTask = new Runnable() {
        @Override
        public void run() {
            if (!resolving) return;
            resolving = false;
            if (engine != null) engine.cancelPendingResolve();
            statusView.setText(R.string.guess_song_resolve_failed);
        }
    };

    private boolean simpleMode;
    private SeekBar progressBar;
    private Button[] optionButtons;
    private TextView statusView;
    private TextView scoreView;
    private TextView hintView;
    private Button aiHintButton;
    private EditText artistInput;
    private EditText input;
    private Button submitButton;
    private Button replayButton;
    private Button nextButton;
    private FrameLayout webContainer;

    private LxEngine engine;
    private boolean engineReady;
    private boolean resolving;
    private MediaPlayer player;
    private Round current;
    private int round;
    private int score;
    private boolean answered;
    private boolean hintLoading;
    private int hintCount;
    private int audioRetry;
    private boolean jayMode;
    private int roundGeneration;

    private static final class Round {
        final String title;
        final String artist;
        JSONObject musicInfo;
        final Track local;

        Round(String title, String artist, JSONObject musicInfo, Track local) {
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.musicInfo = musicInfo;
            this.local = local;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_guess_song);
        simpleMode = getIntent() != null
                && getIntent().getBooleanExtra(EXTRA_SIMPLE_MODE, false);
        statusView = (TextView) findViewById(R.id.tv_guess_status);
        ((TextView) findViewById(R.id.guess_song_title)).setText(
                simpleMode ? R.string.guess_song_simple_title : R.string.guess_song_title);
        progressBar = (SeekBar) findViewById(R.id.sb_guess_progress);
        optionButtons = new Button[]{
                (Button) findViewById(R.id.btn_guess_option1),
                (Button) findViewById(R.id.btn_guess_option2),
                (Button) findViewById(R.id.btn_guess_option3),
                (Button) findViewById(R.id.btn_guess_option4)
        };
        scoreView = (TextView) findViewById(R.id.tv_guess_score);
        hintView = (TextView) findViewById(R.id.tv_guess_hint);
        aiHintButton = (Button) findViewById(R.id.btn_guess_ai_hint);
        artistInput = (EditText) findViewById(R.id.et_guess_artist);
        input = (EditText) findViewById(R.id.et_guess_input);
        submitButton = (Button) findViewById(R.id.btn_guess_submit);
        replayButton = (Button) findViewById(R.id.btn_guess_replay);
        nextButton = (Button) findViewById(R.id.btn_guess_next);
        webContainer = (FrameLayout) findViewById(R.id.guess_web_container);
        findViewById(R.id.btn_guess_choose_artist).setOnClickListener(this);
        submitButton.setOnClickListener(this);
        aiHintButton.setOnClickListener(this);
        replayButton.setOnClickListener(this);
        nextButton.setOnClickListener(this);
        findViewById(R.id.btn_guess_close).setOnClickListener(this);
        progressBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && player != null) {
                    try { player.seekTo(progress); } catch (IllegalStateException ignored) {}
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        for (int i = 0; i < optionButtons.length; i++) {
            optionButtons[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    optionSelected(((Button) v).getText().toString());
                }
            });
        }
        if (simpleMode) {
            findViewById(R.id.et_guess_input).setVisibility(View.GONE);
            findViewById(R.id.btn_guess_submit).setVisibility(View.GONE);
            findViewById(R.id.btn_guess_replay).setVisibility(View.GONE);
            aiHintButton.setVisibility(View.GONE);
            hintView.setVisibility(View.GONE);
            progressBar.setVisibility(View.VISIBLE);
            findViewById(R.id.guess_options).setVisibility(View.VISIBLE);
        }
        setControlsEnabled(false);
        MainActivity.pauseMusicForMv();
        startEngine();
    }

    private void startEngine() {
        if (!LxSource.hasSource(this)) {
            statusView.setText(R.string.lx_source_required);
            return;
        }
        engine = new LxEngine(this, this);
        View view = engine.createView();
        if (view != null) {
            webContainer.removeAllViews();
            webContainer.addView(view, new FrameLayout.LayoutParams(1, 1));
        }
        engine.start();
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_guess_choose_artist) {
            loadArtistSongs();
        } else if (id == R.id.btn_guess_submit) {
            submitGuess();
        } else if (id == R.id.btn_guess_ai_hint) {
            requestAiHint();
        } else if (id == R.id.btn_guess_replay) {
            if (current != null) playCurrent();
        } else if (id == R.id.btn_guess_next) {
            nextRound();
        } else if (id == R.id.btn_guess_close) {
            finish();
        }
    }

    private void loadArtistSongs() {
        final String artist = artistInput.getText().toString().trim();
        jayMode = "周杰伦".equals(artist);
        if (artist.length() == 0) {
            Toast.makeText(this, R.string.guess_song_artist_hint, Toast.LENGTH_SHORT).show();
            return;
        }
        statusView.setText(R.string.guess_song_fetching);
        stopPlayback();
        setControlsEnabled(false);
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Round> found = new ArrayList<Round>();
                Set<String> keys = new HashSet<String>();
                try {
                    List<LxSong> online = NeteaseCatalog.artistSongs(artist);
                    for (LxSong song : online) {
                        if (song.title.length() == 0) continue;
                        String key = normalize(song.title) + "|" + normalize(song.artist);
                        if (keys.add(key)) {
                            found.add(new Round(song.title, song.artist,
                                    song.musicInfo, null));
                        }
                    }
                } catch (Exception ignored) {
                }
                // 本地曲库作为在线失败时的补充。
                List<Track> local = MusicLibrary.coverFlowTracks(GuessSongActivity.this);
                for (Track track : local) {
                    if (track.artist == null || !track.artist.equalsIgnoreCase(artist)) continue;
                    String key = normalize(track.title) + "|" + normalize(track.artist);
                    if (!keys.add(key)) continue;
                    String uri = track.resolvedUrl != null && track.resolvedUrl.length() > 0
                            ? track.resolvedUrl : (track.uri == null ? "" : track.uri.toString());
                    if (uri.length() == 0 || uri.startsWith("lxmc://")) continue;
                    found.add(new Round(track.title, track.artist, null, track));
                }
                final List<String> titles = new ArrayList<String>();
                for (Round round : found) titles.add(round.title);
                Collections.shuffle(found);
                final List<Round> result = new ArrayList<Round>();
                for (int i = 0; i < found.size() && i < ROUND_COUNT; i++) {
                    result.add(found.get(i));
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        rounds.clear();
                        rounds.addAll(result);
                        allTitles.clear();
                        allTitles.addAll(titles);
                        if (rounds.isEmpty()) {
                            statusView.setText(R.string.guess_song_no_songs);
                            return;
                        }
                        if (result.size() < ROUND_COUNT) {
                            statusView.setText(getString(R.string.guess_song_online_empty));
                        }
                        round = 0;
                        score = 0;
                        startRound();
                    }
                });
            }
        }).start();
    }

    private void startRound() {
        stopPlayback();
        if (round >= rounds.size()) {
            finishGame();
            return;
        }
        current = rounds.get(round);
        answered = false;
        resolving = false;
        hintLoading = false;
        hintCount = 0;
        audioRetry = 0;
        if (hintView != null) {
            hintView.setText("");
            hintView.setVisibility(simpleMode ? View.GONE : View.VISIBLE);
        }
        if (aiHintButton != null) {
            aiHintButton.setEnabled(!simpleMode);
        }
        input.setText("");
        input.setVisibility(simpleMode ? View.GONE : View.VISIBLE);
        submitButton.setVisibility(simpleMode ? View.GONE : View.VISIBLE);
        replayButton.setVisibility(simpleMode ? View.GONE : View.VISIBLE);
        input.setEnabled(!simpleMode);
        submitButton.setEnabled(!simpleMode);
        replayButton.setEnabled(!simpleMode);
        nextButton.setEnabled(true);
        if (simpleMode) {
            prepareOptions();
            progressBar.setVisibility(View.VISIBLE);
            progressBar.setProgress(0);
        }
        statusView.setText(getString(R.string.guess_song_progress,
                round + 1, rounds.size()));
        scoreView.setText("得分：" + score);
        playCurrent();
    }

    private void playCurrent() {
        stopPlayback();
        if (current == null) return;
        roundGeneration++;
        if (jayMode) {
            playJayKugou();
            return;
        }
        if (current.local != null) {
            playLocal(current.local);
            return;
        }
        if (!engineReady || engine == null) {
            statusView.setText(R.string.guess_song_engine_loading);
            return;
        }
        resolveWithEngine(current.musicInfo);
    }

    /** 周杰伦固定用酷狗平台重新搜索歌曲，再交给当前音源解析。 */
    private void playJayKugou() {
        if (!engineReady || engine == null) {
            statusView.setText(R.string.guess_song_engine_loading);
            return;
        }
        final Round target = current;
        final int generation = roundGeneration;
        statusView.setText(R.string.guess_song_playing);
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSONObject found = null;
                try {
                    org.json.JSONArray list = LxOnlineSearch.search(GuessSongActivity.this,
                            LxOnlineSearch.PLATFORM_KG,
                            target.title + " " + target.artist, 1);
                    if (list != null && list.length() > 0) {
                        found = list.optJSONObject(0);
                    }
                } catch (Exception ignored) {
                }
                final JSONObject result = found;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (generation != roundGeneration || current != target
                                || isFinishing() || isDestroyed()) return;
                        if (result != null) {
                            target.musicInfo = new LxSong(result).musicInfo;
                        }
                        resolveWithEngine(target.musicInfo);
                    }
                });
            }
        }).start();
    }

    private void resolveWithEngine(JSONObject info) {
        if (info == null || engine == null || !engineReady) {
            statusView.setText(R.string.guess_song_resolve_failed);
            return;
        }
        resolving = true;
        statusView.setText(R.string.guess_song_playing);
        mainHandler.removeCallbacks(resolveTimeoutTask);
        mainHandler.postDelayed(resolveTimeoutTask, RESOLVE_TIMEOUT_MS);
        engine.resolve(info, PlayerPreferences.getLxQuality(this));
    }

    /** 音频直链播放失败时，按歌名/歌手切到酷狗重新搜索并解析一次。 */
    private void handleAudioError() {
        stopPlayback();
        if (current == null || isFinishing() || isDestroyed()) return;
        if (audioRetry >= 1) {
            statusView.setText(R.string.guess_song_audio_failed);
            return;
        }
        audioRetry++;
        statusView.setText(R.string.guess_song_audio_retry);
        final Round target = current;
        final int generation = roundGeneration;
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSONObject found = null;
                try {
                    org.json.JSONArray list = LxOnlineSearch.search(GuessSongActivity.this,
                            LxOnlineSearch.PLATFORM_KG,
                            target.title + " " + target.artist, 1);
                    if (list != null && list.length() > 0) {
                        found = list.optJSONObject(0);
                    }
                } catch (Exception ignored) {
                }
                final JSONObject result = found;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (generation != roundGeneration || current != target
                                || isFinishing() || isDestroyed()) return;
                        if (result == null) {
                            statusView.setText(R.string.guess_song_audio_failed);
                            return;
                        }
                        target.musicInfo = new LxSong(result).musicInfo;
                        resolveWithEngine(target.musicInfo);
                    }
                });
            }
        }).start();
    }

    private void playLocal(Track track) {
        MediaPlayer mp = new MediaPlayer();
        player = mp;
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            String resolved = track.resolvedUrl;
            if (resolved != null && resolved.length() > 0) {
                if (resolved.startsWith("content://") || resolved.startsWith("file://")) {
                    mp.setDataSource(this, Uri.parse(resolved));
                } else {
                    mp.setDataSource(resolved);
                }
            } else {
                mp.setDataSource(this, track.uri);
            }
            prepareAndStart(mp);
        } catch (Exception e) {
            statusView.setText(R.string.guess_song_resolve_failed);
            stopPlayback();
        }
    }

    private void playUrl(String url) {
        if (url == null || url.length() == 0) {
            statusView.setText(R.string.guess_song_resolve_failed);
            return;
        }
        MediaPlayer mp = new MediaPlayer();
        player = mp;
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            java.util.Map<String, String> headers = new java.util.HashMap<String, String>();
            headers.put("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36");
            headers.put("Referer", "https://music.163.com/");
            mp.setDataSource(this, Uri.parse(url), headers);
            prepareAndStart(mp);
        } catch (Exception e) {
            statusView.setText(R.string.guess_song_resolve_failed);
            stopPlayback();
        }
    }

    private void prepareAndStart(final MediaPlayer mp) {
        mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(MediaPlayer mediaPlayer) {
                if (mediaPlayer != player) return;
                try { mediaPlayer.start(); } catch (IllegalStateException ignored) {}
                if (simpleMode) {
                    int duration = mediaPlayer.getDuration();
                    progressBar.setMax(Math.max(1, duration));
                    progressBar.setProgress(0);
                    statusView.setText(R.string.guess_song_playing_full);
                    mainHandler.removeCallbacks(progressTask);
                    mainHandler.post(progressTask);
                } else {
                    mainHandler.removeCallbacks(stopTask);
                    mainHandler.postDelayed(stopTask, SNIPPET_MS);
                }
            }
        });
        mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(MediaPlayer mediaPlayer) {
                if (simpleMode && mediaPlayer == player) {
                    progressBar.setProgress(progressBar.getMax());
                    statusView.setText(R.string.guess_song_play_finished);
                }
            }
        });
        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer mediaPlayer, int what, int extra) {
                if (mediaPlayer == player) handleAudioError();
                return true;
            }
        });
        mp.prepareAsync();
    }

    private void prepareOptions() {
        List<String> options = new ArrayList<String>();
        if (current != null) options.add(current.title);
        List<String> pool = new ArrayList<String>(allTitles);
        Collections.shuffle(pool);
        for (String title : pool) {
            if (options.size() >= 4) break;
            boolean exists = false;
            for (String existing : options) {
                if (normalize(existing).equals(normalize(title))) {
                    exists = true;
                    break;
                }
            }
            if (!exists) options.add(title);
        }
        int filler = 1;
        while (options.size() < 4) options.add("选项" + (filler++));
        Collections.shuffle(options);
        for (int i = 0; i < optionButtons.length; i++) {
            optionButtons[i].setText(options.get(i));
            optionButtons[i].setEnabled(true);
        }
    }

    private void optionSelected(String choice) {
        if (current == null || answered) return;
        answered = true;
        stopPlayback();
        for (Button button : optionButtons) button.setEnabled(false);
        aiHintButton.setEnabled(false);
        if (normalize(choice).equals(normalize(current.title))) {
            score++;
            statusView.setText(getString(R.string.guess_song_correct, current.title));
        } else {
            statusView.setText(getString(R.string.guess_song_incorrect, current.title));
        }
        scoreView.setText("得分：" + score);
    }

    private void requestAiHint() {
        if (simpleMode || current == null || answered || hintLoading) return;
        if (hintCount >= 3) {
            hintView.setText("本题提示次数已用完");
            hintView.setVisibility(View.VISIBLE);
            aiHintButton.setEnabled(false);
            return;
        }
        if (PlayerPreferences.getAiApi(this).length() == 0
                || PlayerPreferences.getAiKey(this).length() == 0
                || PlayerPreferences.getAiModel(this).length() == 0) {
            Toast.makeText(this, R.string.ai_playlist_need_config, Toast.LENGTH_LONG).show();
            startActivity(new android.content.Intent(this, AiSettingsActivity.class));
            return;
        }
        hintLoading = true;
        hintCount++;
        hintView.setText(R.string.guess_song_ai_hint_loading);
        hintView.setVisibility(View.VISIBLE);
        aiHintButton.setEnabled(false);
        String prompt = "听歌猜曲游戏的正确答案是：歌名《"
                + current.title + "》，歌手：" + current.artist
                + (current.local == null ? "" : "，本地曲目")
                + "。请给用户第 " + hintCount + " 条提示，帮助用户猜出这首歌。"
                + "提示要有信息量但不要直接给出歌名、歌手名、专辑名；不要列出歌词原文。"
                + "只回答 20 到 50 个中文字符，不要解释。";
        AiRecommendationClient.ask(this, prompt, new AiRecommendationClient.TextCallback() {
            @Override
            public void onFinished(final String text, final String error) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        hintLoading = false;
                        if (answered) return;
                        aiHintButton.setEnabled(true);
                        if (error != null && error.length() > 0) {
                            hintView.setText(getString(R.string.guess_song_ai_hint_failed, error));
                            return;
                        }
                        String masked = maskHint(text);
                        hintView.setText(masked.length() == 0
                                ? "提示：可以从歌曲年代、情绪或编曲风格想一想。"
                                : "提示：" + masked);
                    }
                });
            }
        });
    }

    private String maskHint(String text) {
        if (text == null) return "";
        String result = text;
        if (current != null) {
            if (current.title != null && current.title.length() > 1) {
                result = result.replace(current.title, "这首歌");
            }
            if (current.artist != null && current.artist.length() > 1) {
                result = result.replace(current.artist, "这位歌手");
            }
        }
        return result.trim();
    }

    private void submitGuess() {
        if (current == null || answered) return;
        String guess = input.getText().toString().trim();
        if (guess.length() == 0) {
            Toast.makeText(this, R.string.guess_song_answer_required, Toast.LENGTH_SHORT).show();
            return;
        }
        answered = true;
        stopPlayback();
        if (normalize(guess).equals(normalize(current.title))) {
            score++;
            statusView.setText(getString(R.string.guess_song_correct, current.title));
        } else {
            statusView.setText(getString(R.string.guess_song_incorrect, current.title));
        }
        scoreView.setText("得分：" + score);
        submitButton.setEnabled(false);
        aiHintButton.setEnabled(false);
    }

    private void nextRound() {
        if (current == null) return;
        if (!answered) {
            answered = true;
            statusView.setText(getString(R.string.guess_song_incorrect, current.title));
        }
        if (engine != null) engine.cancelPendingResolve();
        resolving = false;
        roundGeneration++;
        mainHandler.removeCallbacks(resolveTimeoutTask);
        round++;
        startRound();
    }

    private void finishGame() {
        stopPlayback();
        statusView.setText(getString(R.string.guess_song_done, score, rounds.size()));
        scoreView.setText("得分：" + score + " / " + rounds.size());
        setControlsEnabled(false);
        if (progressBar != null) progressBar.setVisibility(View.GONE);
        if (findViewById(R.id.guess_options) != null) {
            findViewById(R.id.guess_options).setVisibility(View.GONE);
        }
    }

    private void setControlsEnabled(boolean enabled) {
        input.setEnabled(enabled && !simpleMode);
        submitButton.setEnabled(enabled && !simpleMode);
        replayButton.setEnabled(enabled && !simpleMode);
        nextButton.setEnabled(enabled);
        if (aiHintButton != null) aiHintButton.setEnabled(enabled && !simpleMode);
        if (optionButtons != null) {
            for (Button button : optionButtons) button.setEnabled(enabled);
        }
    }

    private void stopPlayback() {
        mainHandler.removeCallbacks(stopTask);
        mainHandler.removeCallbacks(progressTask);
        MediaPlayer mp = player;
        player = null;
        if (mp != null) {
            try { mp.stop(); } catch (Exception ignored) {}
            try { mp.release(); } catch (Exception ignored) {}
        }
    }

    @Override
    public void onEngineReady(boolean success, String message) {
        engineReady = success;
        if (!success) {
            statusView.setText(message);
            return;
        }
        if (current != null && !resolving && player == null) {
            playCurrent();
        }
    }

    @Override
    public void onResolveResult(String url, String error) {
        mainHandler.removeCallbacks(resolveTimeoutTask);
        if (!resolving) return;
        resolving = false;
        if (error != null && error.length() > 0 || url == null || url.length() == 0) {
            statusView.setText(R.string.guess_song_resolve_failed);
            return;
        }
        playUrl(url);
    }

    @Override
    public void onSearchResult(String json) {
    }

    @Override
    public void onPicResult(String url, String error) {
    }

    @Override
    public void onLyricResult(String text, String error) {
    }

    private static String normalize(String text) {
        if (text == null) return "";
        return text.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{Punct}，。！？、：；“”‘’（）《》【】…—]+", "");
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopPlayback();
        resolving = false;
        mainHandler.removeCallbacks(resolveTimeoutTask);
        if (engine != null) engine.cancelPendingResolve();
    }

    @Override
    protected void onDestroy() {
        stopPlayback();
        mainHandler.removeCallbacksAndMessages(null);
        if (engine != null) {
            engine.release();
            engine = null;
        }
        super.onDestroy();
    }
}
