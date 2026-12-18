package cn.youth996.ui.manager;

import android.app.Activity;
import android.content.BroadcastReceiver;
import cn.youth996.ui.adb.AdbAuthorizationKeeper;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.media.session.MediaController;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.core.content.ContextCompat;


import cn.youth996.ui.service.MediaNotificationListenerService;

public class NotificationMonitor {
    private static final String TAG = "NotificationMonitor";
    
    private Activity activity;
    private Handler handler;
    private BroadcastReceiver receiver;
    
    private String currentPackage = "";
    private String currentTitle = "";
    private String currentArtist = "";
    private Bitmap currentAlbumArt = null;
    private boolean isPlaying = false;
    private boolean isListeningForNotifications = false;
    
    private OnMediaInfoListener listener;
    
    public interface OnMediaInfoListener {
        void onMediaInfoChanged(String packageName, String title, String artist, Bitmap albumArt, boolean isPlaying);
        void onNotificationServiceConnected();
    }
    
    public NotificationMonitor(Activity activity) {
        this.activity = activity;
        this.handler = new Handler(Looper.getMainLooper());
    }
    
    public void setOnMediaInfoListener(OnMediaInfoListener l) {
        this.listener = l;
    }
    
    // 授权和系统绑定是两个状态，开机时两者可能相差几秒。
    public boolean checkNotificationListenerPermission() {
        return AdbAuthorizationKeeper.isNotificationServiceRunning()
                || AdbAuthorizationKeeper.isNotificationListenerEnabled(activity);
    }

    public boolean checkAndRequestNotificationPermission() {
        return checkNotificationListenerPermission();
    }

    public void restartMonitoring() {
        stopMonitoring();
        startMonitoring();
    }

    public boolean checkPermissionAndStart() {
        if (activity.isDestroyed() || !checkNotificationListenerPermission()) return false;
        if (!isListeningForNotifications) registerBroadcastReceiver();
        refreshFromNotificationService();
        return isListeningForNotifications;
    }

    private final MediaNotificationListenerService.OnMediaInfoListener mediaEvents =
            (pkg, title, artist, art, playing) -> refreshFromNotificationService();

    public void startMonitoring() {
        MediaNotificationListenerService.setListener(mediaEvents);
        checkPermissionAndStart();
    }

    private void registerBroadcastReceiver() {
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null) return;
                
                String action = intent.getAction();
                Log.d(TAG, "Received broadcast: " + action);
                
                if (action != null && (action.contains("music") || 
                    action.contains("metachanged") || 
                    action.contains("playstate"))) {
                    handleMusicIntent(intent);
                }
            }
        };
        
        IntentFilter filter = new IntentFilter();
        filter.addAction("com.android.music.metachanged");
        filter.addAction("com.android.music.playstatechanged");
        filter.addAction("com.android.music.musicservicecommand");
        filter.addAction("com.htc.music.metachanged");
        filter.addAction("com.htc.music.playstatechanged");
        filter.addAction("fm.last.android.metachanged");
        filter.addAction("com.spotify.music.playbackstatechanged");
        filter.addAction("com.spotify.music.metadatachanged");
        
        try {
            ContextCompat.registerReceiver(activity, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
            Log.d(TAG, "BroadcastReceiver registered successfully");
            isListeningForNotifications = true;
        } catch (Exception e) {
            Log.e(TAG, "Error registering receiver: " + e.getMessage());
        }
    }
    
    private void handleMusicIntent(Intent intent) {
        try {
            String artist = null;
            String title = null;
            
            if (intent.hasExtra("artist")) {
                artist = intent.getStringExtra("artist");
            }
            if (intent.hasExtra("track")) {
                title = intent.getStringExtra("track");
            }
            if ((title == null || title.isEmpty()) && intent.hasExtra("title")) {
                title = intent.getStringExtra("title");
            }
            if ((artist == null || artist.isEmpty()) && intent.hasExtra("artist")) {
                artist = intent.getStringExtra("artist");
            }
            
            if (title == null || title.isEmpty()) {
                Log.d(TAG, "No music title in intent");
                return;
            }
            
            if (artist == null) artist = "未知艺术家";
            
            currentPackage = "music.broadcast";
            currentTitle = title;
            currentArtist = artist;

            updateUI();
            
        } catch (Exception e) {
            Log.e(TAG, "Error handling music intent: " + e.getMessage());
        }
    }
    
    private void updateUI() {
        if (listener != null && !currentTitle.isEmpty()) {
            handler.post(() -> {
                listener.onMediaInfoChanged(currentPackage, currentTitle, currentArtist, 
                                      currentAlbumArt, isPlaying);
            });
        }
    }
    
    public void refreshFromNotificationService() {
        MediaNotificationListenerService service = MediaNotificationListenerService.getInstance();
        if (service != null) {
            if (!isListeningForNotifications && !activity.isDestroyed()) registerBroadcastReceiver();
            if (service != connected) {
                connected = service;
                if (listener != null) listener.onNotificationServiceConnected();
            }
            String pkg = service.getCurrentPackage();
            String title = service.getCurrentTitle();
            String artist = service.getCurrentArtist();
            Bitmap art = service.getCurrentAlbumArt();
            boolean playing = service.isPlaying();
            
            if (pkg != null && !pkg.isEmpty()) {
                if (pkg.equals(currentPackage) && java.util.Objects.equals(title, currentTitle)
                        && java.util.Objects.equals(artist, currentArtist)
                        && art == currentAlbumArt && playing == isPlaying) return;
                currentPackage = pkg;
                currentTitle = title != null ? title : "";
                currentArtist = artist != null ? artist : "";
                currentAlbumArt = art;
                isPlaying = playing;
                
                updateUI();
                return;
            }
        } else {
            connected = null;
        }
        if (isPlaying) {
            isPlaying = false;
            updateUI();
        }
    }

    
    public boolean isPlaying() {
        return isPlaying;
    }
    
    public MediaController getMediaController() {
        MediaNotificationListenerService service = MediaNotificationListenerService.getInstance();
        if (service != null) {
            return service.getMediaController();
        }
        return null;
    }
    
    public boolean isListeningForNotifications() {
        return isListeningForNotifications;
    }
    
    private MediaNotificationListenerService connected;

    public void stopMonitoring() {
        MediaNotificationListenerService.clearListener(mediaEvents);
        handler.removeCallbacksAndMessages(null);
        connected = null;
        if (isListeningForNotifications) {
            activity.unregisterReceiver(receiver);
            isListeningForNotifications = false;
        }
        receiver = null;
    }
}
