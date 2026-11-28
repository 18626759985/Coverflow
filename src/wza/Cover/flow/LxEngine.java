package wza.Cover.flow;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Locale;

/**
 * LX 音源脚本的运行引擎。
 */
public final class LxEngine implements LxBridge.Host {

    public interface Listener {
        void onEngineReady(boolean success, String message);
        void onSearchResult(String json);
        void onResolveResult(String url, String error);
        void onPicResult(String url, String error);
        void onLyricResult(String text, String error);
    }

    /** 解析失败原因：版权 / VIP 受限。 */
    public static final int ERROR_VERIFY = 1;
    /** 解析失败原因：网络异常或接口全部失效。 */
    public static final int ERROR_NETWORK = 2;
    /** 解析失败原因：音源脚本不支持该平台或该操作。 */
    public static final int ERROR_SCRIPT = 3;

    private static final String BASE_URL = "https://lx.local/";
    private static final int STATE_IDLE = 0;
    private static final int STATE_LOADING = 1;
    private static final int STATE_READY = 2;
    private static final int STATE_FAILED = 3;
    public static final int PAGE_SIZE = 30;
    private static final long RESOLVE_TIMEOUT_MS = 5000L;
    private static String cachedShim;

    private final Context context;
    private Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ProbeCallback probeCallback = new ProbeCallback();

    private WebView webView;
    private int state = STATE_IDLE;
    private boolean released;
    private int sourceIndex;
    private int sourceCount = 1;
    private boolean fallbackEnabled = true;
    private JSONObject pendingResolve;
    private String pendingQuality;
    private int resolveGeneration;
    private final Runnable resolveTimeoutTask = new ResolveTimeoutTask();
    private int probeRetries;

