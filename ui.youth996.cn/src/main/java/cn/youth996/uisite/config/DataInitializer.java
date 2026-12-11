package cn.youth996.uisite.config;

import cn.youth996.uisite.domain.AppVersion;
import cn.youth996.uisite.domain.ChatRoom;
import cn.youth996.uisite.domain.SiteContent;
import cn.youth996.uisite.domain.SiteSetting;
import cn.youth996.uisite.repository.AppVersionRepository;
import cn.youth996.uisite.repository.ChatRoomRepository;
import cn.youth996.uisite.repository.SiteContentRepository;
import cn.youth996.uisite.repository.SiteSettingRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

@Component
public class DataInitializer implements CommandLineRunner {

    private final SiteSettingRepository settingRepository;
    private final SiteContentRepository contentRepository;
    private final AppVersionRepository versionRepository;
    private final ChatRoomRepository chatRoomRepository;

    public DataInitializer(SiteSettingRepository settingRepository,
                           SiteContentRepository contentRepository,
                           AppVersionRepository versionRepository,
                           ChatRoomRepository chatRoomRepository) {
        this.settingRepository = settingRepository;
        this.contentRepository = contentRepository;
        this.versionRepository = versionRepository;
        this.chatRoomRepository = chatRoomRepository;
    }

    @Override
    public void run(String... args) {
        seedSettings();
        seedContents();
        seedVersions();
        seedChatRooms();
    }

    private void seedChatRooms() {
        if (chatRoomRepository.count() > 0) {
            return;
        }
        seedChatRoom("产品交流", "聊聊轻语桌面的使用体验与功能建议", "文明交流，反馈问题请附上车机型号与版本号", 10);
        seedChatRoom("使用反馈", "问题反馈与排错互助", "描述问题时可附上截图，方便快速定位", 20);
        seedChatRoom("随便聊聊", "车机、音乐、地图，想聊什么都可以", "轻松交流，请勿发布广告与无关内容", 30);
    }

    private void seedChatRoom(String name, String description, String announcement, int sortOrder) {
        ChatRoom room = new ChatRoom();
        room.setName(name);
        room.setDescription(description);
        room.setAnnouncement(announcement);
        room.setSortOrder(sortOrder);
        chatRoomRepository.save(room);
    }

    private void seedSettings() {
        seedSetting("siteName", "轻语桌面");
        seedSetting("slogan", "把地图、音乐与车况，放在同一块屏幕上");
        seedSetting("heroBadge", "开源 · Android 车机桌面");
        seedSetting("githubUrl", "https://gitee.com/youth996/youth-ui");
        seedSetting("issueUrl", "https://gitee.com/youth996/youth-ui/issues");
        seedSetting("downloadUrl", "");
        seedSetting("footerText", "轻语桌面，一款面向 Android 车机的开源桌面系统。");
        seedSetting("copyright", "© 2026 youth996");
    }

    private void seedSetting(String key, String value) {
        if (settingRepository.findBySettingKey(key).isEmpty()) {
            settingRepository.save(new SiteSetting(key, value));
        }
    }

