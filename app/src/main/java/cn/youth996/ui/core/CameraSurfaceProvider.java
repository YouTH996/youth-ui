package cn.youth996.ui.core;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;
import android.view.Surface;

/**
 * 向 accore（shell 进程）提供摄像头渲染用的 Surface
 *
 * 桌面进程不能直接打开比亚迪的 AVMCamera（bmmcameraserver 的 SELinux
 * 策略只放行 system_app/platform_app），必须由 accore 取流。Surface 是
 * Binder 对象，无法通过普通 Socket 传递，这里用 ContentProvider 让
 * accore 主动调用取回 Surface。
 *
 * 只允许 shell（uid 2000）与桌面自身访问，避免第三方应用拿到画面。
 */
public final class CameraSurfaceProvider extends ContentProvider {

    private static final String TAG = "CameraSurfaceProvider";

    /** 当前转向小窗的渲染 Surface，由 {@link TurnCameraWindow} 维护 */
    private static volatile Surface sSurface;

    public static void setSurface(Surface surface) {
        sSurface = surface;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        int uid = Binder.getCallingUid();
        if (uid != Process.SHELL_UID && uid != Process.myUid()) {
            Log.w(TAG, "拒绝来自 uid=" + uid + " 的调用: " + method);
            return null;
        }
        Bundle result = new Bundle();
        Log.i(TAG, "call " + method + " uid=" + uid
                + " surface=" + (sSurface != null && sSurface.isValid()));
        if ("surface".equals(method)) {
            Surface surface = sSurface;
            if (surface != null && surface.isValid()) {
                result.putParcelable("surface", surface);
            }
        } else if ("active".equals(method)) {
            result.putBoolean("active",
                    TurnCameraWindow.get().isShowing() && sSurface != null);
        } else if ("show".equals(method)) {
            // 实车调试入口：adb shell content call 触发小窗，避免必须拨动转向灯
            int direction = 1;
            try {
                direction = Integer.parseInt(arg);
            } catch (Exception ignored) {
            }
            TurnCameraWindow.get().showNow(direction);
        } else if ("hide".equals(method)) {
            TurnCameraWindow.get().hideNow();
        }
        return result;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
