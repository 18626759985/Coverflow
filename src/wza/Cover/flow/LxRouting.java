package wza.Cover.flow;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 在线歌单歌曲的取源规则。
 *
 * <p>规则按列表顺序匹配。支持按歌手、按歌曲、按平台；每条规则可指定音源、平台，
 * 以及默认解析 / 按歌名搜索两种模式。</p>
 */
public final class LxRouting {

    public static final String TYPE_ARTIST = "artist";
    public static final String TYPE_SONG = "song";
    public static final String TYPE_PLATFORM = "platform";

    public static final int MODE_DEFAULT = 0;
    public static final int MODE_SEARCH_TITLE = 1;

    private static final String PREFS = "coverflow_lx_routing";
    private static final String KEY_RULES = "rules";

    private LxRouting() {
    }

    public static final class Rule {
        public String type = TYPE_ARTIST;
        public String artist = "";
        public String song = "";
        public String platform = "";
        public int mode = MODE_DEFAULT;
        public String sourceId = "";
        public String sourceName = "";

        public boolean isArtist() {
            return TYPE_ARTIST.equals(type);
        }

        public boolean isSong() {
            return TYPE_SONG.equals(type);
        }

        public boolean isPlatform() {
            return TYPE_PLATFORM.equals(type);
        }
    }

    public static final class Route {
        public final Rule rule;
        public final int sourceIndex;

        Route(Rule rule, int sourceIndex) {
            this.rule = rule;
            this.sourceIndex = sourceIndex;
        }

        public boolean hasPlatform() {
            return rule != null && rule.platform.length() > 0;
        }

        public boolean shouldSearchTitle(String originalPlatform) {
            if (rule == null) {
                return false;
            }
            if (rule.mode == MODE_SEARCH_TITLE) {
                return true;
            }
            String target = LxOnlineSearch.normalize(rule.platform);
            String original = LxOnlineSearch.normalize(originalPlatform);
            return target.length() > 0 && original.length() > 0 && !target.equals(original);
        }

        public String targetPlatform(String originalPlatform) {
            return hasPlatform() ? rule.platform : originalPlatform;
        }
    }

    /** 高级备份：直接导出规则 JSON（规则本身已经由本类维护）。 */
    public static String exportRules(Context context) {
        return prefs(context).getString(KEY_RULES, "[]");
    }

    /** 高级恢复：覆盖全部规则。 */
    public static void importRules(Context context, String json) {
        if (json == null) json = "[]";
        try {
            new JSONArray(json);
        } catch (Exception e) {
            return;
        }
        prefs(context).edit().putString(KEY_RULES, json).apply();
    }

    public static List<Rule> list(Context context) {
        List<Rule> rules = new ArrayList<Rule>();
        try {
            JSONArray array = new JSONArray(prefs(context).getString(KEY_RULES, "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                Rule rule = new Rule();
                rule.type = item.optString("type", TYPE_ARTIST);
                rule.artist = item.optString("artist", "");
                rule.song = item.optString("song", "");
                rule.platform = item.optString("platform", "");
                rule.mode = item.optInt("mode", MODE_DEFAULT) == MODE_SEARCH_TITLE
                        ? MODE_SEARCH_TITLE : MODE_DEFAULT;
                rule.sourceId = item.optString("source_id", "");
                rule.sourceName = item.optString("source_name", "");
                rules.add(rule);
            }
        } catch (Exception ignored) {
        }
        return rules;
    }

    public static void add(Context context, Rule rule) {
        if (rule == null) {
            return;
        }
        List<Rule> rules = list(context);
        rules.add(rule);
        save(context, rules);
    }

    public static void remove(Context context, int index) {
        List<Rule> rules = list(context);
        if (index >= 0 && index < rules.size()) {
            rules.remove(index);
            save(context, rules);
        }
    }

    public static boolean move(Context context, int from, int to) {
        List<Rule> rules = list(context);
        if (from < 0 || from >= rules.size() || to < 0 || to >= rules.size() || from == to) {
            return false;
        }
        Rule rule = rules.remove(from);
        rules.add(to, rule);
        save(context, rules);
        return true;
    }

    public static Route find(Context context, String artist, String song, String platform) {
        String normalizedArtist = normalize(artist);
        String normalizedSong = normalize(song);
        String normalizedPlatform = LxOnlineSearch.normalize(platform);
        List<LxSource.Source> sources = LxSource.list(context);
        for (Rule rule : list(context)) {
            if (rule.isArtist()) {
                String wanted = normalize(rule.artist);
                if (wanted.length() == 0 || normalizedArtist.length() == 0
                        || !normalizedArtist.contains(wanted)) {
                    continue;
                }
            } else if (rule.isSong()) {
                String wanted = normalize(rule.song);
                if (wanted.length() == 0 || normalizedSong.length() == 0
                        || !normalizedSong.contains(wanted)) {
                    continue;
                }
            } else {
                if (normalizedPlatform.length() == 0
                        || !normalizedPlatform.equals(
                        LxOnlineSearch.normalize(rule.platform))) {
                    continue;
                }
            }
            for (int i = 0; i < sources.size(); i++) {
                LxSource.Source source = sources.get(i);
                if (source.id.equals(rule.sourceId) && source.enabled) {
                    return new Route(rule, i);
                }
            }
        }
        return null;
    }

    public static int findSourceIndex(Context context, String artist, String platform) {
        Route route = find(context, artist, "", platform);
        return route == null ? -1 : route.sourceIndex;
    }

    public static String describe(Context context, Rule rule) {
        if (rule == null) {
            return "";
        }
        String source = rule.sourceName.length() > 0
                ? rule.sourceName : rule.sourceId;
        String mode = context.getString(rule.mode == MODE_SEARCH_TITLE
                ? R.string.lx_routing_mode_search : R.string.lx_routing_mode_default);
        if (rule.isArtist()) {
            String platform = rule.platform.length() == 0
                    ? context.getString(R.string.lx_routing_any_platform)
                    : LxOnlineSearch.label(context, rule.platform);
            return context.getString(R.string.lx_routing_artist_desc,
                    rule.artist, platform, source, mode);
        }
        if (rule.isSong()) {
            String platform = rule.platform.length() == 0
                    ? context.getString(R.string.lx_routing_any_platform)
                    : LxOnlineSearch.label(context, rule.platform);
            return context.getString(R.string.lx_routing_song_desc,
                    rule.song, platform, source, mode);
        }
        return context.getString(R.string.lx_routing_platform_desc,
                LxOnlineSearch.label(context, rule.platform), source, mode);
    }

    private static void save(Context context, List<Rule> rules) {
        JSONArray array = new JSONArray();
        for (Rule rule : rules) {
            JSONObject item = new JSONObject();
            try {
                item.put("type", rule.type);
                item.put("artist", rule.artist);
                item.put("song", rule.song);
                item.put("platform", rule.platform);
                item.put("mode", rule.mode);
                item.put("source_id", rule.sourceId);
                item.put("source_name", rule.sourceName);
                array.put(item);
            } catch (Exception ignored) {
            }
        }
        prefs(context).edit().putString(KEY_RULES, array.toString()).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
