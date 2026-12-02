package wza.Cover.flow;

import java.util.Locale;

/**
 * 歌词模型。
 *
 * <p>支持两种形态：</p>
 * <ul>
 *     <li><b>带时间轴</b>（LRC / ID3v2 SYLT）：每句歌词都有自己的毫秒时间戳，可做逐句高亮；</li>
 *     <li><b>带逐字时间轴</b>（增强型 LRC 的 &lt;mm:ss.xx&gt;、SYLT 逐词条目）：在逐句高亮之上，
 *         还能用 {@link #sungChars(int, long, long)} 算出已经唱到第几个字，做逐字擦拭；</li>
 *     <li><b>纯文本</b>（ID3v2 USLT、Vorbis LYRICS、MP4 ©lyr）：没有时间信息，只能按播放进度平滑滚动。</li>
 * </ul>
 *
 * <p>{@link #indexAt(long)} 只在时间轴模式下有效，内部依赖按时间升序排列的时间戳。</p>
 */
public final class Lyrics {

    /** 没有任何歌词。 */
    public static final Lyrics EMPTY =
            new Lyrics(new String[0], new long[0], null, null, null);

    /** 没有时间信息时的占位值。 */
    private static final long NO_TIME = -1L;
    /** 判定为双语歌词所需的最少行对数：低于这个规模宁可不分离译文，避免误判。 */
    private static final int MIN_BILINGUAL_PAIRS = 2;
    /** 双语歌词里这一对的原文 / 译文顺序正常。 */
    private static final int PAIR_SAME = 0;
    /** 双语歌词里这一对把译文写在了原文之前。 */
    private static final int PAIR_REVERSED = 1;
    /** 文字类型无法判断：既没有中日韩文字，也没有拉丁字母。 */
    public static final int SCRIPT_UNKNOWN = 0;
    /** 以中日韩文字为主（汉字 / 假名 / 谚文）。 */
    public static final int SCRIPT_CJK = 1;
    /** 以拉丁字母为主。 */
    public static final int SCRIPT_LATIN = 2;

    private final String[] lines;
    private final long[] times;
    private final boolean timed;
    /** 逐行的逐字时间戳（毫秒）；没有逐字信息的行为 null。 */
    private final long[][] wordTimes;
    /** 逐行的逐字起始字符下标，与 {@link #wordTimes} 一一对应。 */
    private final int[][] wordOffsets;
    /** 逐行的译文；整篇没有译文时为 null，个别行没有译文时该行是空字符串。 */
    private final String[] translations;
    /** 每行显式结束时间；没有行尾标记时该行为 NO_TIME。 */
    private final long[] endTimes;

    private Lyrics(String[] lines, long[] times, long[][] wordTimes, int[][] wordOffsets,
                   String[] translations) {
        this(lines, times, wordTimes, wordOffsets, translations, null);
    }

    private Lyrics(String[] lines, long[] times, long[][] wordTimes, int[][] wordOffsets,
                   String[] translations, long[] endTimes) {
        this.lines = lines;
        this.times = times;
        this.wordTimes = wordTimes;
        this.wordOffsets = wordOffsets;
        this.translations = translations;
        this.endTimes = endTimes;
        boolean any = false;
        for (int i = 0; i < times.length; i++) {
            if (times[i] != NO_TIME) {
                any = true;
                break;
            }
        }
        this.timed = any;
    }

