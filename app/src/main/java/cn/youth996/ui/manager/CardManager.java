package cn.youth996.ui.manager;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import cn.youth996.ui.R;
import cn.youth996.ui.carcontrol.CarCard;
import cn.youth996.ui.carcontrol.CarCardState;
import cn.youth996.ui.carcontrol.CarCardStore;
import cn.youth996.ui.carcontrol.PressFeedback;
import cn.youth996.ui.core.AppInfo;
import cn.youth996.ui.core.DesktopLayoutSettings;
import cn.youth996.ui.core.FloatingWindowManager;
import cn.youth996.ui.core.MainActivity;

public class CardManager {

    private Activity activity;
    private LinearLayout cardContainer;
    private HorizontalScrollView cardScrollView;
    private Handler handler;
    
    private View navigationCard;
    private View musicCard;
    private View vehicleControlCard;
    private View tirePressureCard;
    private View settingsCard;
    private View frequentAppsCard;

    /** 卡片 id（与桌面自定义设置里的条目 id 一致）→ 卡片视图 */
    private final Map<String, View> cardViews = new LinkedHashMap<>();
    /** 胎压卡片是否在基本设置里开启 */
    private boolean tireCardVisible = true;
    
    private boolean isPlaying = false;
    
    private List<AppInfo> frequentApps;
    private List<AppInfo> installedApps;
    private SharedPreferences prefs;

    private int cardHeightPx;
    private int cardPaddingPx;

    public interface OnQuickControlClickListener {
        void onQuickControlClick(CarCard card);
    }

    private OnQuickControlClickListener quickControlClickListener;
    
    private static final String PREFS_NAME = "frequent_apps_prefs";
    private static final String KEY_FREQUENT_APPS = "frequent_apps";
    private static final String SETTINGS_ICON_ASSET = "webui/img/thumb/ico_setting.png";
    private static final int MAX_FREQUENT_APPS = 3;
    
