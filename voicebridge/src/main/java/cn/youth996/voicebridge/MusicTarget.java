package cn.youth996.voicebridge;

/**
 * 支持语音唤醒的目标音乐 App。
 *
 * <p>车机版与手机版包名可能不同，按顺序探测第一个已安装的包名。
 * 汽水音乐目前没有公开的搜索深链，跳转时会退化为“打开 App”并提示手动搜索。
 */
public enum MusicTarget {

    QQ("QQ音乐",
            new String[]{"com.tencent.qqmusiccar", "com.tencent.qqmusic"},
            new String[]{
                    // QQ 音乐车机版（实测 search_type=1、mode=1 会把关键词填入搜索框）
                    "qqmusiccar://qqmusic.com/SearchFragment?search_type=1&search_word=%s&mode=1",
                    // QQ 音乐手机版
                    "qqmusic://qq.com/ui/search?key=%s",
                    "qqmusic://qq.com/ui/search?p=%s"
            },
            true),

    QISHUI("汽水音乐",
            new String[]{"com.luna.music.car", "com.luna.music"},
            new String[]{
                    // 只能打开搜索页，关键词需要由无障碍服务写入搜索框
                    "byted://deeplink/search/main?keyword=%s",
                    "byted://deeplink/search/main"
            },
            false);

    public final String label;
    public final String[] packages;
    public final String[] searchUriTemplates;
    /** 深链是否能把关键词带入搜索框 */
    public final boolean prefillsQuery;

    MusicTarget(String label, String[] packages, String[] searchUriTemplates, boolean prefillsQuery) {
        this.label = label;
        this.packages = packages;
        this.searchUriTemplates = searchUriTemplates;
        this.prefillsQuery = prefillsQuery;
    }

    public static MusicTarget fromKey(String key) {
        if (key != null) {
            for (MusicTarget target : values()) {
                if (target.name().equals(key)) {
                    return target;
                }
            }
        }
        return null;
    }
}
