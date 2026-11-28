package wza.Cover.flow;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 专辑对战：两张专辑各属一方，逐局选择歌曲并由 AI 或用户判定胜者。 */
public class AlbumBattleActivity extends ThemedActivity implements View.OnClickListener {

    private static final int ROUNDS = 10;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Song> userSongs = new ArrayList<Song>();
    private final List<Song> botSongs = new ArrayList<Song>();
    private final java.util.Set<String> usedUser = new java.util.HashSet<String>();
    private final java.util.Set<String> usedBot = new java.util.HashSet<String>();

    private EditText userAlbumInput;
    private EditText botAlbumInput;
    private RadioButton randomMode;
    private RadioButton aiMode;
    private LinearLayout setupPanel;
    private LinearLayout gamePanel;
    private TextView setupStatus;
    private TextView roundView;
    private TextView scoreView;
    private TextView statusView;
    private TextView songsView;
    private Button chooseButton;
    private Button nextButton;

    private String userAlbum;
    private String botAlbum;
    private boolean aiSelectMode;
    private boolean loading;
    private int round;
    private int userScore;
    private int botScore;
    private boolean userFirst;
    private boolean resolved;
    private Song userSong;
    private Song botSong;

    private static final class Song {
        final String title;
        final String artist;

        Song(String title, String artist) {
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
        }