    public CardManager(Activity activity, LinearLayout cardContainer, HorizontalScrollView cardScrollView) {
        this.activity = activity;
        this.cardContainer = cardContainer;
        this.cardScrollView = cardScrollView;
        this.handler = new Handler(Looper.getMainLooper());
        this.frequentApps = new ArrayList<>();
        this.installedApps = new ArrayList<>();
        this.prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
    
    public void setInstalledApps(List<AppInfo> apps) {
        this.installedApps = apps;
        loadFrequentApps();
        updateFrequentAppsDisplay();
    }
    
    public void initializeCards() {
        LayoutInflater inflater = LayoutInflater.from(activity);
        
        navigationCard = inflater.inflate(R.layout.card_navigation, cardContainer, false);
        musicCard = inflater.inflate(R.layout.card_music, cardContainer, false);
        vehicleControlCard = inflater.inflate(R.layout.card_vehicle_control, cardContainer, false);
        tirePressureCard = inflater.inflate(R.layout.card_tire_pressure, cardContainer, false);
        settingsCard = inflater.inflate(R.layout.card_settings_entry, cardContainer, false);
        frequentAppsCard = inflater.inflate(R.layout.card_frequent_apps, cardContainer, false);
        
        // 底部小卡片（倒数第二排）高度：因中间主卡调整为屏幕 80%，
        // 这里压缩到屏幕 5%，兜底 60~100dp，给中间主卡让出空间。
        float density = activity.getResources().getDisplayMetrics().density;
        float screenHeightDp = activity.getResources().getDisplayMetrics().heightPixels / density;
        int targetCardHeightDp = (int) (screenHeightDp * 0.13f);
        targetCardHeightDp = Math.max(60, Math.min(100, targetCardHeightDp));
        int targetCardHeightPx = (int) (targetCardHeightDp * density);
        int buttonSizeDp = Math.max(48, targetCardHeightDp - 24);
        int buttonSizePx = (int) (buttonSizeDp * density);
        int iconSizeDp = (int) (buttonSizeDp * 0.7f);
        int iconSizePx = (int) (iconSizeDp * density);
        int cardPaddingDp = Math.max(10, (int) (buttonSizeDp * 0.22f));
        int cardPaddingPx = (int) (cardPaddingDp * density);
        this.cardHeightPx = targetCardHeightPx;
        this.cardPaddingPx = cardPaddingPx;
        for (View card : new View[]{navigationCard, musicCard, vehicleControlCard,
                tirePressureCard, settingsCard, frequentAppsCard}) {
            card.getLayoutParams().height = targetCardHeightPx;
            card.setPadding(cardPaddingPx, cardPaddingPx, cardPaddingPx, cardPaddingPx);
            // 胎压卡不参与图标尺寸重写：它的汽车俯视图需要保持自身比例，
            // 被 scaleCardInnerViews 二次缩放后会变得过小。
            if (card != tirePressureCard) {
                scaleCardInnerViews(card, buttonSizePx, iconSizePx, density);
            }
        }
        
        cardViews.put("navigation", navigationCard);
        cardViews.put("music", musicCard);
        cardViews.put("vehicle", vehicleControlCard);
        cardViews.put("tire", tirePressureCard);
        cardViews.put("settings", settingsCard);
        cardViews.put("apps", frequentAppsCard);
        // 顺序 / 显隐由「桌面自定义」决定
        applyCardLayout();

        setupNavigationCard();
        setupMusicCard();
        setupVehicleControlCard();
        setupTirePressureCard();
        setupFrequentAppsCard();
    }

    /**
     * 按「桌面自定义」设置重排底部卡片并应用显隐。
     *
     * 卡片视图一直复用，重排只是调整父容器里的顺序，点击监听不受影响。
     */
    public void applyCardLayout() {
        if (cardContainer == null || cardViews.isEmpty()) {
            return;
        }
        cardContainer.removeAllViews();
        for (String cardId : DesktopLayoutSettings.getOrder(activity,
                DesktopLayoutSettings.SECTION_CARDS)) {
            View card = cardViews.get(cardId);
            if (card == null) {
                continue;
            }
            boolean visible = DesktopLayoutSettings.isVisible(activity,
                    DesktopLayoutSettings.SECTION_CARDS, cardId);
            if (visible && "tire".equals(cardId) && !tireCardVisible) {
                visible = false;
            }
            card.setVisibility(visible ? View.VISIBLE : View.GONE);
            cardContainer.addView(card);
        }
    }

    /**
     * 设置胎压卡片是否显示
     *
     * @param visible true 显示，false 隐藏
     */
    public void setTireCardVisible(boolean visible) {
        tireCardVisible = visible;
        applyCardLayout();
    }
    
    private void setupNavigationCard() {
        ImageView imgNavIcon = navigationCard.findViewById(R.id.img_nav_icon);
        ImageView imgNavHome = navigationCard.findViewById(R.id.img_nav_home);
        ImageView imgNavCompany = navigationCard.findViewById(R.id.img_nav_company);
        View btnNavIcon = navigationCard.findViewById(R.id.btn_nav_icon);
        View btnNavHome = navigationCard.findViewById(R.id.btn_nav_home);
        View btnNavCompany = navigationCard.findViewById(R.id.btn_nav_company);

        try {
            InputStream is = activity.getAssets().open("webui/img/widget/automap_logo.png");
            Bitmap bitmap = BitmapFactory.decodeStream(is);
            imgNavIcon.setImageBitmap(bitmap);
            clearTint(imgNavIcon);
            is.close();
        } catch (IOException e) {
            e.printStackTrace();
        }

        try {
            InputStream is = activity.getAssets().open("webui/img/widget/nav_btn_home.png");
            Bitmap bitmap = BitmapFactory.decodeStream(is);
            imgNavHome.setImageBitmap(bitmap);
            applyMonochromeTint(imgNavHome);
            is.close();
        } catch (IOException e) {
            e.printStackTrace();
        }
        
        try {
            InputStream is = activity.getAssets().open("webui/img/widget/nav_btn_gongsi.png");
            Bitmap bitmap = BitmapFactory.decodeStream(is);
            imgNavCompany.setImageBitmap(bitmap);
            applyMonochromeTint(imgNavCompany);
            is.close();
        } catch (IOException e) {
            e.printStackTrace();
        }
        
        btnNavIcon.setOnClickListener(v -> {
            // 显示地图等同于取消车辆详情
            if (showMapListener != null) {
                showMapListener.onShowMap();
            }
            if (tryOpenCardPip(false)) {
                return;
            }
            openMapApp();
        });

        btnNavHome.setOnClickListener(v -> naviGoHome());

        btnNavCompany.setOnClickListener(v -> naviGoCompany());

        navigationCard.setOnClickListener(v -> {
            if (showMapListener != null) {
                showMapListener.onShowMap();
            }
            if (tryOpenCardPip(false)) {
                return;
            }
            openMapApp();
        });
    }

    /**
     * 小卡片点击：若已开启对应画中画模式，交给桌面以画中画打开
     *
     * @return true 表示已按画中画处理，调用方不再执行默认打开逻辑
     */
    private boolean tryOpenCardPip(boolean music) {
        if (activity instanceof cn.youth996.ui.core.MainActivity) {
            return ((cn.youth996.ui.core.MainActivity) activity).openCardPipIfNeeded(music);
        }
        return false;
    }

    // 高德车机版遥控协议（均在 com.autonavi.amapauto 上实测验证）：
    // 回家 / 去公司：桌面小部件广播 <包名>.AUTO_WIDGET_GO_HOME / .AUTO_WIDGET_GO_COMPANY
    // 两者在地址已设置时直接发起导航，未设置时打开地址设置页。
    // 注意：标准广播 AUTONAVI_STANDARD_BROADCAST_RECV（KEY_TYPE=10040 回家）在本车机上
    // 被系统限制，普通应用发送会抛 SecurityException，不能用于回家指令。
    private static final String AMAP_WIDGET_ACTION_GO_HOME = ".AUTO_WIDGET_GO_HOME";
    private static final String AMAP_WIDGET_ACTION_GO_COMPANY = ".AUTO_WIDGET_GO_COMPANY";

    /** 打开设置中配置的默认地图应用 */
    private void openMapApp() {
        String pkg = FloatingWindowManager.getMapPackage(activity);
        try {
            Intent launchIntent = activity.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launchIntent == null) {
                Toast.makeText(activity, "未安装地图应用: " + pkg, Toast.LENGTH_SHORT).show();
                return;
            }
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(launchIntent);
        } catch (Exception e) {
            Toast.makeText(activity, "打开地图失败", Toast.LENGTH_SHORT).show();
        }
    }

