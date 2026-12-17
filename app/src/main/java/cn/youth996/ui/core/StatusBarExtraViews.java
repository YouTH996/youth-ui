package cn.youth996.ui.core;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PorterDuff;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import cn.youth996.ui.R;
import cn.youth996.ui.carcontrol.AcCoreBridge;
import cn.youth996.ui.manager.ThemeManager;
import cn.youth996.ui.manager.WeatherManager;

/**
 * 状态栏「原车数据组件」的数据绑定与刷新。
 *
 * 车外温度 / 空调温度 / PM2.5 来自车控通道，海拔来自定位，坡度来自重力传感器，
 * 日期 / 星期 / 农历本地计算。桌面状态栏与全局悬浮栏共用同一套布局，这里按控件 id 定位，
 * 两边都可以直接绑定；只在组件可见时才去读车机特性，避免无谓的 SDK 调用。
 */
public final class StatusBarExtraViews {

    private static final long TICK_INTERVAL = 1000L;

    private static final List<WeakReference<View>> ROOTS = new ArrayList<>();
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());

    private static SensorManager sensorManager;
    private static Sensor gravitySensor;
    private static boolean sensorRegistered;
    /** 低通滤波后的俯仰角（度），设备安装角度不同，首次读数作为零点 */
    private static float pitch;
    private static boolean pitchReady;
    private static float pitchZero;

    private static boolean tickerRunning;

    /** 车机特性值（-1 表示未取到） */
    private static int tempOut = -1;
    private static int tempAc = -1;
    private static int pm25In = -1;
    private static int pm25Out = -1;

    /** 灯光状态（-1 表示未取到，1/0 为开/关；转向灯按枚举取值） */
    private static int headlight = -1;
    private static int highBeam = -1;
    private static int daytimeLight = -1;
    private static int turnLight = -1;
    private static int fogLight = -1;

    /** 灯光点亮时的强调色：近光/远光蓝、日行青、雾灯黄，转向绿 */
    private static final int COLOR_LOW_BEAM = 0xFF3B82F6;
    private static final int COLOR_HIGH_BEAM = 0xFF2F9BFF;
    private static final int COLOR_DRL = 0xFF4DD0FF;
    private static final int COLOR_FOG = 0xFFFFC53D;
    private static final int COLOR_TURN_ON = 0xFF29D66B;

    /** 转向灯闪烁：亮 320ms、灭 320ms，接近实车闪频 */
    private static final long TURN_FLASH_DURATION = 320L;
    private static final float TURN_FLASH_MIN_ALPHA = 0.12f;

    /** 天气数据来源复用桌面天气组件（IP 定位城市 + wttr.in），30 分钟刷新一次 */
    private static final long WEATHER_TTL = 30 * 60 * 1000L;
    private static WeatherManager weatherManager;
    private static WeatherManager.WeatherInfo weatherInfo;

    private StatusBarExtraViews() {
    }

    // ==================== 绑定 / 解绑 ====================

    /** 绑定一个状态栏根视图：上色、载入图标并开始定时刷新 */
    public static void bind(View root) {
        if (root == null) {
            return;
        }
        boolean found = false;
        for (WeakReference<View> reference : ROOTS) {
            if (reference.get() == root) {
                found = true;
                break;
            }
        }
        if (!found) {
            ROOTS.add(new WeakReference<>(root));
        }
        applyAppearance(root);
        refreshDateTime();
        refreshAltitude();
        applyValues();
        startSensorIfNeeded();
        if (!tickerRunning) {
            tickerRunning = true;
            HANDLER.post(ticker);
        }
    }

    /** 状态栏视图被移除时解绑 */
    public static void release(View root) {
        if (root == null) {
            return;
        }
        cancelTurnAnimator(root);
        for (int i = ROOTS.size() - 1; i >= 0; i--) {
            View bound = ROOTS.get(i).get();
            if (bound == null || bound == root) {
                ROOTS.remove(i);
            }
        }
        if (ROOTS.isEmpty()) {
            stopTicker();
            stopSensor();
        }
    }

    private static void stopTicker() {
        tickerRunning = false;
        HANDLER.removeCallbacks(ticker);
    }

    private static int tickIndex;

    private static final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!tickerRunning) {
                return;
            }
            // 灯光要跟手上的拨杆，1 秒刷新一次；其它数据变化慢，5 秒刷新一次
            requestLightValues();
            if (tickIndex++ % 5 == 0) {
                // 主题切换后状态栏文字 / 图标颜色要重新跟随主题
                for (WeakReference<View> reference : ROOTS) {
                    View root = reference.get();
                    if (root != null) {
                        applyAppearance(root);
                    }
                }
                refreshDateTime();
                refreshAltitude();
                requestVehicleValues();
                requestWeather();
                startSensorIfNeeded();
            }
            applyValues();
            HANDLER.postDelayed(this, TICK_INTERVAL);
        }
    };

    // ==================== 外观 ====================

    /** 文字颜色 / 海拔坡度图标按当前昼夜模式重新取色（主题切换后状态栏视图是复用的） */
    private static void applyAppearance(View root) {
        Context context = root.getContext();
        if (context == null) {
            return;
        }
        int textColor = textColor(context);
        TextView[] textViews = {
                find(root, R.id.text_temp_out, TextView.class),
                find(root, R.id.text_temp_ac, TextView.class),
                find(root, R.id.text_pm25, TextView.class),
                find(root, R.id.text_altitude, TextView.class),
                find(root, R.id.text_slope, TextView.class),
                find(root, R.id.text_date, TextView.class),
                find(root, R.id.text_weekday, TextView.class),
                find(root, R.id.text_lunar, TextView.class),
                find(root, R.id.text_weather, TextView.class),
                find(root, R.id.text_location, TextView.class)
        };
        for (TextView textView : textViews) {
            if (textView != null) {
                textView.setTextColor(textColor);
            }
        }
        boolean night = ThemeManager.isDarkTheme(context);
        int tint = night ? 0xFFFFFFFF : 0xFF1A1A1A;
        tintAsset(context, find(root, R.id.img_altitude, ImageView.class),
                "webui/img/statusbar/statusbar_altitude.png", tint);
        tintAsset(context, find(root, R.id.img_slope, ImageView.class),
                "webui/img/statusbar/statusbar_slope.png", tint);
    }

    private static void tintAsset(Context context, ImageView view, String assetPath, int tint) {
        if (view == null) {
            return;
        }
        Bitmap bitmap = loadAsset(context, assetPath);
        if (bitmap == null) {
            return;
        }
        view.setImageBitmap(bitmap);
        view.setColorFilter(tint, PorterDuff.Mode.SRC_IN);
    }

    private static Bitmap loadAsset(Context context, String path) {
        try (InputStream input = context.getAssets().open(path)) {
            return BitmapFactory.decodeStream(input);
        } catch (Exception e) {
            return null;
        }
    }

    // ==================== 本地数据（日期 / 海拔 / 坡度） ====================

    private static void refreshDateTime() {
        Date now = new Date();
        String date = new SimpleDateFormat("M月d日", Locale.getDefault()).format(now);
        String[] weekdays = {"日", "一", "二", "三", "四", "五", "六"};
        java.util.Calendar calendar = java.util.Calendar.getInstance();
        calendar.setTime(now);
        String weekday = "星期" + weekdays[calendar.get(java.util.Calendar.DAY_OF_WEEK) - 1];
        String lunar = LunarCalendar.formatMonthDay(now);
        for (WeakReference<View> reference : ROOTS) {
            View root = reference.get();
            if (root == null) {
                continue;
            }
            setText(root, R.id.text_date, date);
            setText(root, R.id.text_weekday, weekday);
            setText(root, R.id.text_lunar, lunar.isEmpty() ? "--" : lunar);
        }
    }

    private static void refreshAltitude() {
        int[] result = {Integer.MIN_VALUE};
        for (WeakReference<View> reference : ROOTS) {
            View root = reference.get();
            if (root == null) {
                continue;
            }
            if (result[0] == Integer.MIN_VALUE) {
                result[0] = readAltitude(root.getContext());
            }
            String text = result[0] == Integer.MIN_VALUE ? "--m" : result[0] + "m";
            setText(root, R.id.text_altitude, text);
        }
    }

    /** 读最近一次定位的海拔（米），拿不到返回 Integer.MIN_VALUE */
    private static int readAltitude(Context context) {
        try {
            Context app = context.getApplicationContext();
            LocationManager manager = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
            if (manager == null) {
                return Integer.MIN_VALUE;
            }
            Location best = null;
            for (String provider : new String[]{
                    LocationManager.GPS_PROVIDER,
                    LocationManager.NETWORK_PROVIDER,
                    LocationManager.PASSIVE_PROVIDER}) {
                Location location;
                try {
                    location = manager.getLastKnownLocation(provider);
                } catch (Exception ignored) {
                    continue;
                }
                if (location == null || !location.hasAltitude()) {
                    continue;
                }
                if (best == null || location.getTime() > best.getTime()) {
                    best = location;
                }
            }
            return best == null ? Integer.MIN_VALUE : (int) Math.round(best.getAltitude());
        } catch (Exception e) {
            return Integer.MIN_VALUE;
        }
    }

    private static void startSensorIfNeeded() {
        if (sensorRegistered) {
            return;
        }
        try {
            Context context = null;
            for (WeakReference<View> reference : ROOTS) {
                View root = reference.get();
                if (root != null) {
                    context = root.getContext();
                    break;
                }
            }
            if (context == null) {
                return;
            }
            sensorManager = (SensorManager) context.getApplicationContext()
                    .getSystemService(Context.SENSOR_SERVICE);
            if (sensorManager == null) {
                return;
            }
            gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (gravitySensor == null) {
                gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
            }
            if (gravitySensor == null) {
                return;
            }
            sensorRegistered = sensorManager.registerListener(gravityListener, gravitySensor,
                    SensorManager.SENSOR_DELAY_NORMAL, 200 * 1000);
        } catch (Exception e) {
            sensorRegistered = false;
        }
    }

    private static void stopSensor() {
        if (sensorManager != null && sensorRegistered) {
            try {
                sensorManager.unregisterListener(gravityListener);
            } catch (Exception ignored) {
            }
        }
        sensorRegistered = false;
        pitchReady = false;
        pitch = 0f;
    }

    /** 重力向量 → 车头方向俯仰角，首次读数视为平地零点 */
    private static final SensorEventListener gravityListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            float[] values = event.values;
            if (values == null || values.length < 3) {
                return;
            }
            double degrees = Math.toDegrees(Math.atan2(-values[2], -values[1]));
            pitch = pitchReady ? pitch * 0.8f + (float) degrees * 0.2f : (float) degrees;
            if (!pitchReady) {
                pitchZero = pitch;
                pitchReady = true;
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };

    // ==================== 车机数据（温度 / PM2.5） ====================

    /** 只对已开启的组件读车机特性，隐藏的组件不浪费 SDK 调用 */
    private static void requestVehicleValues() {
        Context context = null;
        for (WeakReference<View> reference : ROOTS) {
            View root = reference.get();
            if (root != null) {
                context = root.getContext();
                break;
            }
        }
        if (context == null) {
            return;
        }
        List<String> names = new ArrayList<>();
        if (isEnabled(context, "temp_out")) {
            names.add("AC_TEMP_OUT");
        }
        if (isEnabled(context, "temp_ac")) {
            names.add("AC_TEMP_MAIN");
        }
        if (isEnabled(context, "pm25")) {
            names.add("PM2P5_VALUE_IN");
            names.add("PM2P5_VALUE_OUT");
        }
        if (names.isEmpty()) {
            return;
        }
        // 普通应用进程直连车控服务没有权限，统一走 accore（ADB）通道批量读取
        final Context appContext = context.getApplicationContext();
        AcCoreBridge.get().getFeatures(appContext, names.toArray(new String[0]),
                (success, values) -> {
                    if (!success || values == null) {
                        return;
                    }
                    tempOut = valueOr(values, "AC_TEMP_OUT");
                    tempAc = valueOr(values, "AC_TEMP_MAIN");
                    pm25In = valueOr(values, "PM2P5_VALUE_IN");
                    pm25Out = valueOr(values, "PM2P5_VALUE_OUT");
                    applyValues();
                });
    }

    private static int valueOr(java.util.Map<String, Integer> values, String name) {
        Integer value = values.get(name);
        return value == null ? -1 : value;
    }

    // ==================== 灯光状态 ====================

    /** 只对已开启的灯光组件读特性，转向灯语义按 BYD 枚举（1=左 2=右 3=双闪）解析 */
    private static void requestLightValues() {
        Context context = null;
        for (WeakReference<View> reference : ROOTS) {
            View root = reference.get();
            if (root != null) {
                context = root.getContext();
                break;
            }
        }
        if (context == null) {
            return;
        }
        List<String> names = new ArrayList<>();
        if (isEnabled(context, "headlight")) {
            names.add("LIGHT_LOW_BEAM_LIGHT");
        }
        if (isEnabled(context, "high_beam")) {
            names.add("LIGHT_HIGH_BEAM_LIGHT");
        }
        if (isEnabled(context, "daytime_light")) {
            // 日行灯点亮状态用 AUTO_STATE（1=点亮，2=熄灭），左右灯的 STATE 开大灯后会变 2，不能用于判断
            names.add("LIGHT_DAY_RUNNING_LIGHT_AUTO_STATE");
        }
        if (isEnabled(context, "turn_light")) {
            names.add("LIGHT_TURN_SIGNAL_LIGHT");
        }
        if (isEnabled(context, "fog_light")) {
            names.add("LIGHT_FRONT_FOG_LIGHT");
            names.add("LIGHT_REAR_FOG_LIGHT");
            names.add("LIGHT_REAR_FOG_LAMPS");
        }
        if (names.isEmpty()) {
            return;
        }
        AcCoreBridge.get().getFeatures(context.getApplicationContext(),
                names.toArray(new String[0]),
                (success, values) -> {
                    if (!success || values == null) {
                        return;
                    }
                    headlight = valueOr(values, "LIGHT_LOW_BEAM_LIGHT");
                    highBeam = valueOr(values, "LIGHT_HIGH_BEAM_LIGHT");
                    // 日行灯：AUTO_STATE 为 1 表示真实点亮，2 表示熄灭
                    int drlAuto = valueOr(values, "LIGHT_DAY_RUNNING_LIGHT_AUTO_STATE");
                    int newDaytime = drlAuto == 1 ? 1 : 0;
                    int newTurn = valueOr(values, "LIGHT_TURN_SIGNAL_LIGHT");
                    if (newDaytime != daytimeLight || newTurn != turnLight) {
                        android.util.Log.i("StatusBarLights",
                                "日行灯(auto)=" + drlAuto + " 转向(raw)=" + newTurn);
                    }
                    daytimeLight = newDaytime;
                    turnLight = newTurn;
                    // 雾灯：前雾灯 / 后雾灯 / 后雾灯模组任一为 1 视为点亮
                    int newFrontFog = valueOr(values, "LIGHT_FRONT_FOG_LIGHT");
                    int newRearFog = valueOr(values, "LIGHT_REAR_FOG_LIGHT");
                    int newFogLamps = valueOr(values, "LIGHT_REAR_FOG_LAMPS");
                    int newFog = (newFrontFog == 1 || newRearFog == 1 || newFogLamps == 1) ? 1 : 0;
                    if (newFog != fogLight) {
                        android.util.Log.i("StatusBarLights",
                                "前雾灯=" + newFrontFog + " 后雾灯=" + newRearFog
                                        + " 后雾灯模组=" + newFogLamps);
                    }
                    fogLight = newFog;
                    applyValues();
                });
    }

    // ==================== 天气 / 位置 ====================

    /** 天气与位置复用桌面天气组件的数据源（IP 定位城市 + wttr.in） */
    private static void requestWeather() {
        Context context = null;
        for (WeakReference<View> reference : ROOTS) {
            View root = reference.get();
            if (root != null) {
                context = root.getContext();
                break;
            }
        }
        if (context == null) {
            return;
        }
        if (!isEnabled(context, "weather") && !isEnabled(context, "location")) {
            return;
        }
        if (weatherManager == null) {
            weatherManager = new WeatherManager(context.getApplicationContext());
        }
        weatherManager.fetchIfStale(WEATHER_TTL, info -> {
            weatherInfo = info;
            applyValues();
        });
    }

    private static boolean isEnabled(Context context, String itemId) {
        return DesktopLayoutSettings.isVisible(context, DesktopLayoutSettings.SECTION_STATUS, itemId);
    }

    // ==================== 写入视图 ====================

    private static void applyValues() {
        String tempOutText = tempOut >= 0 ? tempOut + "℃" : "--℃";
        String tempAcText = tempAc >= 0 ? tempAc + "℃" : "--℃";
        String pm25Text = "PM2.5 " + (pm25In >= 0 ? "内" + pm25In : "内--")
                + " " + (pm25Out >= 0 ? "外" + pm25Out : "外--");
        String slopeText = pitchReady
                ? Math.round(pitch - pitchZero) + "°" : "--°";
        for (WeakReference<View> reference : ROOTS) {
            View root = reference.get();
            if (root == null) {
                continue;
            }
            setText(root, R.id.text_temp_out, tempOutText);
            setText(root, R.id.text_temp_ac, tempAcText);
            setText(root, R.id.text_pm25, pm25Text);
            setText(root, R.id.text_slope, slopeText);
            applyLights(root);
            applyWeatherTexts(root);
        }
    }

    /** 灯光组件：图标点亮时按灯具类型着色，熄灭时变暗 */
    private static void applyLights(View root) {
        setLightIcon(root, R.id.img_headlight, R.drawable.ic_sb_headlight, headlight, COLOR_LOW_BEAM);
        setLightIcon(root, R.id.img_high_beam, R.drawable.ic_sb_high_beam, highBeam, COLOR_HIGH_BEAM);
        setLightIcon(root, R.id.img_daytime_light, R.drawable.ic_sb_drl, daytimeLight, COLOR_DRL);
        setLightIcon(root, R.id.img_fog_light, R.drawable.ic_sb_fog, fogLight, COLOR_FOG);

        ImageView turnView = find(root, R.id.img_turn_light, ImageView.class);
        if (turnView == null) {
            return;
        }
        // 转向灯按位掩码解析：bit1=左转、bit2=右转，两位同时置位即双闪
        boolean left = (turnLight & 2) != 0;
        boolean right = (turnLight & 4) != 0;
        int res = R.drawable.ic_sb_turn_hazard;
        if (left && !right) {
            res = R.drawable.ic_sb_turn_left;
        } else if (right && !left) {
            res = R.drawable.ic_sb_turn_right;
        }
        applyTurnIcon(root, turnView, res, left || right);
    }

    /** 转向灯激活时按实车节奏闪烁，熄灭后恢复常暗 */
    private static void applyTurnIcon(View root, ImageView view, int drawableRes, boolean on) {
        Object tag = view.getTag();
        if (!(tag instanceof Integer) || (Integer) tag != drawableRes) {
            view.setTag(drawableRes);
            view.setImageResource(drawableRes);
        }
        view.setColorFilter(on ? COLOR_TURN_ON : defaultTextColor(root), PorterDuff.Mode.SRC_IN);
        ObjectAnimator animator = (ObjectAnimator) view.getTag(R.id.img_turn_light);
        if (on) {
            if (animator == null) {
                animator = ObjectAnimator.ofFloat(view, "alpha", 1f, TURN_FLASH_MIN_ALPHA);
                animator.setDuration(TURN_FLASH_DURATION);
                animator.setRepeatCount(ValueAnimator.INFINITE);
                animator.setRepeatMode(ValueAnimator.REVERSE);
                view.setTag(R.id.img_turn_light, animator);
                animator.start();
            }
        } else {
            if (animator != null) {
                animator.cancel();
                view.setTag(R.id.img_turn_light, null);
            }
            view.setAlpha(0.28f);
        }
    }

    private static void cancelTurnAnimator(View root) {
        ImageView view = find(root, R.id.img_turn_light, ImageView.class);
        if (view == null) {
            return;
        }
        ObjectAnimator animator = (ObjectAnimator) view.getTag(R.id.img_turn_light);
        if (animator != null) {
            animator.cancel();
            view.setTag(R.id.img_turn_light, null);
        }
    }

    private static void setLightIcon(View root, int viewId, int drawableRes,
                                     int value, int activeColor) {
        ImageView view = find(root, viewId, ImageView.class);
        if (view == null) {
            return;
        }
        setIcon(root, view, drawableRes, value > 0, activeColor);
    }

    /** 图标只在资源变化时重新设置，避免每秒重复 apply */
    private static void setIcon(View root, ImageView view, int drawableRes,
                                boolean on, int activeColor) {
        Object tag = view.getTag();
        if (!(tag instanceof Integer) || (Integer) tag != drawableRes) {
            view.setTag(drawableRes);
            view.setImageResource(drawableRes);
        }
        view.setAlpha(on ? 1f : 0.28f);
        view.setColorFilter(on ? activeColor : defaultTextColor(root), PorterDuff.Mode.SRC_IN);
    }

    private static void applyWeatherTexts(View root) {
        if (weatherInfo == null) {
            return;
        }
        setText(root, R.id.text_weather,
                weatherInfo.city + " " + weatherInfo.temp + "℃ " + weatherInfo.text);
        setText(root, R.id.text_location, weatherInfo.city);
    }

    private static int defaultTextColor(View root) {
        Context context = root.getContext();
        return textColor(context);
    }

    /** 状态栏文字色：按应用主题硬编码，不依赖 values-night（应用主题与系统夜间模式可能不一致） */
    private static int textColor(Context context) {
        return ThemeManager.isDarkTheme(context) ? 0xFFFFFFFF : 0xFF1A1A1A;
    }

    private static void setText(View root, int viewId, String text) {
        TextView textView = find(root, viewId, TextView.class);
        if (textView != null && !text.equals(textView.getText().toString())) {
            textView.setText(text);
        }
    }

    private static <T extends View> T find(View root, int viewId, Class<T> type) {
        View view = root.findViewById(viewId);
        return type.isInstance(view) ? type.cast(view) : null;
    }
}
