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
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 在线双人猜曲：双方通过中继服务器同步题目、答案和分数。 */
public class OnlineGuessActivity extends ThemedActivity
        implements View.OnClickListener, LxEngine.Listener {

    private static final int ROUNDS = 10;
    private static final long SYNC_MS = 700L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Round> hostRounds = new ArrayList<Round>();
    private final List<Round> rounds = new ArrayList<Round>();
    private final Button[] optionButtons = new Button[4];
    private EditText idServerInput, relayServerInput, apiServerInput, keyInput;
    private EditText roomInput, playerInput, peerInput, artistInput;
    private TextView statusView, scoreView;
    private Button startButton;

    private String relay, room, player, peer;
    private boolean host;
    private boolean paired;
    private boolean syncing;
    private boolean preparing;
    private boolean started;
    private boolean answered;
    private boolean scored;
    private int current = -1;
    private MediaPlayer audio;
    private LxEngine engine;
    private boolean engineReady;
    private int prepIndex;
    private JSONObject state = new JSONObject();
    private final Runnable stopAudioTask = new Runnable() {
        @Override
        public void run() {
            stopAudio();
        }
    };
    private final Runnable syncTask = new Runnable() {
        @Override
        public void run() {
            sync();
        }
    };

    private static final class Round {
        String title = "";
        String artist = "";
        String url = "";
        final List<String> options = new ArrayList<String>();
        JSONObject info;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_online_guess);
        idServerInput = findViewById(R.id.online_guess_id_server);
        relayServerInput = findViewById(R.id.online_guess_relay_server);
        apiServerInput = findViewById(R.id.online_guess_api_server);
        keyInput = findViewById(R.id.online_guess_key);
        roomInput = findViewById(R.id.online_guess_room);
        playerInput = findViewById(R.id.online_guess_player);
        peerInput = findViewById(R.id.online_guess_peer);
        artistInput = findViewById(R.id.online_guess_artist);
        statusView = findViewById(R.id.online_guess_status);
        scoreView = findViewById(R.id.online_guess_score);
        startButton = findViewById(R.id.btn_online_guess_start);
        optionButtons[0] = findViewById(R.id.online_guess_option1);
        optionButtons[1] = findViewById(R.id.online_guess_option2);
        optionButtons[2] = findViewById(R.id.online_guess_option3);
        optionButtons[3] = findViewById(R.id.online_guess_option4);
        startButton.setOnClickListener(this);
        findViewById(R.id.btn_online_guess_replay).setOnClickListener(this);
        findViewById(R.id.btn_online_guess_close).setOnClickListener(this);
        for (Button button : optionButtons) button.setOnClickListener(this);
        idServerInput.setText(PlayerPreferences.getOnlineGuessIdServer(this));
        relayServerInput.setText(PlayerPreferences.getOnlineGuessRelayServer(this));
        apiServerInput.setText(PlayerPreferences.getOnlineGuessApiServer(this));
        keyInput.setText(PlayerPreferences.getOnlineGuessKey(this));
        roomInput.setText(PlayerPreferences.getOnlineGuessRoom(this));
        String savedPlayer = PlayerPreferences.getOnlineGuessPlayer(this);
        if (savedPlayer.length() == 0) {
            savedPlayer = String.valueOf(100000 + (int) (Math.random() * 900000));
            PlayerPreferences.setOnlineGuessPlayer(this, savedPlayer);
        }
        playerInput.setText(savedPlayer);
        setOptionsVisible(false);
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_online_guess_start) {
            startMatch();
        } else if (id == R.id.btn_online_guess_replay) {
            playCurrent();
        } else if (id == R.id.btn_online_guess_close) {
            finish();
        } else {
            for (Button button : optionButtons) {
                if (button == view) {
                    submitAnswer(button.getText().toString());
                    return;
                }
            }
        }
    }

    private void startMatch() {
        relay = GuessRelayClient.fromApiServer(
                apiServerInput.getText().toString().trim());
        room = roomInput.getText().toString().trim();
        player = playerInput.getText().toString().trim();
        peer = peerInput.getText().toString().trim();
        if (relay.length() == 0 || room.length() == 0 || player.length() == 0) {
            Toast.makeText(this, R.string.online_guess_need_fields, Toast.LENGTH_SHORT).show();
            return;
        }
        PlayerPreferences.setOnlineGuessServers(this,
                idServerInput.getText().toString(),
                relayServerInput.getText().toString(),
                apiServerInput.getText().toString(),
                keyInput.getText().toString());
        GuessRelayClient.key = keyInput.getText().toString().trim();
        PlayerPreferences.setOnlineGuessRoom(this, room);
        PlayerPreferences.setOnlineGuessPlayer(this, player);
        startButton.setEnabled(false);
        statusView.setText(R.string.online_guess_waiting);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    GuessRelayClient.join(relay, room, player, peer);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            mainHandler.postDelayed(syncTask, 200L);
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            startButton.setEnabled(true);
                            statusView.setText(getString(R.string.online_guess_failed,
                                    e.getMessage() == null ? "未知错误" : e.getMessage()));
                        }
                    });
                }
            }
        }).start();
    }

    private void sync() {
        if (syncing || isFinishing() || isDestroyed()) return;
        syncing = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final JSONObject result = GuessRelayClient.sync(relay, room, player);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            syncing = false;
                            applyState(result);
                            mainHandler.postDelayed(syncTask, SYNC_MS);
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            syncing = false;
                            statusView.setText(getString(R.string.online_guess_failed,
                                    e.getMessage() == null ? "中继连接失败" : e.getMessage()));
                            mainHandler.postDelayed(syncTask, 1500L);
                        }
                    });
                }
            }
        }).start();
    }

    private void applyState(JSONObject result) {
        state = result;
        if (!paired) {
            paired = result.optBoolean("paired", false);
            host = result.optBoolean("is_host", false);
            if (paired) {
                statusView.setText(host ? R.string.online_guess_preparing
                        : R.string.online_guess_ready);
                if (host) prepareHostRounds();
            }
        }
        JSONArray array = result.optJSONArray("rounds");
        if (array == null) array = new JSONArray();
        if (rounds.isEmpty() && array.length() > 0) {
            rounds.clear();
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                Round round = new Round();
                round.title = item.optString("title", "");
                round.artist = item.optString("artist", "");
                round.url = item.optString("url", "");
                JSONArray options = item.optJSONArray("options");
                if (options != null) {
                    for (int j = 0; j < options.length(); j++) {
                        round.options.add(options.optString(j, ""));
                    }
                }
                rounds.add(round);
            }
        }
        if (!rounds.isEmpty()) {
            int index = Math.max(0, result.optInt("current", 0));
            if (index != current) {
                current = index;
                answered = false;
                scored = false;
                if (current >= rounds.size()) {
                    finishGame();
                } else {
                    startRound();
                }
            }
            scoreView.setText(getString(R.string.online_guess_score,
                    scoreOf(player), scoreOf(peer)));
            if (host && !scored && current >= 0 && current < rounds.size()) {
                scoreRoundIfReady();
            }
        }
    }

    private void prepareHostRounds() {
        if (preparing) return;
        preparing = true;
        final String artist = artistInput.getText().toString().trim();
        if (artist.length() == 0) {
            statusView.setText(R.string.online_guess_artist_hint);
            preparing = false;
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<LxSong> songs = NeteaseCatalog.artistSongs(artist);
                final List<Round> found = new ArrayList<Round>();
                Set<String> keys = new HashSet<String>();
                List<String> allTitles = new ArrayList<String>();
                for (int i = 0; i < songs.size() && found.size() < ROUNDS; i++) {
                    LxSong song = songs.get(i);
                    if (song.title.length() == 0) continue;
                    String key = normalize(song.title) + "|" + normalize(song.artist);
                    if (!keys.add(key)) continue;
                    Round round = new Round();
                    round.title = song.title;
                    round.artist = song.artist;
                    round.info = song.musicInfo;
                    found.add(round);
                }
                for (Round round : found) allTitles.add(round.title);
                for (Round round : found) {
                    List<String> options = new ArrayList<String>();
                    options.add(round.title);
                    List<String> pool = new ArrayList<String>(allTitles);
                    Collections.shuffle(pool);
                    for (String title : pool) {
                        if (options.size() >= 4) break;
                        if (!options.contains(title)) options.add(title);
                    }
                    while (options.size() < 4) options.add("选项" + options.size());
                    Collections.shuffle(options);
                    round.options.addAll(options);
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (found.size() < 2) {
                            preparing = false;
                            statusView.setText(R.string.guess_song_no_songs);
                            return;
                        }
                        hostRounds.clear();
                        hostRounds.addAll(found);
                        startHostEngine();
                    }
                });
            }
        }).start();
    }

    private void startHostEngine() {
        if (!LxSource.hasSource(this)) {
            preparing = false;
            statusView.setText(R.string.lx_source_required);
            return;
        }
        engine = new LxEngine(this, this);
        View view = engine.createView();
        FrameLayout holder = findViewById(R.id.online_guess_web);
        if (view != null) {
            holder.removeAllViews();
            holder.addView(view, new FrameLayout.LayoutParams(1, 1));
        }
        engine.start();
    }

    private void resolveNext() {
        if (prepIndex >= hostRounds.size()) {
            publishRounds();
            return;
        }
        Round round = hostRounds.get(prepIndex);
        if (round.info == null) {
            prepIndex++;
            resolveNext();
            return;
        }
        statusView.setText(getString(R.string.online_guess_preparing) + " "
                + (prepIndex + 1) + "/" + hostRounds.size());
        engine.resolve(round.info, PlayerPreferences.getLxQuality(this));
    }

    private void publishRounds() {
        preparing = false;
        JSONArray array = new JSONArray();
        for (Round round : hostRounds) {
            if (round.url == null || round.url.length() == 0) continue;
            try {
                JSONObject item = new JSONObject();
                item.put("title", round.title);
                item.put("artist", round.artist);
                item.put("url", round.url);
                item.put("options", new JSONArray(round.options));
                array.put(item);
            } catch (Exception ignored) {
            }
        }
        if (array.length() == 0) {
            statusView.setText(R.string.guess_song_audio_failed);
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    GuessRelayClient.publish(relay, room, player, array.toString());
                } catch (Exception ignored) {
                }
            }
        }).start();
    }

    private void startRound() {
        if (current < 0 || current >= rounds.size()) return;
        answered = false;
        Round round = rounds.get(current);
        statusView.setText(getString(R.string.online_guess_playing,
                current + 1, rounds.size()));
        for (int i = 0; i < optionButtons.length; i++) {
            optionButtons[i].setText(i < round.options.size()
                    ? round.options.get(i) : "");
            optionButtons[i].setEnabled(true);
            optionButtons[i].setVisibility(i < round.options.size()
                    ? View.VISIBLE : View.GONE);
        }
        playCurrent();
    }

    private void playCurrent() {
        if (current < 0 || current >= rounds.size()) return;
        stopAudio();
        String url = rounds.get(current).url;
        if (url == null || url.length() == 0) return;
        try {
            MediaPlayer mp = new MediaPlayer();
            audio = mp;
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            java.util.Map<String, String> headers = new java.util.HashMap<String, String>();
            headers.put("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36");
            headers.put("Referer", "https://music.163.com/");
            mp.setDataSource(this, Uri.parse(url), headers);
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mp) {
                    mp.start();
                    mainHandler.removeCallbacks(stopAudioTask);
                    mainHandler.postDelayed(stopAudioTask, 15000L);
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mp) {
                    stopAudio();
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    stopAudio();
                    return true;
                }
            });
            mp.prepareAsync();
        } catch (Exception e) {
            stopAudio();
        }
    }

    private void submitAnswer(String choice) {
        if (answered || current < 0 || current >= rounds.size()) return;
        answered = true;
        for (Button button : optionButtons) button.setEnabled(false);
        final int round = current;
        final String selected = choice;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    GuessRelayClient.answer(relay, room, player, round, selected);
                } catch (Exception ignored) {
                }
            }
        }).start();
        boolean correct = normalize(choice).equals(normalize(rounds.get(current).title));
        statusView.setText(correct ? R.string.online_guess_correct
                : R.string.online_guess_wrong);
    }

    private void scoreRoundIfReady() {
        JSONObject answers = state.optJSONObject("answers");
        JSONObject roundAnswers = answers == null ? null
                : answers.optJSONObject(String.valueOf(current));
        if (roundAnswers == null) return;
        JSONObject mine = roundAnswers.optJSONObject(player);
        JSONObject other = roundAnswers.optJSONObject(peer);
        if (mine == null || other == null) return;
        scored = true;
        Round round = rounds.get(current);
        boolean mineCorrect = normalize(mine.optString("choice", ""))
                .equals(normalize(round.title));
        boolean otherCorrect = normalize(other.optString("choice", ""))
                .equals(normalize(round.title));
        JSONObject scores = state.optJSONObject("scores");
        if (scores == null) scores = new JSONObject();
        try {
            if (mineCorrect && otherCorrect) {
                double mineAt = mine.optDouble("at", 0);
                double otherAt = other.optDouble("at", 0);
                String winner = mineAt <= otherAt ? player : peer;
                scores.put(winner, scores.optInt(winner, 0) + 1);
            } else if (mineCorrect) {
                scores.put(player, scores.optInt(player, 0) + 1);
            } else if (otherCorrect) {
                scores.put(peer, scores.optInt(peer, 0) + 1);
            }
        } catch (Exception ignored) {
        }
        final String scoreJson = scores.toString();
        final int next = current + 1;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    GuessRelayClient.score(relay, room, player, scoreJson);
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            new Thread(new Runnable() {
                                @Override
                                public void run() {
                                    try {
                                        GuessRelayClient.advance(relay, room, player, current);
                                    } catch (Exception ignored) {
                                    }
                                }
                            }).start();
                        }
                    }, 1200L);
                } catch (Exception ignored) {
                }
            }
        }).start();
    }

    private int scoreOf(String name) {
        JSONObject scores = state.optJSONObject("scores");
        return scores == null ? 0 : scores.optInt(name, 0);
    }

    private void finishGame() {
        if (started) return;
        started = true;
        int mine = scoreOf(player);
        int theirs = scoreOf(peer);
        String result = mine > theirs ? getString(R.string.online_guess_win)
                : mine < theirs ? getString(R.string.online_guess_lose)
                        : getString(R.string.online_guess_draw);
        statusView.setText(getString(R.string.online_guess_finished, result));
        scoreView.setText(getString(R.string.online_guess_score, mine, theirs));
        setOptionsVisible(false);
    }

    private void setOptionsVisible(boolean visible) {
        for (Button button : optionButtons) {
            button.setVisibility(visible ? View.VISIBLE : View.GONE);
            button.setEnabled(visible);
        }
    }

    private void stopAudio() {
        mainHandler.removeCallbacks(stopAudioTask);
        MediaPlayer mp = audio;
        audio = null;
        if (mp != null) {
            try { mp.stop(); } catch (Exception ignored) {}
            try { mp.release(); } catch (Exception ignored) {}
        }
    }

    private static String normalize(String text) {
        if (text == null) return "";
        return text.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Punct}，。！？、：；“”‘’（）《》【】…—]+", "");
    }

    @Override
    public void onEngineReady(boolean success, String message) {
        engineReady = success;
        if (!success) {
            preparing = false;
            statusView.setText(message);
            return;
        }
        if (host && preparing) resolveNext();
    }

    @Override
    public void onResolveResult(String url, String error) {
        if (!preparing || prepIndex >= hostRounds.size()) return;
        if (url != null && url.length() > 0) hostRounds.get(prepIndex).url = url;
        prepIndex++;
        resolveNext();
    }

    @Override public void onSearchResult(String json) {}
    @Override public void onPicResult(String url, String error) {}
    @Override public void onLyricResult(String text, String error) {}

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        stopAudio();
        if (engine != null) {
            engine.release();
            engine = null;
        }
        super.onDestroy();
    }
}