    /** 导航回家：高德车机版小部件广播（与去公司同一协议） */
    private void naviGoHome() {
        String pkg = FloatingWindowManager.getMapPackage(activity);
        try {
            Intent intent = new Intent(pkg + AMAP_WIDGET_ACTION_GO_HOME);
            intent.setPackage(pkg);
            intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            activity.sendBroadcast(intent);
        } catch (Exception e) {
            Toast.makeText(activity, "发送导航指令失败", Toast.LENGTH_SHORT).show();
        }
    }

    /** 导航去公司：高德车机版小部件广播（实测有效，未设公司地址时会打开设置页） */
    private void naviGoCompany() {
        String pkg = FloatingWindowManager.getMapPackage(activity);
        try {
            Intent intent = new Intent(pkg + AMAP_WIDGET_ACTION_GO_COMPANY);
            intent.setPackage(pkg);
            intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            activity.sendBroadcast(intent);
        } catch (Exception e) {
            Toast.makeText(activity, "发送导航指令失败", Toast.LENGTH_SHORT).show();
        }
    }
    
    private void setupMusicCard() {
        ImageView imgAlbumCover = musicCard.findViewById(R.id.img_album_cover);
        TextView textSongTitle = musicCard.findViewById(R.id.text_song_title);
        TextView textSongArtist = musicCard.findViewById(R.id.text_song_artist);

        // 播放控制按钮是单色矢量图，颜色按当前主题实时染色：
        // 图标里的 @color/card_control_icon 依赖 values-night，冷启动早期资源可能仍是日间配置，
        // 会出现浅色卡片上残留白图标（或深色卡片上残留黑图标）的情况
        applyMonochromeTint((ImageView) musicCard.findViewById(R.id.btn_previous));
        applyMonochromeTint((ImageView) musicCard.findViewById(R.id.btn_play_pause));
        applyMonochromeTint((ImageView) musicCard.findViewById(R.id.btn_next));

        try {
            InputStream is = activity.getAssets().open("webui/img/widget/music_cover.jpg");
            Bitmap bitmap = BitmapFactory.decodeStream(is);
            imgAlbumCover.setImageBitmap(bitmap);
            is.close();
        } catch (IOException e) {
            e.printStackTrace();
        }
        
        textSongTitle.setText("演员");
        textSongArtist.setText("薛之谦");
        // 播放控制与卡片点击由 bindMusicCardControls() 统一绑定，这里不再设置占位逻辑
    }
    
