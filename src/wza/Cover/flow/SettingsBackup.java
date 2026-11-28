package wza.Cover.flow;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 设置的备份与恢复：把 {@link PlayerPreferences} 里的全部选项序列化成一段可读文本，
 * 由二级界面 {@link BackupActivity} 写入用户选择的文件（备份），或读回并写进设置（恢复）。
 *
 * <p>文本格式是「一行一项的 key=value」，第一行是固定的文件头，用来识别文件是否属于本应用：
 *
 * <pre>
 * CoverFlow Settings Backup
 * format=1
 * date=2026-10-04 20:37:23
 * clean_mode=true
 * landscape_mode=0
 * folder=Music/Song
 * folder=Music/Other
 * </pre>
 *
 * <p>恢复时每一项都交给 {@link PlayerPreferences} 的 setter 写入（setter 内部会做取值范围
 * 校正），因此损坏或人为编辑过的文件最多让某些项回落到合法值，不会把设置写坏；
 * 文件里不认识的键会被忽略，缺失的键保持原值不变。
 */
public final class SettingsBackup {

    /** 建议给系统文件选择器显示的默认文件名。 */
    public static final String SUGGESTED_FILE_NAME = "coverflow_settings.txt";

    /** 文件头：用来判断这个文件是不是本应用的设置备份。 */
    private static final String HEADER = "CoverFlow Settings Backup";
    /** 备份格式版本，便于以后扩展字段时兼容旧文件。 */
    private static final String FORMAT_VERSION = "1";

    private SettingsBackup() {
    }

