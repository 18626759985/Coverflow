package wza.Cover.flow;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 网易云歌手作品 / 专辑曲目目录。用于评论界面的歌手、专辑图标，
 * 展示平台上的完整列表，而不是只展示当前播放列表。
 */
public final class NeteaseCatalog {

    private static final String BASE = "https://music.163.com";
    private static final int PAGE_SIZE = 100;
    private static final int MAX_ARTIST_SONGS = 1000;

    private NeteaseCatalog() {
    }

    public static List<LxSong> artistSongs(String artist) {
        List<LxSong> result = new ArrayList<LxSong>();
        String name = artist == null ? "" : artist.trim();
        if (name.length() == 0) return result;
        try {
            JSONObject search = getJson(BASE + "/api/search/get/web?type=100&limit=10&s="
                    + encode(name));
            JSONObject root = search == null ? null : search.optJSONObject("result");
            JSONArray artists = root == null ? null : root.optJSONArray("artists");
            if (artists == null) return result;
            long id = 0L;
            String best = "";
            for (int i = 0; i < artists.length(); i++) {
                JSONObject item = artists.optJSONObject(i);
                if (item == null) continue;
                String candidate = item.optString("name", "").trim();
                if (candidate.length() == 0) continue;
                if (best.length() == 0 || candidate.equalsIgnoreCase(name)) {
                    id = item.optLong("id", 0L);
                    best = candidate;
                    if (candidate.equalsIgnoreCase(name)) break;
                }
            }
            if (id == 0L) return result;
            for (int offset = 0; offset < MAX_ARTIST_SONGS; offset += PAGE_SIZE) {
                JSONObject page = getJson(BASE + "/api/v1/artist/songs?id=" + id
                        + "&limit=" + PAGE_SIZE + "&offset=" + offset + "&order=hot");
                JSONArray songs = page == null ? null : page.optJSONArray("songs");
                if (songs == null || songs.length() == 0) break;
                for (int i = 0; i < songs.length(); i++) {
                    LxSong song = song(songs.optJSONObject(i));
                    if (song != null) result.add(song);
                }
                if (songs.length() < PAGE_SIZE) break;
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    public static List<LxSong> albumSongs(String album, String artist) {
        List<LxSong> result = new ArrayList<LxSong>();
        String albumName = album == null ? "" : album.trim();
        if (albumName.length() == 0) return result;
        try {
            String keyword = albumName;
            if (artist != null && artist.trim().length() > 0) {
                keyword += " " + artist.trim();
            }
            JSONObject search = getJson(BASE + "/api/search/get/web?type=10&limit=10&s="
                    + encode(keyword));
            JSONObject root = search == null ? null : search.optJSONObject("result");
            JSONArray albums = root == null ? null : root.optJSONArray("albums");
            if (albums == null) return result;
            long id = 0L;
            int bestScore = -1;
            String wantedArtist = normalize(artist);
            for (int i = 0; i < albums.length(); i++) {
                JSONObject item = albums.optJSONObject(i);
                if (item == null) continue;
                String candidate = item.optString("name", "").trim();
                if (!candidate.equalsIgnoreCase(albumName)) continue;
                String candidateArtist = "";
                JSONObject artistObject = item.optJSONObject("artist");
                if (artistObject != null) candidateArtist = artistObject.optString("name", "");
                if (candidateArtist.length() == 0) {
                    JSONArray artistArray = item.optJSONArray("artists");
                    if (artistArray != null && artistArray.length() > 0) {
                        candidateArtist = artistArray.optJSONObject(0) == null ? ""
                                : artistArray.optJSONObject(0).optString("name", "");
                    }
                }
                int score = 1;
                if (wantedArtist.length() > 0) {
                    score = normalize(candidateArtist).contains(wantedArtist) ? 2 : 0;
                }
                if (score > bestScore) {
                    bestScore = score;
                    id = item.optLong("id", 0L);
                }
            }
            if (id == 0L) return result;
            JSONObject detail = getJson(BASE + "/api/v1/album/" + id);
            JSONArray songs = detail == null ? null : detail.optJSONArray("songs");
            if (songs == null) {
                JSONObject albumObject = detail == null ? null : detail.optJSONObject("album");
                songs = albumObject == null ? null : albumObject.optJSONArray("songs");
            }
            if (songs == null) return result;
            for (int i = 0; i < songs.length(); i++) {
                LxSong song = song(songs.optJSONObject(i));
                if (song != null) result.add(song);
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    public static String albumCoverUrl(String album, String artist) {
        String albumName = album == null ? "" : album.trim();
        if (albumName.length() == 0) return "";
        try {
            String keyword = albumName;
            if (artist != null && artist.trim().length() > 0) {
                keyword += " " + artist.trim();
            }
            JSONObject search = getJson(BASE + "/api/search/get/web?type=10&limit=10&s="
                    + encode(keyword));
            JSONObject root = search == null ? null : search.optJSONObject("result");
            JSONArray albums = root == null ? null : root.optJSONArray("albums");
            if (albums == null) return "";
            for (int i = 0; i < albums.length(); i++) {
                JSONObject item = albums.optJSONObject(i);
                if (item == null) continue;
                if (!item.optString("name", "").trim().equalsIgnoreCase(albumName)) continue;
                String pic = item.optString("picUrl", "");
                if (pic.length() == 0) pic = item.optString("blurPicUrl", "");
                if (pic.length() > 0) return pic;
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    /** 把目录歌曲转成可交给 CoverFlowView 的临时曲目；点击时再转到在线搜索。 */
    public static List<Track> toTracks(Context context, List<LxSong> songs) {
        List<Track> result = new ArrayList<Track>();
        if (songs == null) return result;
        for (LxSong song : songs) {
            if (song == null || song.title.length() == 0) continue;
            long id = parseLong(song.songId);
            long trackId = id == 0L
                    ? -2000000L - Math.abs((song.title + "|" + song.artist).hashCode() % 900000)
                    : -2000000L - (id % 900000L);
            Track track = new Track(trackId, song.title, song.artist, song.album,
                    -1L, song.durationMs,
                    Uri.parse("https://music.163.com/song?id=" + song.songId),
                    context.getString(R.string.search_source_online), true);
            track.catalog = true;
            result.add(track);
        }
        return result;
    }

    private static LxSong song(JSONObject raw) {
        if (raw == null) return null;
        try {
            JSONObject info = new JSONObject();
            long id = raw.optLong("id", 0L);
            if (id == 0L) return null;
            info.put("source", "wy");
            info.put("id", String.valueOf(id));
            info.put("songId", String.valueOf(id));
            info.put("name", raw.optString("name", ""));
            info.put("singer", joinArtists(raw.optJSONArray("artists"),
                    raw.optJSONArray("ar"), raw.optString("artist", "")));
            JSONObject album = raw.optJSONObject("album");
            if (album == null) album = raw.optJSONObject("al");
            info.put("albumName", album == null ? "" : album.optString("name", ""));
            info.put("duration", raw.optLong("duration", raw.optLong("dt", 0L)));
            return new LxSong(info);
        } catch (Exception e) {
            return null;
        }
    }

    private static String joinArtists(JSONArray first, JSONArray second, String fallback) {
        JSONArray array = first != null ? first : second;
        if (array == null) return fallback == null ? "" : fallback;
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("name", "").trim();
            if (name.length() == 0) continue;
            if (builder.length() > 0) builder.append(" / ");
            builder.append(name);
        }
        return builder.length() == 0 && fallback != null ? fallback : builder.toString();
    }

    private static JSONObject getJson(String url) {
        HttpURLConnection connection = null;
        InputStream input = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36"
                            + " (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
            connection.setRequestProperty("Referer", "https://music.163.com/");
            input = connection.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) > 0) buffer.write(chunk, 0, read);
            return new JSONObject(new String(buffer.toByteArray(), "UTF-8"));
        } catch (Exception e) {
            return null;
        } finally {
            if (input != null) try { input.close(); } catch (Exception ignored) {}
            if (connection != null) connection.disconnect();
        }
    }

    private static String encode(String value) throws Exception {
        return URLEncoder.encode(value == null ? "" : value, "UTF-8");
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value);
        } catch (Exception e) {
            return 0L;
        }
    }
}