    private void setupVehicleControlCard() {
        ImageView imgCar = vehicleControlCard.findViewById(R.id.img_car);
        
        try {
            InputStream is = activity.getAssets().open("webui/img/widget/byd_song.png");
            Bitmap bitmap = BitmapFactory.decodeStream(is);
            imgCar.setImageBitmap(bitmap);
            clearTint(imgCar);
            is.close();
        } catch (IOException e) {
            e.printStackTrace();
        }

        // 车图稍微放大：占满卡片内高度，上限 78dp
        float density = activity.getResources().getDisplayMetrics().density;
        int innerHeight = Math.max(0, cardHeightPx - cardPaddingPx * 2);
        int carSize = Math.min(innerHeight, (int) (78 * density));
        carSize = Math.max((int) (52 * density), carSize);
        LinearLayout.LayoutParams carParams =
                (LinearLayout.LayoutParams) imgCar.getLayoutParams();
        carParams.width = carSize;
        carParams.height = carSize;
        imgCar.setLayoutParams(carParams);
        

        // 车辆图标：进入/退出车辆详情
        View btnVehicleDetail = vehicleControlCard.findViewById(R.id.btn_vehicle_detail);
        if (btnVehicleDetail != null) {
            btnVehicleDetail.setOnClickListener(v -> {
                if (vehicleDetailClickListener != null) {
                    vehicleDetailClickListener.onVehicleDetailClick();
                }
            });
        }
        
        refreshQuickControls(false);
    }

    /** 点击车辆图标进入/退出车辆详情（控车卡片随之显示/隐藏） */
    public interface OnVehicleDetailClickListener {
        void onVehicleDetailClick();
    }

    /** 打开地图（相当于退出车辆详情） */
    public interface OnShowMapListener {
        void onShowMap();
    }

    private OnVehicleDetailClickListener vehicleDetailClickListener;
    private OnShowMapListener showMapListener;

    public void setOnVehicleDetailClickListener(OnVehicleDetailClickListener listener) {
        this.vehicleDetailClickListener = listener;
    }

    public void setOnShowMapListener(OnShowMapListener listener) {
        this.showMapListener = listener;
    }

    public void setOnQuickControlClickListener(OnQuickControlClickListener listener) {
        this.quickControlClickListener = listener;
    }

    /** 刷新车辆卡片上的快捷控制按钮；expanded=false 时只显示前 2 个 */
    public void refreshQuickControls(boolean expanded) {
        if (vehicleControlCard == null) {
            return;
        }
        LinearLayout container = vehicleControlCard.findViewById(R.id.container_quick_controls);
        if (container == null) {
            return;
        }
        List<CarCard> cards = CarCardStore.quickControls(activity);
        int count = expanded ? cards.size() : Math.min(2, cards.size());
        container.removeAllViews();
        container.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        LayoutInflater inflater = LayoutInflater.from(activity);
        // 快捷控制按钮的文字/图标颜色按「当前配置」实时取色，不依赖布局 inflate 时
        // 的主题资源，避免深色模式下遗留日间的深色文字导致按钮和文字发黑看不清。
        boolean isNight = ThemeManager.isDarkTheme(activity);
        int labelColor = isNight
                ? Color.WHITE
                : activity.getResources().getColor(R.color.dark_tech_text);
        for (int i = 0; i < count; i++) {
            final CarCard card = cards.get(i);
            View item = inflater.inflate(R.layout.item_quick_control, container, false);
            ImageView icon = item.findViewById(R.id.img_quick_control_icon);
            TextView label = item.findViewById(R.id.text_quick_control_label);
            label.setText(card.label);
            label.setTextColor(labelColor);
            item.setTag(R.id.container_quick_controls, card);
            updateQuickIcon(icon, card);
            item.setOnClickListener(v -> {
                if (quickControlClickListener != null) {
                    quickControlClickListener.onQuickControlClick(card);
                }
            });
            PressFeedback.attach(item);
            container.addView(item);
        }
    }
    
    /** 轮询只更新已变化的图标，保留现有按钮、触摸反馈和布局。 */
    public void refreshQuickControlStates() {
        if (vehicleControlCard == null) return;
        LinearLayout container = vehicleControlCard.findViewById(R.id.container_quick_controls);
        if (container == null) return;
        for (int i = 0; i < container.getChildCount(); i++) {
            View item = container.getChildAt(i);
            Object card = item.getTag(R.id.container_quick_controls);
            if (card instanceof CarCard) {
                updateQuickIcon(item.findViewById(R.id.img_quick_control_icon), (CarCard) card);
            }
        }
    }

