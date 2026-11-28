package wza.Cover.flow;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 「在线搜索（LX 音源）」二级界面。
 *
 * <p>流程与使用限制：</p>
 * <ol>
 *     <li><b>先选择音源</b>：点「选择音源文件」用系统文件选择器挑一个洛雪音乐的
 *         自定义音源 {@code .js} 脚本，脚本会被复制到应用内部存储。<b>不选也能用</b>：
 *         应用内置了一个默认音源（{@link LxSource}），用户脚本只是覆盖它；</li>
 *     <li><b>搜索</b>：先在上方下拉框选择<b>搜索平台</b>（聚合 / 网易云 / 酷我 / 酷狗 /
 *         QQ / 咪咕，选择会被记住），再输入歌名点「搜索」。LX 音源脚本协议里没有搜索动作
 *         （只有 {@code musicUrl / lyric / pic}），所以搜索由应用按所选平台完成
 *         （{@link LxOnlineSearch}，各平台接口见 {@link LxPlatformSearch}），
 *         音源脚本只负责把歌曲 id 换成播放地址 —— 因此<b>音源必须支持所选平台</b>；</li>
 *     <li><b>添加</b>：点某一条会向音源请求它的播放地址，成功后这首歌以在线曲目
 *         （{@code http(s)} 地址）加入待添加队列，返回播放器时自动并入播放列表。</li>
 *     <li><b>下载到本地</b>：<b>长按</b>某一条可以把它下载成真正的本地文件
 *         （{@code 音乐/CoverFlow}，见 {@link LxDownloader}），返回播放器后重扫曲库，
 *         这首歌就固定留在曲库里，不再是只存在于本次运行的在线曲目。</li>
 * </ol>
 *
 * <p>音源脚本由第三方提供，可用性取决于脚本本身；本项目只提供 LX 用户 API v2 的
 * 运行环境（{@code lx.request / on / send / utils}），脚本里若用到未实现的
 * 加密 / 压缩能力会明确报错而不是静默失败。</p>
 */
