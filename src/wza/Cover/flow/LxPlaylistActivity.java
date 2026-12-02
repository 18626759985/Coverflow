package wza.Cover.flow;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 「导入 LX 歌单」二级界面。
 *
 * <p>用户在洛雪音乐里把歌单导出成 {@code .lxmc} 文件，再从这里选中它导入：
 * 文件内容（JSON）由 {@link LxPlaylist} 容错解析并持久化，导入的歌曲随即与本地歌曲
 * 一同出现在封面流里（播放时再由 LX 音源解析出真正的播放地址）。</p>
 *
 * <p>文件读取与解析都在后台线程完成（命名内部类 {@link ImportTask}），
 * 结果回到主线程刷新状态文字。</p>
 */
public class LxPlaylistActivity extends ThemedActivity implements View.OnClickListener,
        AdapterView.OnItemClickListener {

    private static final int REQUEST_OPEN = 2001;
    private static final int REQUEST_EXPORT = 2002;
    /** 日志标签：`adb logcat -s LxPlaylist` 可看到导入与解析过程。 */
    private static final String TAG = "LxPlaylist";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private TextView statusView;
    private ListView playlistList;
    private ArrayAdapter<String> listAdapter;
    /** 已导入的歌单（与 {@link #labels} 一一对应）。 */
    private final List<LxPlaylist.Playlist> lists = new ArrayList<LxPlaylist.Playlist>();
    private final List<String> labels = new ArrayList<String>();
    /** 等待系统文件选择器返回后写入的 .lxmc JSON。 */
    private String pendingExportJson;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_lx_playlist);

        statusView = (TextView) findViewById(R.id.lx_playlist_status);
        playlistList = (ListView) findViewById(R.id.playlist_list);
        listAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels);
        playlistList.setAdapter(listAdapter);
        playlistList.setOnItemClickListener(this);
        playlistList.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < lists.size()) {
                    showPlaylistActions(lists.get(position));
                    return true;
                }
                return false;
            }
        });
        findViewById(R.id.btn_lx_playlist_import).setOnClickListener(this);
        findViewById(R.id.btn_lx_playlist_link).setOnClickListener(this);
        findViewById(R.id.btn_lx_playlist_new).setOnClickListener(this);
        findViewById(R.id.btn_lx_playlist_ai).setOnClickListener(this);
        findViewById(R.id.btn_lx_playlist_clear).setOnClickListener(this);
        findViewById(R.id.btn_lx_playlist_close).setOnClickListener(this);
        refreshStatus();
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_lx_playlist_import) {
            startImport();
        } else if (id == R.id.btn_lx_playlist_link) {
            showLinkImportDialog();
        } else if (id == R.id.btn_lx_playlist_new) {
            showNewPlaylistDialog();
        } else if (id == R.id.btn_lx_playlist_ai) {
            showAiNewPlaylistDialog();
        } else if (id == R.id.btn_lx_playlist_clear) {
            clearPlaylist();
        } else if (id == R.id.btn_lx_playlist_close) {
            finish();
        }
    }
    /** 点击列表项：查看这份歌单里的歌曲。 */
    @Override
    public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
        if (position < 0 || position >= lists.size()) {
            return;
        }
        LxPlaylist.Playlist playlist = lists.get(position);
        Intent intent = new Intent(this, LxPlaylistSongsActivity.class);
        intent.putExtra(LxPlaylistSongsActivity.EXTRA_PLAYLIST_ID, playlist.id);
        intent.putExtra(LxPlaylistSongsActivity.EXTRA_PLAYLIST_NAME, playlist.name);
        try {
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, R.string.lx_songs_open_failed, Toast.LENGTH_SHORT).show();
        }
    }

    /** 长按列表项：导出、重命名或删除歌单。 */
    private void showPlaylistActions(final LxPlaylist.Playlist playlist) {
        CharSequence[] items = new CharSequence[] {
                getString(R.string.lx_playlist_export),
                getString(R.string.lx_playlist_rename_title),
                getString(R.string.ai_playlist_action),
                getString(R.string.lx_playlist_remove_title)
        };
        new AlertDialog.Builder(this)
                .setTitle(playlist.name)
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            startExport(playlist);
                        } else if (which == 1) {
                            showRenameDialog(playlist);
                        } else if (which == 2) {
                            showAiCountDialog(playlist);
                        } else if (which == 3) {
                            confirmDelete(playlist);
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showAiCountDialog(final LxPlaylist.Playlist playlist) {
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
                .setPositiveButton(R.string.ai_playlist_action,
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
                                    Toast.makeText(LxPlaylistActivity.this,
                                            R.string.ai_playlist_count_invalid,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                startAiPlaylist(playlist, count);
                            }
                        })
                .show();
    }

    private void showAiNewPlaylistDialog() {
        if (PlayerPreferences.getAiApi(this).length() == 0
                || PlayerPreferences.getAiKey(this).length() == 0
                || PlayerPreferences.getAiModel(this).length() == 0) {
            Toast.makeText(this, R.string.ai_playlist_need_config, Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, AiSettingsActivity.class));
            return;
        }
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        form.setPadding(padding, padding, padding, padding);
        final EditText requirement = new EditText(this);
        requirement.setHint(R.string.lx_playlist_ai_requirement_hint);
        requirement.setMinLines(2);
        requirement.setMaxLines(4);
        form.addView(requirement, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        final EditText countInput = new EditText(this);
        countInput.setHint(R.string.lx_playlist_ai_count);
        countInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        countInput.setText("10");
        LinearLayout.LayoutParams countParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        countParams.topMargin = Math.round(10 * getResources().getDisplayMetrics().density);
        form.addView(countInput, countParams);

        new AlertDialog.Builder(this)
                .setTitle(R.string.lx_playlist_ai_title)
                .setView(form)
                .setNegativeButton(R.string.ai_playlist_cancel, null)
                .setPositiveButton(R.string.lx_playlist_ai_new,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                String text = requirement.getText().toString().trim();
                                int count;
                                try {
                                    count = Integer.parseInt(countInput.getText().toString().trim());
                                } catch (Exception e) {
                                    count = 0;
                                }
                                if (text.length() == 0) {
                                    Toast.makeText(LxPlaylistActivity.this,
                                            R.string.lx_playlist_ai_requirement_required,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                if (count < 1 || count > 50) {
                                    Toast.makeText(LxPlaylistActivity.this,
                                            R.string.lx_playlist_ai_count_invalid,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                startAiNewPlaylist(text, count);
                            }
                        })
                .show();
    }

    private void startAiNewPlaylist(final String requirement, final int count) {
        LinearLayout content = new LinearLayout(this);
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
        content.addView(progress);
        final TextView output = new TextView(this);
        output.setTextColor(getColor(R.color.md3_text_secondary));
        output.setTextSize(12f);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(output);
        content.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.round(220 * getResources().getDisplayMetrics().density)));
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.lx_playlist_ai_title)
                .setView(content)
                .setNegativeButton(R.string.ai_playlist_close, null)
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();

        AiRecommendationClient.recommendFromRequirement(this, requirement, count,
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
                                        null, result.playlistName, result.songs);
                            }
                        });
                    }
                });
    }

    private void startAiPlaylist(final LxPlaylist.Playlist playlist, final int count) {
        final List<String> existing = new ArrayList<String>();
        for (int i = 0; i < playlist.entries.size(); i++) {
            LxPlaylist.Entry entry = playlist.entries.get(i);
            existing.add(entry.title + " - " + entry.artist);
        }

        LinearLayout content = new LinearLayout(this);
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
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        progressParams.topMargin = Math.round(12 * getResources().getDisplayMetrics().density);
        content.addView(progress, progressParams);
        final TextView output = new TextView(this);
        output.setTextColor(getColor(R.color.md3_text_secondary));
        output.setTextSize(12f);
        output.setPadding(0, Math.round(12 * getResources().getDisplayMetrics().density), 0, 0);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(output);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(220 * getResources().getDisplayMetrics().density));
        scrollParams.topMargin = Math.round(8 * getResources().getDisplayMetrics().density);
        content.addView(scroll, scrollParams);

        final AlertDialog aiDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.ai_playlist_action)
                .setView(content)
                .setNegativeButton(R.string.ai_playlist_close, null)
                .create();
        aiDialog.setCanceledOnTouchOutside(false);
        aiDialog.show();

        AiRecommendationClient.recommend(this, playlist.name, existing, count,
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
                                matchAiSongs(aiDialog, status, progress, output,
                                        playlist, result.playlistName, result.songs);
                            }
                        });
                    }
                });
    }

    private void matchAiSongs(final AlertDialog dialog, final TextView status,
            final ProgressBar progress, final TextView output,
            final LxPlaylist.Playlist source, final String aiName,
            final List<AiRecommendationClient.Song> songs) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<LxPlaylist.Entry> found = new ArrayList<LxPlaylist.Entry>();
                java.util.Set<String> keys = new java.util.HashSet<String>();
                if (source != null) {
                    for (int i = 0; i < source.entries.size(); i++) {
                        LxPlaylist.Entry entry = source.entries.get(i);
                        keys.add(normalizeSong(entry.title, entry.artist));
                    }
                }
                for (int i = 0; i < songs.size(); i++) {
                    final int index = i;
                    final AiRecommendationClient.Song song = songs.get(i);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!dialog.isShowing()) return;
                            status.setText(getString(R.string.ai_playlist_matching_item,
                                    index + 1, songs.size()));
                        }
                    });
                    String key = normalizeSong(song.title, song.artist);
                    if (!keys.add(key)) continue;
                    try {
                        org.json.JSONArray list = LxOnlineSearch.search(
                                LxPlaylistActivity.this, LxOnlineSearch.PLATFORM_WY,
                                song.title + " " + song.artist, 1);
                        if (list != null && list.length() > 0) {
                            org.json.JSONObject info = list.optJSONObject(0);
                            if (info != null) {
                                LxPlaylist.Entry entry = new LxPlaylist.Entry(info);
                                if (entry.title.length() > 0) {
                                    found.add(entry);
                                }
                            }
                        }
                    } catch (Exception e) {
                        Log.d(TAG, "AI 歌曲在线匹配失败：" + song.title, e);
                    }
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        String name = aiName == null || aiName.trim().length() == 0
                                ? (source == null ? "AI推荐歌单" : source.name + " AI推荐")
                                : aiName.trim();
                        LxPlaylist.Playlist created = LxPlaylist.createEmptyPlaylist(
                                LxPlaylistActivity.this, name);
                        if (created == null) {
                            status.setText(getString(R.string.ai_playlist_failed,
                                    getString(R.string.lx_playlist_new_failed)));
                            progress.setVisibility(View.GONE);
                            return;
                        }
                        int added = 0;
                        if (!found.isEmpty()) {
                            int[] result = LxPlaylist.addSongsToPlaylist(
                                    LxPlaylistActivity.this, created.id, found);
                            added = result[0];
                        }
                        PlayerPreferences.setPlaylistIncluded(LxPlaylistActivity.this, true);
                        PlayerPreferences.setPlaylistEnabled(
                                LxPlaylistActivity.this, created.id, true);
                        progress.setVisibility(View.GONE);
                        if (added > 0) {
                            status.setText(getString(R.string.ai_playlist_done,
                                    created.name, added));
                        } else {
                            status.setText(R.string.ai_playlist_empty);
                        }
                        refreshStatus();
                    }
                });
            }
        }).start();
    }

    private static String normalizeSong(String title, String artist) {
        return (title == null ? "" : title.trim().toLowerCase(Locale.ROOT))
                + "|" + (artist == null ? "" : artist.trim().toLowerCase(Locale.ROOT));
    }

    /** 生成洛雪 .lxmc JSON，并让系统文件选择器决定保存位置。 */
    private void startExport(LxPlaylist.Playlist playlist) {
        if (playlist.entries.isEmpty()) {
            Toast.makeText(this, R.string.lx_playlist_export_empty,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        pendingExportJson = LxPlaylist.exportLxmc(this, playlist.id);
        if (pendingExportJson == null) {
            Toast.makeText(this, R.string.lx_playlist_export_failed_no_detail,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, exportFileName(playlist.name));
        try {
            startActivityForResult(intent, REQUEST_EXPORT);
        } catch (RuntimeException e) {
            pendingExportJson = null;
            Toast.makeText(this, R.string.lx_playlist_export_no_picker,
                    Toast.LENGTH_SHORT).show();
        }
    }

    private static String exportFileName(String name) {
        String value = name == null ? "" : name.trim();
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?'
                    || c == '"' || c == '<' || c == '>' || c == '|') {
                builder.append('_');
            } else {
                builder.append(c);
            }
        }
        String safe = builder.toString().trim();
        if (safe.length() == 0) {
            safe = "Playlist";
        }
        return ensureLxmcName("CoverFlow_" + safe);
    }

    /** 删除确认（原来点击歌单时的操作）。 */
    private void confirmDelete(final LxPlaylist.Playlist playlist) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.lx_playlist_remove_title)
                .setMessage(getString(R.string.lx_playlist_remove_message,
                        playlist.name, playlist.songCount()))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.lx_playlist_remove_confirm, new RemoveListener(playlist))
                .show();
    }

    /** 长按列表项：重命名这一份歌单。 */
    private void showRenameDialog(final LxPlaylist.Playlist playlist) {
        final EditText input = new EditText(this);
        input.setHint(R.string.lx_playlist_rename_hint);
        input.setSingleLine(true);
        input.setText(playlist.name);
        input.setSelection(input.getText().length());
        new AlertDialog.Builder(this)
                .setTitle(R.string.lx_playlist_rename_title)
                .setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.lx_playlist_rename_confirm,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                String name = input.getText().toString().trim();
                                if (name.length() == 0) {
                                    Toast.makeText(LxPlaylistActivity.this,
                                            R.string.lx_playlist_rename_empty,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                if (!LxPlaylist.renamePlaylist(
                                        LxPlaylistActivity.this, playlist.id, name)) {
                                    Toast.makeText(LxPlaylistActivity.this,
                                            R.string.lx_playlist_rename_failed,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                refreshStatus();
                                Toast.makeText(LxPlaylistActivity.this,
                                        getString(R.string.lx_playlist_renamed, name),
                                        Toast.LENGTH_SHORT).show();
                            }
                        })
                .show();
    }

    /** 长按菜单由 {@link #showPlaylistActions} 处理导出/重命名/删除。 */
    /** 新建空白歌单：名称留空时自动编号。 */
    private void showNewPlaylistDialog() {
        final EditText input = new EditText(this);
        input.setHint(R.string.lx_playlist_new_hint);
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle(R.string.lx_playlist_new_title)
                .setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.lx_playlist_new_confirm,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                String name = input.getText().toString().trim();
                                LxPlaylist.Playlist playlist =
                                        LxPlaylist.createEmptyPlaylist(LxPlaylistActivity.this, name);
                                if (playlist == null) {
                                    Toast.makeText(LxPlaylistActivity.this,
                                            R.string.lx_playlist_new_failed,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                PlayerPreferences.setPlaylistIncluded(LxPlaylistActivity.this, true);
                                PlayerPreferences.setPlaylistEnabled(
                                        LxPlaylistActivity.this, playlist.id, true);
                                refreshStatus();
                                Toast.makeText(LxPlaylistActivity.this,
                                        getString(R.string.lx_playlist_new_created, playlist.name),
                                        Toast.LENGTH_SHORT).show();
                            }
                        })
                .show();
    }

    /** 让用户选择要导入的 {@code .lxmc} 歌单文件。 */
    /** 从网易云、酷狗、QQ、酷我歌单链接导入。 */
    private void showLinkImportDialog() {
        final EditText input = new EditText(this);
        input.setHint(R.string.lx_playlist_link_hint);
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle(R.string.lx_playlist_link_title)
                .setView(input)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.lx_playlist_link_import,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                String link = input.getText().toString().trim();
                                if (link.length() == 0) {
                                    Toast.makeText(LxPlaylistActivity.this,
                                            R.string.lx_playlist_link_required,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                importLink(link);
                            }
                        })
                .show();
    }

    private void importLink(final String link) {
        statusView.setText(R.string.lx_playlist_link_working);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final PlaylistLinkImporter.Result result =
                            PlaylistLinkImporter.fetch(LxPlaylistActivity.this, link);
                    final int count = LxPlaylist.importText(LxPlaylistActivity.this,
                            result.songs.toString(), result.name);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            statusView.setText(getString(R.string.lx_playlist_imported,
                                    count, LxPlaylist.count(LxPlaylistActivity.this)));
                            Toast.makeText(LxPlaylistActivity.this,
                                    R.string.lx_playlist_link_done,
                                    Toast.LENGTH_SHORT).show();
                            refreshStatus();
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            statusView.setText(getString(R.string.lx_playlist_link_failed,
                                    e.getMessage() == null ? "未知错误" : e.getMessage()));
                        }
                    });
                }
            }
        }).start();
    }

    private void startImport() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        // 用 */* 而不是按扩展名过滤：不少文件管理器把 .lxmc 报成 application/octet-stream
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_OPEN);
        } catch (RuntimeException e) {
            onFailed(getString(R.string.backup_no_picker));
        }
    }

    /** 清空全部歌单：先二次确认，避免误触。 */
    private void clearPlaylist() {
        new AlertDialog.Builder(this)
                .setMessage(R.string.lx_playlist_clear_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.lx_playlist_remove_confirm, new ClearListener())
                .show();
    }
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_EXPORT) {
            String json = pendingExportJson;
            pendingExportJson = null;
            if (resultCode != RESULT_OK || data == null || data.getData() == null) {
                return;
            }
            if (json == null || json.length() == 0) {
                Toast.makeText(this, R.string.lx_playlist_export_failed_no_detail,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            statusView.setText(R.string.lx_playlist_export_working);
            new Thread(new ExportTask(data.getData(), json)).start();
            return;
        }
        if (requestCode != REQUEST_OPEN || resultCode != RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        statusView.setText(R.string.lx_playlist_working);
        new Thread(new ImportTask(uri)).start();
    }

    /** 刷新歌单列表与状态文字（导入、删除之后都会调用）。 */
    private void refreshStatus() {
        lists.clear();
        lists.addAll(LxPlaylist.playlists(this));
        labels.clear();
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        for (int i = 0; i < lists.size(); i++) {
            LxPlaylist.Playlist playlist = lists.get(i);
            labels.add(getString(R.string.lx_playlist_item, playlist.name,
                    playlist.songCount(), format.format(new Date(playlist.importedAt))));
        }
        if (listAdapter != null) {
            listAdapter.notifyDataSetChanged();
        }
        boolean empty = lists.isEmpty();
        if (playlistList != null) {
            playlistList.setVisibility(empty ? View.GONE : View.VISIBLE);
        }
        statusView.setText(empty
                ? getString(R.string.lx_playlist_empty)
                : getString(R.string.lx_playlist_status, lists.size(), LxPlaylist.totalCount(this)));
    }
    private void onFailed(String message) {
        statusView.setText(message);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
    /** 删除单份歌单的确认回调。 */
    private final class RemoveListener implements DialogInterface.OnClickListener {
        private final LxPlaylist.Playlist playlist;

        RemoveListener(LxPlaylist.Playlist playlist) {
            this.playlist = playlist;
        }

        @Override
        public void onClick(DialogInterface dialog, int which) {
            if (LxPlaylist.removePlaylist(LxPlaylistActivity.this, playlist.id)) {
                Toast.makeText(LxPlaylistActivity.this, R.string.lx_playlist_removed,
                        Toast.LENGTH_SHORT).show();
            }
            refreshStatus();
        }
    }

    /** 清空全部歌单的确认回调。 */
    private final class ClearListener implements DialogInterface.OnClickListener {
        @Override
        public void onClick(DialogInterface dialog, int which) {
            LxPlaylist.clear(LxPlaylistActivity.this);
            refreshStatus();
            Toast.makeText(LxPlaylistActivity.this, R.string.lx_playlist_cleared,
                    Toast.LENGTH_SHORT).show();
        }
    }

    private static String ensureLxmcName(String name) {
        String base = name == null ? "" : name.trim();
        while (true) {
            String lower = base.toLowerCase(Locale.US);
            if (lower.endsWith(".lxmc")) {
                base = base.substring(0, base.length() - 5);
            } else if (lower.endsWith(".txt")) {
                base = base.substring(0, base.length() - 4);
            } else if (lower.endsWith(".json")) {
                base = base.substring(0, base.length() - 5);
            } else {
                break;
            }
            base = base.trim();
        }
        if (base.length() == 0) {
            base = "CoverFlow_Playlist";
        }
        return base + ".lxmc";
    }

    /** 后台线程：把 .lxmc JSON 写入系统文件选择器返回的 Uri。 */
    private final class ExportTask implements Runnable {
        private final Uri target;
        private final String json;

        ExportTask(Uri target, String json) {
            this.target = target;
            this.json = json;
        }

        @Override
        public void run() {
            boolean success = false;
            String error = null;
            OutputStream stream = null;
            try {
                stream = getContentResolver().openOutputStream(target, "wt");
                if (stream == null) {
                    throw new Exception("cannot open output");
                }
                stream.write(json.getBytes("UTF-8"));
                stream.flush();
                success = true;
            } catch (Exception e) {
                error = messageOf(e);
            } finally {
                if (stream != null) {
                    try {
                        stream.close();
                    } catch (Exception ignored) {
                    }
                }
            }
            mainHandler.post(new ExportResultTask(success, error));
        }
    }

    private final class ExportResultTask implements Runnable {
        private final boolean success;
        private final String error;

        ExportResultTask(boolean success, String error) {
            this.success = success;
            this.error = error;
        }

        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            String message = success
                    ? getString(R.string.lx_playlist_export_done)
                    : getString(R.string.lx_playlist_export_failed, error);
            statusView.setText(message);
            Toast.makeText(LxPlaylistActivity.this, message, Toast.LENGTH_LONG).show();
        }
    }

    /** 后台线程：读取歌单文件并写进本地存储。 */
    private final class ImportTask implements Runnable {
        private final Uri source;

        ImportTask(Uri source) {
            this.source = source;
        }

        @Override
        public void run() {
            byte[] data;
            try {
                InputStream stream = getContentResolver().openInputStream(source);
                if (stream == null) {
                    mainHandler.post(new ResultTask(getString(R.string.lx_playlist_failed,
                            getString(R.string.backup_no_picker))));
                    return;
                }
                try {
                    data = readAll(stream);
                } finally {
                    stream.close();
                }
            } catch (Exception e) {
                mainHandler.post(new ResultTask(getString(R.string.lx_playlist_failed,
                        messageOf(e))));
                return;
            }
            try {
                int added = LxPlaylist.importBytes(LxPlaylistActivity.this, data);
                int total = LxPlaylist.count(LxPlaylistActivity.this);
                Log.d(TAG, "导入完成：文件 " + data.length + " 字节，本次新增 " + added
                        + " 首，当前共 " + total + " 首");
                String message;
                if (added > 0) {
                    // 新导入的歌单默认参与显示：把「在线歌单」总开关一并打开，
                    // 否则用户之前把所有歌单都取消勾选后，新导入的歌单不会出现在封面流里。
                    PlayerPreferences.setPlaylistIncluded(LxPlaylistActivity.this, true);
                    message = getString(R.string.lx_playlist_imported, added, total);
                } else {
                    message = getString(R.string.lx_playlist_none_detail,
                            LxPlaylist.describe(data));
                }
                mainHandler.post(new ResultTask(message));
            } catch (Exception e) {
                mainHandler.post(new ResultTask(getString(R.string.lx_playlist_failed,
                        messageOf(e))));
            }
        }
    }

    /** 回主线程刷新状态文字（界面可能已经关闭，需要先检查）。 */
    private final class ResultTask implements Runnable {
        private final String message;

        ResultTask(String message) {
            this.message = message;
        }

        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            refreshStatus();
            Toast.makeText(LxPlaylistActivity.this, message, Toast.LENGTH_LONG).show();
        }
    }

    /** 读取整个文件，但最多读 {@link LxPlaylist#maxBytes()} 字节。 */
    private static byte[] readAll(InputStream stream) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int limit = LxPlaylist.maxBytes();
        int read;
        while ((read = stream.read(chunk)) > 0) {
            buffer.write(chunk, 0, read);
            if (buffer.size() >= limit) {
                break;
            }
        }
        return buffer.toByteArray();
    }

    private static String messageOf(Exception e) {
        String message = e.getMessage();
        return message == null || message.length() == 0
                ? e.getClass().getSimpleName() : message;
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
