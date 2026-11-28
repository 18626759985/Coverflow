package wza.Cover.flow;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 音源检测：用 5 个平台的样本歌曲，逐个测试音源声明的最高两档音质。
 */
public class LxSourceDetectActivity extends ThemedActivity
        implements LxEngine.Listener, View.OnClickListener {

    public static final String EXTRA_INDEX = "source_index";
    public static final String EXTRA_UPDATE = "source_update";

    private static final String[] PLATFORM_CODES = {
            LxOnlineSearch.PLATFORM_WY,
            LxOnlineSearch.PLATFORM_KW,
            LxOnlineSearch.PLATFORM_KG,
            LxOnlineSearch.PLATFORM_TX,
            LxOnlineSearch.PLATFORM_MG
    };
    private static final String[] SEARCH_KEYWORDS = {"晴天", "周杰伦"};

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService searchExecutor = Executors.newSingleThreadExecutor();
    private final List<QualitySpec> qualities = new ArrayList<QualitySpec>();
    private final List<PlatformResult> platforms = new ArrayList<PlatformResult>();
    private final ResolveTimeoutTask resolveTimeoutTask = new ResolveTimeoutTask();

    private LxEngine engine;
    private FrameLayout webContainer;
    private TextView statusView;
    private ProgressBar progressView;
    private LinearLayout resultsView;
    private int completedTests;
    private int totalTests;
    private int platformIndex;
    private int qualityIndex;
    private LxSong sampleSong;
    private long testStartMs;
    private boolean testRunning;
    private boolean finished;

    private static final class QualitySpec {
        final String code;
        final String label;

        QualitySpec(String code, String label) {
            this.code = code;
            this.label = label;
        }
    }

    private static final class QualityResult {
        final QualitySpec quality;
        final TextView status;

        QualityResult(QualitySpec quality, TextView status) {
            this.quality = quality;
            this.status = status;
        }
    }

    private static final class PlatformResult {
        final String code;
        final String name;
        final TextView summary;
        final List<QualityResult> rows = new ArrayList<QualityResult>();

        PlatformResult(String code, String name, TextView summary) {
            this.code = code;
            this.name = name;
            this.summary = summary;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_lx_source_detect);

        int index = getIntent().getIntExtra(EXTRA_INDEX, 0);
        LxSource.Source source = LxSource.get(this, index);
        if (source == null) {
            finish();
            return;
        }
        boolean updateMode = getIntent().getBooleanExtra(EXTRA_UPDATE, false);
        if (updateMode) {
            ((TextView) findViewById(R.id.lx_detect_title))
                    .setText(R.string.lx_detect_update_title);
        }
        webContainer = new FrameLayout(this);
        webContainer.setVisibility(View.INVISIBLE);
        addContentView(webContainer, new FrameLayout.LayoutParams(dp(1), dp(1)));

        ((TextView) findViewById(R.id.lx_detect_source))
                .setText(getString(R.string.lx_detect_source_label, source.name));
        statusView = (TextView) findViewById(R.id.lx_detect_status);
        progressView = (ProgressBar) findViewById(R.id.lx_detect_progress);
        resultsView = (LinearLayout) findViewById(R.id.lx_detect_results);
        findViewById(R.id.btn_lx_detect_close).setOnClickListener(this);

        collectDeclaredQualities(LxSource.readSource(this, index));
        buildPlatformCards();
        totalTests = platforms.size() * qualities.size();
        progressView.setMax(Math.max(1, totalTests));
        progressView.setProgress(0);
        statusView.setText(R.string.lx_detect_loading);

        engine = new LxEngine(this, this);
        WebView view = engine.createView();
        if (view != null) {
            webContainer.addView(view, new FrameLayout.LayoutParams(dp(1), dp(1)));
        }
        engine.startAt(index, false);
    }

    private void collectDeclaredQualities(String source) {
        String text = source == null ? "" : source.toLowerCase(java.util.Locale.ROOT);
        if (text.contains("flac") || text.contains("lossless")) {
            qualities.add(new QualitySpec("flac", "无损 FLAC"));
        }
        if (text.contains("320k") || text.contains("320")) {
            qualities.add(new QualitySpec("320k", "极高 320k"));
        }
        if (text.contains("128k") || text.contains("128")) {
            qualities.add(new QualitySpec("128k", "标准 128k"));
        }
        if (qualities.isEmpty()) {
            qualities.add(new QualitySpec("320k", "极高 320k"));
            qualities.add(new QualitySpec("128k", "标准 128k"));
        }
        while (qualities.size() > 2) {
            qualities.remove(qualities.size() - 1);
        }
    }

    private void buildPlatformCards() {
        resultsView.removeAllViews();
        platforms.clear();
        int cardBg = PlayerPreferences.getDesignStyle(this)
                == PlayerPreferences.DESIGN_STYLE_LIQUID_GLASS
                ? R.drawable.bg_glass_card : R.drawable.bg_md3_card;
        for (String code : PLATFORM_CODES) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(cardBg);
            card.setPadding(dp(16), dp(13), dp(16), dp(13));
            LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardParams.bottomMargin = dp(10);
            resultsView.addView(card, cardParams);

            LinearLayout header = new LinearLayout(this);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(header, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView name = new TextView(this);
            name.setText(LxOnlineSearch.label(this, code));
            name.setTextColor(getColor(R.color.md3_text_primary));
            name.setTextSize(16f);
            name.setTypeface(name.getTypeface(), android.graphics.Typeface.BOLD);
            header.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView summary = new TextView(this);
            summary.setText(R.string.lx_detect_waiting);
            summary.setTextColor(getColor(R.color.md3_text_secondary));
            summary.setTextSize(12f);
            header.addView(summary);

            PlatformResult result = new PlatformResult(
                    code, LxOnlineSearch.label(this, code), summary);
            for (QualitySpec quality : qualities) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(0, dp(10), 0, 0);
                card.addView(row);

                TextView label = new TextView(this);
                label.setText(quality.label);
                label.setTextColor(getColor(R.color.md3_text_primary));
                label.setTextSize(14f);
                row.addView(label);

                TextView status = new TextView(this);
                status.setText(R.string.lx_detect_waiting);
                status.setTextColor(getColor(R.color.md3_text_secondary));
                status.setTextSize(12f);
                status.setPadding(0, dp(3), 0, 0);
                row.addView(status);
                result.rows.add(new QualityResult(quality, status));
            }
            platforms.add(result);
        }
    }

    @Override
    public void onEngineReady(boolean success, String message) {
        if (isFinishing() || isDestroyed() || finished) {
            return;
        }
        if (!success) {
            failAll(message);
            return;
        }
        statusView.setText(R.string.lx_detect_loading);
        startPlatform(0);
    }

    private void startPlatform(int index) {
        platformIndex = index;
        if (platformIndex >= platforms.size()) {
            finishDetection();
            return;
        }
        final PlatformResult platform = platforms.get(platformIndex);
        platform.summary.setText(R.string.lx_detect_searching);
        statusView.setText(getString(R.string.lx_detect_platform_progress,
                platform.name, platformIndex + 1, platforms.size()));
        searchExecutor.execute(new Runnable() {
            @Override
            public void run() {
                JSONObject found = null;
                String error = null;
                for (String keyword : SEARCH_KEYWORDS) {
                    try {
                        JSONArray list = LxOnlineSearch.search(
                                LxSourceDetectActivity.this, platform.code, keyword, 1);
                        if (list != null && list.length() > 0) {
                            found = list.optJSONObject(0);
                            if (found != null) {
                                break;
                            }
                        }
                    } catch (Exception e) {
                        error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    }
                }
                final JSONObject result = found;
                final String searchError = error;
                mainHandler.post(new SampleResultTask(platform, result, searchError));
            }
        });
    }

    private final class SampleResultTask implements Runnable {
        private final PlatformResult platform;
        private final JSONObject sample;
        private final String error;

        SampleResultTask(PlatformResult platform, JSONObject sample, String error) {
            this.platform = platform;
            this.sample = sample;
            this.error = error;
        }

        @Override
        public void run() {
            if (finished || isFinishing() || isDestroyed()) {
                return;
            }
            if (sample == null) {
                String text = error == null
                        ? getString(R.string.lx_detect_search_failed) : error;
                for (QualityResult row : platform.rows) {
                    row.status.setText(getString(R.string.lx_detect_failure, text));
                    completedTests++;
                }
                platform.summary.setText(R.string.lx_detect_search_failed);
                progressView.setProgress(completedTests);
                startPlatform(platformIndex + 1);
                return;
            }
            sampleSong = new LxSong(sample);
            qualityIndex = 0;
            beginQuality();
        }
    }

    private void beginQuality() {
        if (finished || isFinishing() || isDestroyed()) {
            return;
        }
        if (qualityIndex >= qualities.size()) {
            startPlatform(platformIndex + 1);
            return;
        }
        final PlatformResult platform = platforms.get(platformIndex);
        final QualitySpec quality = qualities.get(qualityIndex);
        QualityResult row = platform.rows.get(qualityIndex);
        row.status.setText(R.string.lx_detect_testing);
        platform.summary.setText(getString(R.string.lx_detect_platform_testing,
                qualityIndex + 1, qualities.size()));
        statusView.setText(getString(R.string.lx_detect_platform_progress,
                platform.name, platformIndex + 1, platforms.size()));
        testRunning = true;
        testStartMs = SystemClock.elapsedRealtime();
        mainHandler.removeCallbacks(resolveTimeoutTask);
        mainHandler.postDelayed(resolveTimeoutTask, 15000L);
        engine.resolve(sampleSong.musicInfo, quality.code);
    }

    @Override
    public void onResolveResult(String url, String error) {
        if (!testRunning || finished || isFinishing() || isDestroyed()) {
            return;
        }
        testRunning = false;
        mainHandler.removeCallbacks(resolveTimeoutTask);
        long elapsed = SystemClock.elapsedRealtime() - testStartMs;
        PlatformResult platform = platforms.get(platformIndex);
        QualityResult row = platform.rows.get(qualityIndex);
        if (url != null && url.length() > 0) {
            row.status.setText(getString(R.string.lx_detect_success_time,
                    elapsed / 1000f));
        } else {
            row.status.setText(getString(R.string.lx_detect_failure,
                    error == null || error.length() == 0
                            ? getString(R.string.lx_detect_empty_url) : error));
        }
        completedTests++;
        progressView.setProgress(completedTests);
        qualityIndex++;
        beginQuality();
    }

    private final class ResolveTimeoutTask implements Runnable {
        @Override
        public void run() {
            if (!testRunning || finished || isFinishing() || isDestroyed()) {
                return;
            }
            testRunning = false;
            if (engine != null) {
                engine.cancelPendingResolve();
            }
            PlatformResult platform = platforms.get(platformIndex);
            QualityResult row = platform.rows.get(qualityIndex);
            row.status.setText(getString(R.string.lx_detect_failure,
                    getString(R.string.lx_detect_timeout)));
            completedTests++;
            progressView.setProgress(completedTests);
            qualityIndex++;
            beginQuality();
        }
    }

    private void failAll(String message) {
        finished = true;
        statusView.setText(getString(R.string.lx_detect_failed,
                message == null ? "" : message));
        String text = getString(R.string.lx_detect_failure,
                message == null ? "" : message);
        for (PlatformResult platform : platforms) {
            platform.summary.setText(R.string.lx_detect_fail);
            for (QualityResult row : platform.rows) {
                row.status.setText(text);
            }
        }
    }

    private void finishDetection() {
        finished = true;
        progressView.setProgress(totalTests);
        statusView.setText(getString(R.string.lx_detect_done, completedTests, totalTests));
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

    @Override
    public void onClick(View view) {
        if (view.getId() == R.id.btn_lx_detect_close) {
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        finished = true;
        mainHandler.removeCallbacksAndMessages(null);
        searchExecutor.shutdownNow();
        if (engine != null) {
            engine.release();
            engine = null;
        }
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