    /** 把当前全部设置序列化成备份文本。 */
    public static String create(Context context) {
        StringBuilder builder = new StringBuilder();
        builder.append(HEADER).append('\n');
        builder.append("format=").append(FORMAT_VERSION).append('\n');
        builder.append("date=").append(timestamp()).append('\n');
        builder.append("clean_mode=").append(PlayerPreferences.isCleanMode(context)).append('\n');
        builder.append("simple_ui=").append(PlayerPreferences.isSimpleUi(context)).append('\n');
        builder.append("integrated_mode=").append(PlayerPreferences.isIntegratedMode(context))
                .append('\n');
        builder.append("hide_status_bar=").append(PlayerPreferences.isHideStatusBar(context))
                .append('\n');
        builder.append("landscape_mode=").append(PlayerPreferences.getLandscapeMode(context))
                .append('\n');
        builder.append("portrait_mode=").append(PlayerPreferences.getPortraitMode(context))
                .append('\n');
        builder.append("split_covers=").append(PlayerPreferences.getSplitCovers(context))
                .append('\n');
        builder.append("coverflow_style=")
                .append(PlayerPreferences.getCoverFlowStyle(context)).append('\n');
        builder.append("ios6_card_shape=")
                .append(PlayerPreferences.getIos6CardShape(context)).append('\n');
        builder.append("theme_color_mode=")
                .append(PlayerPreferences.getThemeColorMode(context)).append('\n');
        builder.append("theme_color=")
                .append(PlayerPreferences.formatHexColor(
                        PlayerPreferences.getThemeCustomColor(context))).append('\n');
        builder.append("global_background_mode=")
                .append(PlayerPreferences.getGlobalBackgroundMode(context)).append('\n');
        builder.append("design_style=")
                .append(PlayerPreferences.getDesignStyle(context)).append('\n');
        builder.append("lyrics_fullscreen_scale_percent=")
                .append(PlayerPreferences.getLyricsFullScreenScalePercent(context)).append('\n');
        builder.append("lyrics_blur_strength=")
                .append(PlayerPreferences.getLyricsBlurStrength(context)).append('\n');
        builder.append("lyrics_alignment=")
                .append(PlayerPreferences.getLyricsAlignment(context)).append('\n');
        builder.append("lyrics_word_animation=")
                .append(PlayerPreferences.getLyricsWordAnimation(context)).append('\n');
        builder.append("lyrics_blur_mode=")
                .append(PlayerPreferences.getLyricsBlurMode(context)).append('\n');
        builder.append("lyrics_text_weight=")
                .append(PlayerPreferences.getLyricsTextWeight(context)).append('\n');
        builder.append("lyrics_fullscreen_weight_percent=")
                .append(PlayerPreferences.getLyricsFullScreenWeightPercent(context)).append('\n');
        builder.append("play_order=").append(PlayerPreferences.getPlayOrder(context)).append('\n');
        builder.append("orientation=").append(PlayerPreferences.getOrientation(context))
                .append('\n');
        builder.append("orientation_animation=")
                .append(PlayerPreferences.getOrientationAnimation(context)).append('\n');
        builder.append("spacing_level=").append(PlayerPreferences.getSpacingLevel(context))
                .append('\n');
        builder.append("card_size_level=").append(PlayerPreferences.getCardSizeLevel(context))
                .append('\n');
        builder.append("card_transparency=").append(PlayerPreferences.getCardTransparency(context))
                .append('\n');
        builder.append("animation_speed=").append(PlayerPreferences.getAnimationSpeedLevel(context))
                .append('\n');
        builder.append("cover_info=").append(PlayerPreferences.isCoverInfo(context)).append('\n');
        builder.append("cover_back_bg=").append(PlayerPreferences.getCoverBackBackground(context))
                .append('\n');
        builder.append("cover_back_layout=").append(PlayerPreferences.getCoverBackLayout(context))
                .append('\n');
        builder.append("sleep_minutes=").append(PlayerPreferences.getSleepMinutes(context))
                .append('\n');
        builder.append("lyrics_text_size=").append(PlayerPreferences.getLyricsTextSizeSp(context))
                .append('\n');
        builder.append("lyrics_delay_ms=").append(PlayerPreferences.getLyricsDelayMs(context))
                .append('\n');
        builder.append("lyrics_row_text=").append(PlayerPreferences.getSingleRowTextMode(context))
                .append('\n');
        builder.append("lyrics_blur_effect=")
                .append(PlayerPreferences.isLyricsBlurEffectEnabled(context)).append('\n');
        builder.append("lyrics_fade_effect=")
                .append(PlayerPreferences.isLyricsFadeEffectEnabled(context)).append('\n');
        builder.append("lyrics_advanced_effect=")
                .append(PlayerPreferences.isLyricsAdvancedEffectEnabled(context)).append('\n');
        builder.append("vibration_enabled=")
                .append(PlayerPreferences.isVibrationEnabled(context)).append('\n');
        builder.append("vibration_strength=")
                .append(PlayerPreferences.getVibrationStrength(context)).append('\n');
        builder.append("song_filter=").append(PlayerPreferences.getSongFilter(context)).append('\n');
        builder.append("coverflow_bg=").append(PlayerPreferences.getCoverFlowBackground(context))
                .append('\n');
        builder.append("coverflow_bg_color=")
                .append(PlayerPreferences.formatHexColor(
                        PlayerPreferences.getCoverFlowCustomColor(context))).append('\n');
        builder.append("cover_fetch_mode=")
                .append(PlayerPreferences.getCoverFetchMode(context)).append('\n');
        builder.append("full_lyrics_bg=")
                .append(PlayerPreferences.getFullLyricsBackground(context)).append('\n');
        builder.append("full_lyrics_bg_color=")
                .append(PlayerPreferences.formatHexColor(
                        PlayerPreferences.getFullLyricsBackgroundColor(context))).append('\n');
        builder.append("render_mode=").append(PlayerPreferences.getRenderMode(context)).append('\n');
        builder.append("include_playlist=").append(PlayerPreferences.isPlaylistIncluded(context))
                .append('\n');
        // 每份歌单是否显示：先写一个「是否配置过」的标记，再逐个导出被取消勾选的歌单 id
        builder.append("playlist_state=")
                .append(!LxPlaylist.playlists(context).isEmpty()).append('\n');
        for (String excludedId : PlayerPreferences.getExcludedPlaylists(context)) {
            builder.append("playlist_off=").append(excludedId).append('\n');
        }
        // 扫描的文件夹可能有多项（也可能一项都没有）：是否启用过滤由上一行决定，
        // 启用但没有任何 folder 行 = 不扫描本地歌曲
        builder.append("folder_filter_enabled=")
                .append(PlayerPreferences.isFolderFilterEnabled(context)).append('\n');
        List<String> folders = PlayerPreferences.getFolders(context);
        for (int i = 0; i < folders.size(); i++) {
            builder.append("folder=").append(escape(folders.get(i))).append('\n');
        }
        return builder.toString();
    }