    /**
     * 粗判一段文本是否像正常歌词：拦截 KRC 加密文本、UTF-8 失败产生的 �、
     * 大量控制字符以及「? ? []」这类连续问号乱码。
     *
     * <p>只在中文字符极少且伴随明显乱码特征时拦截，英文 / 日文 / 韩文歌词
     * 不会因为「没有中文」被误删。</p>
     */
    public static boolean isValidLyric(String raw) {
        if (raw == null) {
            return false;
        }
        String text = raw.trim();
        if (text.length() < 2) {
            return false;
        }
        String lower = text.toLowerCase(Locale.US);
        if (lower.startsWith("[krc") || lower.startsWith("krc1")
                || lower.startsWith("{\"krc\"") || lower.startsWith("a3jjm")
                || text.indexOf('\u0000') >= 0) {
            return false;
        }
        int visible = 0;
        int cjk = 0;
        int letters = 0;
        int questions = 0;
        int controls = 0;
        int replacement = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t' || Character.isWhitespace(c)) {
                continue;
            }
            visible++;
            if (c == '\uFFFD') {
                replacement++;
            }
            if (c < 0x20 || c == 0x7F) {
                controls++;
            }
            if ((c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3400 && c <= 0x4DBF)
                    || (c >= 0xF900 && c <= 0xFAFF)) {
                cjk++;
            } else if (Character.isLetter(c)) {
                letters++;
            }
            if (c == '?' || c == '？') {
                questions++;
            }
        }
        if (visible == 0 || replacement > 0 || controls > 0) {
            return false;
        }
        // 既没有任何文字的纯符号 / 时间标签行没有可显示的歌词内容
        if (cjk == 0 && letters == 0) {
            return false;
        }
        boolean lowChinese = cjk == 0 || cjk * 10 < visible;
        boolean questionNoise = questions >= 4 && questions * 4 >= visible;
        return !(lowChinese && questionNoise);
    }

    /**
     * 解析歌词文本：既能处理 LRC（含 [offset:] 偏移与 &lt;mm:ss.xx&gt; 逐字标签），
     * 也能处理没有任何时间标签的纯文本歌词。
     */
    public static Lyrics parse(String raw) {
        return parse(raw, SCRIPT_UNKNOWN);
    }

    /**
     * 解析歌词文本，并用 {@code songScript} 校正双语歌词里原文与译文的顺序。
     *
     * <p>{@code songScript} 由曲目的标题 / 艺术家 / 专辑推断（见 {@link #scriptOf(String)}）。
     * 有些文件把译文写在原文之前，只按先后顺序判断会让「选择显示原文」时出现译文，
     * 英文歌尤其明显。传 {@link #SCRIPT_UNKNOWN} 时不做校正，保持文件里的顺序。 </p>
     */
    public static Lyrics parse(String raw, int songScript) {
        if (!isValidLyric(raw)) {
            return EMPTY;
        }
        String normalized = raw.replace('\r', ' ').replace('\u0000', ' ');
        String[] rawLines = normalized.split("\n");
        String[] texts = new String[rawLines.length];
        long[] stamps = new long[rawLines.length];
        long[][] wordTimesBuf = new long[rawLines.length][];
        int[][] wordOffsetsBuf = new int[rawLines.length][];
        long[] endTimesBuf = new long[rawLines.length];
        java.util.Arrays.fill(endTimesBuf, NO_TIME);
        int count = 0;
        long offsetMs = 0L;

        for (int i = 0; i < rawLines.length; i++) {
            String line = rawLines[i].trim();
            if (line.length() == 0) {
                continue;
            }
            if (isOffsetTag(line)) {
                offsetMs = readOffsetTag(line);
                continue;
            }

            int cursor = 0;
            boolean metadataOnly = false;
            int lineStampCount = 0;
            long[] lineStamps = new long[8];
            while (cursor < line.length() && line.charAt(cursor) == '[') {
                int end = line.indexOf(']', cursor + 1);
                if (end < 0) {
                    break;
                }
                String tag = line.substring(cursor + 1, end);
                Long stamp = parseTimeTag(tag);
                if (stamp == null) {
                    metadataOnly = isMetadataTag(tag);
                    break;
                }
                if (lineStampCount == lineStamps.length) {
                    long[] grown = new long[lineStamps.length * 2];
                    System.arraycopy(lineStamps, 0, grown, 0, lineStamps.length);
                    lineStamps = grown;
                }
                lineStamps[lineStampCount] = stamp.longValue();
                lineStampCount++;
                cursor = end + 1;
            }

            if (metadataOnly) {
                continue;
            }
            long lineEnd = NO_TIME;
            int lastOpen = line.lastIndexOf('[');
            if (lastOpen >= cursor && line.endsWith("]")) {
                Long endStamp = parseTimeTag(line.substring(lastOpen + 1, line.length() - 1));
                if (endStamp != null && lineStampCount > 0
                        && endStamp.longValue() > lineStamps[0]) {
                    lineEnd = endStamp.longValue() + offsetMs;
                    line = line.substring(0, lastOpen).trim();
                }
            }
            // 一行可能带多个行时间戳（如 [00:10][01:20]副歌），展开后条目数会超过原始行数。
            // 四个缓冲数组按 rawLines.length 分配，必须先扩容再写入，
            // 否则 count 越界（ArrayIndexOutOfBoundsException）会让歌词线程直接终止进程。
            int need = lineStampCount == 0 ? 1 : lineStampCount;
            if (count + need > texts.length) {
                int grown = Math.max(count + need, texts.length * 2 + 8);
                String[] grownTexts = new String[grown];
                System.arraycopy(texts, 0, grownTexts, 0, count);
                texts = grownTexts;
                long[] grownStamps = new long[grown];
                System.arraycopy(stamps, 0, grownStamps, 0, count);
                stamps = grownStamps;
                long[][] grownWordTimes = new long[grown][];
                System.arraycopy(wordTimesBuf, 0, grownWordTimes, 0, count);
                wordTimesBuf = grownWordTimes;
                int[][] grownWordOffsets = new int[grown][];
                System.arraycopy(wordOffsetsBuf, 0, grownWordOffsets, 0, count);
                wordOffsetsBuf = grownWordOffsets;
                long[] grownEnds = new long[grown];
                java.util.Arrays.fill(grownEnds, NO_TIME);
                System.arraycopy(endTimesBuf, 0, grownEnds, 0, count);
                endTimesBuf = grownEnds;
            }
            if (lineStampCount == 0) {
                // 行首没有行时间标签：行内依然可能有逐字标签（[mm:ss.xxx] / <mm:ss.xx>），
                // 先把标签剥掉；是否纳入时间轴由整篇歌词是否为时间轴决定。
                WordTags free = parseWordTags(line, NO_TIME);
                texts[count] = free.text;
                stamps[count] = NO_TIME;
                endTimesBuf[count] = lineEnd;
                if (free.times != null && free.times.length > 0) {
                    wordTimesBuf[count] = shiftTimes(free.times, offsetMs);
                    wordOffsetsBuf[count] = free.offsets;
                }
                count++;
                continue;
            }
            WordTags tags = parseWordTags(line.substring(cursor), lineStamps[0] + offsetMs);
            String text = tags.text;
            for (int s = 0; s < lineStampCount; s++) {
                long shift = lineStamps[s] - lineStamps[0];
                texts[count] = text;
                stamps[count] = lineStamps[s] + offsetMs;
                endTimesBuf[count] = lineEnd;
                if (tags.times != null) {
                    wordTimesBuf[count] = shiftTimes(tags.times, shift + offsetMs);
                    wordOffsetsBuf[count] = tags.offsets;
                }
                count++;
            }
        }

        if (count == 0) {
            return EMPTY;
        }

        boolean timed = false;
        for (int i = 0; i < count; i++) {
            if (stamps[i] != NO_TIME) {
                timed = true;
                break;
            }
        }
        if (!timed) {
            return copyOf(texts, stamps, count, NO_TIME);
        }
        // 整篇歌词带时间轴：把只有逐字标签、没有行时间标签的行也纳入时间轴
        for (int i = 0; i < count; i++) {
            if (stamps[i] == NO_TIME && wordTimesBuf[i] != null && wordTimesBuf[i].length > 0) {
                stamps[i] = wordTimesBuf[i][0];
            }
        }
        // 双语歌词：原文与译文成对出现时把译文分离出来，供单行歌词模式选择显示
        BilingualLines bilingual = splitBilingual(texts, stamps, wordTimesBuf, wordOffsetsBuf,
                endTimesBuf, count, songScript);
        if (bilingual != null) {
            return buildTimed(bilingual.lines, bilingual.times, bilingual.wordTimes,
                    bilingual.wordOffsets, bilingual.translations, bilingual.endTimes,
                    bilingual.count);
        }
        return buildTimed(texts, stamps, wordTimesBuf, wordOffsetsBuf, null,
                endTimesBuf, count);
    }

    /** 有时间轴：丢弃个别没有时间戳的行，并按时间插入排序（歌词行数很少，无需复杂排序）。 */
    private static Lyrics buildTimed(String[] texts, long[] stamps, long[][] wordTimes,
                                     int[][] wordOffsets, String[] translations,
                                     long[] endTimes, int count) {
        String[] sortedLines = new String[count];
        long[] sortedTimes = new long[count];
        long[][] sortedWords = new long[count][];
        int[][] sortedOffsets = new int[count][];
        String[] sortedTranslations = new String[count];
        long[] sortedEnds = new long[count];
        java.util.Arrays.fill(sortedEnds, NO_TIME);
        int used = 0;
        for (int i = 0; i < count; i++) {
            if (stamps[i] == NO_TIME) {
                continue;
            }
            int j = used - 1;
            while (j >= 0 && sortedTimes[j] > stamps[i]) {
                sortedTimes[j + 1] = sortedTimes[j];
                sortedLines[j + 1] = sortedLines[j];
                sortedWords[j + 1] = sortedWords[j];
                sortedOffsets[j + 1] = sortedOffsets[j];
                sortedTranslations[j + 1] = sortedTranslations[j];
                sortedEnds[j + 1] = sortedEnds[j];
                j--;
            }
            sortedTimes[j + 1] = stamps[i];
            sortedLines[j + 1] = texts[i];
            sortedWords[j + 1] = wordTimes[i];
            sortedOffsets[j + 1] = wordOffsets[i];
            sortedTranslations[j + 1] = translations == null ? null : translations[i];
            sortedEnds[j + 1] = endTimes == null ? NO_TIME : endTimes[i];
            used++;
        }
        if (used == 0) {
            return EMPTY;
        }
        String[] outLines = new String[used];
        long[] outTimes = new long[used];
        long[][] outWords = new long[used][];
        int[][] outOffsets = new int[used][];
        String[] outTranslations = new String[used];
        System.arraycopy(sortedLines, 0, outLines, 0, used);
        System.arraycopy(sortedTimes, 0, outTimes, 0, used);
        System.arraycopy(sortedWords, 0, outWords, 0, used);
        System.arraycopy(sortedOffsets, 0, outOffsets, 0, used);
        System.arraycopy(sortedTranslations, 0, outTranslations, 0, used);
        long[] outEnds = new long[used];
        System.arraycopy(sortedEnds, 0, outEnds, 0, used);
        return new Lyrics(outLines, outTimes, outWords, outOffsets, outTranslations, outEnds);
    }

    private static Lyrics copyOf(String[] texts, long[] stamps, int count, long fill) {
        String[] outLines = new String[count];
        long[] outTimes = new long[count];
        for (int i = 0; i < count; i++) {
            outLines[i] = texts[i];
            outTimes[i] = fill;
        }
        return new Lyrics(outLines, outTimes, null, null, null);
    }

    /**
     * 双语歌词检测：把译文行从正文里分离出来，供「单行歌词显示原文还是译文」使用。
     *
     * <p>支持两种常见写法：</p>
     * <ul>
     *     <li>译文与原文的时间戳完全相同（[00:12.00]原文 紧跟 [00:12.00]译文）；</li>
     *     <li>译文行没有时间戳，直接跟在原文行的后面。</li>
     * </ul>
     *
     * <p>特征不明显时返回 null，按普通歌词处理（所有行都视为没有译文）。</p>
     */
    private static BilingualLines splitBilingual(String[] texts, long[] stamps,
            long[][] wordTimes, int[][] wordOffsets, long[] endTimes, int count, int songScript) {
        if (count < MIN_BILINGUAL_PAIRS * 2) {
            return null;
        }
        BilingualLines result = splitSameStamp(texts, stamps, wordTimes, wordOffsets, endTimes, count);
        if (result == null) {
            result = splitUntimed(texts, stamps, wordTimes, wordOffsets, endTimes, count);
        }
        if (result != null) {
            // 原文与译文谁在前并不统一，所以再用歌曲语言校正一次
            alignBilingualLanguage(result, songScript);
        }
        return result;
    }

    /**
     * 校正双语歌词里原文与译文的顺序。
     *
     * <p>多数文件把译文写在原文之后，但也有文件反过来写；只按先后顺序判断，
     * 会让「选择显示原文」时看到译文（英文歌尤其明显）。这里以 {@code songScript}
     * 为参照：只有当与歌曲语言一致的那一行确实落在译文的位置，并且这种写法
     * 在全文里占多数时，才把这一对前后对调，避免个别行写错导致整体翻转。 </p>
     */
    private static void alignBilingualLanguage(BilingualLines bilingual, int songScript) {
        if (songScript == SCRIPT_UNKNOWN) {
            return;
        }
        int comparable = 0;
        int reversed = 0;
        for (int i = 0; i < bilingual.count; i++) {
            int state = pairState(bilingual.lines[i], bilingual.translations[i], songScript);
            if (state != PAIR_SAME) {
                comparable++;
                if (state == PAIR_REVERSED) {
                    reversed++;
                }
            }
        }
        if (comparable == 0 || reversed * 2 <= comparable) {
            return;
        }
        for (int i = 0; i < bilingual.count; i++) {
            if (pairState(bilingual.lines[i], bilingual.translations[i], songScript) != PAIR_REVERSED) {
                continue;
            }
            // 有逐字歌词的那一行必须留在原文位：逐字擦拭只作用于原文行，
            // 换到译文位就会丢失卡拉 OK 效果（与「聚焦有逐字歌词的语言」一致）。
            if (bilingual.wordTimes[i] != null) {
                continue;
            }
            String original = bilingual.lines[i];
            bilingual.lines[i] = bilingual.translations[i];
            bilingual.translations[i] = original;
            // 逐字时间戳属于原来那一行，对调之后不能再拿去擦拭译文
            bilingual.wordTimes[i] = null;
            bilingual.wordOffsets[i] = null;
        }
    }

    /**
     * 某一行对的原文与译文是否写反了。
     *
     * <p>两行用的是同一种文字时无从判断，返回 {@link #PAIR_SAME}，保持文件里的顺序。 </p>
     */
    private static int pairState(String original, String translation, int songScript) {
        if (original == null || translation == null || translation.length() == 0) {
            return PAIR_SAME;
        }
        int originalScript = scriptOf(original);
        int translationScript = scriptOf(translation);
        if (originalScript == translationScript) {
            return PAIR_SAME;
        }
        if (originalScript != songScript && translationScript == songScript) {
            return PAIR_REVERSED;
        }
        return PAIR_SAME;
    }

    /**
     * 判断文本以哪种文字为主：中日韩文字还是拉丁字母。
     *
     * <p>标点、数字与空格不参与判断；两者都判断不出时返回 {@link #SCRIPT_UNKNOWN}。 </p>
     */
    public static int scriptOf(String text) {
        if (text == null) {
            return SCRIPT_UNKNOWN;
        }
        int cjk = 0;
        int latin = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isCjkChar(c)) {
                cjk++;
            } else if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= 0x00C0 && c <= 0x024F)) {
                latin++;
            }
        }
        if (cjk == 0 && latin == 0) {
            return SCRIPT_UNKNOWN;
        }
        return cjk >= latin ? SCRIPT_CJK : SCRIPT_LATIN;
    }

    /**
     * 汉字（含扩展 A 与兼容区）、日文假名、韩文谚文一律按中日韩文字处理。
     */
    private static boolean isCjkChar(char c) {
        return (c >= 0x4E00 && c <= 0x9FFF)
                || (c >= 0x3400 && c <= 0x4DBF)
                || (c >= 0xF900 && c <= 0xFAFF)
                || (c >= 0x3040 && c <= 0x30FF)
                || (c >= 0xAC00 && c <= 0xD7AF);
    }

    /** 写法一：相邻两行时间戳完全相同，后者是译文（有一半以上的行对配对成功才算双语歌词）。 */
    private static BilingualLines splitSameStamp(String[] texts, long[] stamps,
            long[][] wordTimes, int[][] wordOffsets, long[] endTimes, int count) {
        int pairs = 0;
        int matched = 0;
        for (int i = 0; i + 1 < count; i += 2) {
            pairs++;
            if (stamps[i] != NO_TIME && stamps[i] == stamps[i + 1]) {
                matched++;
            }
        }
        if (matched < MIN_BILINGUAL_PAIRS || matched * 2 < pairs) {
            return null;
        }
        String[] lines = new String[count];
        long[] times = new long[count];
        long[][] words = new long[count][];
        int[][] offsets = new int[count][];
        String[] translations = new String[count];
        long[] ends = new long[count];
        java.util.Arrays.fill(ends, NO_TIME);
        int kept = 0;
        for (int i = 0; i < count; i++) {
            // 每对的第二行是译文：只在时间戳与上一行确实相同时才归入译文
            if ((i % 2) == 1 && kept > 0 && stamps[i] == times[kept - 1]) {
                translations[kept - 1] = texts[i];
                continue;
            }
            lines[kept] = texts[i];
            times[kept] = stamps[i];
            words[kept] = wordTimes[i];
            offsets[kept] = wordOffsets[i];
            ends[kept] = endTimes == null ? NO_TIME : endTimes[i];
            kept++;
        }
        if (kept < MIN_BILINGUAL_PAIRS) {
            return null;
        }
        return new BilingualLines(lines, times, words, offsets, translations, ends, kept);
    }

    /** 写法二：没有时间戳的行紧跟在有时间戳的行之后 —— 前者是译文（必须全部成对）。 */
    private static BilingualLines splitUntimed(String[] texts, long[] stamps,
            long[][] wordTimes, int[][] wordOffsets, long[] endTimes, int count) {
        int timedCount = 0;
        int untimedCount = 0;
        int paired = 0;
        for (int i = 0; i < count; i++) {
            if (stamps[i] == NO_TIME) {
                untimedCount++;
                if (i > 0 && stamps[i - 1] != NO_TIME) {
                    paired++;
                }
            } else {
                timedCount++;
            }
        }
        // 译文行必须全部紧跟在原文行之后，数量与原文行相当，才认定为双语歌词
        if (untimedCount < MIN_BILINGUAL_PAIRS || paired < untimedCount
                || timedCount < MIN_BILINGUAL_PAIRS || untimedCount * 2 < timedCount) {
            return null;
        }
        String[] lines = new String[count];
        long[] times = new long[count];
        long[][] words = new long[count][];
        int[][] offsets = new int[count][];
        String[] translations = new String[count];
        long[] ends = new long[count];
        java.util.Arrays.fill(ends, NO_TIME);
        int kept = 0;
        for (int i = 0; i < count; i++) {
            if (stamps[i] == NO_TIME && kept > 0) {
                translations[kept - 1] = texts[i];
                continue;
            }
            lines[kept] = texts[i];
            times[kept] = stamps[i];
            words[kept] = wordTimes[i];
            offsets[kept] = wordOffsets[i];
            ends[kept] = endTimes == null ? NO_TIME : endTimes[i];
            kept++;
        }
        return new BilingualLines(lines, times, words, offsets, translations, ends, kept);
    }

    /** {@link #splitBilingual} 的结果：分离译文之后的歌词数组，只使用前 count 项。 */
    private static final class BilingualLines {
        final String[] lines;
        final long[] times;
        final long[][] wordTimes;
        final int[][] wordOffsets;
        final String[] translations;
        final long[] endTimes;
        final int count;

        BilingualLines(String[] lines, long[] times, long[][] wordTimes, int[][] wordOffsets,
                       String[] translations, long[] endTimes, int count) {
            this.lines = lines;
            this.times = times;
            this.wordTimes = wordTimes;
            this.wordOffsets = wordOffsets;
            this.translations = translations;
            this.endTimes = endTimes;
            this.count = count;
        }
    }

    /** 歌词行数。 */
    public int size() {
        return lines.length;
    }

    public boolean isEmpty() {
        return lines.length == 0;
    }

    /** 是否存在逐句时间戳。 */
    public boolean isTimed() {
        return timed;
    }

    public String line(int index) {
        if (index < 0 || index >= lines.length) {
            return "";
        }
        return lines[index];
    }

    /** 是否存在译文（双语歌词）。 */
    public boolean hasTranslation() {
        if (translations == null) {
            return false;
        }
        for (int i = 0; i < translations.length; i++) {
            if (translations[i] != null && translations[i].length() > 0) {
                return true;
            }
        }
        return false;
    }

    /** 该行的译文；没有译文时返回空字符串。 */
    public String translationLine(int index) {
        if (translations == null || index < 0 || index >= translations.length) {
            return "";
        }
        String value = translations[index];
        return value == null ? "" : value;
    }

    /** 用外部翻译结果生成一份带译文的歌词，保留原有时间轴与逐字信息。 */
    public Lyrics withTranslations(String[] translated) {
        return new Lyrics(lines, times, wordTimes, wordOffsets, translated, endTimes);
    }

    /** 该行的毫秒时间戳，无时间轴时返回 -1。 */
    public long timeAt(int index) {
        if (index < 0 || index >= times.length) {
            return NO_TIME;
        }
        return times[index];
    }

    /** 该行显式结束时间；没有行尾标记时返回 NO_TIME。 */
    public long endAt(int index) {
        if (endTimes == null || index < 0 || index >= endTimes.length) {
            return NO_TIME;
        }
        return endTimes[index];
    }

    /** 当前播放位置应当高亮的行号；无时间轴或没有歌词时返回 -1。 */
    public int indexAt(long positionMs) {
        if (!timed || lines.length == 0) {
            return -1;
        }
        int low = 0;
        int high = times.length - 1;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (times[mid] <= positionMs) {
                low = mid;
            } else {
                high = mid - 1;
            }
        }
        // 同一时刻可能有多行（双语歌词的原文与译文共用同一个时间戳）：
        // 优先选带逐字歌词的那一行，否则逐字擦拭会落在没有逐字时间的译文上。
        if (!hasWordTiming(low)) {
            int groupStart = low;
            while (groupStart > 0 && times[groupStart - 1] == times[low]) {
                groupStart--;
            }
            for (int i = groupStart; i <= low; i++) {
                if (hasWordTiming(i)) {
                    low = i;
                    break;
                }
            }
        }
        return low;
    }

    /** 该行是否带逐字时间戳（增强型 LRC 的 &lt;mm:ss.xx&gt;，或 SYLT 逐词条目）。 */
    public boolean hasWordTiming(int index) {
        if (index < 0 || index >= lines.length || lines[index].length() == 0) {
            return false;
        }
        if (wordTimes == null || wordOffsets == null) {
            return false;
        }
        long[] wordStamps = wordTimes[index];
        int[] offsets = wordOffsets[index];
        if (wordStamps == null || offsets == null) {
            return false;
        }
        if (wordStamps.length == 0 || wordStamps.length != offsets.length) {
            return false;
        }
        return offsets[0] >= 0 && offsets[0] < lines[index].length();
    }

    /** 当前行逐字单元数量（没有逐字时间轴时为 0）。 */
    public int toneCount(int index) {
        return hasWordTiming(index) ? wordTimes[index].length : 0;
    }

    /** 第 tone 个逐字单元结束处的字符下标（对应 tone 的结束边界）。 */
    public int toneOffset(int index, int tone) {
        return hasWordTiming(index) && tone >= 0 && tone < wordOffsets[index].length
                ? wordOffsets[index][tone] : 0;
    }

    /** 第 tone 个逐字单元的时间边界。 */
    public long toneTime(int index, int tone) {
        return hasWordTiming(index) && tone >= 0 && tone < wordTimes[index].length
                ? wordTimes[index][tone] : -1L;
    }

    /**
     * 计算该行到 {@code positionMs} 为止已经唱到的字符数（带小数，用于平滑擦拭）。
     *
     * <p>分段线性插值：行首到第一个逐字标签之间按行起始时间推进，
     * 最后一个逐字单元一直唱到 {@code lineEndMs}（通常是下一行的起始时间）。</p>
     */
    public float sungChars(int index, long positionMs, long lineEndMs) {
        if (!hasWordTiming(index)) {
            return 0f;
        }
        long[] wordStamps = wordTimes[index];
        int[] offsets = wordOffsets[index];
        int textLength = lines[index].length();
        long segmentStart = times[index];
        int segmentOffset = 0;
        for (int i = 0; i < wordStamps.length; i++) {
            long segmentEnd = wordStamps[i];
            if (segmentEnd <= segmentStart) {
                segmentStart = segmentEnd;
                segmentOffset = offsets[i];
                continue;
            }
            if (positionMs < segmentEnd) {
                return interpolate(segmentStart, segmentEnd, segmentOffset, offsets[i], positionMs);
            }
            segmentStart = segmentEnd;
            segmentOffset = offsets[i];
        }
        if (positionMs <= segmentStart) {
            return segmentOffset;
        }
        return interpolate(segmentStart, lineEndMs, segmentOffset, textLength, positionMs);
    }

    /** 某个字符开始演唱的时间；没有逐字时间轴时返回 -1。 */
    public long charStartTime(int index, int charIndex, long lineEndMs) {
        if (!hasWordTiming(index)) {
            return -1L;
        }
        long[] wordStamps = wordTimes[index];
        int[] offsets = wordOffsets[index];
        int textLength = lines[index].length();
        if (charIndex <= 0) {
            return times[index];
        }
        if (charIndex >= textLength) {
            return lineEndMs;
        }
        long segmentStart = times[index];
        int segmentOffset = 0;
        for (int i = 0; i < wordStamps.length; i++) {
            long segmentEnd = wordStamps[i];
            int nextOffset = offsets[i];
            if (charIndex < nextOffset) {
                return startBetween(segmentStart, segmentEnd, segmentOffset, nextOffset,
                        charIndex);
            }
            segmentStart = segmentEnd;
            segmentOffset = nextOffset;
        }
        return startBetween(segmentStart, lineEndMs, segmentOffset, textLength, charIndex);
    }

    private static long startBetween(long fromMs, long toMs, int fromChar, int toChar,
                                     int charIndex) {
        if (toChar <= fromChar || toMs <= fromMs) {
            return fromMs;
        }
        float ratio = (float) (charIndex - fromChar) / (float) (toChar - fromChar);
        if (ratio < 0f) {
            ratio = 0f;
        } else if (ratio > 1f) {
            ratio = 1f;
        }
        return fromMs + Math.round((toMs - fromMs) * ratio);
    }

    /** 在两个时间点、两个字符位置之间线性插值，结果夹在两端之间。 */
    private static float interpolate(long fromMs, long toMs, int fromChar, int toChar, long positionMs) {
        if (toMs <= fromMs) {
            return toChar;
        }
        float ratio = (float) (positionMs - fromMs) / (float) (toMs - fromMs);
        if (ratio < 0f) {
            ratio = 0f;
        } else if (ratio > 1f) {
            ratio = 1f;
        }
        return fromChar + (toChar - fromChar) * ratio;
    }

    // ------------------------------------------------------------------ 解析辅助

    private static boolean isOffsetTag(String line) {
        String lower = line.toLowerCase(Locale.US);
        return lower.startsWith("[offset:");
    }

    private static long readOffsetTag(String line) {
        int end = line.indexOf(']');
        if (end <= 8) {
            return 0L;
        }
        try {
            return Long.parseLong(line.substring(8, end).trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** 形如 [ar:xxx] / [ti:xxx] / [al:xxx] 的元数据标签（不是时间标签）。 */
    private static boolean isMetadataTag(String tag) {
        int colon = tag.indexOf(':');
        if (colon <= 0 || colon > 4) {
            return false;
        }
        for (int i = 0; i < colon; i++) {
            char c = tag.charAt(i);
            boolean letter = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
            if (!letter) {
                return false;
            }
        }
        return true;
    }

    /** 解析 [mm:ss] / [mm:ss.xx] / [hh:mm:ss.xxx]，失败返回 null。 */
    private static Long parseTimeTag(String tag) {
        if (tag == null || tag.length() == 0) {
            return null;
        }
        int firstColon = tag.indexOf(':');
        if (firstColon <= 0) {
            return null;
        }
        int secondColon = tag.indexOf(':', firstColon + 1);
        String hours = null;
        String minutes;
        String secondsPart;
        if (secondColon > 0) {
            hours = tag.substring(0, firstColon);
            minutes = tag.substring(firstColon + 1, secondColon);
            secondsPart = tag.substring(secondColon + 1);
        } else {
            minutes = tag.substring(0, firstColon);
            secondsPart = tag.substring(firstColon + 1);
        }
        // 注意：isDigits("") 返回 true，但 Long.parseLong("") 会抛
        // NumberFormatException（形如 [01:] / [00:.30] 的残缺标签）。
        // 异常会让整篇歌词在解析阶段被丢弃，这里提前判为无效标签。
        if (minutes.length() == 0 || !isDigits(minutes) || minutes.length() > 6) {
            return null;
        }
        if (hours != null && (hours.length() == 0 || !isDigits(hours) || hours.length() > 4)) {
            return null;
        }

        int separator = -1;
        for (int i = 0; i < secondsPart.length(); i++) {
            char c = secondsPart.charAt(i);
            if (c == '.' || c == ',' || c == ':') {
                separator = i;
                break;
            }
        }
        String integerPart = separator < 0 ? secondsPart : secondsPart.substring(0, separator);
        String fractionPart = separator < 0 ? "" : secondsPart.substring(separator + 1);
        if (integerPart.length() == 0 || !isDigits(integerPart) || integerPart.length() > 6) {
            return null;
        }
        if (!isDigits(fractionPart) && fractionPart.length() > 0) {
            return null;
        }

        long seconds = Long.parseLong(integerPart);
        long millis = 0L;
        if (fractionPart.length() == 1) {
            millis = Long.parseLong(fractionPart) * 100L;
        } else if (fractionPart.length() == 2) {
            millis = Long.parseLong(fractionPart) * 10L;
        } else if (fractionPart.length() >= 3) {
            millis = Long.parseLong(fractionPart.substring(0, 3));
        }

        long total = seconds * 1000L + millis;
        total += Long.parseLong(minutes) * 60000L;
        if (hours != null) {
            total += Long.parseLong(hours) * 3600000L;
        }
        return Long.valueOf(total);
    }

    /**
     * 解析逐字标签：返回去掉标签后的文本，以及每个逐字单元的时间戳与它在文本中的起始字符下标。
     *
     * <p>同时支持增强型 LRC 的 &lt;mm:ss.xx&gt; 与部分歌词源使用的 [mm:ss.xxx]：
     * 标签写在它修饰的文字之前（&lt;00:12.00&gt;Hello / [00:12.000]你）；如果第一个标签
     * 之前还有文字，那段文字归到行的起始时间一起唱。没有有效标签时 times 为 null。</p>
     */
    private static WordTags parseWordTags(String raw, long lineTime) {
        WordTags result = new WordTags();
        if (raw == null) {
            return result;
        }
        int length = raw.length();
        StringBuilder clean = new StringBuilder(length);
        long[] times = new long[8];
        int[] offsets = new int[8];
        int words = 0;
        boolean textBefore = false;

        int i = 0;
        while (i < length) {
            char c = raw.charAt(i);
            if (c == '<' || c == '[') {
                char closer = c == '<' ? '>' : ']';
                int end = raw.indexOf(closer, i + 1);
                if (end > 0) {
                    String token = raw.substring(i + 1, end).trim();
                    Long stamp = parseTimeTag(token);
                    if (stamp == null && isTimeLikeToken(token)) {
                        // 形似时间戳但格式有误（例如 [01:34.787]）：直接丢掉，不能当歌词显示
                        i = end + 1;
                        continue;
                    }
                    if (stamp != null) {
                        // 行尾的时间标签通常是下一句的开始/本句结束标记，不是逐字标签。
                        int next = end + 1;
                        boolean hasFollowingText = false;
                        while (next < length) {
                            if (!Character.isWhitespace(raw.charAt(next))) {
                                hasFollowingText = true;
                                break;
                            }
                            next++;
                        }
                        if (!hasFollowingText) {
                            i = end + 1;
                            continue;
                        }
                        if (words == 0 && textBefore) {
                            // 第一个标签之前的文字：优先跟行的起始时间，没有行时间时用该标签的时间
                            words = 1;
                            times[0] = lineTime >= 0L ? lineTime : stamp.longValue();
                            offsets[0] = 0;
                        }
                        if (words == times.length) {
                            long[] grownTimes = new long[words * 2];
                            System.arraycopy(times, 0, grownTimes, 0, words);
                            times = grownTimes;
                            int[] grownOffsets = new int[words * 2];
                            System.arraycopy(offsets, 0, grownOffsets, 0, words);
                            offsets = grownOffsets;
                        }
                        times[words] = stamp.longValue();
                        offsets[words] = clean.length();
                        words++;
                        i = end + 1;
                        continue;
                    }
                }
            }
            if (c != ' ') {
                textBefore = true;
            }
            clean.append(c);
            i++;
        }

        result.text = clean.toString();
        if (words == 0) {
            return result;
        }
        int kept = normalizeWordOffsets(result.text, offsets, times, words);
        if (kept == 0) {
            return result;
        }
        long[] keptTimes = new long[kept];
        int[] keptOffsets = new int[kept];
        System.arraycopy(times, 0, keptTimes, 0, kept);
        System.arraycopy(offsets, 0, keptOffsets, 0, kept);
        result.times = keptTimes;
        result.offsets = keptOffsets;
        return result;
    }

    /**
     * 整理逐字下标：跳过词前空格、保证单调递增，并丢掉落在文本末尾之外的单元。
     * 结果就地写回 {@code offsets} 与 {@code times} 的前若干项，返回有效个数。
     */
    private static int normalizeWordOffsets(String text, int[] offsets, long[] times, int count) {
        int textLength = text.length();
        int cursor = 0;
        int kept = 0;
        for (int i = 0; i < count; i++) {
            int offset = offsets[i];
            if (offset < cursor) {
                offset = cursor;
            }
            while (offset < textLength && text.charAt(offset) == ' ') {
                offset++;
            }
            if (offset >= textLength) {
                continue;
            }
            if (kept > 0 && offset == offsets[kept - 1]) {
                continue;
            }
            offsets[kept] = offset;
            times[kept] = times[i];
            kept++;
            cursor = offset;
        }
        return kept;
    }

    /** 整体平移逐字时间戳（同一行有多个时间戳时，逐字时间跟着第一段一起挪）。 */
    private static long[] shiftTimes(long[] source, long shift) {
        long[] out = new long[source.length];
        for (int i = 0; i < source.length; i++) {
            long value = source[i] + shift;
            out[i] = value < 0L ? 0L : value;
        }
        return out;
    }

    /** {@link #parseWordTags(String, long)} 的结果。 */
    private static final class WordTags {
        String text = "";
        long[] times;
        int[] offsets;
    }
    /** 只由数字与时间分隔符组成、且至少含一个冒号 → 视为（可能残缺的）时间标签。 */
    private static boolean isTimeLikeToken(String token) {
        if (token == null || token.length() == 0) {
            return false;
        }
        boolean colon = false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == ':' || c == '.' || c == ',' || c == '-' || c == '+' || c == ' ') {
                if (c == ':') {
                    colon = true;
                }
                continue;
            }
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return colon;
    }

    private static boolean isDigits(String value) {
        if (value == null) {
            return false;
        }
        if (value.length() == 0) {
            return true;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }
}