    private void updateQuickIcon(ImageView icon, CarCard card) {
        boolean active = CarCardState.isActive(card);
        if (Boolean.valueOf(active).equals(icon.getTag(R.id.img_quick_control_icon))) return;
        String name = active ? card.iconOn : card.icon;
        try (InputStream stream = activity.getAssets().open("webui/img/widget/" + name)) {
            Bitmap bitmap = BitmapFactory.decodeStream(stream);
            if (bitmap == null) return;
            icon.setImageBitmap(bitmap);
            if (active) {
                icon.setColorFilter(activity.getResources().getColor(R.color.dark_tech_accent),
                        PorterDuff.Mode.SRC_IN);
            } else {
                applyMonochromeTint(icon);
            }
            icon.setTag(R.id.img_quick_control_icon, active);
        } catch (IOException e) {
            android.util.Log.w("CardManager", "加载快捷控制图标失败 " + name, e);
        }
    }

    private void setupTirePressureCard() {
        ImageView imgCarTy = tirePressureCard.findViewById(R.id.img_car_ty);
        
        try {
            InputStream is = activity.getAssets().open("webui/img/widget/car_ty.png");
            Bitmap bitmap = BitmapFactory.decodeStream(is);
            imgCarTy.setImageBitmap(bitmap);
            clearTint(imgCarTy);
            is.close();
        } catch (IOException e) {
            e.printStackTrace();
        }
        
        TextView textTireFl = tirePressureCard.findViewById(R.id.text_tire_fl);
        TextView textTireFr = tirePressureCard.findViewById(R.id.text_tire_fr);
        TextView textTireRl = tirePressureCard.findViewById(R.id.text_tire_rl);
        TextView textTireRr = tirePressureCard.findViewById(R.id.text_tire_rr);

        setTireValue(textTireFl, -1f);
        setTireValue(textTireFr, -1f);
        setTireValue(textTireRl, -1f);
        setTireValue(textTireRr, -1f);
    }
    
    private void updateTirePressureColor(TextView textView, float pressure) {
        if (pressure < 2.0f) {
            textView.setTextColor(activity.getResources().getColor(R.color.card_error));
        } else if (pressure > 2.7f) {
            textView.setTextColor(activity.getResources().getColor(R.color.card_warning));
        } else {
            textView.setTextColor(activity.getResources().getColor(R.color.card_accent));
        }
    }
    
    private void setupFrequentAppsCard() {
        LinearLayout btnApp1 = frequentAppsCard.findViewById(R.id.btn_app_1);
        LinearLayout btnApp2 = frequentAppsCard.findViewById(R.id.btn_app_2);
        LinearLayout btnApp3 = frequentAppsCard.findViewById(R.id.btn_app_3);
        LinearLayout btnManageApps = frequentAppsCard.findViewById(R.id.btn_manage_apps);
        
        TextView textApp1 = frequentAppsCard.findViewById(R.id.text_app_1);
        TextView textApp2 = frequentAppsCard.findViewById(R.id.text_app_2);
        TextView textApp3 = frequentAppsCard.findViewById(R.id.text_app_3);
        
        btnApp1.setOnClickListener(v -> {
            if (!frequentApps.isEmpty()) {
                launchApp(frequentApps.get(0));
            }
        });
        
        btnApp2.setOnClickListener(v -> {
            if (frequentApps.size() > 1) {
                launchApp(frequentApps.get(1));
            }
        });
        
        btnApp3.setOnClickListener(v -> {
            if (frequentApps.size() > 2) {
                launchApp(frequentApps.get(2));
            }
        });
        
        btnApp1.setOnLongClickListener(v -> {
            if (!frequentApps.isEmpty()) {
                removeFrequentApp(0);
            }
            return true;
        });
        
        btnApp2.setOnLongClickListener(v -> {
            if (frequentApps.size() > 1) {
                removeFrequentApp(1);
            }
            return true;
        });
        
        btnApp3.setOnLongClickListener(v -> {
            if (frequentApps.size() > 2) {
                removeFrequentApp(2);
            }
            return true;
        });
        
        btnManageApps.setOnClickListener(v -> {
            showAppSelectionDialog();
        });

        // 设置入口（独立卡片，位于胎压卡与常用应用卡之间）
        ImageView imgSettings = settingsCard.findViewById(R.id.img_settings_card);
        if (imgSettings != null) {
            try (InputStream in = activity.getAssets().open(SETTINGS_ICON_ASSET)) {
                imgSettings.setImageBitmap(BitmapFactory.decodeStream(in));
            } catch (Exception e) {
                imgSettings.setImageResource(R.drawable.ic_settings);
            }
        }
        LinearLayout btnSettings = settingsCard.findViewById(R.id.btn_settings);
        if (btnSettings != null) {
            btnSettings.setOnClickListener(v -> {
                if (activity instanceof MainActivity) {
                    ((MainActivity) activity).showSettingsDialog();
                }
            });
        }
    }
    