public class LxSearchActivity extends ThemedActivity
        implements LxEngine.Listener, View.OnClickListener,
        AdapterView.OnItemClickListener, AdapterView.OnItemLongClickListener,
        AdapterView.OnItemSelectedListener,
        TextWatcher {

    private static final int REQUEST_PICK_SOURCE = 41;
    /** 解析播放地址的等待上限：超时不至于让界面一直停在「正在解析」。 */
    private static final long RESOLVE_TIMEOUT_MS = 90000L;
    private static final String TAG = "LxSearch";
    /** 下载时请求的音质：跟随界面上的音质下拉框。 */
    private static final String[] QUALITY_CODES = {"128k", "320k", "flac", "flac24bit", "master"};

    /** 已解析出地址、等待并入播放列表的在线曲目（返回播放器时取走）。 */
    private static final List<Track> pendingTracks = new ArrayList<Track>();
    /** 在线曲目的 id 用负数，避免与 MediaStore 的本地 id 冲突。 */
    private static long nextOnlineId = -1L;
    /** 下载完成后请求播放器重扫曲库（新文件已经进媒体库，重扫后成为正式的本地曲目）。 */
    private static boolean pendingRescan;

    /** 取走待添加的在线曲目（取走后立即清空，避免重复添加）。 */
    public static List<Track> consumePendingTracks() {
        List<Track> copy = new ArrayList<Track>(pendingTracks);
        pendingTracks.clear();
        return copy;
    }

    /** 是否需要在回到播放器时重扫曲库（取走后立即清空）。 */
    public static boolean consumeRescanRequest() {
        boolean value = pendingRescan;
        pendingRescan = false;
        return value;
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    public static final String EXTRA_KEYWORD = "wza.Cover.flow.extra.LX_KEYWORD";
    public static final String EXTRA_PLATFORM = "wza.Cover.flow.extra.LX_PLATFORM";
    public static final String EXTRA_DOWNLOAD_QUALITY = "wza.Cover.flow.extra.LX_DOWNLOAD_QUALITY";

    private final List<LxSong> shownSongs = new ArrayList<LxSong>();
    private final List<String> labels = new ArrayList<String>();
    private final ResolveTimeoutTask resolveTimeoutTask = new ResolveTimeoutTask();
    /** 下载进度回调（后台线程 → 主线程节流上报）。 */
    private final DownloadProgress downloadProgress = new DownloadProgress();

    private TextView sourceNameText;
    private TextView statusText;
    private EditText searchInput;
    private Button searchButton;
    private ListView resultList;
    /** 搜索平台下拉框（聚合 / 网易云 / 酷我 / 酷狗 / QQ / 咪咕）。 */
    private Spinner platformSpinner;
    /** 音质下拉框（128k / 320k / FLAC），用于加入播放列表与下载。 */
    /** 当前选择的平台代号，取值见 {@link LxOnlineSearch#PLATFORM_CODES}。 */
    private String platform = LxOnlineSearch.PLATFORM_ALL;
    /** 当前选择的音质，取值见 {@link #QUALITY_CODES}。 */
    private String quality = "320k";
    private FrameLayout webContainer;
    private ArrayAdapter<String> adapter;

    private LxEngine engine;
    private int appliedSourceVersion;
    /** 进程内复用的搜索页音源引擎：首次打开加载一次，之后直接复用。 */
    private static LxEngine sharedEngine;
    private static int sharedEngineSourceVersion = -1;
    /** 正在解析播放地址的那一条；解析完成前忽略其它点击。 */
    private LxSong resolvingSong;
    private boolean resolving;
    /** 本次解析是为了下载（而不是加入播放列表）。 */
    private boolean downloadMode;
    /** 正在下载时忽略新的点击与长按。 */
    private boolean downloading;
    /** 刚取回封面/歌词的那首歌在 {@link OnlineMedia} 里的缓存键。 */
    private String pendingMediaKey;
    private boolean autoDownload;
    private boolean qualityFromLaunch;
    private LxSong pendingAutoDownload;
    /** 引擎尚未就绪时，用户点击的结果先排队，就绪后立即解析。 */
    private LxSong pendingResolveSong;
    private boolean pendingResolveDownload;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_lx_search);

        sourceNameText = (TextView) findViewById(R.id.lx_source_name);
        statusText = (TextView) findViewById(R.id.lx_status);
        searchInput = (EditText) findViewById(R.id.lx_search_input);
        searchButton = (Button) findViewById(R.id.btn_lx_search);
        resultList = (ListView) findViewById(R.id.lx_result_list);
        webContainer = (FrameLayout) findViewById(R.id.lx_web_container);

        adapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels);
        resultList.setAdapter(adapter);
        resultList.setOnItemClickListener(this);
        resultList.setOnItemLongClickListener(this);
        platformSpinner = (Spinner) findViewById(R.id.lx_platform_spinner);
        ArrayAdapter<CharSequence> platforms = ArrayAdapter.createFromResource(this,
                R.array.lx_platforms, android.R.layout.simple_spinner_item);
        platforms.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        platformSpinner.setAdapter(platforms);
        platform = PlayerPreferences.getLxPlatform(this);
        platformSpinner.setSelection(platformIndex(platform));

        quality = PlayerPreferences.getLxQuality(this);

        platformSpinner.setOnItemSelectedListener(this);
        findViewById(R.id.btn_lx_close).setOnClickListener(this);
        findViewById(R.id.btn_lx_game).setOnClickListener(this);
        searchButton.setOnClickListener(this);

        refreshSourceUi();
        if (LxSource.hasSource(this)) {
            restartEngine();
        }
        Intent launch = getIntent();
        String keyword = launch == null ? "" : launch.getStringExtra(EXTRA_KEYWORD);
        if (keyword != null && keyword.trim().length() > 0) {
            searchInput.setText(keyword.trim());
            searchInput.setSelection(searchInput.length());
            String downloadQuality = launch.getStringExtra(EXTRA_DOWNLOAD_QUALITY);
            if (downloadQuality != null && downloadQuality.length() > 0) {
                quality = PlayerPreferences.normalizeLxQualityValue(downloadQuality);
                qualityFromLaunch = true;
                autoDownload = true;
            }
            String launchPlatform = launch.getStringExtra(EXTRA_PLATFORM);
            if (launchPlatform != null && launchPlatform.length() > 0) {
                platform = LxOnlineSearch.normalize(launchPlatform);
                platformSpinner.setSelection(platformIndex(platform));
            }
            searchInput.post(new Runnable() {
                @Override
                public void run() {
                    doSearch();
                }
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!qualityFromLaunch) {
            quality = PlayerPreferences.getLxQuality(this);
        }
        if (LxSource.version() != appliedSourceVersion
                && !downloading && !resolving) {
            restartEngine();
        }
    }

    @Override
    public void onClick(View view) {
        int id = view.getId();
        if (id == R.id.btn_lx_search) {
            doSearch();
        } else if (id == R.id.btn_lx_game) {
            startActivity(new Intent(this, GameActivity.class));
        } else if (id == R.id.btn_lx_close) {
            finish();
        }
    }

    @Override
    public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
        if (downloading || resolving || position < 0 || position >= shownSongs.size()) {
            return;
        }
        if (engine == null || !engine.isReady()) {
            pendingResolveSong = shownSongs.get(position);
            pendingResolveDownload = false;
            statusText.setText(R.string.lx_engine_loading_short);
            if (engine == null) restartEngine();
            return;
        }
        LxSong song = shownSongs.get(position);
        // 封面与歌词不依赖播放地址：点击时就去平台接口取，解析失败也照样有封面 / 歌词
        prefetchMedia(song);
        beginResolve(song, false);
    }

    private void beginResolve(LxSong song, boolean download) {
        if (downloading || resolving || engine == null || !engine.isReady()) {
            return;
        }
        resolving = true;
        downloadMode = download;
        resolvingSong = song;
        statusText.setText(getString(R.string.lx_resolving, song.title));
        mainHandler.removeCallbacks(resolveTimeoutTask);
        mainHandler.postDelayed(resolveTimeoutTask, RESOLVE_TIMEOUT_MS);
        Log.d(TAG, "解析播放地址" + (download ? "（下载）" : "") + "：musicInfo="
                + song.musicInfo + " quality=" + quality);
        engine.resolve(song.musicInfo, quality);
    }

    @Override
    public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
        if (downloading || resolving || position < 0 || position >= shownSongs.size()) {
            return false;
        }
        showDownloadDialog(shownSongs.get(position));
        return true;
    }

    /** 长按一条结果：下载到本地，或添加到已导入/新建的歌单。 */
    private void showDownloadDialog(LxSong song) {
        CharSequence[] items = new CharSequence[] {
                getString(R.string.lx_download_confirm),
                getString(R.string.lx_add_to_playlist)
        };
        try {
            new AlertDialog.Builder(this)
                    .setTitle(getString(R.string.lx_song_actions_title, song.title))
                    .setItems(items, new SongActionListener(song))
                    .setNegativeButton(R.string.lx_download_cancel, null)
                    .show();
        } catch (Exception e) {
            statusText.setText(R.string.lx_download_no_engine);
        }
    }

    /** 添加到歌单：列出所有已导入歌单，最后一项是新建歌单。 */
    private void showAddToPlaylistDialog(LxSong song) {
        final List<LxPlaylist.Playlist> lists = LxPlaylist.playlists(this);
        CharSequence[] items = new CharSequence[lists.size() + 1];
        for (int i = 0; i < lists.size(); i++) {
            LxPlaylist.Playlist playlist = lists.get(i);
            items[i] = getString(R.string.lx_add_playlist_item,
                    playlist.name, playlist.songCount());
        }
        items[lists.size()] = getString(R.string.lx_add_playlist_new);
        new AlertDialog.Builder(this)
                .setTitle(R.string.lx_add_playlist_title)
                .setItems(items, new PlaylistPickListener(song, lists))
                .setNegativeButton(R.string.lx_download_cancel, null)
                .show();
    }

    /** 新建歌单并立即把长按的歌曲加进去。 */
    private void showNewPlaylistForSong(final LxSong song) {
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
                                        LxPlaylist.createEmptyPlaylist(LxSearchActivity.this, name);
                                if (playlist == null) {
                                    Toast.makeText(LxSearchActivity.this,
                                            R.string.lx_playlist_new_failed,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                addToPlaylist(song, playlist);
                            }
                        })
                .show();
    }

    /** 把歌曲写入歌单，并把结果提示给用户。 */
    private void addToPlaylist(LxSong song, LxPlaylist.Playlist playlist) {
        int result = LxPlaylist.addSongToPlaylist(this, playlist.id, song.info);
        if (result == LxPlaylist.ADD_RESULT_ADDED
                || result == LxPlaylist.ADD_RESULT_EXISTS) {
            PlayerPreferences.setPlaylistIncluded(this, true);
            PlayerPreferences.setPlaylistEnabled(this, playlist.id, true);
        }
        String message;
        if (result == LxPlaylist.ADD_RESULT_ADDED) {
            message = getString(R.string.lx_add_playlist_added, playlist.name);
        } else if (result == LxPlaylist.ADD_RESULT_EXISTS) {
            message = getString(R.string.lx_add_playlist_exists, playlist.name);
        } else if (result == LxPlaylist.ADD_RESULT_FULL) {
            message = getString(R.string.lx_add_playlist_full);
        } else {
            message = getString(R.string.lx_add_playlist_failed);
        }
        statusText.setText(message);
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    /** 开始下载：先让音源解析出高音质地址，解析成功后由 onResolveResult 接手。 */
    private void startDownload(LxSong song) {
        pendingAutoDownload = null;
        if (downloading || resolving) {
            return;
        }
        prefetchMedia(song);
        if (engine == null || !engine.isReady()) {
            pendingResolveSong = song;
            pendingResolveDownload = true;
            statusText.setText(R.string.lx_engine_loading_short);
            if (engine == null) restartEngine();
            return;
        }
        beginResolve(song, true);
    }

    // ------------------------------------------------------------------ 音源

    /** 选择音源文件：系统文件选择器（脚本会被复制到内部存储）。 */
    private void pickSource() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQUEST_PICK_SOURCE);
        } catch (Exception e) {
            statusText.setText(R.string.lx_source_no_picker);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_SOURCE || resultCode != RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        statusText.setText(R.string.lx_source_importing);
        new Thread(new ImportTask(uri)).start();
    }

    /** 音源文件变化后重启引擎（旧脚本与页面一起丢掉，避免状态混用）。 */
    private void restartEngine() {
        stopEngine();
        if (!LxSource.hasSource(this)) {
            return;
        }
        int sourceVersion = LxSource.version();
        LxEngine created;
        if (sharedEngine != null && !sharedEngine.isReleased()
                && sharedEngineSourceVersion == sourceVersion) {
            created = sharedEngine;
        } else {
            if (sharedEngine != null) {
                sharedEngine.release();
            }
            created = new LxEngine(getApplicationContext(), this);
            sharedEngine = created;
            sharedEngineSourceVersion = sourceVersion;
        }
        created.setListener(this);
        View view = created.createView();
        if (view != null) {
            webContainer.removeAllViews();
            webContainer.addView(view, new FrameLayout.LayoutParams(1, 1));
        }
        engine = created;
        appliedSourceVersion = sourceVersion;
        if (created.isReady()) {
            onEngineReady(true, getString(R.string.lx_engine_ready));
            return;
        }
        statusText.setText(R.string.lx_engine_loading_short);
        // 搜索不依赖音源脚本，打开页面即可搜索；引擎在后台加载，点结果时再等解析。
        searchButton.setEnabled(LxSource.hasSource(this));
        created.start();
    }

    private void stopEngine() {
        if (engine != null) {
            engine.setListener(null);
        }
        engine = null;
        if (webContainer != null) {
            webContainer.removeAllViews();
        }
        searchButton.setEnabled(false);
    }

    /** 刷新音源摘要与搜索按钮可用状态。 */
    private void refreshSourceUi() {
        boolean has = LxSource.hasSource(this);
        if (has) {
            sourceNameText.setText(getString(R.string.lx_source_current,
                    LxSource.sourceName(this), formatSize(LxSource.sourceSize(this))));
        } else {
            sourceNameText.setText(R.string.lx_source_none);
        }
        // 没选音源时直接禁用搜索，避免用户以为「点了没反应」
        if (searchButton != null) {
            searchButton.setEnabled(has);
        }
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return (bytes / 1024L) + " KB";
        }
        return String.format(java.util.Locale.US, "%.1f MB", bytes / 1024d / 1024d);
    }

    // ------------------------------------------------------------------ 搜索

    private void doSearch() {
        String keyword = searchInput.getText().toString().trim();
        if (keyword.length() == 0) {
            statusText.setText(R.string.lx_search_need_keyword);
            return;
        }
        if (!LxSource.hasSource(this)) {
            statusText.setText(R.string.lx_source_required);
            return;
        }
        searchButton.setEnabled(false);
        statusText.setText(getString(R.string.lx_searching_platform,
                LxOnlineSearch.label(this, platform), keyword));
        // LX 音源脚本没有搜索动作：搜索由应用按所选平台完成，拿到歌曲 id 后再交给音源换地址
        new Thread(new OnlineSearchTask(keyword, platform)).start();
    }

    @Override
    public void onEngineReady(boolean success, String message) {
        // 搜索不依赖脚本：只要选了音源就能搜，脚本只负责解析播放地址
        searchButton.setEnabled(LxSource.hasSource(this));
        statusText.setText(success ? getString(R.string.lx_engine_ready) : message);
        if (success && pendingAutoDownload != null && !resolving && !downloading) {
            LxSong song = pendingAutoDownload;
            pendingAutoDownload = null;
            startDownload(song);
        }
        if (success && pendingResolveSong != null && !resolving && !downloading) {
            LxSong song = pendingResolveSong;
            boolean download = pendingResolveDownload;
            pendingResolveSong = null;
            pendingResolveDownload = false;
            if (download) startDownload(song);
            else beginResolve(song, false);
        }
    }

    @Override
    public void onSearchResult(String json) {
        try {
            JSONObject root = new JSONObject(json == null ? "{}" : json);
            if (root.optBoolean("ok")) {
                applyResults(extractList(root), null);
            } else {
                applyResults(null, root.optString("error", ""));
            }
        } catch (Exception e) {
            applyResults(null, String.valueOf(e.getMessage()));
        }
    }

    /**
     * 把搜索结果填进列表（{@code error} 非空时只显示错误）。
     *
     * <p>内置搜索与音源脚本的搜索结果都走这里，列表行为保持一致。</p>
     */
    private void applyResults(JSONArray list, String error) {
        searchButton.setEnabled(LxSource.hasSource(this));
        shownSongs.clear();
        labels.clear();
        String message;
        if (error != null && error.length() > 0) {
            message = getString(R.string.lx_search_failed, error);
        } else {
            int count = list == null ? 0 : list.length();
            for (int i = 0; i < count; i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                LxSong song = new LxSong(item);
                String artist = song.artist == null ? "" : song.artist;
                boolean jay = artist.contains("周杰伦") || artist.contains("周杰倫")
                        || artist.toLowerCase(java.util.Locale.US).contains("jay chou");
                if (jay) {
                    String source = song.source == null ? "" : song.source.toLowerCase(java.util.Locale.US);
                    if ("wy".equals(source) || "netease".equals(source)
                            || LxSong.isSuspiciousVersion(song.title, song.album)) {
                        continue;
                    }
                }
                shownSongs.add(song);
                labels.add(song.label(this));
            }
            if (shownSongs.isEmpty()) {
                message = getString(R.string.lx_search_empty);
            } else {
                message = getString(R.string.lx_search_count, shownSongs.size());
            }
        }
        adapter.notifyDataSetChanged();
        resultList.setVisibility(labels.isEmpty() ? View.GONE : View.VISIBLE);
        statusText.setText(message);
        if (autoDownload && !shownSongs.isEmpty()) {
            autoDownload = false;
            pendingAutoDownload = shownSongs.get(0);
            if (engine != null && engine.isReady()) {
                LxSong song = pendingAutoDownload;
                pendingAutoDownload = null;
                startDownload(song);
            }
        }
    }

    /** 音源的返回结构有两种：{@code {list:[...]}} 或直接一个数组。 */
    private static JSONArray extractList(JSONObject root) {
        Object data = root.opt("data");
        if (data instanceof JSONObject) {
            return ((JSONObject) data).optJSONArray("list");
        }
        if (data instanceof JSONArray) {
            return (JSONArray) data;
        }
        return root.optJSONArray("list");
    }

    @Override
    public void onResolveResult(String url, String error) {
        mainHandler.removeCallbacks(resolveTimeoutTask);
        resolving = false;
        LxSong song = resolvingSong;
        resolvingSong = null;
        boolean forDownload = downloadMode;
        downloadMode = false;
        if (error != null && error.length() > 0) {
            statusText.setText(getString(R.string.lx_resolve_failed, error));
            return;
        }
        if (song == null) {
            return;
        }
        if (url == null || url.length() == 0) {
            statusText.setText(R.string.lx_resolve_empty);
            return;
        }
        // 无论加入播放列表还是下载，都顺手取回封面与歌词（在线歌曲没有本地标签可读）
        prefetchMedia(song);
        if (forDownload) {
            // 长按下载：拿到地址后交给后台线程写文件
            startDownloadTask(song, url);
            return;
        }
        Track track = buildTrack(song, url);
        if (track == null) {
            statusText.setText(R.string.lx_resolve_bad_url);
            return;
        }
        // 同一首歌（同一个播放地址）不重复加入
        String target = track.uri.toString();
        for (int i = 0; i < pendingTracks.size(); i++) {
            if (target.equals(pendingTracks.get(i).uri.toString())) {
                statusText.setText(getString(R.string.lx_added_repeat, track.title));
                return;
            }
        }
        pendingTracks.add(track);
        statusText.setText(getString(R.string.lx_added, track.title, pendingTracks.size()));
    }

    /**
     * 顺手取回这首歌的封面与歌词（音源协议的 {@code pic} / {@code lyric} 动作）。
     *
     * <p>在线歌曲没有本地文件，所以先问音源脚本；脚本没有实现这两个动作时
     * （随应用内置的音源就是如此），再由 {@link LxMediaFetcher} 直接查平台接口。
     * 取回后统一存进 {@link OnlineMedia}，之后封面与歌词就像本地曲目一样显示。</p>
     */
    private void prefetchMedia(LxSong song) {
        if (song == null) {
            return;
        }
        // 与 buildTrack() 用同一套兜底文案，保证缓存键与播放列表里的曲目一致
        String title = song.title.length() == 0 ? getString(R.string.unknown_title) : song.title;
        String artist = song.artist.length() == 0 ? getString(R.string.unknown_artist) : song.artist;
        String cacheKey = OnlineMedia.key(title, artist);
        if (cacheKey.length() == 0) {
            return;
        }
        pendingMediaKey = cacheKey;
        if (engine != null && engine.isReady()) {
            if (!OnlineMedia.hasCover(cacheKey)) {
                engine.requestPic(song.info);
            }
            if (!OnlineMedia.hasLyric(cacheKey)) {
                engine.requestLyric(song.info);
            }
        }
        // 音源脚本没有实现 pic / lyric 时（内置音源就是如此），直接查平台接口
        LxMediaFetcher.fetch(this, song.platform(), song.info, cacheKey);
    }

    /** 音源返回封面地址：交给 OnlineMedia 后台下载（失败就继续用占位封面）。 */
    @Override
    public void onPicResult(String url, String error) {
        String cacheKey = pendingMediaKey;
        if (cacheKey == null || cacheKey.length() == 0) {
            return;
        }
        if (url == null || url.length() == 0) {
            return;
        }
        OnlineMedia.requestPicture(cacheKey, url);
    }

    /** 音源返回歌词文本：存进缓存，播放时就能显示（含逐字与双语）。 */
    @Override
    public void onLyricResult(String text, String error) {
        String cacheKey = pendingMediaKey;
        if (cacheKey == null || cacheKey.length() == 0) {
            return;
        }
        if (text == null || text.trim().length() == 0) {
            return;
        }
        OnlineMedia.putLyricText(cacheKey, text);
    }

    /** 把一条在线歌曲变成播放列表里的曲目（id 为负数，{@code online = true}）。 */
    private Track buildTrack(LxSong song, String url) {
        Uri uri;
        try {
            uri = Uri.parse(url);
        } catch (Exception e) {
            return null;
        }
        if (uri.getScheme() == null) {
            return null;
        }
        long id = nextOnlineId--;
        String title = song.title.length() == 0 ? getString(R.string.unknown_title) : song.title;
        String artist = song.artist.length() == 0 ? getString(R.string.unknown_artist) : song.artist;
        return new Track(id, title, artist, song.album, -1L, song.durationMs, uri,
                getString(R.string.lx_online_folder), true);
    }

    /** 用户切换搜索平台：记住选择，并清掉上一平台的结果，避免混在一起。 */
    @Override
    public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
        String code = platformAt(position);
        if (code.equals(platform)) {
            return;
        }
        platform = code;
        PlayerPreferences.setLxPlatform(this, code);
        shownSongs.clear();
        labels.clear();
        adapter.notifyDataSetChanged();
        resultList.setVisibility(View.GONE);
        statusText.setText(R.string.lx_platform_hint);
    }
    @Override
    public void onNothingSelected(AdapterView<?> parent) {
    }
    /** 下拉框第 position 项对应的平台代号。 */
    private static String platformAt(int position) {
        if (position < 0 || position >= LxOnlineSearch.PLATFORM_CODES.length) {
            return LxOnlineSearch.PLATFORM_ALL;
        }
        return LxOnlineSearch.PLATFORM_CODES[position];
    }
    /** 平台代号在下拉框里的位置（找不到时回到聚合搜索）。 */
    private static int platformIndex(String code) {
        String normalized = LxOnlineSearch.normalize(code);
        for (int i = 0; i < LxOnlineSearch.PLATFORM_CODES.length; i++) {
            if (LxOnlineSearch.PLATFORM_CODES[i].equals(normalized)) {
                return i;
            }
        }
        return 0;
    }

    /** 音质下拉框第 position 项对应的代号。 */
    private static String qualityAt(int position) {
        if (position < 0 || position >= QUALITY_CODES.length) {
            return "320k";
        }
        return QUALITY_CODES[position];
    }

    /** 音质代号在下拉框里的位置（找不到时回到 320k）。 */
    private static int qualityIndex(String code) {
        for (int i = 0; i < QUALITY_CODES.length; i++) {
            if (QUALITY_CODES[i].equals(code)) {
                return i;
            }
        }
        return 1;
    }
    @Override
    public void beforeTextChanged(CharSequence text, int start, int count, int after) {
    }

    @Override
    public void onTextChanged(CharSequence text, int start, int before, int count) {
    }

    /** 启动后台下载：把解析出来的地址写成 音乐/CoverFlow 下的本地文件。 */
    private void startDownloadTask(LxSong song, String url) {
        downloading = true;
        resolving = false;
        resolvingSong = null;
        searchButton.setEnabled(false);
        statusText.setText(getString(R.string.lx_downloading, song.title));
        new Thread(new DownloadTask(song, url)).start();
    }

    /** 只写进应用私有目录（旧系统无写权限）时，把文件包装成可直接播放的曲目。 */
    private Track buildLocalTrack(LxSong song, File file) {
        if (file == null) {
            return null;
        }
        String title = song.title.length() == 0 ? file.getName() : song.title;
        String artist = song.artist.length() == 0 ? getString(R.string.unknown_artist) : song.artist;
        return new Track(nextOnlineId--, title, artist, song.album, -1L, song.durationMs,
                Uri.fromFile(file), getString(R.string.lx_download_folder), true);
    }

    @Override
    public void afterTextChanged(Editable text) {
        // 输入框内容变化时不自动搜索（音源请求有配额），把按钮交还给用户
        if (searchInput != null && searchButton != null && engine != null && engine.isReady()) {
            searchButton.setEnabled(true);
        }
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        stopEngine();
        super.onDestroy();
    }

    /** 内置在线搜索（后台线程）：LX 音源脚本没有搜索动作，搜索由应用自己完成。 */
    private final class OnlineSearchTask implements Runnable {
        private final String keyword;
        private final String platformCode;

        OnlineSearchTask(String keyword, String platformCode) {
            this.keyword = keyword;
            this.platformCode = platformCode;
        }

        @Override
        public void run() {
            JSONArray list = null;
            String error = null;
            try {
                list = LxOnlineSearch.search(LxSearchActivity.this, platformCode, keyword, 1);
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            mainHandler.post(new OnlineSearchResultTask(list, error));
        }
    }

    private final class OnlineSearchResultTask implements Runnable {
        private final JSONArray list;
        private final String error;

        OnlineSearchResultTask(JSONArray list, String error) {
            this.list = list;
            this.error = error;
        }

        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            applyResults(list, error);
        }
    }

    /** 后台复制音源文件（可能是网盘上的大文件，不放在主线程）。 */
    private final class ImportTask implements Runnable {
        private final Uri uri;

        ImportTask(Uri uri) {
            this.uri = uri;
        }

        @Override
        public void run() {
            String error = LxSource.importFrom(LxSearchActivity.this, uri);
            mainHandler.post(new ImportResultTask(error));
        }
    }

    private final class ImportResultTask implements Runnable {
        private final String error;

        ImportResultTask(String error) {
            this.error = error;
        }

        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (error != null) {
                statusText.setText(getString(R.string.lx_source_import_failed, error));
                refreshSourceUi();
                return;
            }
            shownSongs.clear();
            labels.clear();
            adapter.notifyDataSetChanged();
            resultList.setVisibility(View.GONE);
            refreshSourceUi();
            restartEngine();
        }
    }

    /** 长按菜单回调：第 0 项下载到本地，第 1 项添加到歌单。 */
    private final class SongActionListener implements DialogInterface.OnClickListener {
        private final LxSong song;

        SongActionListener(LxSong song) {
            this.song = song;
        }

        @Override
        public void onClick(DialogInterface dialog, int which) {
            if (which == 0) {
                startDownload(song);
            } else if (which == 1) {
                showAddToPlaylistDialog(song);
            }
        }
    }

    /** 歌单选择回调：最后一项（下标 == lists.size()）是新建歌单。 */
    private final class PlaylistPickListener implements DialogInterface.OnClickListener {
        private final LxSong song;
        private final List<LxPlaylist.Playlist> lists;

        PlaylistPickListener(LxSong song, List<LxPlaylist.Playlist> lists) {
            this.song = song;
            this.lists = lists;
        }

        @Override
        public void onClick(DialogInterface dialog, int which) {
            if (which >= 0 && which < lists.size()) {
                addToPlaylist(song, lists.get(which));
            } else if (which == lists.size()) {
                showNewPlaylistForSong(song);
            }
        }
    }

    /** 后台下载任务：写文件只在后台线程进行，进度与结果都回到主线程。 */
    private final class DownloadTask implements Runnable {
        private final LxSong song;
        private final String url;

        DownloadTask(LxSong song, String url) {
            this.song = song;
            this.url = url;
        }

        @Override
        public void run() {
            LxDownloader.Result result = null;
            String error = null;
            try {
                result = LxDownloader.download(LxSearchActivity.this,
                        song.title, song.artist, song.album, url, downloadProgress);
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            // 即使界面在下载期间被关闭，也要记得让播放器重扫一次曲库
            if (result != null && result.file == null) {
                pendingRescan = true;
            }
            mainHandler.post(new DownloadResultTask(song, result, error));
        }
    }

    /** 下载进度（后台线程调用）：按块节流后再投递到主线程刷新状态文字。 */
    private final class DownloadProgress implements LxDownloader.Progress {
        private long lastPosted;

        @Override
        public void onProgress(long downloaded, long total) {
            boolean finished = total > 0L && downloaded >= total;
            if (!finished && downloaded - lastPosted < 512L * 1024L) {
                return;
            }
            lastPosted = downloaded;
            mainHandler.post(new DownloadProgressTask(downloaded, total));
        }
    }

    private final class DownloadProgressTask implements Runnable {
        private final long downloaded;
        private final long total;

        DownloadProgressTask(long downloaded, long total) {
            this.downloaded = downloaded;
            this.total = total;
        }

        @Override
        public void run() {
            if (isFinishing() || isDestroyed() || !downloading) {
                return;
            }
            if (total > 0L) {
                int percent = (int) Math.min(100L, downloaded * 100L / total);
                statusText.setText(getString(R.string.lx_download_progress, percent));
            } else {
                statusText.setText(getString(R.string.lx_download_progress_unknown,
                        formatSize(downloaded)));
            }
        }
    }

    private final class DownloadResultTask implements Runnable {
        private final LxSong song;
        private final LxDownloader.Result result;
        private final String error;

        DownloadResultTask(LxSong song, LxDownloader.Result result, String error) {
            this.song = song;
            this.result = result;
            this.error = error;
        }

        @Override
        public void run() {
            downloading = false;
            if (isFinishing() || isDestroyed()) {
                return;
            }
            searchButton.setEnabled(LxSource.hasSource(LxSearchActivity.this));
            if (error != null) {
                statusText.setText(getString(R.string.lx_download_failed, error));
                return;
            }
            String location = result == null ? "" : result.location;
            if (result != null && result.file != null) {
                // 文件只写进了应用私有目录：直接加进播放列表，否则系统媒体库看不到它
                Track track = buildLocalTrack(song, result.file);
                if (track != null) {
                    pendingTracks.add(track);
                }
                statusText.setText(getString(R.string.lx_download_done_private, location));
                return;
            }
            // 已进入媒体库：让播放器重扫曲库，这首歌会成为正式的本地曲目
            pendingRescan = true;
            statusText.setText(getString(R.string.lx_download_done, location));
        }
    }

    private final class ResolveTimeoutTask implements Runnable {
        @Override
        public void run() {
            if (!resolving) {
                return;
            }
            resolving = false;
            resolvingSong = null;
            downloadMode = false;
            statusText.setText(R.string.lx_resolve_timeout);
        }
    }
}
