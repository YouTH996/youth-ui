package cn.youth996.ui.service;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.Rating;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cn.youth996.ui.core.DesktopCardSettings;
import cn.youth996.ui.manager.LyricsFetcher;
import kotlin.Suppress;

public class MediaNotificationListenerService extends NotificationListenerService {
    private static final String TAG = "MediaNotificationService";
    private static volatile MediaNotificationListenerService instance = null;
    private static final int POLL_INTERVAL = 500;
    /** LRC 时间标签：[mm:ss]、[mm:ss.xx]、[mm:ss.xxx] */
    private static final Pattern LRC_TAG_PATTERN =
            Pattern.compile("\\[\\d+:\\d+(?:[.:]\\d+)?\\]");
    /** 带分组的 LRC 时间标签，用于逐行解析 */
    private static final Pattern LRC_LINE_PATTERN =
            Pattern.compile("\\[(\\d+):(\\d+)(?:[.:](\\d+))?\\]");
    
    private MediaSessionManager mediaSessionManager;
    private MediaController mediaController;
    private MediaController.Callback mediaCallback;
    private Handler handler;
    private Runnable pollRunnable;
    
    private String currentPackage = "";
    private String currentTitle = "";
    private String currentArtist = "";
    private Bitmap currentAlbumArt = null;
    private boolean isPlaying = false;
    private List<LyricLine> currentLyrics = new ArrayList<>();
    private long currentPosition = 0;
    /** 上一次解析的歌词原文，避免轮询时反复重解析同一份歌词 */
    private String lastParsedLyric = null;
    /** 在线歌词匹配与本地缓存 */
    private LyricsFetcher lyricsFetcher;
    private ExecutorService lyricExecutor;
    /** 在线歌词请求序号，切歌后丢弃过期结果 */
    private volatile int lyricRequestSeq = 0;
    /** 当前已处理歌词的歌曲标识（播放器|歌名|歌手） */
    private String currentLyricSongKey = null;
    
    public interface OnMediaInfoListener {
        void onMediaInfoChanged(String packageName, String title, String artist, Bitmap albumArt, boolean isPlaying);
    }
    
    public interface OnLyricsUpdateListener {
        void onLyricsUpdate(List<String> lyrics, int index);
    }
    
    private static OnMediaInfoListener listener;
    private static OnLyricsUpdateListener lyricsListener;
    private int currentLyricIndex = -1;
    
    public static class LyricLine {
        public long time;
        public String text;
        
        public LyricLine(long time, String text) {
            this.time = time;
            this.text = text;
        }
    }
    
    public static void setListener(OnMediaInfoListener l) {
        listener = l;
    }
    
    public static void clearListener(OnMediaInfoListener owner) {
        if (listener == owner) listener = null;
    }
    
    public static void setLyricsListener(OnLyricsUpdateListener l) {
        lyricsListener = l;
        if (instance != null && !instance.currentLyrics.isEmpty()) {
            instance.currentLyricIndex = -1;
            instance.currentPosition = -1;
            instance.startLyricsSync();
        }
    }
    
    public static void clearLyricsListener(OnLyricsUpdateListener owner) {
        if (lyricsListener == owner) lyricsListener = null;
    }
    
    public static MediaNotificationListenerService getInstance() {
        return instance;
    }
    
    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
        Log.i(TAG, "═══════════════════════════════════════════════════════════");
        Log.i(TAG, "【MediaNotificationListenerService】服务已创建");

        lyricsFetcher = new LyricsFetcher(getApplicationContext());
        // 两个线程：切歌时新请求不必等上一首的慢请求结束（过期结果会被丢弃）
        lyricExecutor = Executors.newFixedThreadPool(2);
        
        try {
            mediaSessionManager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (mediaSessionManager != null) {
                Log.i(TAG, "【MediaNotificationListenerService】MediaSessionManager 初始化成功");
                setupMediaCallback();

            } else {
                Log.e(TAG, "【MediaNotificationListenerService】MediaSessionManager 为空");
            }
        } catch (Exception e) {
            Log.e(TAG, "【MediaNotificationListenerService】初始化错误: " + e.getMessage());
        }
        
