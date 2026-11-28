package wza.Cover.flow;

import android.media.MediaDataSource;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 在线音频分段数据源：按 MediaPlayer 实际读取位置发起 HTTP Range 请求，
 * 只缓存当前位置附近的分段，拖动进度条时从目标位置重新取段，不下载整首歌。
 */
final class SegmentMediaDataSource extends MediaDataSource {

    private static final int SEGMENT_SIZE = 128 * 1024;
    private static final int MAX_CACHED_SEGMENTS = 6;

    private final String url;
    private long size = -1L;
    private final LinkedHashMap<Long, byte[]> segments =
            new LinkedHashMap<Long, byte[]>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, byte[]> eldest) {
                    return size() > MAX_CACHED_SEGMENTS;
                }
            };
    private HttpURLConnection activeConnection;
    private boolean rangeSupported;
    private final ExecutorService prefetchExecutor = Executors.newSingleThreadExecutor();
    private final Set<Long> prefetching = new HashSet<Long>();

    SegmentMediaDataSource(String url) {
        this.url = url;
        this.size = probeSize(url);
    }

    @Override
    public synchronized int readAt(long position, byte[] buffer, int offset, int length) {
        if (buffer == null || length <= 0 || position < 0) return -1;
        if (size >= 0 && position >= size) return -1;
        long segmentStart = (position / SEGMENT_SIZE) * SEGMENT_SIZE;
        byte[] segment = segments.get(segmentStart);
        if (segment == null) {
            segment = fetch(segmentStart, SEGMENT_SIZE);
            if (segment == null || segment.length == 0) {
                // 长音频中途可能遇到瞬时网络失败；重试一次再判定 EOF。
                try { Thread.sleep(120L); } catch (InterruptedException ignored) {}
                segment = fetch(segmentStart, SEGMENT_SIZE);
            }
            if (segment == null || segment.length == 0) return -1;
            segments.put(segmentStart, segment);
            prefetch(segmentStart + SEGMENT_SIZE);
        }
        int within = (int) (position - segmentStart);
        if (within < 0 || within >= segment.length) return -1;
        int count = Math.min(length, segment.length - within);
        System.arraycopy(segment, within, buffer, offset, count);
        return count;
    }

    @Override
    public synchronized long getSize() {
        return size;
    }

    /** 服务器支持 Range 且能确定大小时才使用分段播放，否则调用方应回退普通直链。 */
    boolean isUsable() {
        return rangeSupported && size > 0L;
    }

    @Override
    public synchronized void close() {
        if (activeConnection != null) {
            try { activeConnection.disconnect(); } catch (Exception ignored) {}
            activeConnection = null;
        }
        segments.clear();
        prefetchExecutor.shutdownNow();
    }

    /** 后台预取下一段，避免播放到分段边界时等待网络请求。 */
    private void prefetch(final long start) {
        synchronized (this) {
            if (size >= 0 && start >= size) return;
            if (segments.containsKey(start) || prefetching.contains(start)) return;
            prefetching.add(start);
        }
        try {
            prefetchExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    byte[] data = fetch(start, SEGMENT_SIZE);
                    synchronized (SegmentMediaDataSource.this) {
                        prefetching.remove(start);
                        if (data != null && data.length > 0) {
                            segments.put(start, data);
                        }
                    }
                }
            });
        } catch (RuntimeException e) {
            synchronized (this) { prefetching.remove(start); }
        }
    }

    private long probeSize(String url) {
        // 先只取 2 字节：一次请求即可同时得到 Content-Range/Content-Length，
        // 避免先 HEAD 再 Range 的双重等待拖慢首次起播。
        HttpURLConnection connection = null;
        InputStream input = null;
        try {
            connection = open(url);
            connection.setRequestProperty("Range", "bytes=0-1");
            int status = connection.getResponseCode();
            if (status == 206 || status == 200) {
                String range = connection.getHeaderField("Content-Range");
                if (status == 206 && range != null) {
                    int slash = range.lastIndexOf('/');
                    if (slash >= 0) {
                        try {
                            long total = Long.parseLong(range.substring(slash + 1).trim());
                            if (total > 0) {
                                rangeSupported = true;
                                return total;
                            }
                        } catch (Exception ignored) {
                        }
                    }
                }
                long length = connection.getContentLengthLong();
                if (length > 0) return length;
            }
        } catch (Exception ignored) {
        } finally {
            if (input != null) try { input.close(); } catch (Exception ignored) {}
            if (connection != null) connection.disconnect();
        }
        return -1L;
    }

    private byte[] fetch(long start, int length) {
        HttpURLConnection connection = null;
        InputStream input = null;
        try {
            connection = open(url);
            long end = size > 0 ? Math.min(size - 1L, start + length - 1L)
                    : start + length - 1L;
            connection.setRequestProperty("Range", "bytes=" + start + "-" + end);
            int status = connection.getResponseCode();
            if (status != 206 && status != 200) return null;
            String contentRange = connection.getHeaderField("Content-Range");
            if (contentRange != null && size < 0) {
                int slash = contentRange.lastIndexOf('/');
                if (slash >= 0) {
                    try { size = Long.parseLong(contentRange.substring(slash + 1).trim()); }
                    catch (Exception ignored) {}
                }
            }
            input = connection.getInputStream();
            if (status == 200 && start > 0) {
                long skipped = 0L;
                while (skipped < start) {
                    long n = input.skip(start - skipped);
                    if (n <= 0) break;
                    skipped += n;
                }
                if (skipped < start) return null;
            }
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[16 * 1024];
            int total = 0;
            int read;
            while (total < length && (read = input.read(chunk, 0,
                    Math.min(chunk.length, length - total))) > 0) {
                buffer.write(chunk, 0, read);
                total += read;
            }
            return buffer.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            if (input != null) try { input.close(); } catch (Exception ignored) {}
            if (connection != null) {
                activeConnection = null;
                connection.disconnect();
            }
        }
    }

    private HttpURLConnection open(String url) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(6000);
        connection.setReadTimeout(10000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                        + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
        connection.setRequestProperty("Accept", "*/*");
        connection.setRequestProperty("Accept-Encoding", "identity");
        connection.setRequestProperty("Connection", "close");
        activeConnection = connection;
        return connection;
    }
}
