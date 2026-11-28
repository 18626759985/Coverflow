package wza.Cover.flow;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 某个扫描文件夹的歌曲显示管理：勾选的歌曲会出现在本地曲库，
 * 取消勾选的歌曲只从显示中移除，不会删除文件。
 */
public class FolderSongsActivity extends ThemedActivity implements View.OnClickListener {

    public static final String EXTRA_FOLDER = "folder";
    public static final String EXTRA_FOLDER_LABEL = "folder_label";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Track> songs = new ArrayList<Track>();
    private final List<String> labels = new ArrayList<String>();
    private final Set<String> excludedIds = new HashSet<String>();

    private TextView titleView;
    private TextView statusView;
    private ListView listView;
    private ArrayAdapter<String> adapter;
    private Button confirmButton;
    private String folder = "";
    private String folderLabel = "";
    private boolean loaded;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_folder_songs);

        Intent intent = getIntent();
        folder = intent == null ? "" : intent.getStringExtra(EXTRA_FOLDER);
        if (folder == null) {
            folder = "";
        }
        String label = intent == null ? "" : intent.getStringExtra(EXTRA_FOLDER_LABEL);
        if (label == null || label.length() == 0) {
            label = folder;
        }
        folderLabel = label;

        titleView = (TextView) findViewById(R.id.folder_songs_title);
        statusView = (TextView) findViewById(R.id.folder_songs_status);
        listView = (ListView) findViewById(R.id.folder_songs_list);
        confirmButton = (Button) findViewById(R.id.btn_folder_songs_confirm);

        titleView.setText(getString(R.string.folder_songs_title_for, label));
        adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_list_item_multiple_choice, labels);
        listView.setAdapter(adapter);
        listView.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        confirmButton.setEnabled(false);

        findViewById(R.id.btn_folder_songs_ai).setOnClickListener(this);
        findViewById(R.id.btn_folder_songs_all).setOnClickListener(this);
        findViewById(R.id.btn_folder_songs_none).setOnClickListener(this);
        findViewById(R.id.btn_folder_songs_cancel).setOnClickListener(this);
        findViewById(R.id.btn_folder_songs_confirm).setOnClickListener(this);

        new Thread(new LoadTask()).start();
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_folder_songs_ai) {
            showAiCountDialog();
        } else if (id == R.id.btn_folder_songs_all) {
            setAllChecked(true);
        } else if (id == R.id.btn_folder_songs_none) {
            setAllChecked(false);
        } else if (id == R.id.btn_folder_songs_cancel) {
            setResult(RESULT_CANCELED);
            finish();
        } else if (id == R.id.btn_folder_songs_confirm) {
            save();
        }
    }

    private void showAiCountDialog() {
        final List<Track> selected = selectedSongs();
        if (selected.isEmpty()) {
            Toast.makeText(this, R.string.folder_songs_ai_none, Toast.LENGTH_SHORT).show();
            return;
        }
        if (PlayerPreferences.getAiApi(this).length() == 0
                || PlayerPreferences.getAiKey(this).length() == 0
                || PlayerPreferences.getAiModel(this).length() == 0) {
            Toast.makeText(this, R.string.ai_playlist_need_config, Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, AiSettingsActivity.class));
            return;
        }
        final EditText input = new EditText(this);
        input.setHint(R.string.ai_playlist_count_hint);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setText("10");
        new AlertDialog.Builder(this)
                .setTitle(R.string.ai_playlist_count_title)
                .setView(input)
                .setNegativeButton(R.string.ai_playlist_cancel, null)
                .setPositiveButton(R.string.folder_songs_ai_new,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                int count;
                                try {
                                    count = Integer.parseInt(input.getText().toString().trim());
                                } catch (Exception e) {
                                    count = 0;
                                }
                                if (count < 1 || count > 50) {
                                    Toast.makeText(FolderSongsActivity.this,
                                            R.string.ai_playlist_count_invalid,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                startAiPlaylist(selected, count);
                            }
                        })
                .show();
    }

    private List<Track> selectedSongs() {
        List<Track> selected = new ArrayList<Track>();
        for (int i = 0; i < songs.size(); i++) {
            if (listView.isItemChecked(i)) selected.add(songs.get(i));
        }
        return selected;
    }

    private void startAiPlaylist(final List<Track> selected, final int count) {
        final List<String> existing = new ArrayList<String>();
        for (Track track : selected) {
            existing.add(track.title + " - " + track.artist);
        }
        final LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        final TextView status = new TextView(this);
        status.setText(R.string.ai_playlist_waiting);
        status.setTextColor(getColor(R.color.md3_text_primary));
        status.setTextSize(14f);
        content.addView(status);
        final ProgressBar progress = new ProgressBar(this);
        progress.setIndeterminate(true);
        content.addView(progress, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        final TextView output = new TextView(this);
        output.setTextColor(getColor(R.color.md3_text_secondary));
        output.setTextSize(12f);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(output);
        content.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.round(220 * getResources().getDisplayMetrics().density)));
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.ai_playlist_action)
                .setView(content)
                .setNegativeButton(R.string.ai_playlist_close, null)
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();

        AiRecommendationClient.recommend(this, folderLabel, existing, count,
                new AiRecommendationClient.Callback() {
                    @Override
                    public void onFinished(final AiRecommendationClient.Result result) {
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                if (result.raw != null && result.raw.length() > 0) {
                                    output.setText(result.raw.length() > 12000
                                            ? result.raw.substring(0, 12000) + "…" : result.raw);
                                }
                                if (result.error != null && result.error.length() > 0) {
                                    status.setText(getString(R.string.ai_playlist_failed, result.error));
                                    progress.setVisibility(View.GONE);
                                    return;
                                }
                                status.setText(R.string.ai_playlist_matching);
                                matchAiSongs(dialog, status, progress, output,
                                        result.playlistName, result.songs);
                            }
                        });
                    }
                });
    }

    private void matchAiSongs(final AlertDialog dialog, final TextView status,
            final ProgressBar progress, final TextView output,
            final String aiName, final List<AiRecommendationClient.Song> songs) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<LxPlaylist.Entry> found = new ArrayList<LxPlaylist.Entry>();
                java.util.Set<String> keys = new java.util.HashSet<String>();
                for (int i = 0; i < songs.size(); i++) {
                    final int index = i;
                    final AiRecommendationClient.Song song = songs.get(i);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (dialog.isShowing()) {
                                status.setText(getString(R.string.ai_playlist_matching_item,
                                        index + 1, songs.size()));
                            }
                        }
                    });
                    String key = (song.title + "|" + song.artist).toLowerCase(Locale.ROOT);
                    if (!keys.add(key)) continue;
                    try {
                        org.json.JSONArray list = LxOnlineSearch.search(
                                FolderSongsActivity.this, LxOnlineSearch.PLATFORM_WY,
                                song.title + " " + song.artist, 1);
                        if (list != null && list.length() > 0) {
                            org.json.JSONObject info = list.optJSONObject(0);
                            if (info != null) {
                                LxPlaylist.Entry entry = new LxPlaylist.Entry(info);
                                if (entry.title.length() > 0) found.add(entry);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        String name = aiName == null || aiName.trim().length() == 0
                                ? folderLabel + " AI推荐" : aiName.trim();
                        LxPlaylist.Playlist created = LxPlaylist.createEmptyPlaylist(
                                FolderSongsActivity.this, name);
                        if (created == null) {
                            status.setText(getString(R.string.ai_playlist_failed,
                                    getString(R.string.lx_playlist_new_failed)));
                            progress.setVisibility(View.GONE);
                            return;
                        }
                        int added = 0;
                        if (!found.isEmpty()) {
                            added = LxPlaylist.addSongsToPlaylist(FolderSongsActivity.this,
                                    created.id, found)[0];
                        }
                        PlayerPreferences.setPlaylistIncluded(FolderSongsActivity.this, true);
                        PlayerPreferences.setPlaylistEnabled(FolderSongsActivity.this,
                                created.id, true);
                        progress.setVisibility(View.GONE);
                        status.setText(added > 0
                                ? getString(R.string.ai_playlist_done, created.name, added)
                                : getString(R.string.ai_playlist_empty));
                    }
                });
            }
        }).start();
    }

    private void setAllChecked(boolean checked) {
        for (int i = 0; i < songs.size(); i++) {
            listView.setItemChecked(i, checked);
        }
    }

    private void onSongsLoaded(List<Track> result) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        songs.clear();
        labels.clear();
        excludedIds.clear();
        excludedIds.addAll(PlayerPreferences.getExcludedFolderSongs(this, folder));
        for (int i = 0; i < result.size(); i++) {
            Track track = result.get(i);
            songs.add(track);
            String title = track.title == null || track.title.length() == 0
                    ? getString(R.string.unknown_title) : track.title;
            String artist = track.artist == null || track.artist.length() == 0
                    ? getString(R.string.unknown_artist) : track.artist;
            labels.add(title + " · " + artist);
        }
        adapter.notifyDataSetChanged();
        for (int i = 0; i < songs.size(); i++) {
            boolean visible = !excludedIds.contains(String.valueOf(songs.get(i).id));
            listView.setItemChecked(i, visible);
        }
        loaded = true;
        confirmButton.setEnabled(true);
        statusView.setText(songs.isEmpty()
                ? getString(R.string.folder_songs_empty)
                : getString(R.string.folder_songs_count, songs.size()));
    }

    private void save() {
        if (!loaded) {
            Toast.makeText(this, R.string.folder_songs_loading, Toast.LENGTH_SHORT).show();
            return;
        }
        Set<String> excluded = new HashSet<String>();
        for (int i = 0; i < songs.size(); i++) {
            if (!listView.isItemChecked(i)) {
                excluded.add(String.valueOf(songs.get(i).id));
            }
        }
        PlayerPreferences.setExcludedFolderSongs(this, folder, excluded);
        Toast.makeText(this, R.string.folder_songs_saved, Toast.LENGTH_SHORT).show();
        setResult(RESULT_OK);
        finish();
    }

    private final class LoadTask implements Runnable {
        @Override
        public void run() {
            final List<Track> result = MusicLibrary.songsInFolder(
                    FolderSongsActivity.this, folder);
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    onSongsLoaded(result);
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
