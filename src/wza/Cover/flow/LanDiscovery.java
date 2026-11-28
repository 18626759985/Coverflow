package wza.Cover.flow;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 局域网里的服务器自动发现。
 *
 * <p>App 的账号页不再让用户手填 IP：这里拿到本机 Wi-Fi 的 IPv4 和子网前缀，
 * 对同一网段的每个地址尝试 {@code http://ip:8080/coverflow/api.php?action=ping}
 * （以及 80 端口），返回 JSON 里带 {@code CoverFlazw} 名字的就是我们的服务端。
 *
 * <p>为了快，254 个地址 × 2 个端口会并发探测（32 线程、单次 350ms 超时），
 * 一般 3-8 秒能出结果；同时会先试 127.0.0.1，App 和服务端在同一台手机上时瞬间命中。
 * 全程后台线程，回调也在后台线程，调用方自己 post 回主线程。
 */
public final class LanDiscovery {

    /** 回调都在后台线程。 */
    public interface Listener {
        void onProgress(int scanned, int total);

        void onFound(String apiUrl, JSONObject info);

        void onFinished(boolean found, String message);
    }

    /** KSWeb 默认 8080；再兜底试一次 80。 */
    private static final int[] PORTS = {8080, 80};
    private static final int THREADS = 32;
    private static final int CONNECT_TIMEOUT = 350;
    private static final int READ_TIMEOUT = 450;
    private static final long DEADLINE_MS = 12000L;

    private LanDiscovery() {
    }

    public static void start(final Context context, final Listener listener) {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                discover(context.getApplicationContext(), listener);
            }
        }, "coverflow-lan-discovery");
        thread.setDaemon(true);
        thread.start();
    }

    private static void discover(Context context, Listener listener) {
        List<String> hosts = candidateHosts(context);
        final int total = hosts.size() * PORTS.length;
        final AtomicInteger scanned = new AtomicInteger();
        final AtomicBoolean found = new AtomicBoolean(false);
        final AtomicReference<String> foundUrl = new AtomicReference<String>();
        final AtomicReference<JSONObject> foundInfo = new AtomicReference<JSONObject>();

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<?>> futures = new ArrayList<Future<?>>();
        for (final String host : hosts) {
            for (final int port : PORTS) {
                futures.add(pool.submit(new Runnable() {
                    @Override
                    public void run() {
                        if (found.get()) {
                            return;
                        }
                        String url = "http://" + host + ":" + port + "/coverflow/api.php";
                        JSONObject info = probe(url);
                        int done = scanned.incrementAndGet();
                        if (done % 16 == 0) {
                            listener.onProgress(done, total);
                        }
                        if (info != null && found.compareAndSet(false, true)) {
                            foundUrl.set(url);
                            foundInfo.set(info);
                        }
                    }
                }));
            }
        }
        pool.shutdown();

        long deadline = System.currentTimeMillis() + DEADLINE_MS;
        while (!pool.isTerminated() && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (!pool.isTerminated()) {
            pool.shutdownNow();
        }
        for (Future<?> future : futures) {
            future.cancel(true);
        }

        if (found.get() && foundUrl.get() != null) {
            listener.onFound(foundUrl.get(), foundInfo.get());
            listener.onFinished(true, "已找到服务器");
        } else {
            listener.onFinished(false,
                    "局域网里没有找到服务器：请确认旧手机已启动 KSWeb（Apache/PHP/MySQL），"
                            + "并且两台手机连在同一个 Wi-Fi；也可以手动填写地址");
        }
    }

    /** 127.0.0.1 + 本机所在 IPv4 网段的全部地址。 */
    private static List<String> candidateHosts(Context context) {
        List<String> hosts = new ArrayList<String>();
        hosts.add("127.0.0.1");
        try {
            ConnectivityManager manager =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (manager != null) {
                Network network = manager.getActiveNetwork();
                LinkProperties properties = network == null
                        ? null : manager.getLinkProperties(network);
                if (properties != null) {
                    for (LinkAddress link : properties.getLinkAddresses()) {
                        InetAddress address = link.getAddress();
                        if (!(address instanceof Inet4Address) || address.isLoopbackAddress()) {
                            continue;
                        }
                        addSubnet(hosts, address.getHostAddress(), link.getPrefixLength());
                    }
                }
            }
        } catch (Exception ignored) {
        }
        if (hosts.size() == 1) {
            return Collections.singletonList("127.0.0.1");
        }
        return hosts;
    }

    private static void addSubnet(List<String> hosts, String ip, int prefixLength) {
        int[] parts = new int[4];
        String[] split = ip.split("\\.");
        if (split.length != 4) {
            return;
        }
        for (int i = 0; i < 4; i++) {
            try {
                parts[i] = Integer.parseInt(split[i]);
            } catch (NumberFormatException e) {
                return;
            }
        }
        // 前缀小于 /24 时只扫本机所在的这个 /24，避免一次扫上千台设备
        String base = parts[0] + "." + parts[1] + "." + parts[2] + ".";
        for (int host = 1; host <= 254; host++) {
            String candidate = base + host;
            if (!hosts.contains(candidate)) {
                hosts.add(candidate);
            }
        }
    }

    /** 成功时返回服务器信息（必须是我们自己的接口），否则 null。 */
    private static JSONObject probe(String apiUrl) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(apiUrl + "?action=ping").openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT);
            connection.setReadTimeout(READ_TIMEOUT);
            connection.setRequestMethod("GET");
            connection.setRequestProperty("Accept", "application/json");
            connection.setInstanceFollowRedirects(false);
            if (connection.getResponseCode() != 200) {
                return null;
            }
            String text = new String(readAll(connection.getInputStream()), "UTF-8").trim();
            if (!text.startsWith("{")) {
                return null;
            }
            JSONObject json = new JSONObject(text);
            if (!json.optBoolean("ok", false)
                    || !json.optString("name", "").startsWith("CoverFlazw")) {
                return null;
            }
            return json;
        } catch (Exception e) {
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static byte[] readAll(InputStream input) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int read;
        while ((read = input.read(chunk)) > 0) {
            buffer.write(chunk, 0, read);
        }
        input.close();
        return buffer.toByteArray();
    }
}
