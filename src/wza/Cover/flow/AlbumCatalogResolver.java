package wza.Cover.flow;

import android.content.Context;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** 专辑歌曲目录：多平台合并去重，并在配置 AI 时做一次准确性校准。 */
final class AlbumCatalogResolver {

    interface CalibrationCallback {
        void onCalibrated(List<LxSong> songs);
    }

    private AlbumCatalogResolver() {
    }

    static List<LxSong> loadCandidates(Context context, String album, String artist) {
        Map<String, LxSong> merged = new LinkedHashMap<String, LxSong>();
        List<LxSong> primary = NeteaseCatalog.albumSongs(album, artist);
        String canonical = "";
        for (LxSong song : primary) {
            add(merged, song);
            if (canonical.length() == 0 && song.album.length() > 0) canonical = song.album;
        }
        String wantedAlbum = normalize(album);
        String wantedCanonical = normalize(canonical);
        String wantedArtist = normalize(artist);

        String keyword = album + (artist.length() == 0 ? "" : " " + artist);
        String[] platforms = {
                LxOnlineSearch.PLATFORM_KG,
                LxOnlineSearch.PLATFORM_TX,
                LxOnlineSearch.PLATFORM_KW
        };
        for (String platform : platforms) {
            for (int page = 1; page <= 2; page++) {
                try {
                    org.json.JSONArray list = LxOnlineSearch.search(context, platform, keyword, page);
                    if (list == null || list.length() == 0) break;
                    for (int i = 0; i < list.length(); i++) {
                        org.json.JSONObject item = list.optJSONObject(i);
                        if (item == null) continue;
                        LxSong song = new LxSong(item);
                        if (song.title.length() == 0) continue;
                        if (wantedArtist.length() > 0 && song.artist.length() > 0
                                && normalize(song.artist).indexOf(wantedArtist) < 0) {
                            continue;
                        }
                        String candidateAlbum = normalize(song.album);
                        boolean albumMatches = candidateAlbum.length() > 0
                                && (candidateAlbum.equals(wantedAlbum)
                                        || candidateAlbum.equals(wantedCanonical)
                                        || candidateAlbum.contains(wantedAlbum)
                                        || wantedAlbum.contains(candidateAlbum));
                        boolean alreadyKnown = merged.containsKey(key(song));
                        if (albumMatches || alreadyKnown) add(merged, song);
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return new ArrayList<LxSong>(merged.values());
    }

    /** 阻塞式 AI 校准；没有 AI 或 AI 失败时返回原始候选列表。 */
    static List<LxSong> calibrateBlocking(Context context, String album, String artist,
                                          List<LxSong> candidates) {
        if (candidates.isEmpty() || !aiConfigured(context)) return candidates;
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<List<LxSong>> result =
                new AtomicReference<List<LxSong>>(candidates);
        calibrate(context, album, artist, candidates, new CalibrationCallback() {
            @Override
            public void onCalibrated(List<LxSong> songs) {
                result.set(songs);
                latch.countDown();
            }
        });
        try {
            latch.await(22L, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        List<LxSong> value = result.get();
        return value == null || value.isEmpty() ? candidates : value;
    }

    static void calibrate(Context context, String album, String artist,
                          List<LxSong> candidates, final CalibrationCallback callback) {
        if (candidates.isEmpty() || !aiConfigured(context)) {
            callback.onCalibrated(candidates);
            return;
        }
        StringBuilder prompt = new StringBuilder();
        prompt.append("你是音乐专辑资料校对员。目标专辑：《").append(album)
                .append("》");
        if (artist.length() > 0) prompt.append("，歌手：").append(artist);
        prompt.append("。请只保留确实属于该专辑的歌曲，排除翻唱、Live、DJ、其他专辑和错误匹配。\n候选：");
        for (int i = 0; i < candidates.size(); i++) {
            LxSong song = candidates.get(i);
            prompt.append("\n").append(i + 1).append(". ").append(song.title)
                    .append(" | 专辑：").append(song.album)
                    .append(" | 歌手：").append(song.artist);
        }
        prompt.append("\n只返回保留下来的编号 JSON 数组，例如 [1,2,3]，不要解释，不要添加候选外歌曲。");
        AiRecommendationClient.ask(context, prompt.toString(),
                new AiRecommendationClient.TextCallback() {
                    @Override
                    public void onFinished(String text, String error) {
                        if (error != null && error.length() > 0) {
                            callback.onCalibrated(candidates);
                            return;
                        }
                        List<LxSong> filtered = parseCalibration(text, candidates);
                        callback.onCalibrated(filtered.isEmpty() ? candidates : filtered);
                    }
                });
    }

    private static List<LxSong> parseCalibration(String text, List<LxSong> candidates) {
        List<LxSong> result = new ArrayList<LxSong>();
        if (text == null) return result;
        Set<Integer> seen = new HashSet<Integer>();
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("\\d+").matcher(text);
        while (matcher.find()) {
            try {
                int value = Integer.parseInt(matcher.group());
                if (value >= 1 && value <= candidates.size() && seen.add(value)) {
                    result.add(candidates.get(value - 1));
                }
            } catch (Exception ignored) {
            }
        }
        return result;
    }

    private static void add(Map<String, LxSong> merged, LxSong song) {
        if (song == null || song.title.length() == 0) return;
        String key = key(song);
        if (!merged.containsKey(key)) merged.put(key, song);
    }

    private static String key(LxSong song) {
        return normalize(song.title) + "|" + normalize(song.artist);
    }

    static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{Punct}，。！？、：；“”‘’（）《》【】…—]+", "");
    }

    private static boolean aiConfigured(Context context) {
        return PlayerPreferences.getAiApi(context).length() > 0
                && PlayerPreferences.getAiKey(context).length() > 0
                && PlayerPreferences.getAiModel(context).length() > 0;
    }
}
