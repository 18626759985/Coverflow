package wza.Cover.flow;

import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 「搜索歌曲」二级界面：在主界面普通模式下长按歌词打开。
 *
 * <p>曲库在后台线程扫描（与主界面使用同一套文件夹过滤设置），关键词变化时只在内存里过滤，
 * 因此输入即出结果。点击某一条会把该曲目的 {@code id} 记下来并关闭界面，
 * {@link MainActivity} 在 {@code onResume} 里取走后定位到它。
 *
 * <p>列表里除了本地曲库，还合并了本次运行期加入的在线歌曲与从 LX 歌单导入的歌曲，
 * 因此长按歌词搜索时可以直接跳到在线歌或歌单里的歌。
 *
 * <p>回传的是曲目 id 而不是下标：随机模式下主界面的播放列表顺序与扫描顺序不同，
 * 只有 id 才能稳定命中。
 */
public class SearchActivity extends ThemedActivity
        implements AdapterView.OnItemClickListener, View.OnClickListener {

    /**
     * 「没有选择」的哨兵值。
     *
     * <p>不能用 -1：LX 歌单导入的曲目与在线歌曲都用**负数 id**（例如
     * {@code -100000 - hash}），用 -1 当哨兵会把它们误判成「没有选择」，
     * 于是点击这类曲目后封面流不会跳转。</p>
     */
    public static final long NO_TRACK = Long.MIN_VALUE;
    public static final String EXTRA_ARTIST = "wza.Cover.flow.extra.ARTIST";

    /** 选中的曲目 id；{@link #NO_TRACK} 表示本次没有选择。 */
    private static long pendingTrackId = NO_TRACK;

    /** 只显示某位歌手的歌曲；空串表示普通搜索。 */
    private String artistFilter = "";

    /** 取走选中的曲目 id（取走后立即复位，避免重复定位）。 */
    public static long consumePendingTrackId() {
        long id = pendingTrackId;
        pendingTrackId = NO_TRACK;
        return id;
    }

    public static void setPendingTrackId(long id) {
        pendingTrackId = id;
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    /** 扫描出来的完整曲库（只读）。 */
    private final List<Track> allTracks = new ArrayList<Track>();
    /** 当前关键词命中的曲目，与 {@link #labels} 一一对应。 */
    private final List<Track> shownTracks = new ArrayList<Track>();
    private final List<String> labels = new ArrayList<String>();

    private EditText searchInput;
    private ListView resultList;
    private TextView searchStatus;
    private ArrayAdapter<String> adapter;
    /** 曲库是否已经读取完成：完成前不显示「没有匹配」，否则会误报「曲库为空」。 */
    private boolean loaded;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_search);
        artistFilter = getIntent().getStringExtra(EXTRA_ARTIST);
        if (artistFilter == null) artistFilter = "";
        artistFilter = artistFilter.trim();
        if (artistFilter.length() > 0) {
            ((TextView) findViewById(R.id.search_title)).setText(
                    getString(R.string.search_artist_title, artistFilter));
        }

        searchInput = (EditText) findViewById(R.id.search_input);
        resultList = (ListView) findViewById(R.id.search_list);
        searchStatus = (TextView) findViewById(R.id.search_status);

        adapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels);
        resultList.setAdapter(adapter);
        resultList.setOnItemClickListener(this);
        findViewById(R.id.btn_search_cancel).setOnClickListener(this);

        searchInput.addTextChangedListener(new QueryWatcher());

        new Thread(new LibraryScanTask()).start();
    }

    @Override
    public void onClick(View view) {
        if (view.getId() == R.id.btn_search_cancel) {
            finish();
        }
    }

    @Override
    public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
        if (position < 0 || position >= shownTracks.size()) {
            return;
        }
        Track track = shownTracks.get(position);
        if (track.catalog) {
            // 目录歌曲不在当前播放列表里：转到在线搜索，按歌名重新解析后加入。
            android.content.Intent intent = new android.content.Intent(this, LxSearchActivity.class);
            intent.putExtra(LxSearchActivity.EXTRA_KEYWORD, track.title);
            intent.putExtra(LxSearchActivity.EXTRA_PLATFORM, "wy");
            startActivity(intent);
            finish();
            return;
        }
        // 只记下 id 并关闭：定位由 MainActivity 在自己的播放列表里完成
        pendingTrackId = track.id;
        finish();
    }

    /** 后台扫描完成后回主线程：按当前关键词刷新列表。 */
    private void onLibraryLoaded(List<Track> found) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        allTracks.clear();
        allTracks.addAll(found);
        loaded = true;
        applyFilter(searchInput.getText().toString());
    }

    /** 按关键词过滤：标题 / 艺术家 / 专辑包含关键词即命中（忽略大小写）。 */
    private void applyFilter(String query) {
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.getDefault());
        shownTracks.clear();
        labels.clear();
        for (int i = 0; i < allTracks.size(); i++) {
            Track track = allTracks.get(i);
            if (!matchesArtist(track)) continue;
            if (needle.length() == 0 || matches(track, needle)) {
                shownTracks.add(track);
                labels.add(buildLabel(track));
            }
        }
        adapter.notifyDataSetChanged();
        resultList.setVisibility(labels.isEmpty() ? View.GONE : View.VISIBLE);
        if (!loaded) {
            searchStatus.setText(R.string.search_loading);
        } else if (allTracks.isEmpty()) {
            searchStatus.setText(R.string.search_empty_library);
        } else if (labels.isEmpty()) {
            searchStatus.setText(R.string.search_no_result);
        } else {
            searchStatus.setText(getString(R.string.search_result_count, labels.size()));
        }
    }

    /**
     * 把「本地曲库」之外的两类曲目也合并进来：本次运行期加入的在线歌曲，
     * 以及从 LX 歌单导入的歌曲。按 uri 去重，避免同一首歌出现两次。
     */
    private void collectExtraTracks(List<Track> found) {
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < found.size(); i++) {
            Uri uri = found.get(i).uri;
            if (uri != null) {
                seen.add(uri.toString());
            }
        }
        appendExtras(found, MainActivity.onlineTracksSnapshot(), seen);
        // 「在线歌单」开关关闭时，导入的歌单曲目也不列入搜索结果
        if (PlayerPreferences.isPlaylistIncluded(this)) {
            appendExtras(found, LxPlaylist.tracks(this), seen);
        }
    }

    /** 追加平台歌手目录；本地已有的同名同歌手歌曲不重复显示。 */
    private void appendCatalog(List<Track> target, List<Track> catalog) {
        Set<String> seen = new HashSet<String>();
        for (Track track : target) {
            seen.add(normalizeKey(track.title, track.artist));
        }
        for (Track track : catalog) {
            if (seen.add(normalizeKey(track.title, track.artist))) {
                target.add(track);
            }
        }
    }

    private static String normalizeKey(String title, String artist) {
        return (title == null ? "" : title.trim().toLowerCase(Locale.getDefault()))
                + "|" + (artist == null ? "" : artist.trim().toLowerCase(Locale.getDefault()));
    }

    /** 把 {@code extra} 里还没出现过的曲目追加到 {@code target}。 */
    private void appendExtras(List<Track> target, List<Track> extra, Set<String> seen) {
        if (extra == null) {
            return;
        }
        for (int i = 0; i < extra.size(); i++) {
            Track track = extra.get(i);
            String key = track.uri == null ? "" : track.uri.toString();
            if (key.length() > 0 && !seen.add(key)) {
                continue;
            }
            target.add(track);
        }
    }

    private boolean matchesArtist(Track track) {
        return artistFilter.length() == 0
                || contains(track.artist, artistFilter.toLowerCase(Locale.getDefault()));
    }

    private boolean matches(Track track, String needle) {
        return contains(track.title, needle)
                || contains(track.artist, needle)
                || contains(track.album, needle);
    }

    private static boolean contains(String value, String needle) {
        return value != null && value.toLowerCase(Locale.getDefault()).contains(needle);
    }

    /** 列表项文案：曲名 + 艺术家（艺术家缺失时用「未知艺术家」）。 */
    private String buildLabel(Track track) {
        String artist = (track.artist == null || track.artist.length() == 0)
                ? getString(R.string.unknown_artist) : track.artist;
        // 在线歌曲与歌单导入的歌曲标注来源，便于与本地曲目区分
        String source = "";
        if (track.catalog) {
            source = " · " + getString(R.string.search_source_online);
        } else if (track.imported) {
            source = " · " + getString(R.string.search_source_playlist);
        } else if (track.online) {
            source = " · " + getString(R.string.search_source_online);
        }
        return track.title + " · " + artist + source;
    }

    /** 关键词变化时立即刷新列表（过滤在内存里完成，很快，不需要防抖）。 */
    private final class QueryWatcher implements TextWatcher {
        @Override
        public void beforeTextChanged(CharSequence text, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence text, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable text) {
            applyFilter(text == null ? "" : text.toString());
        }
    }

    private final class LibraryScanTask implements Runnable {
        @Override
        public void run() {
            final List<Track> found = new ArrayList<Track>();
            int filter = PlayerPreferences.getSongFilter(SearchActivity.this);
            for (Track track : MusicLibrary.coverFlowTracks(SearchActivity.this)) {
                if (track.matchesSongFilter(SearchActivity.this, filter)) {
                    found.add(track);
                }
            }
            if (artistFilter.length() > 0) {
                appendCatalog(found, NeteaseCatalog.toTracks(SearchActivity.this,
                        NeteaseCatalog.artistSongs(artistFilter)));
            }
            mainHandler.post(new LibraryResultTask(found));
        }
    }

    private final class LibraryResultTask implements Runnable {
        private final List<Track> result;

        LibraryResultTask(List<Track> result) {
            this.result = result;
        }

        @Override
        public void run() {
            onLibraryLoaded(result);
        }
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
