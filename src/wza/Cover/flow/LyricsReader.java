package wza.Cover.flow;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 读取音频文件里“内嵌”的歌词。
 *
 * <p>按容器依次尝试：</p>
 * <ul>
 *     <li>ID3v2：USLT（普通歌词）、SYLT（同步歌词，整句或逐词，都转成 LRC 文本）、TXXX 中描述含 LYRIC 的帧；</li>
 *     <li>FLAC：VORBIS_COMMENT 元数据块中的 LYRICS / UNSYNCEDLYRICS / LYRIC；</li>
 *     <li>Ogg（Vorbis / Opus）：注释头中同样的字段；</li>
 *     <li>MP4 / M4A：moov.udta.meta.ilst 下的 ©lyr 原子；</li>
 *     <li>兜底：文件里出现的 ID3 块（例如 WAV 中的 id3 chunk）。</li>
 * </ul>
 *
 * <p>只读取文件头部若干字节（见 {@link #MAX_HEADER_BYTES}），避免把整个音频读进内存。</p>
 */
public final class LyricsReader {

    private static Context appContext;

    private static final int MAX_HEADER_BYTES = 2 * 1024 * 1024;
    private static final int READ_CHUNK = 16 * 1024;
    private static final int MAX_ATOM_DEPTH = 6;
    private static final String KEY_LYRICS = "LYRICS";
    private static final String KEY_UNSYNCED = "UNSYNCEDLYRICS";
    private static final String KEY_LYRIC = "LYRIC";
    /** 逐词模式下，条目之间停顿超过这个时长就另起一行。 */
    private static final long SYLT_LINE_GAP_MS = 900L;

    private LyricsReader() {
    }

    /** 读取内嵌歌词，找不到时返回 {@link Lyrics#EMPTY}。可能阻塞，请放在工作线程调用。 */
    public static Lyrics read(Context context, Track track) {
        if (context != null) appContext = context.getApplicationContext();
        if (track == null) {
            return Lyrics.EMPTY;
        }
        // 在线曲目没有本地文件：歌词来自 LX 音源的 lyric 动作，缓存在 OnlineMedia 里
        if (track.online) {
            return readOnline(track);
        }
        if (context == null || track.uri == null) {
            return Lyrics.EMPTY;
        }
        String raw = readRawText(context, track);
        if (raw != null && context != null
                && !PlayerPreferences.isLocalWordLyricsEnabled(context)) {
            raw = stripWordTags(raw);
        }
        if (raw == null) {
            return readOnline(track);
        }
        Lyrics parsed = parseSafely(raw, track);
        if (parsed.isEmpty()) {
            // 本地文件里没有歌词（常见于从在线下载来的文件）：回退到在线缓存
            Lyrics online = readOnline(track);
            if (!online.isEmpty()) {
                return online;
            }
        }
        return parsed;
    }

    /** 读取在线曲目缓存里的歌词；没有缓存时返回空歌词。 */
    private static Lyrics readOnline(Track track) {
        String raw = OnlineMedia.getLyricText(track);
        if (raw == null || raw.length() == 0) {
            return Lyrics.EMPTY;
        }
        if (appContext != null) {
            boolean wordAllowed = track.online || track.imported
                    ? PlayerPreferences.isOnlineWordLyricsEnabled(appContext)
                    : PlayerPreferences.isLocalWordLyricsEnabled(appContext);
            if (!wordAllowed) raw = stripWordTags(raw);
        }
        return parseSafely(raw, track);
    }

    /** 关闭逐字歌词时，在解析前去掉行内逐字标签，只保留行时间戳。 */
    static String stripWordTags(String raw) {
        if (raw == null || raw.length() == 0) return raw;
        StringBuilder out = new StringBuilder(raw.length());
        String[] lines = raw.replace("\r", "\n").split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String value = line;
            int cursor = 0;
            if (value.startsWith("[")) {
                int end = value.indexOf(']');
                if (end > 0 && isTimeTag(value.substring(1, end))) {
                    out.append(value, 0, end + 1);
                    cursor = end + 1;
                }
            }
            String rest = value.substring(cursor);
            rest = rest.replaceAll("<\\s*\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?\\s*>", "");
            rest = rest.replaceAll("\\[\\s*\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?\\s*\\]", "");
            out.append(rest);
            if (i < lines.length - 1) out.append('\n');
        }
        return out.toString();
    }

    private static boolean isTimeTag(String tag) {
        if (tag == null) return false;
        return tag.matches("\\s*\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?\\s*")
                || tag.toLowerCase(java.util.Locale.ROOT).startsWith("offset:");
    }

    /** 解析歌词文本；失败时按「没有歌词」处理（工作线程抛异常会直接终止进程）。 */
    private static Lyrics parseSafely(String raw, Track track) {
        try {
            return Lyrics.parse(raw, songScript(track));
        } catch (RuntimeException e) {
            return Lyrics.EMPTY;
        }
    }

    /**
     * 曲目元数据所用的文字：双语歌词靠它判断哪一行才是与歌曲同语言的原文。
     *
     * <p>标题权重最高（最能代表歌曲语言），艺术家与专辑各算一票；
     * 三者互相矛盾（例如英文标题 + 中文艺术家）时返回 {@link Lyrics#SCRIPT_UNKNOWN}，
     * 此时保持歌词文件里的原始顺序，不做校正。 </p>
     */
    private static int songScript(Track track) {
        int cjk = 0;
        int latin = 0;
        int[] scripts = {Lyrics.scriptOf(track.title), Lyrics.scriptOf(track.artist),
                Lyrics.scriptOf(track.album)};
        int[] weights = {2, 1, 1};
        for (int i = 0; i < scripts.length; i++) {
            if (scripts[i] == Lyrics.SCRIPT_CJK) {
                cjk += weights[i];
            } else if (scripts[i] == Lyrics.SCRIPT_LATIN) {
                latin += weights[i];
            }
        }
        if (cjk > latin) {
            return Lyrics.SCRIPT_CJK;
        }
        if (latin > cjk) {
            return Lyrics.SCRIPT_LATIN;
        }
        return Lyrics.SCRIPT_UNKNOWN;
    }

    private static String readRawText(Context context, Track track) {
        InputStream stream = null;
        try {
            stream = context.getContentResolver().openInputStream(track.uri);
            if (stream == null) {
                return null;
            }
            byte[] data = readHeader(stream);
            if (data == null || data.length < 16) {
                return null;
            }
            return extractLyrics(data);
        } catch (IOException e) {
            return null;
        } catch (SecurityException e) {
            return null;
        } catch (OutOfMemoryError e) {
            return null;
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static byte[] readHeader(InputStream stream) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(READ_CHUNK);
        byte[] chunk = new byte[READ_CHUNK];
        int total = 0;
        while (total < MAX_HEADER_BYTES) {
            int want = Math.min(chunk.length, MAX_HEADER_BYTES - total);
            int read = stream.read(chunk, 0, want);
            if (read <= 0) {
                break;
            }
            buffer.write(chunk, 0, read);
            total += read;
        }
        return buffer.toByteArray();
    }

    private static String extractLyrics(byte[] data) {
        if (matches(data, 0, "ID3")) {
            String text = fromId3(data, 0);
            if (isUsable(text)) {
                return text;
            }
        }
        if (matches(data, 0, "fLaC")) {
            String text = fromFlac(data);
            if (isUsable(text)) {
                return text;
            }
        }
        if (matches(data, 4, "ftyp") || matches(data, 4, "moov")) {
            String text = fromMp4(data);
            if (isUsable(text)) {
                return text;
            }
            text = fromMp4Tag(data);
            if (isUsable(text)) {
                return text;
            }
        }
        String text = fromVorbisComment(data, 0);
        if (isUsable(text)) {
            return text;
        }
        int id3Start = indexOfAscii(data, "ID3", 1);
        if (id3Start > 0) {
            text = fromId3(data, id3Start);
            if (isUsable(text)) {
                return text;
            }
        }
        return null;
    }

    private static boolean isUsable(String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.trim();
        if (trimmed.length() < 2) {
            return false;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            boolean visible = c == '\n' || c == '\r' || c == '[' || c == '<' || (c >= 0x20 && c != 0x7F);
            if (visible) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ ID3v2

    private static String fromId3(byte[] data, int tagStart) {
        if (tagStart + 10 > data.length) {
            return null;
        }
        int version = data[tagStart + 3] & 0xFF;
        int flags = data[tagStart + 4] & 0xFF;
        int tagSize = syncSafe(data, tagStart + 6);
        if (tagSize <= 0) {
            return null;
        }
        int start = tagStart + 10;
        int end = Math.min(data.length, start + tagSize);
        if ((flags & 0x40) != 0) {
            if (version >= 4) {
                start += syncSafe(data, start);
            } else {
                start += beInt(data, start) + 4;
            }
        }
        if (start >= end) {
            return null;
        }
        byte[] payload;
        if ((flags & 0x80) != 0) {
            payload = deUnsynchronise(data, start, end);
        } else {
            payload = sub(data, start, end);
        }
        return readId3Frames(payload, version <= 0 || version > 4 ? 3 : version);
    }

    private static String readId3Frames(byte[] payload, int version) {
        int idLength = version == 2 ? 3 : 4;
        int headerLength = version == 2 ? 6 : 10;
        String plain = null;
        String synced = null;
        int cursor = 0;
        while (cursor + headerLength <= payload.length) {
            String frameId = ascii(payload, cursor, idLength);
            if (frameId.length() < idLength || frameId.charAt(0) == 0) {
                break;
            }
            int size;
            if (version == 2) {
                size = be24(payload, cursor + 3);
            } else if (version >= 4) {
                size = syncSafe(payload, cursor + 4);
            } else {
                size = beInt(payload, cursor + 4);
            }
            int flags = version == 2 ? 0 : beShort(payload, cursor + 8);
            int contentStart = cursor + headerLength;
            if (size <= 0 || contentStart + size > payload.length) {
                break;
            }
            int contentEnd = contentStart + size;
            int frameEnd = contentEnd;
            int formatFlags = flags & 0xFF;
            boolean compressed = (formatFlags & 0x0C) != 0;
            byte[] content = payload;
            if ((formatFlags & 0x02) != 0) {
                content = deUnsynchronise(payload, contentStart, contentEnd);
                contentStart = 0;
                contentEnd = content.length;
            }
            if ((formatFlags & 0x01) != 0) {
                contentStart += 4;
            }
            if (!compressed && contentStart < contentEnd) {
                if ("USLT".equals(frameId) || "ULT".equals(frameId)) {
                    if (plain == null) {
                        plain = readUslt(content, contentStart, contentEnd);
                    }
                } else if ("SYLT".equals(frameId) || "SLT".equals(frameId)) {
                    if (synced == null) {
                        synced = readSylt(content, contentStart, contentEnd);
                    }
                } else if ("TXXX".equals(frameId) || "TXX".equals(frameId)) {
                    if (plain == null) {
                        plain = readTxxx(content, contentStart, contentEnd);
                    }
                }
            }
            cursor = frameEnd;
        }
        if (isUsable(synced)) {
            return synced;
        }
        return plain;
    }

    /** USLT：编码(1) + 语言(3) + 内容描述（以 0 结尾）+ 歌词正文。 */
    private static String readUslt(byte[] data, int offset, int end) {
        if (offset + 4 > end) {
            return null;
        }
        int encoding = data[offset] & 0xFF;
        int textStart = skipTerminated(data, offset + 4, end, encoding);
        return decodeText(data, textStart, end - textStart, encoding);
    }

    /** SYLT 的一个条目：一段文字 + 起始时间。 */
    private static final class SyltEntry {
        String text;
        long time;
    }

    /**
     * SYLT：转成 LRC 文本，交给 {@link Lyrics#parse(String)} 处理。
     *
     * <p>不同编码器的粒度差别很大：有的每条就是一句歌词，有的把每个词、每个字都写成一条。
     * 这里按平均文本长度判断粒度：逐词条目会合并成行，行内用增强型 LRC 的
     * &lt;mm:ss.xxx&gt; 标签保留逐字时间，交给视图做逐字擦拭。</p>
     */
    private static String readSylt(byte[] data, int offset, int end) {
        if (offset + 6 > end) {
            return null;
        }
        int encoding = data[offset] & 0xFF;
        int timestampFormat = data[offset + 4] & 0xFF;
        if (timestampFormat != 2) {
            return null; // 只支持“毫秒”时间戳格式
        }
        int cursor = skipTerminated(data, offset + 6, end, encoding);
        SyltEntry[] entries = new SyltEntry[16];
        int count = 0;
        int totalLength = 0;
        while (cursor < end) {
            int textEnd = skipTerminated(data, cursor, end, encoding);
            String text = decodeText(data, cursor, textEnd - cursor, encoding);
            if (textEnd + 4 > end) {
                break;
            }
            long stamp = beInt(data, textEnd) & 0xFFFFFFFFL;
            if (text != null && text.length() > 0) {
                if (count == entries.length) {
                    SyltEntry[] grown = new SyltEntry[entries.length * 2];
                    System.arraycopy(entries, 0, grown, 0, entries.length);
                    entries = grown;
                }
                SyltEntry entry = new SyltEntry();
                entry.text = text;
                entry.time = stamp;
                entries[count] = entry;
                totalLength += text.length();
                count++;
            }
            cursor = textEnd + 4;
        }
        if (count == 0) {
            return null;
        }
        if (isWordLevelSylt(count, totalLength)) {
            return buildWordSyltLrc(entries, count);
        }
        return buildLineSyltLrc(entries, count);
    }

    /** 条目够多且平均长度很短时，按“逐词/逐字”处理。 */
    private static boolean isWordLevelSylt(int count, int totalLength) {
        if (count < 8) {
            return false;
        }
        return totalLength < count * 8;
    }

    /** 每条一句：适用于编码器把整句歌词都写进 SYLT 的情况。 */
    private static String buildLineSyltLrc(SyltEntry[] entries, int count) {
        StringBuilder builder = new StringBuilder(count * 24);
        for (int i = 0; i < count; i++) {
            builder.append(formatLrcTime(entries[i].time)).append(entries[i].text).append('\n');
        }
        return builder.toString();
    }

    /** 逐词模式：把条目合并成行，行内保留 &lt;mm:ss.xxx&gt; 逐字时间。 */
    private static String buildWordSyltLrc(SyltEntry[] entries, int count) {
        StringBuilder builder = new StringBuilder(count * 28);
        StringBuilder line = new StringBuilder(64);
        long lineStart = entries[0].time;
        for (int i = 0; i < count; i++) {
            SyltEntry entry = entries[i];
            if (i > 0 && shouldBreakSyltLine(entries[i - 1], entry.time - entries[i - 1].time, line.length())) {
                builder.append(formatLrcTime(lineStart)).append(line).append('\n');
                line.setLength(0);
                lineStart = entry.time;
            }
            line.append(formatWordTime(entry.time));
            appendSyltText(line, entry.text);
        }
        if (line.length() > 0) {
            builder.append(formatLrcTime(lineStart)).append(line).append('\n');
        }
        return builder.toString();
    }

    /** 停顿明显变长、上一段以句末标点收尾，或带有换行标记时，另起一行。 */
    private static boolean shouldBreakSyltLine(SyltEntry previous, long gapMs, int lineLength) {
        if (lineLength == 0) {
            return false;
        }
        String text = previous.text;
        if (text.indexOf('\n') >= 0) {
            return true;
        }
        if (gapMs >= SYLT_LINE_GAP_MS) {
            return true;
        }
        return isSentenceEnd(text.charAt(text.length() - 1));
    }

    private static boolean isSentenceEnd(char c) {
        return c == '。' || c == '！' || c == '？' || c == '；'
                || c == '.' || c == '!' || c == '?' || c == ';';
    }

    /** 追加条目文字，丢掉只用于标记换行的控制字符。 */
    private static void appendSyltText(StringBuilder line, String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') {
                continue;
            }
            line.append(c);
        }
    }

    private static String readTxxx(byte[] data, int offset, int end) {
        if (offset + 1 > end) {
            return null;
        }
        int encoding = data[offset] & 0xFF;
        int descriptionEnd = skipTerminated(data, offset + 1, end, encoding);
        String description = decodeText(data, offset + 1, descriptionEnd - offset - 1, encoding);
        if (description == null) {
            return null;
        }
        String upper = description.toUpperCase(Locale.US);
        if (upper.indexOf("LYRIC") < 0) {
            return null;
        }
        return decodeText(data, descriptionEnd, end - descriptionEnd, encoding);
    }

    /** LRC 的行时间标签：[mm:ss.xx]。 */
    private static String formatLrcTime(long millis) {
        return formatLrcStamp(millis, '[', ']', 2);
    }

    /** 增强型 LRC 的逐字时间标签：保留毫秒精度，&lt;mm:ss.xxx&gt;。 */
    private static String formatWordTime(long millis) {
        return formatLrcStamp(millis, '<', '>', 3);
    }

    /** 生成时间标签，{@code fractionDigits} 为 3 时保留毫秒。 */
    private static String formatLrcStamp(long millis, char open, char close, int fractionDigits) {
        long total = millis < 0L ? 0L : millis;
        long minutes = total / 60000L;
        long seconds = (total % 60000L) / 1000L;
        long fraction = total % 1000L;
        StringBuilder builder = new StringBuilder(14);
        builder.append(open);
        if (minutes < 10L) {
            builder.append('0');
        }
        builder.append(minutes).append(':');
        if (seconds < 10L) {
            builder.append('0');
        }
        builder.append(seconds).append('.');
        if (fractionDigits >= 3) {
            if (fraction < 100L) {
                builder.append('0');
            }
            if (fraction < 10L) {
                builder.append('0');
            }
            builder.append(fraction);
        } else {
            long hundredths = fraction / 10L;
            if (hundredths < 10L) {
                builder.append('0');
            }
            builder.append(hundredths);
        }
        builder.append(close);
        return builder.toString();
    }

    // ------------------------------------------------------------------ FLAC / Vorbis

    private static String fromFlac(byte[] data) {
        int cursor = 4;
        while (cursor + 4 <= data.length) {
            int header = data[cursor] & 0xFF;
            boolean last = (header & 0x80) != 0;
            int type = header & 0x7F;
            int length = be24(data, cursor + 1);
            int start = cursor + 4;
            int end = Math.min(data.length, start + length);
            if (type == 4) {
                String text = fromVorbisBlock(data, start, end);
                if (isUsable(text)) {
                    return text;
                }
            }
            if (last || length <= 0) {
                break;
            }
            cursor = end;
        }
        return null;
    }

    /** FLAC 的 Vorbis comment：字段带 4 字节小端长度前缀。 */
    private static String fromVorbisBlock(byte[] data, int start, int end) {
        if (start + 8 > end) {
            return null;
        }
        int vendorLength = leInt(data, start);
        if (vendorLength < 0 || vendorLength > end - start) {
            return null;
        }
        int cursor = start + 4 + vendorLength;
        if (cursor + 4 > end) {
            return null;
        }
        int count = leInt(data, cursor);
        cursor += 4;
        if (count < 0 || count > 4096) {
            return null;
        }
        for (int i = 0; i < count && cursor + 4 <= end; i++) {
            int length = leInt(data, cursor);
            cursor += 4;
            if (length <= 0 || cursor + length > end) {
                break;
            }
            String entry = decodeText(data, cursor, length, 3);
            cursor += length;
            String text = lyricsFromEntry(entry);
            if (isUsable(text)) {
                return text;
            }
        }
        return null;
    }

    /** Ogg（Vorbis / Opus）与兜底：直接搜索解析歌词字段，字段以 0 结尾（无长度前缀）。 */
    private static String fromVorbisComment(byte[] data, int from) {
        String[] keys = {KEY_UNSYNCED + "=", KEY_LYRICS + "=", KEY_LYRIC + "="};
        for (int i = 0; i < keys.length; i++) {
            int index = indexOfAscii(data, keys[i], from);
            if (index < 0) {
                continue;
            }
            int start = index + keys[i].length();
            int end = start;
            while (end < data.length && data[end] != 0) {
                end++;
            }
            String text = decodeText(data, start, end - start, 3);
            if (isUsable(text)) {
                return text;
            }
        }
        return null;
    }

    private static String lyricsFromEntry(String entry) {
        if (entry == null) {
            return null;
        }
        int equals = entry.indexOf('=');
        if (equals <= 0) {
            return null;
        }
        String key = entry.substring(0, equals).trim().toUpperCase(Locale.US);
        if (KEY_LYRICS.equals(key) || KEY_UNSYNCED.equals(key) || KEY_LYRIC.equals(key)) {
            return entry.substring(equals + 1);
        }
        return null;
    }

    // ------------------------------------------------------------------ MP4 / M4A

    private static String fromMp4(byte[] data) {
        return scanAtoms(data, 0, data.length, 0, false);
    }

    private static String scanAtoms(byte[] data, int start, int end, int depth, boolean insideLyrics) {
        if (depth > MAX_ATOM_DEPTH) {
            return null;
        }
        int cursor = start;
        while (cursor + 8 <= end) {
            int size = beInt(data, cursor);
            String type = ascii(data, cursor + 4, 4);
            int headerSize = 8;
            if (size == 1) {
                if (cursor + 16 > end) {
                    break;
                }
                long big = ((long) beInt(data, cursor + 8) << 32) | (beInt(data, cursor + 12) & 0xFFFFFFFFL);
                if (big > Integer.MAX_VALUE) {
                    break;
                }
                size = (int) big;
                headerSize = 16;
            } else if (size == 0) {
                size = end - cursor;
            }
            if (size < headerSize) {
                break;
            }
            int contentStart = cursor + headerSize;
            int contentEnd = Math.min(end, cursor + size);
            if (insideLyrics && "data".equals(type)) {
                if (contentStart + 8 <= contentEnd) {
                    return decodeText(data, contentStart + 8, contentEnd - contentStart - 8, 3);
                }
                return null;
            }
            String found = null;
            if ("moov".equals(type) || "udta".equals(type) || "ilst".equals(type)) {
                found = scanAtoms(data, contentStart, contentEnd, depth + 1, false);
            } else if ("meta".equals(type)) {
                found = scanAtoms(data, contentStart + 4, contentEnd, depth + 1, false);
            } else if ("\u00A9lyr".equals(type)) {
                found = scanAtoms(data, contentStart, contentEnd, depth + 1, true);
            }
            if (found != null) {
                return found;
            }
            cursor = contentEnd;
        }
        return null;
    }

    /** 兜底：moov 原子被截断时，直接按 ©lyr / data 标记定位。 */
    private static String fromMp4Tag(byte[] data) {
        int index = indexOfAscii(data, "\u00A9lyr", 0);
        while (index >= 0) {
            int dataAtom = indexOfAscii(data, "data", index + 4);
            if (dataAtom > 0 && dataAtom + 12 < data.length) {
                int start = dataAtom + 12;
                int end = dataAtom + 12 + 8192;
                if (end > data.length) {
                    end = data.length;
                }
                String text = decodeText(data, start, end - start, 3);
                if (isUsable(text)) {
                    return text;
                }
            }
            index = indexOfAscii(data, "\u00A9lyr", index + 4);
        }
        return null;
    }

    // ------------------------------------------------------------------ 通用辅助

    private static String decodeText(byte[] data, int offset, int length, int encoding) {
        if (length <= 0 || offset < 0 || offset + length > data.length) {
            return "";
        }
        Charset charset;
        if (encoding == 0) {
            charset = StandardCharsets.ISO_8859_1;
        } else if (encoding == 1) {
            charset = StandardCharsets.UTF_16;
        } else if (encoding == 2) {
            charset = StandardCharsets.UTF_16BE;
        } else {
            charset = StandardCharsets.UTF_8;
        }
        String value;
        try {
            value = new String(data, offset, length, charset);
        } catch (RuntimeException e) {
            value = new String(data, offset, length, StandardCharsets.ISO_8859_1);
        }
        return trimInvisible(value);
    }

    private static String trimInvisible(String value) {
        int end = value.length();
        while (end > 0 && isInvisible(value.charAt(end - 1))) {
            end--;
        }
        int start = 0;
        while (start < end && isInvisible(value.charAt(start))) {
            start++;
        }
        return value.substring(start, end);
    }

    private static boolean isInvisible(char c) {
        return c == '\u0000' || c == '\uFEFF' || c == ' ' || c == '\r' || c == '\n' || c == '\t';
    }

    /** 返回以 0（或双字节 0）结尾的字符串之后的位置。 */
    private static int skipTerminated(byte[] data, int offset, int end, int encoding) {
        if (encoding == 1 || encoding == 2) {
            int i = offset;
            while (i + 1 < end) {
                if (data[i] == 0 && data[i + 1] == 0) {
                    return i + 2;
                }
                i += 2;
            }
            return end;
        }
        int i = offset;
        while (i < end) {
            if (data[i] == 0) {
                return i + 1;
            }
            i++;
        }
        return end;
    }

    private static byte[] deUnsynchronise(byte[] data, int start, int end) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(16, end - start));
        int i = start;
        while (i < end) {
            byte value = data[i];
            if (value == (byte) 0xFF && i + 1 < end && data[i + 1] == 0) {
                out.write(0xFF);
                i += 2;
                continue;
            }
            out.write(value);
            i++;
        }
        return out.toByteArray();
    }

    private static byte[] sub(byte[] data, int start, int end) {
        int length = end - start;
        if (length <= 0) {
            return new byte[0];
        }
        byte[] copy = new byte[length];
        System.arraycopy(data, start, copy, 0, length);
        return copy;
    }

    private static boolean matches(byte[] data, int offset, String ascii) {
        if (offset < 0 || offset + ascii.length() > data.length) {
            return false;
        }
        for (int i = 0; i < ascii.length(); i++) {
            if ((data[offset + i] & 0xFF) != ascii.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static String ascii(byte[] data, int offset, int length) {
        if (offset < 0 || length <= 0 || offset + length > data.length) {
            return "";
        }
        StringBuilder builder = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            builder.append((char) (data[offset + i] & 0xFF));
        }
        return builder.toString();
    }

    /** 忽略大小写的 ASCII 搜索（不区分大小写仅针对字母，其它字节按原值比较）。 */
    private static int indexOfAscii(byte[] data, String needle, int from) {
        if (needle == null || needle.length() == 0) {
            return -1;
        }
        int last = data.length - needle.length();
        for (int i = Math.max(0, from); i <= last; i++) {
            boolean hit = true;
            for (int j = 0; j < needle.length(); j++) {
                char expected = needle.charAt(j);
                if (expected >= 'a' && expected <= 'z') {
                    expected = (char) (expected - 32);
                }
                char actual = (char) (data[i + j] & 0xFF);
                if (actual >= 'a' && actual <= 'z') {
                    actual = (char) (actual - 32);
                }
                if (actual != expected) {
                    hit = false;
                    break;
                }
            }
            if (hit) {
                return i;
            }
        }
        return -1;
    }

    private static int beShort(byte[] data, int offset) {
        if (offset < 0 || offset + 2 > data.length) {
            return 0;
        }
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private static int be24(byte[] data, int offset) {
        if (offset < 0 || offset + 3 > data.length) {
            return 0;
        }
        return ((data[offset] & 0xFF) << 16) | ((data[offset + 1] & 0xFF) << 8) | (data[offset + 2] & 0xFF);
    }

    private static int beInt(byte[] data, int offset) {
        if (offset < 0 || offset + 4 > data.length) {
            return 0;
        }
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    private static int leInt(byte[] data, int offset) {
        if (offset < 0 || offset + 4 > data.length) {
            return 0;
        }
        return (data[offset] & 0xFF)
                | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16)
                | ((data[offset + 3] & 0xFF) << 24);
    }

    /** ID3v2 的 syncsafe 长度（每字节只用低 7 位）。 */
    private static int syncSafe(byte[] data, int offset) {
        if (offset < 0 || offset + 4 > data.length) {
            return 0;
        }
        return ((data[offset] & 0x7F) << 21)
                | ((data[offset + 1] & 0x7F) << 14)
                | ((data[offset + 2] & 0x7F) << 7)
                | (data[offset + 3] & 0x7F);
    }
}