    /**
     * 解析备份文本并写进设置。
     *
     * @return 实际写入的设置项数量（用来提示用户）
     * @throws IllegalArgumentException 文件内容不是本应用的备份
     */
    public static int restore(Context context, String text) {
        if (text == null) {
            throw new IllegalArgumentException("empty");
        }
        String[] lines = text.split("\n");
        if (lines.length == 0 || !HEADER.equals(lines[0].trim())) {
            throw new IllegalArgumentException("header");
        }
        int applied = 0;
        // 歌单勾选是「多项一行」的格式：先收集，循环结束后一次性写入
        List<String> excludedPlaylists = new ArrayList<String>();
        boolean hasPlaylistState = false;
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            int separator = line.indexOf('=');
            if (separator <= 0) {
                continue;
            }
            String key = line.substring(0, separator).trim();
            String value = line.substring(separator + 1).trim();
            if ("date".equals(key) || "format".equals(key)) {
                continue;
            }
            if ("coverflow_bg_color".equals(key)) {
                int color = PlayerPreferences.parseHexColor(value);
                if (color != -1) {
                    PlayerPreferences.setCoverFlowCustomColor(context, color);
                    applied++;
                }
                continue;
            }
            if ("full_lyrics_bg_color".equals(key)) {
                int color = PlayerPreferences.parseHexColor(value);
                if (color != -1) {
                    PlayerPreferences.setFullLyricsBackgroundColor(context, color);
                    applied++;
                }
                continue;
            }
            if ("theme_color".equals(key)) {
                int color = PlayerPreferences.parseHexColor(value);
                if (color != -1) {
                    PlayerPreferences.setThemeCustomColor(context, color);
                    applied++;
                }
                continue;
            }
            if ("render_mode".equals(key)) {
                int mode = Integer.parseInt(value);
                PlayerPreferences.setRenderMode(context, mode);
                applied++;
                continue;
            }
            if ("playlist_state".equals(key)) {
                hasPlaylistState = true;
                continue;
            }
            if ("playlist_off".equals(key)) {
                excludedPlaylists.add(value);
                continue;
            }
            if (applyBoolean(context, key, value) || applyInt(context, key, value)) {
                applied++;
            }
        }
        if (hasPlaylistState) {
            PlayerPreferences.setExcludedPlaylists(context, excludedPlaylists);
            applied++;
        }
        return applied;
    }

    /** 布尔项：只有认得的键才写入，返回是否写入成功。 */
    private static boolean applyBoolean(Context context, String key, String value) {
        boolean flag = "true".equalsIgnoreCase(value);
        if ("clean_mode".equals(key)) {
            PlayerPreferences.setCleanMode(context, flag);
        } else if ("simple_ui".equals(key)) {
            PlayerPreferences.setSimpleUi(context, flag);
        } else if ("integrated_mode".equals(key)) {
            PlayerPreferences.setIntegratedMode(context, flag);
        } else if ("hide_status_bar".equals(key)) {
            PlayerPreferences.setHideStatusBar(context, flag);
        } else if ("cover_info".equals(key)) {
            PlayerPreferences.setCoverInfo(context, flag);
        } else if ("include_playlist".equals(key)) {
            PlayerPreferences.setPlaylistIncluded(context, flag);
        } else if ("lyrics_blur_effect".equals(key)) {
            PlayerPreferences.setLyricsBlurEffectEnabled(context, flag);
        } else if ("lyrics_fade_effect".equals(key)) {
            PlayerPreferences.setLyricsFadeEffectEnabled(context, flag);
        } else if ("lyrics_advanced_effect".equals(key)) {
            PlayerPreferences.setLyricsAdvancedEffectEnabled(context, flag);
        } else if ("vibration_enabled".equals(key)) {
            PlayerPreferences.setVibrationEnabled(context, flag);
        } else if ("folder_filter_enabled".equals(key)) {
            PlayerPreferences.setFolderFilterEnabled(context, flag);
        } else {
            return false;
        }
        return true;
    }

    /** 整数项：数值无法解析时跳过这一项，保持原设置不变。 */
    private static boolean applyInt(Context context, String key, String value) {
        if ("folder".equals(key)) {
            return false;
        }
        int number;
        try {
            number = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return false;
        }
        if ("landscape_mode".equals(key)) {
            PlayerPreferences.setLandscapeMode(context, number);
        } else if ("portrait_mode".equals(key)) {
            PlayerPreferences.setPortraitMode(context, number);
        } else if ("split_covers".equals(key)) {
            PlayerPreferences.setSplitCovers(context, number);
        } else if ("coverflow_style".equals(key)) {
            PlayerPreferences.setCoverFlowStyle(context, number);
        } else if ("ios6_card_shape".equals(key)) {
            PlayerPreferences.setIos6CardShape(context, number);
        } else if ("theme_color_mode".equals(key)) {
            PlayerPreferences.setThemeColorMode(context, number);
        } else if ("global_background_mode".equals(key)) {
            PlayerPreferences.setGlobalBackgroundMode(context, number);
        } else if ("design_style".equals(key)) {
            PlayerPreferences.setDesignStyle(context, number);
        } else if ("lyrics_fullscreen_scale_percent".equals(key)) {
            PlayerPreferences.setLyricsFullScreenScalePercent(context, number);
        } else if ("lyrics_blur_strength".equals(key)) {
            PlayerPreferences.setLyricsBlurStrength(context, number);
        } else if ("lyrics_alignment".equals(key)) {
            PlayerPreferences.setLyricsAlignment(context, number);
        } else if ("lyrics_word_animation".equals(key)) {
            PlayerPreferences.setLyricsWordAnimation(context, number);
        } else if ("lyrics_blur_mode".equals(key)) {
            PlayerPreferences.setLyricsBlurMode(context, number);
        } else if ("lyrics_text_weight".equals(key)) {
            PlayerPreferences.setLyricsTextWeight(context, number);
        } else if ("lyrics_fullscreen_weight_percent".equals(key)) {
            PlayerPreferences.setLyricsFullScreenWeightPercent(context, number);
        } else if ("vibration_strength".equals(key)) {
            PlayerPreferences.setVibrationStrength(context, number);
        } else if ("play_order".equals(key)) {
            PlayerPreferences.setPlayOrder(context, number);
        } else if ("orientation".equals(key)) {
            PlayerPreferences.setOrientation(context, number);
        } else if ("orientation_animation".equals(key)) {
            PlayerPreferences.setOrientationAnimation(context, number);
        } else if ("spacing_level".equals(key)) {
            PlayerPreferences.setSpacingLevel(context, number);
        } else if ("card_size_level".equals(key)) {
            PlayerPreferences.setCardSizeLevel(context, number);
        } else if ("card_transparency".equals(key)) {
            PlayerPreferences.setCardTransparency(context, number);
        } else if ("animation_speed".equals(key)) {
            PlayerPreferences.setAnimationSpeedLevel(context, number);
        } else if ("cover_back_bg".equals(key)) {
            PlayerPreferences.setCoverBackBackground(context, number);
        } else if ("cover_back_layout".equals(key)) {
            PlayerPreferences.setCoverBackLayout(context, number);
        } else if ("song_filter".equals(key)) {
            PlayerPreferences.setSongFilter(context, number);
        } else if ("coverflow_bg".equals(key)) {
            PlayerPreferences.setCoverFlowBackground(context, number);
        } else if ("cover_fetch_mode".equals(key)) {
            PlayerPreferences.setCoverFetchMode(context, number);
        } else if ("full_lyrics_bg".equals(key)) {
            PlayerPreferences.setFullLyricsBackground(context, number);
        } else if ("sleep_minutes".equals(key)) {
            PlayerPreferences.setSleepMinutes(context, number);
        } else if ("lyrics_text_size".equals(key)) {
            PlayerPreferences.setLyricsTextSizeSp(context, number);
        } else if ("lyrics_delay_ms".equals(key)) {
            PlayerPreferences.setLyricsDelayMs(context, number);
        } else if ("lyrics_row_text".equals(key)) {
            PlayerPreferences.setSingleRowTextMode(context, number);
        } else {
            return false;
        }
        return true;
    }

    /**
     * 读取备份文本里的扫描文件夹列表；没有 folder 项时返回空列表。
     * 是否把空列表当成「不扫描任何文件夹」由 folder_filter_enabled 决定；
     * 旧备份没有这个键时：有 folder 项 = 启用过滤，没有 = 扫描全部。
     * 由 {@link BackupActivity} 在恢复时单独调用，避免多项写入顺序影响结果。
     */
    public static void restoreFolders(Context context, String text) {
        if (text == null) {
            return;
        }
        String[] lines = text.split("\n");
        if (lines.length == 0 || !HEADER.equals(lines[0].trim())) {
            return;
        }
        boolean found = false;
        boolean hasFlag = false;
        boolean filterEnabled = false;
        java.util.List<String> folders = new java.util.ArrayList<String>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.startsWith("folder=")) {
                found = true;
                folders.add(unescape(line.substring("folder=".length())));
            } else if (line.startsWith("folder_filter_enabled=")) {
                hasFlag = true;
                filterEnabled = "true".equalsIgnoreCase(
                        line.substring("folder_filter_enabled=".length()).trim());
            }
        }
        if (!found && !hasFlag) {
            return;
        }
        // 旧备份没有开关：只要写了 folder 行就沿用「只扫描这些文件夹」的旧语义
        boolean enabled = hasFlag ? filterEnabled : found;
        PlayerPreferences.setFolderSelection(context, folders, enabled);
    }

    /** 备份文本里的导出时间；解析失败时返回空串。 */
    public static String exportedAt(String text) {
        if (text == null) {
            return "";
        }
        String[] lines = text.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.startsWith("date=")) {
                return line.substring("date=".length()).trim();
            }
        }
        return "";
    }

    private static String timestamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
    }

    /** 文件夹路径里的反斜杠与换行需要转义，否则会破坏「一项一行」的结构。 */
    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("\r", "").replace("\n", "\\n");
    }

    private static String unescape(String value) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
                char next = value.charAt(i + 1);
                if (next == 'n') {
                    builder.append('\n');
                    i++;
                    continue;
                }
                if (next == '\\') {
                    builder.append('\\');
                    i++;
                    continue;
                }
            }
            builder.append(c);
        }
        return builder.toString();
    }
}
