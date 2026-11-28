package wza.Cover.flow;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 某个 LX 歌单的歌曲列表：长按进入多选，可批量删除、下载或下载封面。
 *
 * <p>下载歌曲时逐首交给 LX 音源解析地址，再写入
 * {@code Music/CoverFlow/<歌单名>}，并把本地 URI/路径写回歌单条目。
 * 之后播放这首不再请求在线音源。下载封面时按选择的分辨率保存到应用内部，
 * 之后封面加载与在线取图都会优先命中本地文件。</p>
 */
public class LxPlaylistSongsActivity extends ThemedActivity implements
        LxEngine.Listener,
        View.OnClickListener,
        AdapterView.OnItemClickListener,
        AdapterView.OnItemLongClickListener {

    public static final String EXTRA_PLAYLIST_ID = "playlist_id";
    public static final String EXTRA_PLAYLIST_NAME = "playlist_name";

    private static final long RESOLVE_TIMEOUT_MS = 90000L;

    private static final int[] COVER_SIZES = {500, 800, 1200, 0};
    /** 自适应：从高到低尝试，哪一档拿到图就用哪一档。 */
    private static final int[] ADAPTIVE_COVER_SIZES = {1200, 800, 500};

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<LxPlaylist.Entry> entries = new ArrayList<LxPlaylist.Entry>();
    private final List<String> labels = new ArrayList<String>();
    private final Set<String> selectedKeys = new HashSet<String>();
    private final ResolveTimeoutTask resolveTimeoutTask = new ResolveTimeoutTask();

    private TextView titleView;
    private TextView statusView;
    private ListView listView;
    private ArrayAdapter<String> adapter;
    private Button selectAllButton;
    private Button downloadButton;
    private Button deleteButton;
    private Button coverButton;
    private Button addPlaylistButton;
    private Button mvButton;
    private Button exitButton;
    private FrameLayout webContainer;

    private long playlistId;
    private String playlistName = "";

    private LxEngine engine;
    private int appliedSourceVersion;
    private boolean engineReady;
    private boolean selecting;
    private boolean downloading;
    private boolean coverDownloading;
    private boolean mvDownloading;

    private LxPlaylist.Entry resolvingEntry;
    /** 当前这首 320k 解析失败后是否已经重试过 128k。 */
    private boolean retry128;
    private int appliedDownloadSourceIndex = -1;
    private List<LxPlaylist.Entry> downloadQueue = new ArrayList<LxPlaylist.Entry>();
    private int downloadIndex;
    private int downloadSuccess;
    private int downloadFailure;

    private List<LxPlaylist.Entry> coverQueue = new ArrayList<LxPlaylist.Entry>();
    private int coverIndex;
    private int coverSuccess;
    private int coverFailure;
    private int coverResolution = COVER_SIZES[0];

    private static final Set<String> pendingCoverKeys = new HashSet<String>();

    /** 取走「这些歌曲的封面已更新」的缓存键。 */
    public static Set<String> consumeCoverKeys() {
        Set<String> copy = new HashSet<String>(pendingCoverKeys);
        pendingCoverKeys.clear();
        return copy;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_lx_playlist_songs);

        Intent intent = getIntent();
        playlistId = intent == null ? 0L : intent.getLongExtra(EXTRA_PLAYLIST_ID, 0L);
        playlistName = intent == null ? "" : intent.getStringExtra(EXTRA_PLAYLIST_NAME);
        if (playlistName == null) {
            playlistName = "";
        }

        titleView = (TextView) findViewById(R.id.lx_songs_title);
        statusView = (TextView) findViewById(R.id.lx_songs_status);
        listView = (ListView) findViewById(R.id.lx_songs_list);
        selectAllButton = (Button) findViewById(R.id.btn_lx_songs_select_all);
        downloadButton = (Button) findViewById(R.id.btn_lx_songs_download);
        deleteButton = (Button) findViewById(R.id.btn_lx_songs_delete);
        coverButton = (Button) findViewById(R.id.btn_lx_songs_cover);
        addPlaylistButton = (Button) findViewById(R.id.btn_lx_songs_add_playlist);
        mvButton = (Button) findViewById(R.id.btn_lx_songs_mv);
        exitButton = (Button) findViewById(R.id.btn_lx_songs_exit_selection);
        webContainer = (FrameLayout) findViewById(R.id.lx_songs_web_container);

        adapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener(this);
        listView.setOnItemLongClickListener(this);
        findViewById(R.id.btn_lx_songs_select_all).setOnClickListener(this);
        findViewById(R.id.btn_lx_songs_download).setOnClickListener(this);
        findViewById(R.id.btn_lx_songs_delete).setOnClickListener(this);
        findViewById(R.id.btn_lx_songs_cover).setOnClickListener(this);
        findViewById(R.id.btn_lx_songs_add_playlist).setOnClickListener(this);
        findViewById(R.id.btn_lx_songs_mv).setOnClickListener(this);
        findViewById(R.id.btn_lx_songs_exit_selection).setOnClickListener(this);
        findViewById(R.id.btn_lx_songs_close).setOnClickListener(this);

        if (playlistId == 0L || LxPlaylist.getPlaylist(this, playlistId) == null) {
            Toast.makeText(this, R.string.lx_playlist_missing, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        reload();
        if (LxSource.hasSource(this)) {
            restartEngine();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!downloading && !coverDownloading && !mvDownloading) {
            reload();
        }
        if (LxSource.version() != appliedSourceVersion
                && !downloading && !coverDownloading && !mvDownloading) {
            restartEngine();
        }
    }

    private void reload() {
        LxPlaylist.Playlist playlist = LxPlaylist.getPlaylist(this, playlistId);
        if (playlist == null) {
            entries.clear();
            labels.clear();
            adapter.notifyDataSetChanged();
            return;
        }
        playlistName = playlist.name;
        entries.clear();
        entries.addAll(playlist.entries);
        selectedKeys.retainAll(entryKeys(entries));
        titleView.setText(getString(R.string.lx_songs_count, playlistName, entries.size()));
        rebuildLabels();
        if (entries.isEmpty()) {
            statusView.setText(R.string.lx_songs_empty);
        } else if (!downloading && !coverDownloading && !mvDownloading) {
            statusView.setText(selecting
                    ? getString(R.string.lx_songs_selected, selectedKeys.size())
                    : getString(R.string.lx_songs_hint));
        }
        updateButtons();
    }

    private void rebuildLabels() {
        labels.clear();
        for (int i = 0; i < entries.size(); i++) {
            LxPlaylist.Entry entry = entries.get(i);
            String name = entry.title.length() == 0
                    ? getString(R.string.unknown_title) : entry.title;
            String artist = entry.artist.length() == 0
                    ? getString(R.string.unknown_artist) : entry.artist;
            String prefix = selecting
                    ? (selectedKeys.contains(entry.key) ? "☑ " : "☐ ") : "";
            String downloaded = entry.isDownloaded()
                    ? " · " + getString(R.string.lx_songs_downloaded) : "";
            labels.add(prefix + name + " · " + artist + downloaded);
        }
        adapter.notifyDataSetChanged();
    }

    private void updateButtons() {
        boolean selected = selecting && !selectedKeys.isEmpty();
        selectAllButton.setEnabled(selecting && !downloading && !coverDownloading
                && !mvDownloading && !entries.isEmpty());
        downloadButton.setEnabled(selected && !downloading && !coverDownloading && !mvDownloading);
        deleteButton.setEnabled(selected && !downloading && !coverDownloading && !mvDownloading);
        coverButton.setEnabled(selected && !downloading && !coverDownloading && !mvDownloading);
        addPlaylistButton.setEnabled(selected && !downloading && !coverDownloading && !mvDownloading);
        mvButton.setEnabled(selected && !downloading && !coverDownloading && !mvDownloading);
        exitButton.setEnabled(selecting && !downloading && !coverDownloading && !mvDownloading);
        selectAllButton.setText(selecting && selectedKeys.size() >= entries.size()
                && !entries.isEmpty() ? R.string.lx_songs_clear_selection
                : R.string.lx_songs_select_all);
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_lx_songs_select_all) {
            toggleSelectAll();
        } else if (id == R.id.btn_lx_songs_download) {
            downloadSelected();
        } else if (id == R.id.btn_lx_songs_cover) {
            chooseCoverResolution();
        } else if (id == R.id.btn_lx_songs_add_playlist) {
            showAddToPlaylistDialog();
        } else if (id == R.id.btn_lx_songs_mv) {
            downloadSelectedMv();
        } else if (id == R.id.btn_lx_songs_delete) {
            confirmDeleteSelected();
        } else if (id == R.id.btn_lx_songs_exit_selection) {
            selecting = false;
            selectedKeys.clear();
            rebuildLabels();
            statusView.setText(R.string.lx_songs_hint);
            updateButtons();
        } else if (id == R.id.btn_lx_songs_close) {
            finish();
        }
    }

    @Override
    public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
        if (downloading || coverDownloading || position < 0 || position >= entries.size()) {
            return;
        }
        if (!selecting) {
            statusView.setText(R.string.lx_songs_hint);
            return;
        }
        LxPlaylist.Entry entry = entries.get(position);
        if (!selectedKeys.remove(entry.key)) {
            selectedKeys.add(entry.key);
        }
        rebuildLabels();
        statusView.setText(getString(R.string.lx_songs_selected, selectedKeys.size()));
        updateButtons();
    }

    @Override
    public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
        if (downloading || coverDownloading || position < 0 || position >= entries.size()) {
            return false;
        }
        selecting = true;
        selectedKeys.add(entries.get(position).key);
        rebuildLabels();
        statusView.setText(getString(R.string.lx_songs_selected, selectedKeys.size()));
        updateButtons();
        return true;
    }

    private void toggleSelectAll() {
        if (selectedKeys.size() >= entries.size()) {
            selectedKeys.clear();
        } else {
            selectedKeys.clear();
            for (int i = 0; i < entries.size(); i++) {
                selectedKeys.add(entries.get(i).key);
            }
        }
        selecting = true;
        rebuildLabels();
        statusView.setText(getString(R.string.lx_songs_selected, selectedKeys.size()));
        updateButtons();
    }

    private void confirmDeleteSelected() {
        if (selectedKeys.isEmpty()) {
            Toast.makeText(this, R.string.lx_songs_select_required, Toast.LENGTH_SHORT).show();
            return;
        }
        final int count = selectedKeys.size();
        new AlertDialog.Builder(this)
                .setTitle(R.string.lx_songs_delete_title)
                .setMessage(getString(R.string.lx_songs_delete_message, count))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.lx_songs_delete_confirm,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                Set<String> keys = new HashSet<String>(selectedKeys);
                                int removed = LxPlaylist.removeEntries(
                                        LxPlaylistSongsActivity.this, playlistId, keys);
                                selectedKeys.clear();
                                selecting = false;
                                reload();
                                Toast.makeText(LxPlaylistSongsActivity.this,
                                        getString(R.string.lx_songs_deleted, removed),
                                        Toast.LENGTH_SHORT).show();
                            }
                        })
                .show();
    }

    private void chooseCoverResolution() {
        if (selectedKeys.isEmpty()) {
            Toast.makeText(this, R.string.lx_songs_select_required, Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.lx_songs_cover_title)
                .setItems(R.array.lx_cover_sizes, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which < 0 || which >= COVER_SIZES.length) {
                            return;
                        }
                        downloadSelectedCovers(COVER_SIZES[which]);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void downloadSelectedCovers(int size) {
        if (downloading || coverDownloading || selectedKeys.isEmpty()) {
            return;
        }
        coverQueue = new ArrayList<LxPlaylist.Entry>();
        for (int i = 0; i < entries.size(); i++) {
            LxPlaylist.Entry entry = entries.get(i);
            if (selectedKeys.contains(entry.key)) {
                coverQueue.add(entry);
            }
        }
        if (coverQueue.isEmpty()) {
            Toast.makeText(this, R.string.lx_songs_select_required, Toast.LENGTH_SHORT).show();
            return;
        }
        coverDownloading = true;
        coverIndex = 0;
        coverSuccess = 0;
        coverFailure = 0;
        coverResolution = size;
        updateButtons();
        downloadNextCover();
    }

    private void downloadNextCover() {
        if (coverIndex >= coverQueue.size()) {
            finishCoverDownload();
            return;
        }
        LxPlaylist.Entry entry = coverQueue.get(coverIndex);
        statusView.setText(getString(R.string.lx_songs_cover_progress,
                coverIndex + 1, coverQueue.size(), entry.title));
        new Thread(new CoverDownloadTask(entry, coverResolution)).start();
    }

    private final class CoverDownloadTask implements Runnable {
        private final LxPlaylist.Entry entry;
        private final int size;

        CoverDownloadTask(LxPlaylist.Entry entry, int size) {
            this.entry = entry;
            this.size = size;
        }

        @Override
        public void run() {
            String title = entry.title.length() == 0
                    ? getString(R.string.unknown_title) : entry.title;
            String artist = entry.artist.length() == 0
                    ? getString(R.string.unknown_artist) : entry.artist;
            String cacheKey = OnlineMedia.key(title, artist);
            String platform = LxMediaFetcher.platform(entry.source);
            boolean saved = false;
            if (cacheKey.length() > 0) {
                if (size == 0) {
                    for (int i = 0; i < ADAPTIVE_COVER_SIZES.length; i++) {
                        int candidate = ADAPTIVE_COVER_SIZES[i];
                        Bitmap bitmap = LxMediaFetcher.downloadCoverBitmapExact(
                                LxPlaylistSongsActivity.this, platform, entry.songId, candidate);
                        if (bitmap != null) {
                            saved = LocalCoverStore.save(LxPlaylistSongsActivity.this,
                                    cacheKey, bitmap, candidate);
                            if (saved) {
                                break;
                            }
                        }
                    }
                } else {
                    Bitmap bitmap = LxMediaFetcher.downloadCoverBitmap(
                            LxPlaylistSongsActivity.this, platform, entry.songId, size);
                    if (bitmap != null) {
                        saved = LocalCoverStore.save(LxPlaylistSongsActivity.this,
                                cacheKey, bitmap, size);
                    }
                }
            }
            mainHandler.post(new CoverDownloadResultTask(saved, cacheKey));
        }
    }

    private final class CoverDownloadResultTask implements Runnable {
        private final boolean saved;
        private final String cacheKey;

        CoverDownloadResultTask(boolean saved, String cacheKey) {
            this.saved = saved;
            this.cacheKey = cacheKey;
        }

        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (saved) {
                coverSuccess++;
                if (cacheKey != null && cacheKey.length() > 0) {
                    pendingCoverKeys.add(cacheKey);
                }
            } else {
                coverFailure++;
            }
            coverIndex++;
            if (coverIndex < coverQueue.size()) {
                downloadNextCover();
            } else {
                finishCoverDownload();
            }
        }
    }

    private void finishCoverDownload() {
        coverDownloading = false;
        updateButtons();
        reload();
        String message = getString(R.string.lx_songs_cover_done, coverSuccess, coverFailure);
        statusView.setText(message);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void showAddToPlaylistDialog() {
        if (selectedKeys.isEmpty() || downloading || coverDownloading) {
            Toast.makeText(this, R.string.lx_songs_select_required, Toast.LENGTH_SHORT).show();
            return;
        }
        final List<LxPlaylist.Playlist> targets = new ArrayList<LxPlaylist.Playlist>();
        List<LxPlaylist.Playlist> all = LxPlaylist.playlists(this);
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id != playlistId) {
                targets.add(all.get(i));
            }
        }
        if (targets.isEmpty()) {
            Toast.makeText(this, R.string.lx_songs_add_playlist_none, Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence[] items = new CharSequence[targets.size()];
        for (int i = 0; i < targets.size(); i++) {
            LxPlaylist.Playlist target = targets.get(i);
            items[i] = getString(R.string.lx_add_playlist_item, target.name, target.songCount());
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.lx_songs_add_playlist_title)
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which < 0 || which >= targets.size()) {
                            return;
                        }
                        addSelectedToPlaylist(targets.get(which));
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private List<LxPlaylist.Entry> selectedEntries() {
        List<LxPlaylist.Entry> result = new ArrayList<LxPlaylist.Entry>();
        for (int i = 0; i < entries.size(); i++) {
            if (selectedKeys.contains(entries.get(i).key)) result.add(entries.get(i));
        }
        return result;
    }

    private List<LxPlaylist.Entry> mvQueue = new ArrayList<LxPlaylist.Entry>();
    private int mvIndex;
    private int mvSuccess;
    private int mvFailure;

    private void downloadSelectedMv() {
        if (selectedKeys.isEmpty()) {
            Toast.makeText(this, R.string.lx_songs_select_required, Toast.LENGTH_SHORT).show();
            return;
        }
        mvQueue = selectedEntries();
        if (mvQueue.isEmpty()) return;
        mvDownloading = true;
        mvIndex = 0;
        mvSuccess = 0;
        mvFailure = 0;
        updateButtons();
        downloadNextMv();
    }

    private void downloadNextMv() {
        if (mvIndex >= mvQueue.size()) {
            mvDownloading = false;
            updateButtons();
            String message = getString(R.string.lx_songs_mv_done, mvSuccess, mvFailure);
            statusView.setText(message);
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            return;
        }
        final LxPlaylist.Entry entry = mvQueue.get(mvIndex);
        statusView.setText(getString(R.string.lx_songs_mv_searching,
                mvIndex + 1, mvQueue.size()));
        BiliApiHelper.search(this, entry.title, entry.artist,
                new BiliApiHelper.SearchCallback() {
                    @Override
                    public void onFinished(List<BiliApiHelper.MvItem> items, String error) {
                        if (isFinishing() || isDestroyed()) return;
                        if (error != null && error.length() > 0
                                || items == null || items.isEmpty()) {
                            mvFailure++;
                            mvIndex++;
                            downloadNextMv();
                            return;
                        }
                        BiliApiHelper.MvItem item = items.get(0);
                        statusView.setText(getString(R.string.lx_songs_mv_downloading,
                                entry.title));
                        BiliApiHelper.resolvePlayUrl(LxPlaylistSongsActivity.this, item.bvid,
                                new BiliApiHelper.PlayCallback() {
                                    @Override
                                    public void onFinished(String url, String msg) {
                                        if (isFinishing() || isDestroyed()) return;
                                        if (url == null || url.length() == 0) {
                                            mvFailure++;
                                            mvIndex++;
                                            downloadNextMv();
                                            return;
                                        }
                                        downloadMvFile(entry, url);
                                    }
                                });
                    }
                });
    }

    private void downloadMvFile(final LxPlaylist.Entry entry, final String url) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                try {
                    MvDownloader.download(LxPlaylistSongsActivity.this,
                            entry.title, entry.artist, url);
                    ok = true;
                } catch (Exception ignored) {
                }
                final boolean saved = ok;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (saved) mvSuccess++; else mvFailure++;
                        mvIndex++;
                        downloadNextMv();
                    }
                });
            }
        }).start();
    }

    private void addSelectedToPlaylist(LxPlaylist.Playlist target) {
        List<LxPlaylist.Entry> selected = new ArrayList<LxPlaylist.Entry>();
        for (int i = 0; i < entries.size(); i++) {
            LxPlaylist.Entry entry = entries.get(i);
            if (selectedKeys.contains(entry.key)) {
                selected.add(entry);
            }
        }
        int[] result = LxPlaylist.addSongsToPlaylist(this, target.id, selected);
        String message = getString(R.string.lx_songs_add_playlist_done,
                result[0], result[1], result[2]);
        if (result[3] > 0) {
            message = message + "；" + getString(R.string.lx_songs_add_playlist_full);
        }
        statusView.setText(message);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void downloadSelected() {
        if (selectedKeys.isEmpty()) {
            Toast.makeText(this, R.string.lx_songs_select_required, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!LxSource.hasSource(this)) {
            Toast.makeText(this, R.string.lx_songs_download_need_source,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (engine == null || !engineReady) {
            Toast.makeText(this, R.string.lx_songs_download_engine,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        downloadQueue = new ArrayList<LxPlaylist.Entry>();
        for (int i = 0; i < entries.size(); i++) {
            LxPlaylist.Entry entry = entries.get(i);
            if (selectedKeys.contains(entry.key) && !entry.isDownloaded()) {
                downloadQueue.add(entry);
            }
        }
        if (downloadQueue.isEmpty()) {
            Toast.makeText(this, R.string.lx_songs_download_none,
                    Toast.LENGTH_SHORT).show();
            return;
        }
        downloading = true;
        downloadIndex = 0;
        downloadSuccess = 0;
        downloadFailure = 0;
        updateButtons();
        resolveNextDownload();
    }

    private void resolveNextDownload() {
        if (downloadIndex >= downloadQueue.size()) {
            finishBatchDownload();
            return;
        }
        LxPlaylist.Entry entry = downloadQueue.get(downloadIndex);
        resolvingEntry = entry;
        retry128 = false;
        statusView.setText(getString(R.string.lx_songs_resolving_progress,
                downloadIndex + 1, downloadQueue.size(), entry.title));
        mainHandler.removeCallbacks(resolveTimeoutTask);
        mainHandler.postDelayed(resolveTimeoutTask, RESOLVE_TIMEOUT_MS);
        if (engine == null || !engineReady) {
            downloadFailure++;
            downloadIndex++;
            resolvingEntry = null;
            mainHandler.removeCallbacks(resolveTimeoutTask);
            resolveNextDownload();
            return;
        }
        String quality = PlayerPreferences.getLxQuality(this);
        String cached = LinkCache.get(this, entry.musicInfo, quality);
        if (cached.length() > 0) {
            mainHandler.removeCallbacks(resolveTimeoutTask);
            resolvingEntry = null;
            statusView.setText(getString(R.string.lx_songs_downloading_progress,
                    downloadIndex + 1, downloadQueue.size(), entry.title));
            new Thread(new DownloadTask(entry, cached)).start();
            return;
        }
        LxRouting.Route route = LxRouting.find(this, entry.artist, entry.title, entry.source);
        int wantedSource = route == null ? 0 : route.sourceIndex;
        if (wantedSource != appliedDownloadSourceIndex) {
            appliedDownloadSourceIndex = wantedSource;
            engine.startAt(wantedSource, true);
        }
        engine.resolve(entry.musicInfo, quality);
    }

    @Override
    public void onResolveResult(String url, String error) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        mainHandler.removeCallbacks(resolveTimeoutTask);
        LxPlaylist.Entry entry = resolvingEntry;
        resolvingEntry = null;
        if (entry == null) {
            return;
        }
        if (error != null && error.length() > 0) {
            if (retryResolve128(entry)) {
                return;
            }
            downloadFailure++;
            downloadIndex++;
            statusView.setText(getString(R.string.lx_songs_resolve_failed, error));
            resolveNextDownload();
            return;
        }
        if (url == null || url.length() == 0) {
            if (retryResolve128(entry)) {
                return;
            }
            downloadFailure++;
            downloadIndex++;
            statusView.setText(R.string.lx_songs_resolve_timeout);
            resolveNextDownload();
            return;
        }
        LinkCache.put(this, entry.musicInfo,
                PlayerPreferences.getLxQuality(this), url);
        statusView.setText(getString(R.string.lx_songs_downloading_progress,
                downloadIndex + 1, downloadQueue.size(), entry.title));
        new Thread(new DownloadTask(entry, url)).start();
    }

    /** 320k 解析失败时用同一首 128k 再试一次。 */
    private boolean retryResolve128(LxPlaylist.Entry entry) {
        if (retry128 || entry == null || engine == null || !engineReady) {
            return false;
        }
        String current = PlayerPreferences.getLxQuality(this);
        if ("128k".equals(current)) {
            return false;
        }
        retry128 = true;
        resolvingEntry = entry;
        statusView.setText(getString(R.string.lx_songs_resolving_progress,
                downloadIndex + 1, downloadQueue.size(), entry.title));
        mainHandler.removeCallbacks(resolveTimeoutTask);
        mainHandler.postDelayed(resolveTimeoutTask, RESOLVE_TIMEOUT_MS);
        engine.resolve(entry.musicInfo, "128k");
        return true;
    }

    private final class DownloadTask implements Runnable {
        private final LxPlaylist.Entry entry;
        private final String url;

        DownloadTask(LxPlaylist.Entry entry, String url) {
            this.entry = entry;
            this.url = url;
        }

        @Override
        public void run() {
            LxDownloader.Result result = null;
            String error = null;
            try {
                result = LxDownloader.download(LxPlaylistSongsActivity.this,
                        entry.title, entry.artist, entry.album, url,
                        new DownloadProgress(), playlistName);
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            boolean saved = false;
            if (result != null) {
                String uri = result.uri == null ? "" : result.uri.toString();
                String path = result.path == null ? "" : result.path;
                saved = LxPlaylist.setEntryLocal(LxPlaylistSongsActivity.this,
                        playlistId, entry.key, uri, path);
            }
            mainHandler.post(new DownloadResultTask(saved, error));
        }
    }

    private final class DownloadProgress implements LxDownloader.Progress {
        private long lastPercent = -1L;

        @Override
        public void onProgress(final long downloaded, final long total) {
            final int percent = total <= 0L ? -1 : (int) Math.min(100L, downloaded * 100L / total);
            if (percent == lastPercent) {
                return;
            }
            lastPercent = percent;
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (isFinishing() || isDestroyed() || !downloading) {
                        return;
                    }
                    if (percent >= 0) {
                        statusView.setText(getString(R.string.lx_songs_download_percent, percent));
                    }
                }
            });
        }
    }

    private final class DownloadResultTask implements Runnable {
        private final boolean saved;
        private final String error;

        DownloadResultTask(boolean saved, String error) {
            this.saved = saved;
            this.error = error;
        }

        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (saved) {
                downloadSuccess++;
            } else {
                downloadFailure++;
            }
            downloadIndex++;
            if (error != null && error.length() > 0) {
                statusView.setText(getString(R.string.lx_songs_download_failed, error));
            }
            reload();
            resolveNextDownload();
        }
    }

    private void finishBatchDownload() {
        downloading = false;
        resolvingEntry = null;
        mainHandler.removeCallbacks(resolveTimeoutTask);
        reload();
        String message = getString(R.string.lx_songs_download_done,
                downloadSuccess, downloadFailure);
        statusView.setText(message);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        updateButtons();
    }

    private final class ResolveTimeoutTask implements Runnable {
        @Override
        public void run() {
            if (resolvingEntry == null || !downloading) {
                return;
            }
            LxPlaylist.Entry entry = resolvingEntry;
            resolvingEntry = null;
            if (engine != null) engine.cancelPendingResolve();
            if (retryResolve128(entry)) {
                return;
            }
            downloadFailure++;
            downloadIndex++;
            statusView.setText(R.string.lx_songs_resolve_timeout);
            resolveNextDownload();
        }
    }

    private void restartEngine() {
        stopEngine();
        LxEngine created = new LxEngine(this, this);
        View view = created.createView();
        if (view != null) {
            webContainer.removeAllViews();
            webContainer.addView(view, new FrameLayout.LayoutParams(1, 1));
        }
        engine = created;
        engineReady = false;
        appliedSourceVersion = LxSource.version();
        statusView.setText(R.string.lx_engine_loading);
        created.start();
    }

    private void stopEngine() {
        LxEngine old = engine;
        engine = null;
        engineReady = false;
        if (webContainer != null) {
            webContainer.removeAllViews();
        }
        if (old != null) {
            old.release();
        }
    }

    @Override
    public void onEngineReady(boolean success, String message) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        engineReady = success;
        if (!success) {
            statusView.setText(message);
            return;
        }
        if (!downloading) {
            statusView.setText(entries.isEmpty()
                    ? getString(R.string.lx_songs_empty) : getString(R.string.lx_songs_hint));
        }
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

    private static Set<String> entryKeys(List<LxPlaylist.Entry> values) {
        Set<String> keys = new HashSet<String>();
        for (int i = 0; i < values.size(); i++) {
            keys.add(values.get(i).key);
        }
        return keys;
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        stopEngine();
        super.onDestroy();
    }
}
