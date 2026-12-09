package cn.youth996.voicebridge;

import android.os.Bundle;

/**
 * 解析小迪语音广播里的槽位。
 *
 * <p>实测小迪的槽位并不稳定：
 * 「播放周杰伦的歌」只给 {@code EXTRA_ARTIST_SEARCH}；
 * 「播放情歌」会把歌名解析进 {@code EXTRA_PROGRAM_TAGS}；
 * 「播放晴天」通常给 {@code EXTRA_KEYWORDS_SEARCH}。
 */
public final class VoiceCommand {

    public static final String EXTRA_KEYWORDS = "EXTRA_KEYWORDS_SEARCH";
    public static final String EXTRA_ARTIST = "EXTRA_ARTIST_SEARCH";
    public static final String EXTRA_TAGS = "EXTRA_PROGRAM_TAGS";

    private static final String[] PLAY_PREFIXES = {
            "播放一下", "给我播放", "播放", "来一首", "来首", "放一首", "放首",
            "我想听", "想听", "听听", "来听"
    };

    private VoiceCommand() {
    }

    /**
     * 组合出适合目标音乐 App 搜索的关键词，例如「周杰伦 晴天」。
     *
     * @return 无有效内容时返回 null
     */
    public static String buildQuery(Bundle extras) {
        if (extras == null) {
            return null;
        }
        String keyword = trimToNull(extras.getString(EXTRA_KEYWORDS));
        String tags = trimToNull(extras.getString(EXTRA_TAGS));
        String artist = trimToNull(extras.getString(EXTRA_ARTIST));

        String word = stripPlayPrefix(keyword != null ? keyword : tags);
        if (artist != null && word != null && !word.contains(artist)) {
            return artist + " " + word;
        }
        if (word != null) {
            return word;
        }
        return artist;
    }

    private static String stripPlayPrefix(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        for (String prefix : PLAY_PREFIXES) {
            if (value.startsWith(prefix)) {
                value = value.substring(prefix.length()).trim();
                break;
            }
        }
        String lower = value.toLowerCase();
        for (String prefix : new String[]{"play ", "play:", "song ", "search "}) {
            if (lower.startsWith(prefix)) {
                value = value.substring(prefix.length()).trim();
                break;
            }
        }
        return value.isEmpty() ? null : value;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
