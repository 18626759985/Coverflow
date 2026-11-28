package wza.Cover.flow;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 歌词接龙：给出一句非末句歌词，玩家输入下一句，共 10 题。 */
public class LyricsChainActivity extends ThemedActivity implements View.OnClickListener {

    private static final int QUESTION_COUNT = 10;
    private static final int MAX_SONG_ATTEMPTS = 20;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Question> questions = new ArrayList<Question>();

    private EditText artistInput;
    private TextView statusView;
    private TextView questionView;
    private EditText answerInput;
    private TextView scoreView;
    private Button submitButton;
    private Button nextButton;
    private Button libraryButton;
    private Button artistButton;

    private int index;
    private int score;
    private boolean answered;
    private boolean loading;

    private static final class Question {
        final String prompt;
        final String answer;
        final String song;

        Question(String prompt, String answer, String song) {
            this.prompt = prompt;
            this.answer = answer;
            this.song = song;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_lyrics_chain);
        artistInput = (EditText) findViewById(R.id.et_chain_artist);
        statusView = (TextView) findViewById(R.id.tv_chain_status);
        questionView = (TextView) findViewById(R.id.tv_chain_question);
        answerInput = (EditText) findViewById(R.id.et_chain_answer);
        scoreView = (TextView) findViewById(R.id.tv_chain_score);
        submitButton = (Button) findViewById(R.id.btn_chain_submit);
        nextButton = (Button) findViewById(R.id.btn_chain_next);
        libraryButton = (Button) findViewById(R.id.btn_chain_library);
        artistButton = (Button) findViewById(R.id.btn_chain_artist);
        findViewById(R.id.btn_chain_library).setOnClickListener(this);
        findViewById(R.id.btn_chain_artist).setOnClickListener(this);
        findViewById(R.id.btn_chain_submit).setOnClickListener(this);
        findViewById(R.id.btn_chain_next).setOnClickListener(this);
        findViewById(R.id.btn_chain_close).setOnClickListener(this);
        setPlayingState(false);
        statusView.setText(R.string.lyrics_chain_hint);
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_chain_library) {
            loadFromLibrary();
        } else if (id == R.id.btn_chain_artist) {
            loadFromArtist();
        } else if (id == R.id.btn_chain_submit) {
            submitAnswer();
        } else if (id == R.id.btn_chain_next) {
            nextQuestion();
        } else if (id == R.id.btn_chain_close) {
            finish();
        }
    }

    private void loadFromLibrary() {
        if (loading) return;
        loading = true;
        setLoadingState(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Question> found = new ArrayList<Question>();
                List<Track> tracks = MusicLibrary.coverFlowTracks(LyricsChainActivity.this);
                Collections.shuffle(tracks);
                Set<String> prompts = new HashSet<String>();
                int attempts = 0;
                for (Track track : tracks) {
                    if (found.size() >= QUESTION_COUNT || attempts >= MAX_SONG_ATTEMPTS) break;
                    attempts++;
                    Lyrics lyrics = LyricsReader.read(LyricsChainActivity.this, track);
                    Question question = pickQuestion(lyrics, track.title, prompts);
                    if (question != null) found.add(question);
                }
                postQuestions(found);
            }
        }, "lyrics-chain-library").start();
    }

    private void loadFromArtist() {
        if (loading) return;
        final String artist = artistInput.getText().toString().trim();
        if (artist.length() == 0) {
            Toast.makeText(this, R.string.lyrics_chain_artist_hint, Toast.LENGTH_SHORT).show();
            return;
        }
        loading = true;
        setLoadingState(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Question> found = new ArrayList<Question>();
                List<LxSong> songs = NeteaseCatalog.artistSongs(artist);
                Collections.shuffle(songs);
                Set<String> prompts = new HashSet<String>();
                int attempts = 0;
                for (LxSong song : songs) {
                    if (found.size() >= QUESTION_COUNT || attempts >= MAX_SONG_ATTEMPTS) break;
                    attempts++;
                    String raw = fetchNeteaseLyric(song.songId);
                    Lyrics lyrics = Lyrics.parse(raw, Lyrics.scriptOf(song.title));
                    Question question = pickQuestion(lyrics, song.title, prompts);
                    if (question != null) found.add(question);
                }
                postQuestions(found);
            }
        }, "lyrics-chain-artist").start();
    }

    private void postQuestions(final List<Question> found) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) return;
                loading = false;
                questions.clear();
                questions.addAll(found);
                if (questions.isEmpty()) {
                    setLoadingState(false);
                    statusView.setText(R.string.lyrics_chain_no_questions);
                    return;
                }
                index = 0;
                score = 0;
                showQuestion();
                setLoadingState(false);
            }
        });
    }

    private static Question pickQuestion(Lyrics lyrics, String song, Set<String> prompts) {
        if (lyrics == null || lyrics.size() < 2) return null;
        List<Integer> candidates = new ArrayList<Integer>();
        for (int i = 0; i < lyrics.size() - 1; i++) {
            String current = lyrics.line(i).trim();
            String next = lyrics.line(i + 1).trim();
            if (current.length() > 0 && next.length() > 0
                    && !prompts.contains(current)) {
                candidates.add(Integer.valueOf(i));
            }
        }
        if (candidates.isEmpty()) return null;
        int line = candidates.get((int) (Math.random() * candidates.size())).intValue();
        String prompt = lyrics.line(line).trim();
        String answer = lyrics.line(line + 1).trim();
        if (prompt.length() == 0 || answer.length() == 0) return null;
        prompts.add(prompt);
        return new Question(prompt, answer, song);
    }

    private static String fetchNeteaseLyric(String id) {
        if (id == null || id.length() == 0) return null;
        HttpURLConnection connection = null;
        InputStream input = null;
        try {
            String url = "https://music.163.com/api/song/lyric?id="
                    + URLEncoder.encode(id, "UTF-8") + "&lv=1&kv=1&tv=-1";
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(10000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13)");
            connection.setRequestProperty("Referer", "https://music.163.com/");
            if (connection.getResponseCode() < 200 || connection.getResponseCode() >= 300) {
                return null;
            }
            input = connection.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) > 0) buffer.write(chunk, 0, read);
            JSONObject root = new JSONObject(new String(buffer.toByteArray(), "UTF-8"));
            JSONObject lrc = root.optJSONObject("lrc");
            return lrc == null ? null : lrc.optString("lyric", "");
        } catch (Exception ignored) {
            return null;
        } finally {
            if (input != null) try { input.close(); } catch (Exception ignored) {}
            if (connection != null) connection.disconnect();
        }
    }

    private void showQuestion() {
        if (index >= questions.size()) {
            finishGame();
            return;
        }
        Question question = questions.get(index);
        answered = false;
        answerInput.setText("");
        answerInput.setEnabled(true);
        submitButton.setEnabled(true);
        nextButton.setEnabled(true);
        questionView.setText(getString(R.string.lyrics_chain_question, question.prompt));
        statusView.setText(getString(R.string.lyrics_chain_progress,
                index + 1, questions.size()));
        scoreView.setText("得分：" + score);
    }

    private void submitAnswer() {
        if (index >= questions.size() || answered) return;
        String guess = answerInput.getText().toString().trim();
        if (guess.length() == 0) {
            Toast.makeText(this, R.string.lyrics_chain_answer_required,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        answered = true;
        Question question = questions.get(index);
        if (normalize(guess).equals(normalize(question.answer))) {
            score++;
            statusView.setText(R.string.lyrics_chain_correct);
        } else {
            statusView.setText(getString(R.string.lyrics_chain_incorrect, question.answer));
        }
        scoreView.setText("得分：" + score);
        submitButton.setEnabled(false);
        answerInput.setEnabled(false);
    }

    private void nextQuestion() {
        if (index >= questions.size()) return;
        if (!answered) {
            answered = true;
            statusView.setText(getString(R.string.lyrics_chain_incorrect,
                    questions.get(index).answer));
        }
        index++;
        showQuestion();
    }

    private void finishGame() {
        answered = true;
        answerInput.setEnabled(false);
        submitButton.setEnabled(false);
        nextButton.setEnabled(false);
        statusView.setText(getString(R.string.lyrics_chain_done, score, questions.size()));
        scoreView.setText("得分：" + score + " / " + questions.size());
    }

    private void setLoadingState(boolean value) {
        libraryButton.setEnabled(!value);
        artistButton.setEnabled(!value);
        if (value) {
            statusView.setText(R.string.lyrics_chain_loading);
            questionView.setText("");
            answerInput.setEnabled(false);
            submitButton.setEnabled(false);
            nextButton.setEnabled(false);
        }
    }

    private void setPlayingState(boolean enabled) {
        answerInput.setEnabled(enabled);
        submitButton.setEnabled(enabled);
        nextButton.setEnabled(enabled);
    }

    private static String normalize(String text) {
        if (text == null) return "";
        return text.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{Punct}，。！？、：；“”‘’（）《》【】…—]+", "");
    }
}
