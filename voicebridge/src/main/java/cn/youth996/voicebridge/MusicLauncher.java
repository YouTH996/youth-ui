package cn.youth996.voicebridge;

import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.text.TextUtils;

/**
 * 把语音关键词转发给目标音乐 App：优先使用搜索深链，失败时退化为打开 App。
 */
public final class MusicLauncher {

    public enum Result {
        /** 已通过深链打开搜索页 */
        SEARCHED,
        /** 只打开了 App，未能自动搜索 */
        OPENED_ONLY,
        /** 目标 App 未安装 */
        NOT_INSTALLED
    }

    private MusicLauncher() {
    }

    /** 读取用户选择；自动模式下优先已安装的 QQ 音乐，其次汽水音乐。 */
    public static MusicTarget resolveTarget(Context context) {
        MusicTarget configured = MusicTarget.fromKey(BridgeSettings.getTargetKey(context));
        if (configured != null) {
            return configured;
        }
        if (installedPackage(context, MusicTarget.QQ) != null) {
            return MusicTarget.QQ;
        }
        if (installedPackage(context, MusicTarget.QISHUI) != null) {
            return MusicTarget.QISHUI;
        }
        return MusicTarget.QQ;
    }

    public static String installedPackage(Context context, MusicTarget target) {
        PackageManager pm = context.getPackageManager();
        for (String pkg : target.packages) {
            try {
                pm.getPackageInfo(pkg, 0);
                return pkg;
            } catch (PackageManager.NameNotFoundException ignored) {
                // 继续探测下一个包名
            }
        }
        return null;
    }

    public static Result launchSearch(Context context, String query) {
        MusicTarget target = resolveTarget(context);
        String pkg = installedPackage(context, target);
        if (pkg == null) {
            return Result.NOT_INSTALLED;
        }
        if (!TextUtils.isEmpty(query)) {
            String encoded = Uri.encode(query);
            for (String template : target.searchUriTemplates) {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(String.format(template, encoded)));
                intent.setPackage(pkg);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (intent.resolveActivity(context.getPackageManager()) != null) {
                    try {
                        boolean autoPlay = MusicAutoPlayService.request(context, pkg, target, query);
                        context.startActivity(intent);
                        return target.prefillsQuery || autoPlay ? Result.SEARCHED : Result.OPENED_ONLY;
                    } catch (Exception ignored) {
                        // 深链失败，继续尝试下一个模板
                    }
                }
            }
            // 部分车机版实现了标准搜索 Intent
            Intent search = new Intent(Intent.ACTION_SEARCH);
            search.setPackage(pkg);
            search.putExtra(SearchManager.QUERY, query);
            search.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (search.resolveActivity(context.getPackageManager()) != null) {
                try {
                    boolean autoPlay = MusicAutoPlayService.request(context, pkg, target, query);
                    context.startActivity(search);
                    return target.prefillsQuery || autoPlay ? Result.SEARCHED : Result.OPENED_ONLY;
                } catch (Exception ignored) {
                    // 退化为打开 App
                }
            }
        }
        return launchApp(context) ? Result.OPENED_ONLY : Result.NOT_INSTALLED;
    }

    public static boolean launchApp(Context context) {
        MusicTarget target = resolveTarget(context);
        String pkg = installedPackage(context, target);
        if (pkg == null) {
            return false;
        }
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) {
            return false;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(launch);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
