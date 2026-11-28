package wza.Cover.flow;

import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 歌曲筛选二级菜单：全部 / 中文 / 英文 / 按歌手 / AI 筛选结果。 */
public class SongFilterActivity extends ThemedActivity implements View.OnClickListener {

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Track> allTracks = new ArrayList<Track>();
    private RadioGroup group;
    private RadioButton artistRadio;
    private RadioButton aiRadio;
    private boolean loaded;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_song_filter);
        group = (RadioGroup) findViewById(R.id.song_filter_group);
        artistRadio = (RadioButton) findViewById(R.id.song_filter_artist);
        aiRadio = (RadioButton) findViewById(R.id.song_filter_ai);

        group.check(radioFor(PlayerPreferences.getSongFilter(this)));
        refreshArtistLabel();
        refreshAiLabel();

        group.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup parent, int checkedId) {
                if (checkedId == R.id.song_filter_artist) {
                    showArtistDialog();
                }
            }
        });
        findViewById(R.id.btn_song_filter_ai).setOnClickListener(this);
        findViewById(R.id.btn_song_filter_save).setOnClickListener(this);
        findViewById(R.id.btn_song_filter_close).setOnClickListener(this);

        bindLongClick(R.id.song_filter_all, PlayerPreferences.SONG_FILTER_ALL);
        bindLongClick(R.id.song_filter_chinese, PlayerPreferences.SONG_FILTER_CHINESE);
        bindLongClick(R.id.song_filter_english, PlayerPreferences.SONG_FILTER_ENGLISH);
        bindLongClick(R.id.song_filter_artist, PlayerPreferences.SONG_FILTER_ARTIST);
        bindLongClick(R.id.song_filter_ai, PlayerPreferences.SONG_FILTER_AI);

        new Thread(new LoadTask()).start();
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_song_filter_ai) {
            showAiRequirementDialog();
        } else if (id == R.id.btn_song_filter_save) {
            save();
        } else if (id == R.id.btn_song_filter_close) {
            finish();
        }
    }

    private void refreshArtistLabel() {
        String artist = PlayerPreferences.getSongFilterArtist(this);
        artistRadio.setText(artist.length() == 0
                ? getString(R.string.settings_song_filter_artist)
                : getString(R.string.settings_song_filter_artist) + "：" + artist);
    }

    private void refreshAiLabel() {
        String label = PlayerPreferences.getAiFilterLabel(this);
        boolean has = label.length() > 0
                && !PlayerPreferences.getAiFilterIds(this).isEmpty();
        aiRadio.setVisibility(has ? View.VISIBLE : View.GONE);
        if (has) {
            aiRadio.setText(label);
        } else {
            aiRadio.setText(R.string.settings_song_filter_ai);
        }
    }

    private void showArtistDialog() {
        final int previous = PlayerPreferences.getSongFilter(this);
        final EditText input = new EditText(this);
        input.setHint(R.string.settings_song_filter_artist_hint);
        input.setText(PlayerPreferences.getSongFilterArtist(this));
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_song_filter_artist_title)
                .setView(input)
                .setNegativeButton(R.string.settings_cancel,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                group.check(radioFor(previous));
                            }
                        })
                .setPositiveButton(R.string.settings_confirm,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                String artist = input.getText().toString().trim();
                                if (artist.length() == 0) {
                                    Toast.makeText(SongFilterActivity.this,
                                            R.string.settings_song_filter_artist_required,
                                            Toast.LENGTH_SHORT).show();
                                    group.check(radioFor(previous));
                                    return;
                                }
                                PlayerPreferences.setSongFilterArtist(
                                        SongFilterActivity.this, artist);
                                refreshArtistLabel();
                                group.check(R.id.song_filter_artist);
                            }
                        })
                .show();
    }

    private void showAiRequirementDialog() {
        if (PlayerPreferences.getAiApi(this).length() == 0
                || PlayerPreferences.getAiKey(this).length() == 0
                || PlayerPreferences.getAiModel(this).length() == 0) {
            Toast.makeText(this, R.string.ai_playlist_need_config, Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, AiSettingsActivity.class));
            return;
        }
        if (!loaded) {
            Toast.makeText(this, R.string.settings_song_filter_ai_scanning,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final EditText input = new EditText(this);
        input.setHint(R.string.settings_song_filter_ai_hint);
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_song_filter_ai_title)
                .setView(input)
                .setNegativeButton(R.string.settings_cancel, null)
                .setPositiveButton(R.string.settings_confirm,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                String requirement = input.getText().toString().trim();
                                if (requirement.length() == 0) {
                                    Toast.makeText(SongFilterActivity.this,
                                            R.string.settings_song_filter_ai_required,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                runAiFilter(requirement);
                            }
                        })
                .show();
    }

    private void runAiFilter(final String requirement) {
        final ProgressDialog progress = new ProgressDialog(this);
        progress.setMessage(getString(R.string.settings_song_filter_ai_waiting));
        progress.setCancelable(false);
        progress.show();
        final int limit = allTracks.size();
        if (limit == 0) {
            progress.dismiss();
            Toast.makeText(this, R.string.settings_song_filter_no_songs,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder prompt = new StringBuilder();
        prompt.append("用户需求：").append(requirement).append("\n\n曲库：\n");
        for (int i = 0; i < limit; i++) {
            Track track = allTracks.get(i);
            prompt.append(i + 1).append(". ")
                    .append(track.title).append(" - ")
                    .append(track.artist).append('\n');
        }
        prompt.append("\n请从上面的曲库中筛选符合用户需求的歌曲。只输出 JSON：")
                .append("{\"name\":\"不超过12个字的筛选选项名\",\"ids\":[编号,编号]}。")
                .append("编号必须来自上面的列表，不要编造。");

        AiRecommendationClient.ask(this, prompt.toString(),
                new AiRecommendationClient.TextCallback() {
                    @Override
                    public void onFinished(final String text, final String error) {
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                progress.dismiss();
                                if (isFinishing() || isDestroyed()) return;
                                if (error != null && error.length() > 0) {
                                    Toast.makeText(SongFilterActivity.this,
                                            getString(R.string.settings_song_filter_ai_failed, error),
                                            Toast.LENGTH_LONG).show();
                                    return;
                                }
                                Set<String> ids = new HashSet<String>();
                                String label = "";
                                try {
                                    String json = text.trim();
                                    int start = json.indexOf('{');
                                    int end = json.lastIndexOf('}');
                                    if (start >= 0 && end > start) {
                                        json = json.substring(start, end + 1);
                                    }
                                    org.json.JSONObject root = new org.json.JSONObject(json);
                                    label = root.optString("name", "").trim();
                                    org.json.JSONArray array = root.optJSONArray("ids");
                                    if (array != null) {
                                        for (int i = 0; i < array.length(); i++) {
                                            int index = array.optInt(i, 0) - 1;
                                            if (index >= 0 && index < limit) {
                                                ids.add(String.valueOf(allTracks.get(index).id));
                                            }
                                        }
                                    }
                                } catch (Exception ignored) {
                                }
                                if (label.length() == 0) {
                                    label = requirement.length() > 12
                                            ? requirement.substring(0, 12) : requirement;
                                    if (label.length() == 0) {
                                        label = getString(R.string.settings_song_filter_ai_name_default);
                                    }
                                }
                                PlayerPreferences.setAiFilterLabel(SongFilterActivity.this, label);
                                PlayerPreferences.setAiFilterIds(SongFilterActivity.this, ids);
                                refreshAiLabel();
                                aiRadio.setVisibility(View.VISIBLE);
                                group.check(R.id.song_filter_ai);
                                Toast.makeText(SongFilterActivity.this,
                                        getString(R.string.settings_song_filter_ai_done, ids.size()),
                                        Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                });
    }

    private void save() {
        int checked = group.getCheckedRadioButtonId();
        if (checked == R.id.song_filter_artist
                && PlayerPreferences.getSongFilterArtist(this).length() == 0) {
            Toast.makeText(this, R.string.settings_song_filter_artist_required,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (checked == R.id.song_filter_ai
                && PlayerPreferences.getAiFilterIds(this).isEmpty()) {
            Toast.makeText(this, R.string.settings_song_filter_no_songs,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        PlayerPreferences.setSongFilter(this, valueFor(checked));
        finish();
    }

    private void bindLongClick(int viewId, final int mode) {
        findViewById(viewId).setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View view) {
                showCopyDialog(mode);
                return true;
            }
        });
    }

    private void showCopyDialog(final int mode) {
        if (!loaded) {
            Toast.makeText(this, R.string.settings_song_filter_ai_scanning,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final List<Track> filtered = new ArrayList<Track>();
        for (Track track : allTracks) {
            if (mode == PlayerPreferences.SONG_FILTER_ALL
                    || track.matchesSongFilter(this, mode)) {
                filtered.add(track);
            }
        }
        if (filtered.isEmpty()) {
            Toast.makeText(this, R.string.settings_song_filter_no_songs,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_song_filter_copy_title)
                .setMessage(getString(R.string.settings_song_filter_copy_message,
                        filtered.size()))
                .setNegativeButton(R.string.settings_cancel, null)
                .setPositiveButton(R.string.settings_confirm,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                StringBuilder text = new StringBuilder();
                                for (Track track : filtered) {
                                    if (text.length() > 0) text.append('\n');
                                    text.append(track.title).append(" - ")
                                            .append(track.artist);
                                }
                                ClipboardManager clipboard =
                                        (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                                clipboard.setPrimaryClip(ClipData.newPlainText(
                                        "CoverFlow songs", text.toString()));
                                Toast.makeText(SongFilterActivity.this,
                                        getString(R.string.settings_song_filter_copied,
                                                filtered.size()),
                                        Toast.LENGTH_SHORT).show();
                            }
                        })
                .show();
    }

    private int radioFor(int filter) {
        if (filter == PlayerPreferences.SONG_FILTER_CHINESE) return R.id.song_filter_chinese;
        if (filter == PlayerPreferences.SONG_FILTER_ENGLISH) return R.id.song_filter_english;
        if (filter == PlayerPreferences.SONG_FILTER_ARTIST) return R.id.song_filter_artist;
        if (filter == PlayerPreferences.SONG_FILTER_AI) return R.id.song_filter_ai;
        return R.id.song_filter_all;
    }

    private int valueFor(int checkedId) {
        if (checkedId == R.id.song_filter_chinese) return PlayerPreferences.SONG_FILTER_CHINESE;
        if (checkedId == R.id.song_filter_english) return PlayerPreferences.SONG_FILTER_ENGLISH;
        if (checkedId == R.id.song_filter_artist) return PlayerPreferences.SONG_FILTER_ARTIST;
        if (checkedId == R.id.song_filter_ai) return PlayerPreferences.SONG_FILTER_AI;
        return PlayerPreferences.SONG_FILTER_ALL;
    }

    private final class LoadTask implements Runnable {
        @Override
        public void run() {
            final List<Track> found = MusicLibrary.coverFlowTracks(SongFilterActivity.this);
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    allTracks.clear();
                    allTracks.addAll(found);
                    loaded = true;
                }
            });
        }
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