    private void seedContents() {
        seedContent("hero", "首页主视觉", """
                <p>面向 Android 车机（重点适配比亚迪 DiLink）的第三方桌面系统。地图、音乐、车况同屏呈现，支持手机投屏、画中画、多栏布局与完整设置中心。</p>
                """, 10);

        seedContent("intro", "产品介绍", """
                <p>轻语桌面不是把手机桌面简单搬到车上，而是围绕驾驶场景重新组织信息：常用的导航、音乐与车辆状态放在第一屏，不需要层层翻找，也不打断驾驶注意力。</p>
                <h3>三块高频信息，一眼可见</h3>
                <p>左侧高德地图、右侧 QQ 音乐、中间是应用画中画或手机投屏。二栏与三栏布局可以随时切换，地图、音乐卡片都能独立显示、隐藏或切换为画中画。</p>
                <h3>车机与手机，两块屏协同</h3>
                <p>配套手机端「轻语投屏」，手机与车机连接同一热点后自动发现设备，一键把手机画面投到车机桌面卡片中，支持多种帧率、比例与显示方式，横竖屏切换无需重连。</p>
                <h3>完整的桌面体验</h3>
                <ul>
                  <li>顶部状态栏：小迪语音、挡位、电量续航、Wi-Fi / 蓝牙 / 4G、行车记录仪与时间</li>
                  <li>底部任务栏：导航三键、迷你音乐、车控快捷、实时胎压与常用应用卡片</li>
                  <li>时间、农历、星期、天气与胎压等信息组件可自由开关</li>
                  <li>静态壁纸、相册图片与视频动态壁纸，左右滑动切换</li>
                </ul>
                """, 20);

        seedContent("features", "功能特点", """
                <h3>桌面主页</h3>
                <ul>
                  <li>地图、音乐、车况三块高频信息同屏展示</li>
                  <li>顶部状态栏与底部任务栏全局可用，覆盖第三方应用</li>
                  <li>时间、农历、天气、胎压组件按需显示</li>
                  <li>静态壁纸、相册壁纸与视频动态壁纸</li>
                </ul>
                <h3>导航 + 音乐双栏</h3>
                <ul>
                  <li>左侧高德地图卡片：搜索、通勤、常去地点与一键导航</li>
                  <li>右侧 QQ 音乐卡片：黑胶封面、逐行歌词与播放控制</li>
                  <li>顶部音乐灵动岛显示当前歌曲与歌词</li>
                  <li>地图与音乐可分别切换为画中画</li>
                </ul>
                <h3>多栏布局与画中画</h3>
                <ul>
                  <li>二栏：地图 + 音乐；三栏：地图 + 应用 / 投屏 + 音乐</li>
                  <li>地图、音乐、第三方应用画中画位置与尺寸可记忆</li>
                  <li>独立悬浮地图窗口，位置与大小可自定义</li>
                </ul>
                <h3>手机投屏（轻语投屏）</h3>
                <ul>
                  <li>mDNS 自动发现车机，失败时自动扫描局域网</li>
                  <li>15 / 24 / 30 / 45 / 60 帧可选</li>
                  <li>支持自动、16:9、4:3、1:1、21:9 画面比例</li>
                  <li>完整显示、铺满、拉伸铺满三种显示方式</li>
                </ul>
                <h3>车机能力</h3>
                <ul>
                  <li>比亚迪车机 SDK 读取电量、续航、挡位、胎压、车门与空调状态</li>
                  <li>支持唤醒车机语音助手</li>
                  <li>ADB 授权与无障碍服务补充系统级能力</li>
                  <li>开机自启，状态栏与任务栏可绘制在第三方应用之上</li>
                </ul>
                <h3>设置中心</h3>
                <ul>
                  <li>基本设置：时间组件、胎压组件、天气组件</li>
                  <li>主题壁纸：内置壁纸、相册图片 / 视频、浅色 / 深色</li>
                  <li>系统设置：ADB 授权、默认桌面、地图与音乐、显示与布局</li>
                  <li>桌面卡片：开关、排序、圆角、透明度与阴影</li>
                </ul>
                """, 30);

        seedContent("about", "开源与说明", """
                <p>轻语桌面完整源码已开源，欢迎 Star、提交 Issue 或参与改进。项目为个人学习与车机定制实践，涉及的车控接口、系统权限与第三方应用能力均以实际车机环境为准。</p>
                <h3>技术栈</h3>
                <ul>
                  <li>Java 17，最低 Android 7.1（API 25），编译 / 目标 Android 14（API 34）</li>
                  <li>Android Views、Material Components、ConstraintLayout、RecyclerView</li>
                  <li>MediaProjection + MediaCodec（H.264）+ TCP Socket 实时投屏</li>
                  <li>BYD Auto SDK、AccessibilityService、NotificationListenerService、悬浮窗</li>
                </ul>
                <h3>使用提示</h3>
                <p>首次使用请在「系统设置」中完成 ADB 授权与默认桌面注册，并按引导授予通知使用权、无障碍服务、悬浮窗等权限。部分车控与系统能力依赖比亚迪车机环境，在其他 Android 设备上可能不可用或降级。</p>
                <p>使用前请确认相关操作符合车辆与系统安全要求。</p>
                """, 40);
    }

