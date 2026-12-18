package cn.youth996.ui.settings;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import cn.youth996.ui.R;

final class LayoutIcons {
    private final Map<String, Bitmap> cache = new HashMap<>();
    private static final Map<String, String> paths = new HashMap<>();
    static {
        paths.put("voice", "webui/img/statusbar/statusbar_intelligent_voice.png");
        paths.put("wifi", "webui/img/statusbar/statusbar_wifi_4.png");
        paths.put("bluetooth", "webui/img/statusbar/statusbar_bluetooth1.png");
        paths.put("signal", "webui/img/statusbar/statusbar_data_signal_level_4.png");
        paths.put("recorder", "webui/img/statusbar/statusbar_driving_recorder_0.png");
        paths.put("navigation", "webui/img/widget/automap_logo.png");
        paths.put("music", "webui/img/widget/music_cover.jpg");
        paths.put("vehicle", "webui/img/widget/byd_song.png");
        paths.put("tire", "webui/img/widget/car_ty.png");
        paths.put("settings", "webui/img/thumb/ico_setting.png");
        paths.put("apps", "webui/img/widget/fast_btn_all_app.png");
        paths.put("back", "webui/img/navbar/sys_nav_bar_back.png");
        paths.put("home", "webui/img/navbar/sys_nav_bar_home.png");
        paths.put("recent", "webui/img/navbar/sys_nav_bar_recents.png");
        paths.put("car_ac", "webui/img/widget/control_ac_ac0.png");
        paths.put("map", "webui/img/navbar/sys_nav_bar_xuanfu.png");
        paths.put("music_toggle", "webui/img/widget/music_btn_play.png");
        paths.put("car_settings", "webui/img/navbar/sys_nav_bar_car.png");
        paths.put("apps_toggle", "webui/img/navbar/sys_nav_bar_apps.png");
        paths.put("ac_power", "webui/img/widget/control_ac_ac0.png");
        paths.put("ac_defrost_front", "webui/img/widget/control_ac_qcs0.png");
        paths.put("ac_defrost_rear", "webui/img/widget/control_ac_hcs0.png");
        paths.put("ac_cycle", "webui/img/widget/control_ac_cycle0.png");
        paths.put("altitude", "webui/img/statusbar/statusbar_altitude.png");
        paths.put("slope", "webui/img/statusbar/statusbar_slope.png");
    }

    private Bitmap bitmap(Context context, String path) {
        if (!cache.containsKey(path)) {
            try (InputStream in = context.getAssets().open(path)) {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                BitmapFactory.decodeStream(in, null, opts);
                opts.inJustDecodeBounds = false;
                opts.inSampleSize = 1;
                while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > 192) opts.inSampleSize *= 2;
                try (InputStream source = context.getAssets().open(path)) {
                    cache.put(path, BitmapFactory.decodeStream(source, null, opts));
                }
            } catch (IOException error) {
                Log.w("LayoutIcons", path, error);
                cache.put(path, null);
            }
        }
        return cache.get(path);
    }

    View make(Context context, String id, String label) {
        String path = paths.get(id);
        Bitmap image = path == null ? null : bitmap(context, path);
        int res = 0;
        if (id.equals("cast")) res = R.drawable.ic_nav_cast;
        if (id.startsWith("ac_seat_vent")) res = R.drawable.ic_sb_seat_vent;
        if (id.startsWith("ac_seat_heat")) res = R.drawable.ic_sb_seat_heat;
        if (image != null || res != 0) {
            ImageView view = new ImageView(context);
            if (image != null) view.setImageBitmap(image);
            else view.setImageResource(res);
            if (!id.matches("voice|vehicle|music|navigation|settings|tire")) view.setColorFilter(Color.WHITE);
            view.setScaleType(ImageView.ScaleType.FIT_CENTER);
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            return view;
        }
        String mark;
        switch (id) {
            case "gear": mark = "P"; break;
            case "battery": mark = "%"; break;
            case "lyric": mark = "♫"; break;
            case "time": mark = "◷"; break;
            case "weather": mark = "☀"; break;
            case "turn_light": mark = "↔"; break;
            case "ac_temp": case "temp_ac": case "temp_out": mark = "°C"; break;
            case "pm25": mark = "PM"; break;
            default: mark = label.substring(0, 1);
        }
        TextView view = new TextView(context);
        view.setText(mark);
        view.setTextColor(Color.WHITE);
        view.setTextSize(mark.length() > 1 ? 11 : 15);
        view.setGravity(Gravity.CENTER);
        view.setIncludeFontPadding(false);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }
}