        Log.i(TAG, "═══════════════════════════════════════════════════════════");
    }
    
    private final MediaSessionManager.OnActiveSessionsChangedListener sessionListener =
            sessions -> scheduleRefresh();
    private boolean observingSessions;

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        if (instance == this) return;
        instance = this;
        cn.youth996.ui.adb.AdbAuthorizationKeeper.ensureNotificationListenerBound(this);
        try {
            if (mediaSessionManager == null) return;
            mediaSessionManager.addOnActiveSessionsChangedListener(sessionListener,
                    new ComponentName(this, MediaNotificationListenerService.class), handler);
            observingSessions = true;
        } catch (RuntimeException e) {
            Log.w(TAG, "系统不支持会话监听，使用轮询", e);
        } finally {
            startPolling();
        }
    }

    @Override
    public void onListenerDisconnected() {
        disconnectMedia();
        super.onListenerDisconnected();
    }

    private void disconnectMedia() {
        if (instance == this) {
            instance = null;
            cn.youth996.ui.adb.AdbAuthorizationKeeper.ensureNotificationListenerBound(this);
        }
        if (observingSessions) {
            try {
                mediaSessionManager.removeOnActiveSessionsChangedListener(sessionListener);
            } catch (RuntimeException e) {
                Log.w(TAG, "移除会话监听失败", e);
            }
            observingSessions = false;
        }
        handler.removeCallbacksAndMessages(null);
        pollRunnable = null;
        if (mediaController != null) {
            mediaController.unregisterCallback(mediaCallback);
            mediaController = null;
        }
        lyricRequestSeq++;
        currentLyricSongKey = null;
        currentPackage = "";
        isPlaying = false;
        if (instance == null) {
            clearLyricsAndNotify();
            if (listener != null) listener.onMediaInfoChanged("", "", "", null, false);
        }
    }

    @Override
    public void onDestroy() {
        disconnectMedia();
        super.onDestroy();
        if (lyricExecutor != null) {
            lyricExecutor.shutdownNow();
            lyricExecutor = null;
        }
        Log.d(TAG, "MediaNotificationListenerService destroyed");
    }
    
    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        String packageName = sbn.getPackageName();
        
        if (isMusicApp(packageName)) {
            scheduleRefresh();
        }
    }
    
    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        String packageName = sbn.getPackageName();
        
        // 只有当媒体会话也已销毁时才清空当前播放器信息；
        // 否则通知被临时移除会让 currentPackage 变成空，影响词源优先级判断
        if (isMusicApp(packageName) && packageName.equals(currentPackage)
                && mediaController == null) {
            currentPackage = "";
            currentTitle = "";
            currentArtist = "";
            currentAlbumArt = null;
            isPlaying = false;
            clearLyricsAndNotify();
            
            if (listener != null) {
                listener.onMediaInfoChanged("", "", "", null, false);
            }
        }
    }
    
    private void setupMediaCallback() {
        mediaCallback = new MediaController.Callback() {
            @Override
            public void onMetadataChanged(MediaMetadata metadata) {
                updateFromMetadata(metadata);
            }
            
            @Override
            public void onPlaybackStateChanged(PlaybackState state) {
                if (state != null) {
                    updatePlayback(state);
                    notifyUpdate();
                }
            }
            
            @Override
            public void onSessionDestroyed() {
                if (mediaController != null) {
                    mediaController.unregisterCallback(mediaCallback);
                    mediaController = null;
                }
                currentPackage = "";
                isPlaying = false;
                lyricRequestSeq++;
                currentLyricSongKey = null;
                clearLyricsAndNotify();
                scheduleRefresh();
            }
        };
    }
    
    /** 保留已经注册的回调，立即重新查询当前仍存活的媒体会话。 */
    public void refreshAfterWake() {
        scheduleRefresh();
    }

    private void scheduleRefresh() {
        if (instance != this || pollRunnable == null) return;
        handler.removeCallbacks(pollRunnable);
        handler.post(pollRunnable);
    }

    private void startPolling() {
        pollRunnable = new Runnable() {
            @Override
            public void run() {
                if (instance != MediaNotificationListenerService.this || pollRunnable != this) return;
                refreshMediaSessions();
                // 会话变化和播放状态回调优先，低频轮询兼容漏报的车机。
                handler.postDelayed(this, observingSessions ? 2000L : POLL_INTERVAL);
            }
        };
        scheduleRefresh();
    }

    private void refreshMediaSessions() {
        if (mediaSessionManager == null) {
            Log.w(TAG, "【媒体会话】MediaSessionManager 为空，使用通知方式");
            updateFromNotification();
            return;
        }
        
        try {
            ComponentName componentName = new ComponentName(this, MediaNotificationListenerService.class);
            List<MediaController> controllers = mediaSessionManager.getActiveSessions(componentName);
            
//            Log.d(TAG, "【媒体会话】检测到 " + controllers.size() + " 个活跃的媒体会话");
            
            // 优先选择正在播放的会话，避免被其他播放器的残留暂停会话抢占
            MediaController playingController = null;
            MediaController pausedController = null;
            for (MediaController controller : controllers) {
                try {
                    if (!isMusicApp(controller.getPackageName())) {
                        continue;
                    }
                    PlaybackState state = controller.getPlaybackState();
                    boolean playing = state != null
                            && state.getState() == PlaybackState.STATE_PLAYING;
                    if (playing) {
                        playingController = controller;
                        break;
                    }
                    if (pausedController == null) {
                        pausedController = controller;
                    }
                } catch (Exception e) {
                    // 个别车机 ROM 对部分会话读取状态会抛 SecurityException，
                    // 跳过该会话，不能让一个异常中断整轮会话选择
                    Log.w(TAG, "【媒体会话】读取会话状态失败，跳过: "
                            + controller.getPackageName() + " - " + e.getMessage());
                }
            }
            MediaController newController =
                    playingController != null ? playingController : pausedController;
            
            boolean sameSession = newController != null && mediaController != null
                    && newController.getSessionToken().equals(mediaController.getSessionToken());
            if (newController != null && !sameSession) {
                if (mediaController != null) {
                    mediaController.unregisterCallback(mediaCallback);
                    mediaController = null;
                }
                
                String previousPackage = currentPackage;
                newController.registerCallback(mediaCallback, handler);
                mediaController = newController;
                currentPackage = mediaController.getPackageName();
                Log.i(TAG, "【媒体会话】切换到播放器: " + currentPackage);
                if (!currentPackage.equals(previousPackage)) {
                    // 切换播放器时先清空上一个应用的歌词，避免歌词残留
                    clearLyricsAndNotify();
                }

                
                updateFromMediaController();
            } else if (newController != null && mediaController != null) {
                updateFromMediaController();
            } else if (newController == null) {
                if (mediaController != null) {
                    mediaController.unregisterCallback(mediaCallback);
                    mediaController = null;
                    currentPackage = "";
                    isPlaying = false;
                    lyricRequestSeq++;
                    currentLyricSongKey = null;
                    clearLyricsAndNotify();
                }
//                Log.d(TAG, "【媒体会话】未检测到音乐应用，尝试从通知获取");
                updateFromNotification();
            }
            
        } catch (SecurityException e) {
            Log.e(TAG, "【媒体会话】安全异常 - 权限未授予: " + e.getMessage());
            updateFromNotification();
        } catch (Exception e) {
            Log.e(TAG, "【媒体会话】刷新媒体会话错误: " + e.getMessage());
            updateFromNotification();
        }
    }

    private void updateFromMediaController() {
        if (mediaController == null) return;
        
        try {

            MediaMetadata metadata = mediaController.getMetadata();
            if (metadata != null) {
                updateFromMetadata(metadata);
            }
            
            PlaybackState state = mediaController.getPlaybackState();
            if (state != null) {
                updatePlayback(state);
                notifyUpdate();
            }
            
        } catch (Exception e) {
            Log.e(TAG, "Error updating from media controller: " + e.getMessage(), e);
        }
    }


    private Bundle getMediaMetadataBundle(MediaMetadata metadata) {
        if (metadata == null) {
            return Bundle.EMPTY;
        }

        Bundle result = new Bundle();

        try {
            for (String key : metadata.keySet()) {
                if (key == null || !metadata.containsKey(key)) {
                    continue;
                }

                try {
                    // 图片字段：只对明确的图片 key 调用 getBitmap()
                    if (MediaMetadata.METADATA_KEY_ART.equals(key)
                            || MediaMetadata.METADATA_KEY_ALBUM_ART.equals(key)
                            || MediaMetadata.METADATA_KEY_DISPLAY_ICON.equals(key)) {

                        Bitmap bitmap = metadata.getBitmap(key);
                        if (bitmap != null) {
                            result.putParcelable(key, bitmap);
                        }
                        continue;
                    }

                    // Rating 字段：只对明确的 Rating key 调用 getRating()
                    if (MediaMetadata.METADATA_KEY_RATING.equals(key)
                            || MediaMetadata.METADATA_KEY_USER_RATING.equals(key)) {

                        Rating rating = metadata.getRating(key);
                        if (rating != null) {
                            result.putParcelable(key, rating);
                        }
                        continue;
                    }

                    // 已知的数值字段
                    if (MediaMetadata.METADATA_KEY_DURATION.equals(key)
                            || MediaMetadata.METADATA_KEY_TRACK_NUMBER.equals(key)
                            || MediaMetadata.METADATA_KEY_NUM_TRACKS.equals(key)
                            || MediaMetadata.METADATA_KEY_DISC_NUMBER.equals(key)
                            || MediaMetadata.METADATA_KEY_YEAR.equals(key)
                            || MediaMetadata.METADATA_KEY_BT_FOLDER_TYPE.equals(key)) {

                        result.putLong(key, metadata.getLong(key));
                        continue;
                    }

                    // 其他字段优先按文本读取
                    CharSequence text = metadata.getText(key);
                    if (text != null) {
                        result.putCharSequence(key, text);
                        continue;
                    }

                    // 自定义字段，包括歌词、媒体 ID、URI
                    String value = metadata.getString(key);
                    if (value != null) {
                        result.putString(key, value);
                    }

                } catch (RuntimeException e) {
                    Log.w(TAG, "跳过无法读取的字段: " + key, e);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "导出媒体元数据失败", e);
        }

        return result;
    }

    private void updateFromMetadata(MediaMetadata metadata) {
        if (metadata == null) return;
        
        String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        boolean songChanged = title != null && !title.equals(currentTitle);

        long durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        String mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        // 通知被移除等场景可能清空 currentPackage，这里从当前会话恢复，
        // 保证按播放器选择词源的逻辑不失效
        String pkg = currentPackage;
        if ((pkg == null || pkg.isEmpty()) && mediaController != null) {
            pkg = mediaController.getPackageName();
        }
        try {
            String lyrics = extractLyrics(metadata);
            if (lyrics != null && !lyrics.isEmpty()) {
                // 播放器自带歌词（如 QQ 音乐），取消可能进行中的联网请求
                lyricRequestSeq++;
                currentLyricSongKey = buildSongKey(pkg, mediaId, title, artist);
                parseAndNotifyLyrics(lyrics);
            } else {
                String songKey = buildSongKey(pkg, mediaId, title, artist);
                boolean keyChanged = songKey != null && !songKey.equals(currentLyricSongKey);
                if (songChanged || keyChanged) {
                    clearLyricsAndNotify();
                    if (songKey != null) {
                        currentLyricSongKey = songKey;
                    }
                    if (DesktopCardSettings.isOnlineLyricsEnabled(this)) {
                        Log.w(TAG, "播放器未提供歌词，尝试联网匹配: " + title + " - " + artist);
                        fetchLyricsOnline(songKey, pkg, mediaId,
                                title, artist, durationMs);
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error getting LYRICS: " + e.getMessage(), e);
        }

        if (title == null) title = "未知歌曲";
        if (artist == null) artist = "未知艺术家";
        
        Bitmap albumArt = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            albumArt = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        }
        
        if (albumArt == null) {
            albumArt = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        }
        
        if (title != null && !title.equals(currentTitle)) {
            currentTitle = title;
        }
        
        if (artist != null && !artist.equals(currentArtist)) {
            currentArtist = artist;
        }
        
        if (albumArt != null) {
            currentAlbumArt = albumArt;
        }
        
        notifyUpdate();
    }
    
    private void parseAndNotifyLyrics(String lyrics) {
        if (lyrics == null || lyrics.isEmpty()) {
            return;
        }
        // 轮询会反复读到同一份元数据，内容未变时跳过，避免歌词反复重置
        if (lyrics.equals(lastParsedLyric)) {
            return;
        }
        
        currentLyrics.clear();
        String[] lines = lyrics.split("\n");
        
        for (String line : lines) {
            Matcher matcher = LRC_LINE_PATTERN.matcher(line);
            List<Long> times = new ArrayList<>();
            int lastTagEnd = -1;
            while (matcher.find()) {
                long min = Long.parseLong(matcher.group(1));
                long sec = Long.parseLong(matcher.group(2));
                times.add(min * 60 * 1000 + sec * 1000 + parseFractionMs(matcher.group(3)));
                lastTagEnd = matcher.end();
            }
            if (times.isEmpty() || lastTagEnd < 0) {
                continue;
            }
            // 一行可能有多个时间标签，标签之后才是歌词正文
            String text = line.substring(lastTagEnd).trim();
            if (text.isEmpty()) {
                continue;
            }
            for (long time : times) {
                currentLyrics.add(new LyricLine(time, text));
            }
        }
        // 多时间标签可能导致行序错乱，统一按时间排序
        Collections.sort(currentLyrics, (a, b) -> Long.compare(a.time, b.time));
        
        lastParsedLyric = lyrics;
        if (!currentLyrics.isEmpty()) {
            currentLyricIndex = -1;
            currentPosition = -1;
            startLyricsSync();
        }
    }

    /**
     * 歌曲唯一标识：播放器 + 歌名 + 歌手，用于去重和丢弃过期联网结果。
     * 汽水音乐的 MEDIA_ID 即 track_id，优先用它，避免歌名/歌手轻微变化导致重复请求。
     */
    private String buildSongKey(String pkg, String mediaId, String title, String artist) {
        if (title == null || title.isEmpty()) {
            return null;
        }
        if (LyricsFetcher.isQishuiPackage(pkg) && mediaId != null && !mediaId.isEmpty()) {
            return pkg + "\u0000" + mediaId;
        }
        return (pkg == null ? "" : pkg) + "\u0000" + title + "\u0000"
                + (artist == null ? "" : artist);
    }

    /**
     * 播放器没有自带歌词时，用「歌名 + 歌手 + 时长」联网匹配（子线程执行），
     * 匹配成功后复用本地歌词解析与滚动逻辑，结果写入本地缓存。
     */
    private void fetchLyricsOnline(final String songKey, final String pkg,
                                   final String mediaId, final String title,
                                   final String artist, final long durationMs) {
        if (songKey == null || lyricsFetcher == null
                || !DesktopCardSettings.isOnlineLyricsEnabled(this)) {
            return;
        }
        final int requestId = ++lyricRequestSeq;
        Log.d(TAG, "联网歌词请求: " + pkg + " mediaId=" + mediaId
                + " " + title + " - " + artist);

        ExecutorService executor = lyricExecutor;
        if (executor == null || executor.isShutdown()) {
            return;
        }
        executor.execute(() -> {
            if (requestId != lyricRequestSeq) {
                return; // 已切歌，任务开始前就作废，避免无效网络请求
            }
            String lrc = null;
            try {
                lrc = lyricsFetcher.fetch(pkg, mediaId, title, artist, durationMs);
            } catch (Exception e) {
                Log.w(TAG, "联网歌词获取异常: " + e.getMessage());
            }
            final String result = lrc;
            handler.post(() -> {
                if (instance != this || !DesktopCardSettings.isOnlineLyricsEnabled(
                        MediaNotificationListenerService.this)) {
                    return; // 用户已关闭联网歌词
                }
                if (requestId != lyricRequestSeq || !songKey.equals(currentLyricSongKey)) {
                    return; // 已切歌，丢弃过期结果
                }
                if (result != null && !result.trim().isEmpty()) {
                    Log.i(TAG, "联网歌词匹配成功: " + title);
                    parseAndNotifyLyrics(result);
                } else {
                    Log.w(TAG, "联网歌词未匹配到: " + title + " - " + artist);
                }
            });
        });
    }

    /**
     * 联网歌词开关打开后调用：对当前歌曲立即重新尝试匹配，无需等下一首
     */
    public void requestOnlineLyricsRefresh() {
        if (handler == null) {
            return;
        }
        handler.post(() -> {
            currentLyricSongKey = null;
            if (mediaController != null) {
                updateFromMediaController();
            } else {
                refreshMediaSessions();
            }
        });
    }

    /**
     * 从多个来源查找歌词：
     * 1. MediaSession 元数据（标准 key 与各播放器的自定义 key）
     * 2. MediaController 扩展数据
     * 3. PlaybackState 扩展数据
     */
    private String extractLyrics(MediaMetadata metadata) {
        String lyric = pickLyricFromBundle(
                metadata == null ? null : getMediaMetadataBundle(metadata));
        if (lyric != null) {
            return lyric;
        }
        if (mediaController == null) {
            return null;
        }
        try {
            lyric = pickLyricFromBundle(mediaController.getExtras());
            if (lyric != null) {
                return lyric;
            }
            PlaybackState state = mediaController.getPlaybackState();
            if (state != null) {
                lyric = pickLyricFromBundle(state.getExtras());
                if (lyric != null) {
                    return lyric;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "读取媒体会话扩展歌词失败: " + e.getMessage());
        }
        return null;
    }

    /**
     * 在 Bundle 中挑选 LRC 歌词：先看标准 key，再扫描含 lyric / lrc 的自定义 key，
     * 多个候选取时间标签最多的一份（通常是完整歌词）。
     */
    private String pickLyricFromBundle(Bundle bundle) {
        if (bundle == null || bundle.isEmpty()) {
            return null;
        }
        
        String standard = asText(bundle.get("android.media.metadata.LYRIC"));
        if (looksLikeLrc(standard)) {
            return standard;
        }
        
        String best = null;
        int bestTagCount = 0;
        for (String key : bundle.keySet()) {
            if (key == null) {
                continue;
            }
            String lower = key.toLowerCase(java.util.Locale.ROOT);
            if (!lower.contains("lyric") && !lower.contains("lrc")) {
                continue;
            }
            if ("android.media.metadata.LYRIC".equals(key)) {
                continue;
            }
            String text = asText(bundle.get(key));
            if (!looksLikeLrc(text)) {
                continue;
            }
            int tagCount = countLrcTags(text);
            if (tagCount > bestTagCount) {
                best = text;
                bestTagCount = tagCount;
            }
        }
        return best;
    }

    private String asText(Object value) {
        return value instanceof CharSequence ? value.toString() : null;
    }

    private boolean looksLikeLrc(String text) {
        return text != null && LRC_TAG_PATTERN.matcher(text).find();
    }

    private int countLrcTags(String text) {
        if (text == null) {
            return 0;
        }
        int count = 0;
        Matcher matcher = LRC_TAG_PATTERN.matcher(text);
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    /**
     * 小数部分转毫秒：1 位 = 百毫秒，2 位 = 十毫秒，3 位 = 毫秒
     */
    private long parseFractionMs(String fraction) {
        if (fraction == null || fraction.isEmpty()) {
            return 0;
        }
        if (fraction.length() > 3) {
            fraction = fraction.substring(0, 3);
        }
        long value = Long.parseLong(fraction);
        if (fraction.length() == 1) {
            return value * 100;
        }
        if (fraction.length() == 2) {
            return value * 10;
        }
        return value;
    }

    /**
     * 清空当前歌词并通知 UI，用于切歌、切换播放器或歌曲无歌词的场景
     */
    private void clearLyricsAndNotify() {
        if (currentLyrics.isEmpty() && lastParsedLyric == null) {
            return;
        }
        currentLyrics.clear();
        lastParsedLyric = null;
        currentPosition = -1;
        if (handler != null) {
            handler.removeCallbacks(lyricsSyncRunnable);
        }
        if (lyricsListener != null) {
            lyricsListener.onLyricsUpdate(new ArrayList<>(), 0);
        }
    }
    
    private void updatePlayback(PlaybackState state) {
        boolean playing = state.getState() == PlaybackState.STATE_PLAYING;
        if (playing == isPlaying) return;
        isPlaying = playing;
        if (!currentLyrics.isEmpty()) startLyricsSync();
    }

    private void startLyricsSync() {
        handler.removeCallbacks(lyricsSyncRunnable);
        handler.post(lyricsSyncRunnable);
    }
    
    private Runnable lyricsSyncRunnable = new Runnable() {
        @Override
        public void run() {
            updateLyricsPosition();
            if (isPlaying && lyricsListener != null && !currentLyrics.isEmpty()) handler.postDelayed(this, 300);
        }
    };
    
    private void updateLyricsPosition() {
        if (mediaController == null || currentLyrics.isEmpty()) {
            return;
        }
        
        try {
            PlaybackState state = mediaController.getPlaybackState();
            // 部分播放器（如汽水音乐）会返回 POSITION_UNKNOWN(-1)，
            // 按 0 处理，保证歌词至少能显示，后续位置恢复后继续滚动
            long position = state == null ? 0 : state.getPosition();
            if (position < 0) {
                position = 0;
            }
            if (position != currentPosition) {
                currentPosition = position;
                
                int index = findCurrentLyricIndex(position);
                if (index >= 0 && index != currentLyricIndex && lyricsListener != null) {
                    currentLyricIndex = index;
                    // 传递完整歌词列表，由 UI 层根据可用空间决定显示多少行
                    List<String> texts = new ArrayList<>(currentLyrics.size());
                    for (LyricLine line : currentLyrics) {
                        texts.add(line.text);
                    }
                    lyricsListener.onLyricsUpdate(texts, index);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error getting position: " + e.getMessage());
        }
    }
    
    private int findCurrentLyricIndex(long position) {
        if (currentLyrics.isEmpty()) {
            return -1;
        }
        
        for (int i = currentLyrics.size() - 1; i >= 0; i--) {
            if (position >= currentLyrics.get(i).time) {
                return i;
            }
        }
        
        return 0;
    }
    
    private void updateFromNotification() {
        try {
            StatusBarNotification[] notifications = getActiveNotifications();
            
            for (StatusBarNotification sbn : notifications) {
                if (isMusicApp(sbn.getPackageName())) {
                    Notification notification = sbn.getNotification();
                    if (notification == null) continue;
                    
                    Bundle extras = notification.extras;
                    if (extras == null) continue;
                    
                    String title = extras.getString(Notification.EXTRA_TITLE);
                    String text = extras.getString(Notification.EXTRA_TEXT);
                    String subText = extras.getString(Notification.EXTRA_SUB_TEXT);

                    if (title == null || title.isEmpty()) {
                        title = extras.getString(Notification.EXTRA_TITLE_BIG);
                    }
                    
                    if (title == null || title.isEmpty()) {
                        continue;
                    }
                    
                    String artist = extractArtist(text, subText);
                    
                    Bitmap largeIcon = null;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        largeIcon = extras.getParcelable(Notification.EXTRA_LARGE_ICON, Bitmap.class);
                    } else {
                        @Suppress(names = "DEPRECATION")
                        Object icon = extras.getParcelable(Notification.EXTRA_LARGE_ICON);
                        if (icon instanceof Bitmap) {
                            largeIcon = (Bitmap) icon;
                        }
                    }
                    
                    boolean playing = isPlaybackActive(text, notification);
                    
                    if (!sbn.getPackageName().equals(currentPackage) || 
                        !title.equals(currentTitle) || 
                        !artist.equals(currentArtist)) {
                        
                        currentPackage = sbn.getPackageName();
                        currentTitle = title;
                        currentArtist = artist;
                        currentAlbumArt = largeIcon;
                        isPlaying = playing;
                        
                        // 通知方式拿不到歌词，切歌/切应用时清掉上一首的歌词
                        clearLyricsAndNotify();
                        notifyUpdate();
                        break;
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error updating from notification: " + e.getMessage());
        }
    }
    
    private String extractArtist(String text, String subText) {
        if (subText != null && !subText.isEmpty()) {
            return subText;
        }
        
        if (text == null || text.isEmpty()) {
            return "未知艺术家";
        }
        
        if (text.contains("-")) {
            String[] parts = text.split("-", 2);
            if (parts.length > 1) {
                return parts[0].trim();
            }
        } else if (text.contains("·")) {
            String[] parts = text.split("·", 2);
            if (parts.length > 1) {
                return parts[0].trim();
            }
        }
        
        return text;
    }
    
    private boolean isPlaybackActive(String text, Notification notification) {
        if (text == null) return false;
        
        String lower = text.toLowerCase();
        
        if (lower.contains("paused") || lower.contains("已暂停") || 
            lower.contains("⏸") || lower.contains("❚❚")) {
            return false;
        }
        
        if (lower.contains("playing") || lower.contains("正在播放") || 
            lower.contains("▶") || lower.contains("♪") || 
            lower.contains("🎵") || lower.contains("play")) {
            return true;
        }
        
        return true;
    }
    
    private void notifyUpdate() {
        if (instance == this && listener != null && !currentPackage.isEmpty()) {
            listener.onMediaInfoChanged(currentPackage, currentTitle, currentArtist, 
                                      currentAlbumArt, isPlaying);
        }
    }
    
    private boolean isMusicApp(String packageName) {
        if (packageName == null) return false;

        String lower = packageName.toLowerCase();

        // 优先级 1：精确匹配已知音乐 App 包名（最准确，避免误判）
        String[] exactMusicPackages = {
            "com.netease.cloudmusic",        // 网易云音乐
            "com.netease.cloudmusic.activity",// 网易云音乐车机版
            "com.tencent.qqmusic",            // QQ 音乐
            "com.tencent.qqmusiccar",         // QQ 音乐车机版
            "com.tencent.qqmusiccar.activity",
            "com.kugou.android",              // 酷狗
            "com.kugou.android.lite",
            "com.kugou.player",               // 酷狗车机版
            "cn.kuwo.player",                 // 酷我
            "cn.kuwo.kwmusiccar",             // 酷我车机版
            "com.baidu.music",                // 百度音乐
            "com.baidu.music.pad",
            "com.meizu.media.music",          // 魅族音乐
            "com.huawei.himusic",             // 华为音乐
            "com.huawei.music",
            "com.xiaomi.music",               // 小米音乐
            "com.miui.player",                // 小米音乐
            "com.oppo.music",                 // OPPO 音乐
            "com.vivo.music",                 // vivo 音乐
            "com.coloros.music",
            "fm.qingting.qtradio",            // 蜻蜓 FM
            "com.ting.mp3.player",            // 听见音乐
        };
        for (String exact : exactMusicPackages) {
            if (lower.equals(exact)) {
                return true;
            }
        }

        // 优先级 2：通用关键字兜底（覆盖未知车机定制音乐包名）
        String[] musicKeywords = {
            "music", "player", "audio"
        };
        for (String keyword : musicKeywords) {
            if (lower.contains(keyword)) {
                return true;
            }
        }

        return false;
    }
    
    public String getCurrentPackage() {
        return currentPackage;
    }
    
    public String getCurrentTitle() {
        return currentTitle;
    }
    
    public String getCurrentArtist() {
        return currentArtist;
    }
    
    public Bitmap getCurrentAlbumArt() {
        return currentAlbumArt;
    }
    
    public boolean isPlaying() {
        return isPlaying;
    }
    
    public MediaController getMediaController() {
        return mediaController;
    }
    
}