    private void loadFrequentApps() {
        frequentApps.clear();
        Set<String> savedPackages = prefs.getStringSet(KEY_FREQUENT_APPS, new HashSet<>());
        
        for (String packageName : savedPackages) {
            for (AppInfo app : installedApps) {
                if (app.packageName.equals(packageName)) {
                    frequentApps.add(app);
                    break;
                }
            }
        }
    }
    
    private void saveFrequentApps() {
        Set<String> packageNames = new HashSet<>();
        for (AppInfo app : frequentApps) {
            packageNames.add(app.packageName);
        }
        prefs.edit().putStringSet(KEY_FREQUENT_APPS, packageNames).apply();
    }
    
    /**
     * 遍历卡片内部所有子 View，把固定 72dp 按钮和 48dp 图标按比例放大，
     * 使卡片整体视觉高度和元素大小都跟着目标高度变化。
     */
    private void scaleCardInnerViews(View root, int buttonSizePx, int iconSizePx, float density) {
        if (root == null) return;
        // 阈值：原值是 72dp / 48dp，对应 px 取决于 dpr。比较 px 更稳。
        int btnThreshold = (int) (65 * density);   // 65dp 及以上视为按钮
        int iconThreshold = (int) (40 * density);  // 40~64dp 视为图标
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup vg = (android.view.ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                scaleCardInnerViews(vg.getChildAt(i), buttonSizePx, iconSizePx, density);
            }
        } else {
            android.view.ViewGroup.LayoutParams lp = root.getLayoutParams();
            if (lp == null) return;
            int curW = lp.width;
            int curH = lp.height;
            // 改固定 72dp 的按钮/容器
            if (curH >= btnThreshold && curH < btnThreshold + (int) (20 * density)
                    && curW == curH) {
                lp.width = buttonSizePx;
                lp.height = buttonSizePx;
                root.setLayoutParams(lp);
                // 如果是 ImageView，缩小到图标尺寸
                if (root instanceof ImageView) {
                    android.view.ViewGroup.LayoutParams imgLp = root.getLayoutParams();
                    imgLp.width = iconSizePx;
                    imgLp.height = iconSizePx;
                    root.setLayoutParams(imgLp);
                }
            }
            // 改固定 48dp 的图标
            if (root instanceof ImageView) {
                if (curH >= iconThreshold && curH < btnThreshold) {
                    lp.width = iconSizePx;
                    lp.height = iconSizePx;
                    root.setLayoutParams(lp);
                }
            }
        }
    }

    private void updateFrequentAppsDisplay() {
        ImageView imgApp1 = frequentAppsCard.findViewById(R.id.img_app_1);
        ImageView imgApp2 = frequentAppsCard.findViewById(R.id.img_app_2);
        ImageView imgApp3 = frequentAppsCard.findViewById(R.id.img_app_3);
        TextView textApp1 = frequentAppsCard.findViewById(R.id.text_app_1);
        TextView textApp2 = frequentAppsCard.findViewById(R.id.text_app_2);
        TextView textApp3 = frequentAppsCard.findViewById(R.id.text_app_3);
        
        if (frequentApps.size() > 0) {
            AppInfo app1 = frequentApps.get(0);
            imgApp1.setImageDrawable(app1.icon);
            textApp1.setText(app1.label);
        } else {
            imgApp1.setImageResource(android.R.drawable.ic_menu_help);
            textApp1.setText("");
        }
        
        if (frequentApps.size() > 1) {
            AppInfo app2 = frequentApps.get(1);
            imgApp2.setImageDrawable(app2.icon);
            textApp2.setText(app2.label);
        } else {
            imgApp2.setImageResource(android.R.drawable.ic_menu_help);
            textApp2.setText("");
        }
        
        if (frequentApps.size() > 2) {
            AppInfo app3 = frequentApps.get(2);
            imgApp3.setImageDrawable(app3.icon);
            textApp3.setText(app3.label);
        } else {
            imgApp3.setImageResource(android.R.drawable.ic_menu_help);
            textApp3.setText("");
        }
    }
    
    private void showAppSelectionDialog() {
        if (installedApps.isEmpty()) {
            Toast.makeText(activity, "没有可用的应用", Toast.LENGTH_SHORT).show();
            return;
        }
        
        List<AppInfo> availableApps = new ArrayList<>();
        for (AppInfo app : installedApps) {
            if (!frequentApps.contains(app)) {
                availableApps.add(app);
            }
        }
        
        if (availableApps.isEmpty()) {
            Toast.makeText(activity, "所有应用都已添加", Toast.LENGTH_SHORT).show();
            return;
        }
        
        Collections.sort(availableApps,
                (a, b) -> a.label.compareToIgnoreCase(b.label));

        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_app_picker);
        RecyclerView recycler = dialog.findViewById(R.id.recycler_app_picker);
        if (recycler != null) {
            recycler.setLayoutManager(new LinearLayoutManager(activity));
            recycler.setAdapter(new AppPickerAdapter(availableApps, app -> {
                dialog.dismiss();
                addFrequentApp(app);
            }));
        }
        View cancelButton = dialog.findViewById(R.id.btn_app_picker_cancel);
        if (cancelButton != null) {
            cancelButton.setOnClickListener(v -> dialog.dismiss());
        }
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            android.util.DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
            int width = Math.min((int) (480 * metrics.density),
                    (int) (metrics.widthPixels * 0.78f));
            int height = Math.min((int) (440 * metrics.density),
                    (int) (metrics.heightPixels * 0.75f));
            window.setLayout(width, height);
        }
    }

    private interface OnAppPickListener {
        void onAppPick(AppInfo app);
    }

    /** 添加应用列表：图标 + 名称，点击即添加 */
    private static class AppPickerAdapter
            extends RecyclerView.Adapter<AppPickerAdapter.Holder> {

        private final List<AppInfo> apps;
        private final OnAppPickListener listener;

        AppPickerAdapter(List<AppInfo> apps, OnAppPickListener listener) {
            this.apps = apps;
            this.listener = listener;
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_app_picker, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            AppInfo app = apps.get(position);
            holder.name.setText(app.label);
            if (app.icon != null) {
                holder.icon.setImageDrawable(app.icon);
            } else {
                holder.icon.setImageResource(android.R.drawable.sym_def_app_icon);
            }
            holder.itemView.setOnClickListener(v -> listener.onAppPick(app));
        }

        @Override
        public int getItemCount() {
            return apps.size();
        }

        static class Holder extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView name;

            Holder(View itemView) {
                super(itemView);
                icon = itemView.findViewById(R.id.img_app_picker_icon);
                name = itemView.findViewById(R.id.text_app_picker_name);
            }
        }
    }
    
    private void addFrequentApp(AppInfo app) {
        if (frequentApps.size() >= MAX_FREQUENT_APPS) {
            Toast.makeText(activity, "常用应用已满，请先移除一个", Toast.LENGTH_SHORT).show();
            return;
        }
        
        frequentApps.add(app);
        saveFrequentApps();
        updateFrequentAppsDisplay();
    }
    
    private void launchApp(AppInfo app) {
        if (app.intent != null) {
            activity.startActivity(app.intent);
        }
    }
    
    private void removeFrequentApp(int index) {
        if (index >= 0 && index < frequentApps.size()) {
            frequentApps.remove(index);
            saveFrequentApps();
            updateFrequentAppsDisplay();
        }
    }
    
    public void updateMusicInfo(String title, String artist, String albumPath) {
        if (musicCard != null) {
            TextView textSongTitle = musicCard.findViewById(R.id.text_song_title);
            TextView textSongArtist = musicCard.findViewById(R.id.text_song_artist);
            ImageView imgAlbumCover = musicCard.findViewById(R.id.img_album_cover);

            textSongTitle.setText(title);
            textSongArtist.setText(artist);

            if (albumPath != null && !albumPath.isEmpty()) {
                try {
                    InputStream is = activity.getAssets().open(albumPath);
                    Bitmap bitmap = BitmapFactory.decodeStream(is);
                    imgAlbumCover.setImageBitmap(bitmap);
                    is.close();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
        }
    }

    /**
     * 用真实的媒体数据更新音乐卡片（来自 MusicPlayerManager 的通知监听）
     */
    public void updateMusicInfo(String title, String artist, Bitmap albumArt) {
        if (musicCard == null) return;
        TextView textSongTitle = musicCard.findViewById(R.id.text_song_title);
        TextView textSongArtist = musicCard.findViewById(R.id.text_song_artist);
        ImageView imgAlbumCover = musicCard.findViewById(R.id.img_album_cover);

        if (textSongTitle != null) textSongTitle.setText(title);
        if (textSongArtist != null) textSongArtist.setText(artist);
        if (imgAlbumCover != null && albumArt != null) {
            imgAlbumCover.setImageBitmap(albumArt);
        }
    }

    /**
     * 同步音乐卡片的播放/暂停按钮状态
     */
    public void updateMusicPlayState(boolean playing) {
        if (musicCard == null) return;
        ImageView btnPlayPause = musicCard.findViewById(R.id.btn_play_pause);
        if (btnPlayPause != null) {
            btnPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            // 换图后重新按主题染色，保证播放/暂停两种图标在浅色、深色下都看得清
            applyMonochromeTint(btnPlayPause);
        }
    }

    /**
     * 将音乐卡片的控制按钮绑定到真实的 MusicPlayerManager
     */
    public void bindMusicCardControls(MusicPlayerManager manager) {
        if (musicCard == null || manager == null) return;

        // 清除写死的演示数据，等待真实媒体信息填充
        TextView textSongTitle = musicCard.findViewById(R.id.text_song_title);
        TextView textSongArtist = musicCard.findViewById(R.id.text_song_artist);
        if (textSongTitle != null) textSongTitle.setText("");
        if (textSongArtist != null) textSongArtist.setText("");

        View btnPrevious = musicCard.findViewById(R.id.btn_previous);
        View btnPlayPause = musicCard.findViewById(R.id.btn_play_pause);
        View btnNext = musicCard.findViewById(R.id.btn_next);

        if (btnPrevious != null) {
            btnPrevious.setOnClickListener(v -> manager.previousTrack());
        }
        if (btnPlayPause != null) {
            btnPlayPause.setOnClickListener(v -> manager.playPause());
        }
        if (btnNext != null) {
            btnNext.setOnClickListener(v -> manager.nextTrack());
        }
        musicCard.setOnClickListener(v -> {
            if (tryOpenCardPip(true)) {
                return;
            }
            manager.openMusicApp();
        });
    }
    
    public void updateTirePressure(float fl, float fr, float rl, float rr) {
        if (tirePressureCard != null) {
            TextView textTireFl = tirePressureCard.findViewById(R.id.text_tire_fl);
            TextView textTireFr = tirePressureCard.findViewById(R.id.text_tire_fr);
            TextView textTireRl = tirePressureCard.findViewById(R.id.text_tire_rl);
            TextView textTireRr = tirePressureCard.findViewById(R.id.text_tire_rr);

            setTireValue(textTireFl, fl);
            setTireValue(textTireFr, fr);
            setTireValue(textTireRl, rl);
            setTireValue(textTireRr, rr);
        }
    }

    private void setTireValue(TextView textView, float pressure) {
        if (pressure < 0) {
            textView.setText("--");
            textView.setTextColor(activity.getResources().getColor(R.color.dark_tech_text_secondary));
            return;
        }
        textView.setText(String.format("%.1f", pressure));
        updateTirePressureColor(textView, pressure);
    }

    /**
     * 给单色（单通道） bitmap icon 应用基于 DayNight 模式的 PorterDuff.SRC_IN 染色。
     *
     * 部分 nav_btn_home / nav_btn_gongsi / car_lock* / control_trunck* 等卡片图标
     * 原始全是白底透明的单色 PNG，在浅色卡片上几乎看不见；深色模式下同理。
     * 统一用 Android 官方 DayNight 语义色染成"深色 or 白色"即可。
     *
     * 彩色 bitmap（automap_logo / byd_song / music_cover / car_ty）**不要**调这个方法，
     * 彩色图不需要 PorterDuff 覆盖，直接 setImageBitmap 后 clearColorFilter 即可。
     */
    private void applyMonochromeTint(ImageView imageView) {
        if (imageView == null) return;
        boolean isNight = ThemeManager.isDarkTheme(activity);
        int tint = isNight
            ? Color.WHITE
            : activity.getResources().getColor(R.color.icon_tint_light);
        imageView.setColorFilter(tint, PorterDuff.Mode.SRC_IN);
    }

    /** 清除 PorterDuff，给彩色 bitmap 使用（如地图 logo / 汽车图 / 封面图） */
    private void clearTint(ImageView imageView) {
        if (imageView == null) return;
        imageView.clearColorFilter();
    }
}
