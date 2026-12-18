package cn.youth996.ui.adb;

import android.Manifest;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

/** 检查与恢复使用相同的四项白名单。不能从其他授权推断本项状态。 */
enum AdbSpecialPermission {
    SECURE("写安全设置", null, null),
    SYSTEM("修改系统设置", AppOpsManager.OPSTR_WRITE_SETTINGS, "WRITE_SETTINGS"),
    OVERLAY("悬浮窗", AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, "SYSTEM_ALERT_WINDOW"),
    USAGE("使用情况访问", AppOpsManager.OPSTR_GET_USAGE_STATS, "GET_USAGE_STATS");

    enum State {
        GRANTED("已授权"), RESET("缺失"), DENIED("已拒绝"), UNKNOWN("无法读取");
        final String text;
        State(String text) { this.text = text; }
    }

    final String title;
    final String op;
    final String shellOp;

    AdbSpecialPermission(String title, String op, String shellOp) {
        this.title = title;
        this.op = op;
        this.shellOp = shellOp;
    }

    String record() {
        return "adb_verified_" + name();
    }

    State read(Context context) {
        try {
            if (this == SECURE) {
                return context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                        == PackageManager.PERMISSION_GRANTED ? State.GRANTED : State.RESET;
            }
            AppOpsManager manager = context.getSystemService(AppOpsManager.class);
            if (manager == null) return State.UNKNOWN;
            int mode = manager.checkOpNoThrow(op, Process.myUid(), context.getPackageName());
            if (mode == AppOpsManager.MODE_IGNORED || mode == AppOpsManager.MODE_ERRORED) {
                return State.DENIED;
            }
            if (mode != AppOpsManager.MODE_DEFAULT && mode != AppOpsManager.MODE_ALLOWED) {
                return State.UNKNOWN;
            }
            boolean granted = this == SYSTEM ? Settings.System.canWrite(context)
                    : this == OVERLAY ? Settings.canDrawOverlays(context)
                    : mode == AppOpsManager.MODE_ALLOWED;
            if (granted) return State.GRANTED;
            return mode == AppOpsManager.MODE_DEFAULT ? State.RESET : State.UNKNOWN;
        } catch (RuntimeException e) {
            Log.w("AdbAuthKeeper", title + "状态读取失败", e);
            return State.UNKNOWN;
        }
    }

    String grantCommand(Context context) {
        String pkg = context.getPackageName();
        if (this == SECURE) return "pm grant " + pkg + " " + Manifest.permission.WRITE_SECURE_SETTINGS;
        return "appops set " + pkg + " " + shellOp + " allow";
    }
}