        String label() {
            return artist.length() == 0 ? title : title + " · " + artist;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_album_battle);
        userAlbumInput = (EditText) findViewById(R.id.et_battle_album_user);
        botAlbumInput = (EditText) findViewById(R.id.et_battle_album_bot);
        randomMode = (RadioButton) findViewById(R.id.rb_battle_random);
        aiMode = (RadioButton) findViewById(R.id.rb_battle_ai);
        setupPanel = (LinearLayout) findViewById(R.id.album_battle_setup);
        gamePanel = (LinearLayout) findViewById(R.id.album_battle_game);
        setupStatus = (TextView) findViewById(R.id.tv_battle_setup_status);
        roundView = (TextView) findViewById(R.id.tv_battle_round);
        scoreView = (TextView) findViewById(R.id.tv_battle_score);
        statusView = (TextView) findViewById(R.id.tv_battle_status);
        songsView = (TextView) findViewById(R.id.tv_battle_songs);
        chooseButton = (Button) findViewById(R.id.btn_battle_choose);
        nextButton = (Button) findViewById(R.id.btn_battle_next);
        findViewById(R.id.btn_battle_start).setOnClickListener(this);
        chooseButton.setOnClickListener(this);
        nextButton.setOnClickListener(this);
        findViewById(R.id.btn_battle_close).setOnClickListener(this);
        chooseButton.setEnabled(false);
        nextButton.setEnabled(false);
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_battle_start) {
            startBattle();
        } else if (id == R.id.btn_battle_choose) {
            chooseUserSong();
        } else if (id == R.id.btn_battle_next) {
            nextRound();
        } else if (id == R.id.btn_battle_close) {
            finish();
        }
    }

    private void startBattle() {
        if (loading) return;
        final String user = userAlbumInput.getText().toString().trim();
        final String bot = botAlbumInput.getText().toString().trim();
        if (user.length() == 0 || bot.length() == 0) {
            Toast.makeText(this, R.string.album_battle_setup_hint, Toast.LENGTH_SHORT).show();
            return;
        }
        loading = true;
        aiSelectMode = aiMode.isChecked();
        setupStatus.setText(R.string.album_battle_loading);
        findViewById(R.id.btn_battle_start).setEnabled(false);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Song> loadedUser = loadAlbum(user);
                final List<Song> loadedBot = loadAlbum(bot);
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        loading = false;
                        findViewById(R.id.btn_battle_start).setEnabled(true);
                        if (loadedUser.isEmpty() || loadedBot.isEmpty()) {
                            setupStatus.setText(getString(R.string.album_battle_album_empty,
                                    loadedUser.isEmpty() ? user : bot));
                            return;
                        }
                        userAlbum = user;
                        botAlbum = bot;
                        userSongs.clear();
                        userSongs.addAll(loadedUser);
                        botSongs.clear();
                        botSongs.addAll(loadedBot);
                        usedUser.clear();
                        usedBot.clear();
                        setupPanel.setVisibility(View.GONE);
                        gamePanel.setVisibility(View.VISIBLE);
                        round = 0;
                        userScore = 0;
                        botScore = 0;
                        startRound();
                    }
                });
            }
        }, "album-battle-load").start();
    }

    private List<Song> loadAlbum(String album) {
        List<Song> result = new ArrayList<Song>();
        String artist = album.contains("周杰伦") || album.contains("周杰倫")
                ? "周杰伦" : "";
        List<LxSong> online = AlbumCatalogResolver.loadCandidates(this, album, artist);
        online = AlbumCatalogResolver.calibrateBlocking(this, album, artist, online);
        for (LxSong song : online) {
            if (song.title.length() > 0) result.add(new Song(song.title, song.artist));
        }
        if (result.isEmpty()) {
            for (Track track : MusicLibrary.coverFlowTracks(this)) {
                if (track.album != null && track.album.equalsIgnoreCase(album)) {
                    result.add(new Song(track.title, track.artist));
                }
            }
        }
        return result;
    }

    private void startRound() {
        if (round >= ROUNDS) {
            finishBattle();
            return;
        }
        resolved = false;
        userSong = null;
        botSong = null;
        userFirst = Math.random() < 0.5d;
        roundView.setText(getString(R.string.album_battle_round, round + 1));
        scoreView.setText(getString(R.string.album_battle_score, userScore, botScore));
        songsView.setText("");
        nextButton.setEnabled(false);
        chooseButton.setEnabled(false);
        if (userFirst) {
            statusView.setText(R.string.album_battle_first_user);
            chooseButton.setEnabled(true);
        } else {
            statusView.setText(R.string.album_battle_first_bot);
            pickBotSong(null);
        }
    }

    private void chooseUserSong() {
        if (resolved || loading) return;
        chooseButton.setEnabled(false);
        List<Song> available = available(userSongs, usedUser);
        if (available.isEmpty()) {
            finishBattle();
            return;
        }
        showSongChooser(available, getString(R.string.album_battle_choose_song),
                new SongCallback() {
                    @Override
                    public void onPicked(Song song) {
                        userSong = song;
                        usedUser.add(songKey(song));
                        updateSongs();
                        if (userFirst) {
                            pickBotSong(userSong);
                        } else {
                            judgeRound();
                        }
                    }
                });
    }

    private void pickBotSong(final Song opponent) {
        statusView.setText(R.string.album_battle_bot_thinking);
        chooseButton.setEnabled(false);
        final List<Song> available = available(botSongs, usedBot);
        if (available.isEmpty()) {
            finishBattle();
            return;
        }
        if (!aiSelectMode) {
            pickRandomBotSong(available);
            return;
        }
        if (!aiConfigured()) {
            statusView.setText(R.string.album_battle_no_ai_choose);
            showSongChooser(available, getString(R.string.album_battle_no_ai_choose),
                    new SongCallback() {
                        @Override
                        public void onPicked(Song song) {
                            botSong = song;
                            usedBot.add(songKey(song));
                            updateSongs();
                            afterBotPicked();
                        }
                    });
            return;
        }
        final StringBuilder prompt = new StringBuilder();
        prompt.append("你在进行专辑对战。你的专辑是《").append(botAlbum)
                .append("》。候选歌曲：");
        for (int i = 0; i < available.size(); i++) {
            prompt.append("\n").append(i + 1).append(". ").append(available.get(i).label());
        }
        if (opponent != null) {
            prompt.append("\n对手已经选择《").append(opponent.label())
                    .append("》。请从候选歌曲中选择一首更能赢过对手的歌曲。");
        } else {
            prompt.append("\n你是先手，请选择一首代表作出战。");
        }
        prompt.append("\n只回答一个数字编号，不要解释。");
        AiRecommendationClient.ask(this, prompt.toString(),
                new AiRecommendationClient.TextCallback() {
                    @Override
                    public void onFinished(String text, String error) {
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                int picked = parseChoice(text, available.size());
                                if (error != null && error.length() > 0 || picked < 0) {
                                    statusView.setText(R.string.album_battle_no_ai_choose);
                                    showSongChooser(available,
                                            getString(R.string.album_battle_no_ai_choose),
                                            new SongCallback() {
                                                @Override
                                                public void onPicked(Song song) {
                                                    botSong = song;
                                                    usedBot.add(songKey(song));
                                                    updateSongs();
                                                    afterBotPicked();
                                                }
                                            });
                                    return;
                                }
                                botSong = available.get(picked);
                                usedBot.add(songKey(botSong));
                                updateSongs();
                                afterBotPicked();
                            }
                        });
                    }
                });
    }

    private void pickRandomBotSong(List<Song> available) {
        if (available.isEmpty()) return;
        botSong = available.get((int) (Math.random() * available.size()));
        usedBot.add(songKey(botSong));
        updateSongs();
        afterBotPicked();
    }

    private static List<Song> available(List<Song> songs, java.util.Set<String> used) {
        List<Song> result = new ArrayList<Song>();
        for (Song song : songs) {
            if (!used.contains(songKey(song))) result.add(song);
        }
        return result;
    }

    private static String songKey(Song song) {
        return AlbumCatalogResolver.normalize(song.title) + "|"
                + AlbumCatalogResolver.normalize(song.artist);
    }

    private void afterBotPicked() {
        if (userFirst) {
            judgeRound();
        } else {
            statusView.setText(getString(R.string.album_battle_user_second, botSong.label()));
            chooseButton.setEnabled(true);
        }
    }

    private void judgeRound() {
        if (userSong == null || botSong == null) return;
        chooseButton.setEnabled(false);
        updateSongs();
        if (!aiConfigured()) {
            showJudgeDialog();
            return;
        }
        statusView.setText(R.string.album_battle_ai_thinking);
        String prompt = "专辑对战评审。你的专辑是《" + userAlbum + "》，歌曲 A："
                + userSong.label() + "。对手专辑是《" + botAlbum + "》，歌曲 B："
                + botSong.label() + "。哪首歌更好？只回答 A 或 B，不要解释。";
        AiRecommendationClient.ask(this, prompt, new AiRecommendationClient.TextCallback() {
            @Override
            public void onFinished(final String text, final String error) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        String value = text == null ? "" : text.trim().toUpperCase(Locale.ROOT);
                        if (error != null && error.length() > 0
                                || !(value.contains("A") || value.contains("B"))) {
                            showJudgeDialog();
                            return;
                        }
                        settleRound(value.contains("A") ? true : false);
                    }
                });
            }
        });
    }

    private void showJudgeDialog() {
        final String[] labels = {
                "你：" + userSong.label(),
                "机器人：" + botSong.label()
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.album_battle_judge_title)
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        settleRound(which == 0);
                    }
                })
                .setCancelable(false)
                .show();
    }

    private void settleRound(boolean userWins) {
        if (resolved) return;
        resolved = true;
        if (userWins) {
            userScore++;
            statusView.setText(R.string.album_battle_user_win);
        } else {
            botScore++;
            statusView.setText(R.string.album_battle_bot_win);
        }
        scoreView.setText(getString(R.string.album_battle_score, userScore, botScore));
        nextButton.setEnabled(true);
        chooseButton.setEnabled(false);
    }

    private void nextRound() {
        if (!resolved) return;
        round++;
        startRound();
    }

    private void finishBattle() {
        statusView.setText(getString(R.string.album_battle_done, userScore, botScore));
        songsView.setText("");
        chooseButton.setEnabled(false);
        nextButton.setEnabled(false);
        resolved = true;
    }

    private void updateSongs() {
        songsView.setText(getString(R.string.album_battle_songs,
                userSong == null ? "—" : userSong.label(),
                botSong == null ? "—" : botSong.label()));
    }

    private void showSongChooser(List<Song> songs, String title, final SongCallback callback) {
        if (songs.isEmpty()) return;
        String[] labels = new String[songs.size()];
        for (int i = 0; i < songs.size(); i++) labels[i] = songs.get(i).label();
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(labels, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        callback.onPicked(songs.get(which));
                    }
                })
                .setCancelable(false)
                .show();
    }

    private interface SongCallback {
        void onPicked(Song song);
    }

    private boolean aiConfigured() {
        return PlayerPreferences.getAiApi(this).length() > 0
                && PlayerPreferences.getAiKey(this).length() > 0
                && PlayerPreferences.getAiModel(this).length() > 0;
    }

    private static int parseChoice(String text, int size) {
        if (text == null || size <= 0) return -1;
        String digits = text.replaceAll("[^0-9]+", " ").trim();
        if (digits.length() == 0) return -1;
        try {
            int value = Integer.parseInt(digits.split("\\s+")[0]);
            return value >= 1 && value <= size ? value - 1 : -1;
        } catch (Exception ignored) {
            return -1;
        }
    }
}