    public LxEngine(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public boolean isReleased() {
        return released;
    }

    /**
     * 把音源返回的错误文本归类，用于给出更准确的提示。
     */
    public static int classifyError(String message) {
        if (message == null) {
            return ERROR_NETWORK;
        }
        String text = message.toLowerCase(Locale.ROOT);
        if (text.contains("vip") || text.contains("付费") || text.contains("版权")) {
            return ERROR_VERIFY;
        }
        if (text.contains("不支持的音乐源") || text.contains("不支持操作") || text.contains("脚本")) {
            return ERROR_SCRIPT;
        }
        return ERROR_NETWORK;
    }

    public WebView createView() {
        if (released) return null;
        if (webView != null) return webView;
        webView = new WebView(context);
        webView.setBackgroundColor(0x00000000);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkImage(true);
        settings.setSupportZoom(false);
        webView.addJavascriptInterface(new LxBridge(this), "LxNative");
        webView.setWebViewClient(new ShimClient());
        return webView;
    }

    public void start() {
        sourceCount = Math.max(1, LxSource.count(context));
        if (sourceIndex < 0 || sourceIndex >= sourceCount) {
            sourceIndex = 0;
        }
        if (!isUsableSource(sourceIndex)) {
            int enabled = findUsableSource(-1);
            if (enabled >= 0) sourceIndex = enabled;
        }
        startCurrentSource();
    }

    private boolean isUsableSource(int index) {
        return index >= 0 && index < sourceCount
                && LxSource.isEnabled(context, index)
                && !LxSource.isCooling(context, index);
    }

    /** 从 start 之后开始循环查找可用音源；-1 表示从列表开头找。 */
    private int findUsableSource(int start) {
        for (int i = 1; i <= sourceCount; i++) {
            int index = Math.floorMod(start + i, sourceCount);
            if (isUsableSource(index)) return index;
        }
        return -1;
    }

    /** 指定起始音源；检测页面用它逐个检测，不自动回退。 */
    public void startAt(int index, boolean allowFallback) {
        sourceIndex = Math.max(0, index);
        fallbackEnabled = allowFallback;
        if (!allowFallback) {
            sourceCount = Math.max(1, LxSource.count(context));
            startCurrentSource();
            return;
        }
        start();
    }

    private void startCurrentSource() {
        if (released) return;
        WebView view = createView();
        if (view == null) return;
        state = STATE_LOADING;
        probeRetries = 0;
        String shim = readShim();
        if (shim == null) {
            fail(context.getString(R.string.lx_error_engine));
            return;
        }
        view.loadDataWithBaseURL(BASE_URL, shim, "text/html", "UTF-8", null);
    }

    public boolean isReady() {
        return state == STATE_READY;
    }

    public void search(String keyword, int page, int limit) {
        if (released || webView == null || state != STATE_READY) return;
        String script = "window.__lxSearch(" + JSONObject.quote(keyword) + "," + page + "," + limit + ");";
        webView.evaluateJavascript(script, null);
    }

    public void resolve(JSONObject musicInfo, String quality) {
        pendingResolve = musicInfo == null ? new JSONObject() : musicInfo;
        pendingQuality = quality;
        resolveGeneration++;
        mainHandler.removeCallbacks(resolveTimeoutTask);
        resolvePendingInternal();
    }

    private void resolvePendingInternal() {
        if (released || webView == null || state != STATE_READY || pendingResolve == null) return;
        String script = "__lxResolve(" + JSONObject.quote(pendingResolve.toString())
                + "," + JSONObject.quote(pendingQuality == null ? "320k" : pendingQuality) + ");";
        webView.evaluateJavascript(script, null);
        final int generation = resolveGeneration;
        mainHandler.removeCallbacks(resolveTimeoutTask);
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (released || generation != resolveGeneration || pendingResolve == null) return;
                LxSource.recordFailure(context, sourceIndex);
                tryNextSource(context.getString(R.string.lx_resolve_timeout));
            }
        }, RESOLVE_TIMEOUT_MS);
    }

    /** 取消当前解析请求：超时后忽略迟到的脚本回调。 */
    public void cancelPendingResolve() {
        pendingResolve = null;
        pendingQuality = null;
        resolveGeneration++;
        mainHandler.removeCallbacks(resolveTimeoutTask);
    }

    public void requestPic(JSONObject musicInfo) {
        String json = musicInfo == null ? "{}" : musicInfo.toString();
        evalReady("__lxPic(" + JSONObject.quote(json) + ");");
    }

    public void requestLyric(JSONObject musicInfo) {
        String json = musicInfo == null ? "{}" : musicInfo.toString();
        evalReady("__lxLyric(" + JSONObject.quote(json) + ");");
    }

    private void evalReady(String script) {
        if (released || webView == null || state != STATE_READY) return;
        webView.evaluateJavascript(script, null);
    }

    public void release() {
        released = true;
        state = STATE_IDLE;
        mainHandler.removeCallbacksAndMessages(null);
        mainHandler.removeCallbacks(resolveTimeoutTask);
        if (webView != null) {
            try {
                webView.removeJavascriptInterface("LxNative");
                webView.loadUrl("about:blank");
                webView.destroy();
            } catch (Exception ignored) {}
            webView = null;
        }
    }

    private void fail(String message) {
        state = STATE_FAILED;
        if (pendingResolve != null) {
            pendingResolve = null;
            pendingQuality = null;
            if (listener != null) listener.onResolveResult("", message);
            return;
        }
        if (listener != null) listener.onEngineReady(false, message);
    }

    /** 当前音源不可用时，按列表顺序切换到下一个；全部失败才回调。 */
    private void tryNextSource(String message) {
        if (fallbackEnabled) {
            int next = findUsableSource(sourceIndex);
            if (next >= 0 && next != sourceIndex) {
                sourceIndex = next;
                startCurrentSource();
                return;
            }
        }
        fail(message);
    }

    private void injectSource() {
        if (released || webView == null || state != STATE_LOADING) return;
        if (!LxSource.isEnabled(context, sourceIndex)) {
            tryNextSource(context.getString(R.string.lx_source_disabled));
            return;
        }
        String source = LxSource.readSource(context, sourceIndex);
        if (source == null || source.trim().length() == 0) {
            tryNextSource(context.getString(R.string.lx_error_no_source));
            return;
        }
        String script = "try {\n" + source
                + "\n} catch (e) { console.error('LX source init error', e); }\n"
                + ";(window.__lxProbe ? window.__lxProbe() : 'none');";
        webView.evaluateJavascript(script, probeCallback);
    }

    private String readShim() {
        if (cachedShim != null) return cachedShim;
        InputStream stream = null;
        try {
            stream = context.getResources().openRawResource(R.raw.lx_shim);
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            while (true) {
                int read = stream.read(chunk);
                if (read <= 0) break;
                buffer.write(chunk, 0, read);
            }
            cachedShim = new String(buffer.toByteArray(), "UTF-8");
            return cachedShim;
        } catch (Exception e) {
            return null;
        } finally {
            if (stream != null) try { stream.close(); } catch (Exception ignored) {}
        }
    }

    @Override
    public void onSearchFromScript(String json) {
        mainHandler.post(new HostSearchTask(json));
    }

    @Override
    public void onResolveFromScript(String url, String error) {
        mainHandler.post(new HostResolveTask(url, error));
    }

    @Override
    public void onPicFromScript(String url, String error) {
        mainHandler.post(new HostPicTask(url, error));
    }

    @Override
    public void onLyricFromScript(String text, String error) {
        mainHandler.post(new HostLyricTask(text, error));
    }

    private final class ShimClient extends WebViewClient {
        @Override
        public void onPageFinished(WebView view, String url) {
            injectSource();
        }
    }

    private final class ProbeCallback implements ValueCallback<String> {
        @Override
        public void onReceiveValue(String value) {
            if (released) return;
            boolean ok = value != null && value.indexOf("ok") >= 0 && value.indexOf("none") < 0;
            if (ok) {
                state = STATE_READY;
                if (pendingResolve == null && listener != null) {
                    listener.onEngineReady(true, context.getString(R.string.lx_engine_ready));
                }
                resolvePendingInternal();
            } else {
                if (probeRetries < 2) {
                    probeRetries++;
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (released || webView == null || state != STATE_LOADING) return;
                            webView.evaluateJavascript(
                                    "(window.__lxProbe ? window.__lxProbe() : 'none');",
                                    ProbeCallback.this);
                        }
                    }, 250L * probeRetries);
                    return;
                }
                LxSource.recordFailure(context, sourceIndex);
                tryNextSource(context.getString(R.string.lx_error_no_handler));
            }
        }
    }

    private final class ResolveTimeoutTask implements Runnable {
        @Override
        public void run() {
            if (released || pendingResolve == null) return;
            tryNextSource(context.getString(R.string.lx_resolve_timeout));
        }
    }

    private final class HostSearchTask implements Runnable {
        private final String json;
        HostSearchTask(String json) { this.json = json; }
        @Override public void run() { if (!released && listener != null) listener.onSearchResult(json); }
    }

    private final class HostResolveTask implements Runnable {
        private final String url;
        private final String error;
        HostResolveTask(String url, String error) { this.url = url; this.error = error; }
        @Override public void run() {
            if (released) return;
            if (pendingResolve == null) return;
            if (url == null || url.length() == 0) {
                LxSource.recordFailure(context, sourceIndex);
                if (pendingResolve != null && fallbackEnabled) {
                    int next = findUsableSource(sourceIndex);
                    if (next >= 0 && next != sourceIndex) {
                        sourceIndex = next;
                        startCurrentSource();
                        return;
                    }
                }
            } else {
                LxSource.clearFailures(context, sourceIndex);
            }
            if (pendingResolve != null) pendingResolve = null;
            pendingQuality = null;
            if (listener != null) listener.onResolveResult(url, error);
        }
    }

    private final class HostPicTask implements Runnable {
        private final String url;
        private final String error;
        HostPicTask(String url, String error) { this.url = url; this.error = error; }
        @Override public void run() { if (!released && listener != null) listener.onPicResult(url, error); }
    }

    private final class HostLyricTask implements Runnable {
        private final String text;
        private final String error;
        HostLyricTask(String text, String error) { this.text = text; this.error = error; }
        @Override public void run() { if (!released && listener != null) listener.onLyricResult(text, error); }
    }
}