    private void seedContent(String key, String title, String html, int sortOrder) {
        if (contentRepository.findByContentKey(key).isEmpty()) {
            contentRepository.save(new SiteContent(key, title, html, sortOrder));
        }
    }

    private void seedVersions() {
        if (versionRepository.count() > 0) {
            return;
        }

        AppVersion car = new AppVersion();
        car.setPlatform("CAR");
        car.setVersionName("1.0.0");
        car.setVersionCode(100);
        car.setFileSize("");
        car.setDownloadUrl("https://gitee.com/youth996/youth-ui/releases");
        car.setPublishedAt(LocalDate.of(2026, 12, 3));
        car.setChangelogHtml("""
                <p>轻语桌面首个正式发布版本。</p>
                <h3>桌面</h3>
                <ul>
                  <li>地图、音乐、车况三块高频信息同屏展示</li>
                  <li>顶部状态栏：小迪语音、挡位、电量续航、Wi-Fi / 蓝牙 / 4G、行车记录仪、时间</li>
                  <li>底部任务栏：导航键、迷你音乐、车控快捷、胎压卡片、常用应用</li>
                  <li>静态壁纸、相册图片壁纸与视频动态壁纸，支持左右滑动切换</li>
                </ul>
                <h3>布局与画中画</h3>
                <ul>
                  <li>二栏布局：左侧地图 + 右侧音乐</li>
                  <li>三栏布局：地图缩窄至左栏，中间栏为应用画中画或手机投屏</li>
                  <li>地图 / 音乐 / 第三方应用画中画，位置与尺寸可记忆</li>
                  <li>独立悬浮地图窗口，支持自定义位置与大小</li>
                </ul>
                <h3>音乐与投屏</h3>
                <ul>
                  <li>通过通知监听读取 QQ 音乐、网易云音乐等播放信息</li>
                  <li>专辑封面、歌名、歌手、逐行滚动歌词与播放控制</li>
                  <li>mDNS 自动发现车机，失败时自动扫描局域网</li>
                  <li>支持多档帧率、画面比例与显示方式</li>
                </ul>
                <h3>其他</h3>
                <ul>
                  <li>最低支持 Android 7.1（API 25），编译 / 目标 Android 14（API 34）</li>
                  <li>正式版使用独立发布证书签名</li>
                </ul>
                """);
        versionRepository.save(car);

        AppVersion sender = new AppVersion();
        sender.setPlatform("SENDER");
        sender.setVersionName("1.0.0");
        sender.setVersionCode(100);
        sender.setFileSize("");
        sender.setDownloadUrl("https://gitee.com/youth996/youth-ui/releases");
        sender.setPublishedAt(LocalDate.of(2026, 12, 3));
        sender.setChangelogHtml("""
                <p>轻语投屏首个正式发布版本，手机端画面投屏到车机。</p>
                <h3>连接</h3>
                <ul>
                  <li>mDNS 自动发现车机，失败时自动扫描局域网</li>
                  <li>支持手动输入车机地址</li>
                  <li>前台服务保活，投屏期间通知栏常驻</li>
                </ul>
                <h3>投屏</h3>
                <ul>
                  <li>基于 MediaProjection 采集屏幕，H.264 编码实时传输</li>
                  <li>15 / 24 / 30 / 45 / 60 帧可选</li>
                  <li>支持多种画面比例与显示方式</li>
                  <li>横竖屏切换时原地调整编码参数，无需断开重连</li>
                </ul>
                """);
        versionRepository.save(sender);
    }
}
