package wza.Cover.flow;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 专辑歌曲封面流：从评论界面的专辑图标进入。
 */
public class AlbumSongsActivity extends ThemedActivity {

    public static final String EXTRA_ALBUM = "wza.Cover.flow.extra.ALBUM";
    public static final String EXTRA_ARTIST = "wza.Cover.flow.extra.ALBUM_ARTIST";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Track> tracks = new ArrayList<Track>();
    private CoverFlowView coverFlow;
    private TextView status;
    private String album;
    private String albumArtist = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        album = getIntent().getStringExtra(EXTRA_ALBUM);
        album = album == null ? "" : album.trim();
        albumArtist = getIntent().getStringExtra(EXTRA_ARTIST);
        if (albumArtist == null) albumArtist = "";
        if (album.length() == 0) {
            finish();
            return;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0D0D11);
        coverFlow = new CoverFlowView(this);
        coverFlow.setIos6Style(PlayerPreferences.getCoverFlowStyle(this)
                == PlayerPreferences.COVERFLOW_STYLE_IOS6);
        coverFlow.setIos6CardShape(PlayerPreferences.getIos6CardShape(this)
                == PlayerPreferences.IOS6_CARD_SHAPE_SQUARE);
        coverFlow.setCoverInfoEnabled(true);
        coverFlow.setGapScale(PlayerPreferences.spacingFactor(
                PlayerPreferences.getSpacingLevel(this)));
        coverFlow.setCardSizeScale(PlayerPreferences.cardSizeFactor(
                PlayerPreferences.getCardSizeLevel(this)));
        coverFlow.setCardTransparency(PlayerPreferences.getCardTransparency(this));
        coverFlow.setAnimationSpeedScale(PlayerPreferences.getAnimationSpeedFactor(this));
        coverFlow.setLiveCoverLoading(true);
        coverFlow.setStageColor(0xFF0D0D11);
        coverFlow.setOnItemClickListener(new CoverFlowView.OnItemClickListener() {
            @Override
            public void onItemClick(int index) {
                if (index < 0 || index >= tracks.size()) return;
                Track track = tracks.get(index);
                if (track.catalog) {
                    android.content.Intent intent = new android.content.Intent(
                            AlbumSongsActivity.this, LxSearchActivity.class);
                    intent.putExtra(LxSearchActivity.EXTRA_KEYWORD, track.title);
                    intent.putExtra(LxSearchActivity.EXTRA_PLATFORM, "wy");
                    startActivity(intent);
                    finish();
                    return;
                }
                SearchActivity.setPendingTrackId(track.id);
                finish();
            }
        });
        root.addView(coverFlow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(10), dp(16), dp(10));
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(0xCC17171C);
        barBg.setCornerRadius(dp(22));
        topBar.setBackground(barBg);

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextColor(Color.WHITE);
        back.setTextSize(32f);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription(getString(R.string.lx_sources_close));
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        topBar.addView(back, new LinearLayout.LayoutParams(dp(44), dp(48)));

        TextView title = new TextView(this);
        title.setText(getString(R.string.album_songs_title, album));
        title.setTextColor(Color.WHITE);
        title.setTextSize(18f);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        topBar.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        FrameLayout.LayoutParams barParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        barParams.leftMargin = dp(12);
        barParams.rightMargin = dp(12);
        barParams.topMargin = dp(12);
        root.addView(topBar, barParams);

        status = new TextView(this);
        status.setText(R.string.album_songs_loading);
        status.setTextColor(0xFFB8B8C0);
        status.setTextSize(13f);
        status.setGravity(Gravity.CENTER);
        root.addView(status, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        setContentView(root);
        new Thread(new LoadTask()).start();
    }

    private final class LoadTask implements Runnable {
        @Override
        public void run() {
            List<String> folders = PlayerPreferences.isFolderFilterEnabled(AlbumSongsActivity.this)
                    ? PlayerPreferences.getFolders(AlbumSongsActivity.this) : null;
            List<Track> found = new ArrayList<Track>();
            Set<String> seen = new HashSet<String>();
            append(found, MusicLibrary.scan(AlbumSongsActivity.this, folders), seen);
            append(found, MainActivity.onlineTracksSnapshot(), seen);
            if (PlayerPreferences.isPlaylistIncluded(AlbumSongsActivity.this)) {
                append(found, LxPlaylist.tracks(AlbumSongsActivity.this), seen);
            }
            List<LxSong> catalogSongs = AlbumCatalogResolver.loadCandidates(
                    AlbumSongsActivity.this, album, albumArtist);
            catalogSongs = AlbumCatalogResolver.calibrateBlocking(
                    AlbumSongsActivity.this, album, albumArtist, catalogSongs);
            List<Track> catalog = NeteaseCatalog.toTracks(AlbumSongsActivity.this,
                    catalogSongs);
            String cover = NeteaseCatalog.albumCoverUrl(album, albumArtist);
            if (cover.length() > 0) {
                for (Track track : catalog) {
                    OnlineMedia.requestPicture(OnlineMedia.key(track.title, track.artist), cover);
                }
            }
            appendCatalog(found, catalog);
            final List<Track> result = new ArrayList<Track>();
            String wanted = album.trim().toLowerCase(Locale.getDefault());
            for (Track track : found) {
                if (track.catalog) {
                    result.add(track);
                    continue;
                }
                if (track.album != null
                        && track.album.trim().toLowerCase(Locale.getDefault()).equals(wanted)) {
                    result.add(track);
                }
            }
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    tracks.clear();
                    tracks.addAll(result);
                    if (tracks.isEmpty()) {
                        status.setText(R.string.album_songs_empty);
                        return;
                    }
                    status.setVisibility(View.GONE);
                    coverFlow.setTracks(tracks);
                }
            });
        }

        private void appendCatalog(List<Track> target, List<Track> extra) {
            Set<String> keys = new HashSet<String>();
            for (Track track : target) {
                keys.add(key(track.title, track.artist));
            }
            for (Track track : extra) {
                if (keys.add(key(track.title, track.artist))) target.add(track);
            }
        }

        private String key(String title, String artist) {
            return (title == null ? "" : title.trim().toLowerCase(Locale.getDefault()))
                    + "|" + (artist == null ? "" : artist.trim().toLowerCase(Locale.getDefault()));
        }

        private void append(List<Track> target, List<Track> extra, Set<String> seen) {
            if (extra == null) return;
            for (Track track : extra) {
                String key = track.uri == null ? "" : track.uri.toString();
                if (key.length() > 0 && !seen.add(key)) continue;
                target.add(track);
            }
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
