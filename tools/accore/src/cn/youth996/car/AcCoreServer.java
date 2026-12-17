package cn.youth996.car;

import android.content.Context;
import android.os.Looper;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * 空调核心服务
 *
 * 比亚迪车辆 SDK（android.hardware.bydauto.*）需要系统/特权权限，普通应用进程无法直接调用。
 * 这里通过 app_process 以 shell 身份启动本服务，在特权进程中反射调用 BYD SDK，
 * 再通过本地 Socket 暴露给桌面 UI 使用。
 *
 * 支持两套 BYD SDK：
 *   1) android.hardware.bydauto.ac.BYDAutoAcDevice —— 设备对象，按方法名反射（千古桌面方案）
 *   2) android.hardware.BYDAutoManager           —— 通用管理器，按特性 ID 读写（迪粉桌面方案）
 * 两套都不可用时，由 App 侧的 AcVoiceFallback 走语音助手广播兜底。
 *
 * 协议（每行一条，端口 18928）：
 *   STATE                  -> STATE power=1 temp=26 wind=3 mode=0 cycle=0 front=0 rear=0
 *   VEHICLE                -> VEHICLE gear=4 elec=85 elecRange=120 fuel=-1 fuelRange=-1 dvr=0 tpfl=230 tpfr=231 tprl=229 tprr=232 lock=1
 *   ADAS                   -> ADAS lks=1 sens=2 ldsw=2 tja=0 lka=0 acc=0 left=0 right=0 hasLks=0 hasAcc=1 hasTja=1
 *   TRUNK 1|2|3            -> OK TRUNK 1|2|3（1=打开 2=暂停 3=关闭）
 *   SET power 0|1          -> OK power=1
 *   SET temp 16..33        -> OK temp=24
 *   SET wind 0..7          -> OK wind=2
 *   SET mode 0..7          -> OK mode=1
 *   SET cycle 0|1          -> OK cycle=1
 *   SET frontDefrost 0|1   -> OK frontDefrost=1
 *   SET rearDefrost 0|1    -> OK rearDefrost=1
 *   SET compressor 0|1     -> OK compressor=1
 *   SET auto 0|1           -> OK auto=1
 *   SET ventilation 0|1    -> OK ventilation=1
 *   SET separate 0|1       -> OK separate=1
 *   SET airClean 0|1       -> OK airClean=1
 *   GETF <特性名>          -> VAL <特性名>=<值>
 *   STATES f1,f2,...       -> STATES f1=v1 f2=v2 ...（批量查询，-1 表示读取失败）（如 GETF BODYWORK_MOON_ROOF）
 *   SETF <特性名> <值>     -> OK SETF <特性名>=<值>（如 SETF SET_INSIDE_LIGHT_STATE_SET 2）
 *   TOGGLE <状态特性|-> <命令特性> <兜底值> -> OK TOGGLE ...
 *   WINDOWS v1,v2,v3,v4    -> OK WINDOWS（一键控制四个车窗，2=全关 4=半开 5=通风）
 *   失败时返回 ERR <原因>
 */
public final class AcCoreServer {

    private static final String TAG = "AcCoreServer";
    private static final int PORT = 18928;

    private static Object acDevice;
    private static Class<?> acClass;
    private static boolean deviceReady;

    private static Object autoManager;
    private static Class<?> managerClass;
    private static Method managerGetInt;
    private static Method managerSetInt;
    /** 部分车机提供不带设备模块的 2 参/1 参重载，能自动路由特性 */
    private static Method managerGetInt1;
    private static Method managerSetInt2;
    /** 数组特性读写：一键车窗等场景 */
    private static Method managerSetIntArray;
    private static boolean managerReady;

    /** 档位设备 */
    private static Object gearboxDevice;
    private static Class<?> gearboxClass;

    /** 能耗统计设备（电量、续航、油耗等） */
    private static Object statisticDevice;
    private static Class<?> statisticClass;

    /** 仪表设备（行车记录仪状态） */
    private static Object instrumentDevice;
    private static Class<?> instrumentClass;

    /** 系统设置设备（行车记录仪状态兜底） */
    private static Object settingDevice;
    private static Class<?> settingClass;

    /** 车身设备（一键车窗） */
    private static Object bodyworkDevice;
    private static Class<?> bodyworkClass;

    /** 胎压设备 */
    private static Object tyreDevice;
    private static Class<?> tyreClass;

    /** 车机事件订阅：shell 主动 getInt 前需先注册监听，否则门锁等模块读到的总是 0 */
    private static boolean managerSubscribed;

    /** 运行时从 BYDAutoFeatureIds 读到的 特性名 -> ID */
    private static final Map<String, Integer> FEATURE_IDS = new HashMap<>();

    /** 写入特性兜底 ID（迪粉桌面反编译所得） */
    private static final Map<String, Integer> SET_FALLBACK = new HashMap<>();

    /** 读取特性兜底 ID（迪粉桌面反编译所得） */
    private static final Map<String, Integer> STATE_FALLBACK = new HashMap<>();

    private static final Map<String, String[]> DEVICE_GETTERS = new HashMap<>();
    private static final Map<String, String[]> DEVICE_SETTERS = new HashMap<>();

    static {
        // ---------- 写入特性 ----------
        SET_FALLBACK.put("AC_POWER_STATE_SET", 501219364);
        SET_FALLBACK.put("AC_REAR_POWER_STATE_SET", 1337982988);
        SET_FALLBACK.put("AC_COMPRESSOR_MODE_SET", 501219344);
        SET_FALLBACK.put("AC_CTRL_MODE_SET", 501219352);
        SET_FALLBACK.put("AC_CYCLE_MODE_SET", 501219355);
        SET_FALLBACK.put("AC_TEMP_MAIN_SET", 501219368);
        SET_FALLBACK.put("AC_TEMP_DEPUTY_SET", 501219376);
        SET_FALLBACK.put("AC_TEMPCTRL_SEPARATE_STATE_SET", 501219346);
        SET_FALLBACK.put("AC_WIND_LEVEL_SET", 501219340);
        SET_FALLBACK.put("AC_WIND_MODE_SET", 501219336);
        SET_FALLBACK.put("AC_VENTILATION_STATE_SET", 501219394);
        SET_FALLBACK.put("AC_DEFROST_FRONT_STATE_SET", 501219362);
        SET_FALLBACK.put("AC_DEFROST_REAR_STATE_SET", 501219357);
        SET_FALLBACK.put("AC_QUICK_CLEAN_AIR_SET", 1330642960);

        // ---------- 读取特性 ----------
        STATE_FALLBACK.put("AC_POWER_STATE", 1077936144);
        STATE_FALLBACK.put("AC_CYCLE_MODE", 1077936148);
        STATE_FALLBACK.put("AC_VENTILATION_STATE", 1314914314);
        STATE_FALLBACK.put("AC_COMPRESSOR_MODE", 1077936137);
        STATE_FALLBACK.put("AC_TEMP_MAIN", 1077936168);
        STATE_FALLBACK.put("AC_WIND_LEVEL", 1077936156);
        STATE_FALLBACK.put("AC_WIND_MODE", 1077936152);
        STATE_FALLBACK.put("AC_DEFROST_FRONT_STATE", 1077936150);
        STATE_FALLBACK.put("AC_DEFROST_REAR_STATE", 1128267825);

        // ---------- BYDAutoAcDevice 方法名 ----------
        DEVICE_GETTERS.put("power", new String[]{"getAcPowerState", "getAcPower", "getAcStartState", "getAcState"});
        DEVICE_GETTERS.put("temp", new String[]{"getAcTemperature", "getAcMainTemp", "getAcTemp"});
        DEVICE_GETTERS.put("wind", new String[]{"getAcWindLevel", "getAcWindSpeed"});
        DEVICE_GETTERS.put("mode", new String[]{"getAcWindMode"});
        DEVICE_GETTERS.put("cycle", new String[]{"getAcCycleMode"});
        DEVICE_GETTERS.put("frontDefrost", new String[]{"getAcDefrostState", "getAcFrontDefrost"});
        DEVICE_GETTERS.put("rearDefrost", new String[]{"getAcRearDefrost", "getAcRearDefrostState"});

        DEVICE_SETTERS.put("power", new String[]{"setAcPowerState", "setAcPower", "setAcStartState"});
        DEVICE_SETTERS.put("temp", new String[]{"setAcTemperature", "setAcTemp", "setAcMainTemp"});
        DEVICE_SETTERS.put("wind", new String[]{"setAcWindLevel", "setAcWindSpeed"});
        DEVICE_SETTERS.put("mode", new String[]{"setAcWindMode"});
        DEVICE_SETTERS.put("cycle", new String[]{"setAcCycleMode"});
        DEVICE_SETTERS.put("frontDefrost", new String[]{"setAcDefrostState", "setAcFrontDefrost", "setDefrostFront"});
        DEVICE_SETTERS.put("rearDefrost", new String[]{"setAcRearDefrostState", "setAcRearDefrost", "setDefrostRear"});
        DEVICE_SETTERS.put("compressor", new String[]{"setAcCompressorMode", "setAcCompressor"});
        DEVICE_SETTERS.put("auto", new String[]{"setAcAutoMode", "setAcCtrlMode"});
        DEVICE_SETTERS.put("ventilation", new String[]{"setAcVentilationState", "setAcVentilation"});
        DEVICE_SETTERS.put("separate", new String[]{"setAcTempCtrlSeparateState"});
        DEVICE_SETTERS.put("airClean", new String[]{"setAcQuickCleanAir", "setAcAirClean"});
    }

    public static void main(String[] args) {
        try {
            Looper.prepareMainLooper();
        } catch (Throwable ignored) {
        }
        Log.i(TAG, "空调核心服务启动");
        Context context = null;
        try {
            context = systemContext();
        } catch (Throwable e) {
            Log.e(TAG, "获取系统 Context 失败: " + e);
        }
        CameraCore.init(context);
        initDevice(context);
        initManager(context);
        initVehicleDevices(context);
        initBodyworkDevice(context);
        loadFeatureIds();
        Thread serverThread = new Thread(new Runnable() {
            @Override
            public void run() {
                serve();
            }
        }, "ac-core-server");
        serverThread.start();
        try {
            Looper.loop();
        } catch (Throwable e) {
            Log.w(TAG, "Looper 退出: " + e);
        }
        try {
            Thread.sleep(Long.MAX_VALUE);
        } catch (InterruptedException ignored) {
        }
    }

    /**
     * 获取系统 Context（app_process 中通过 ActivityThread 反射获取）
     */
    private static Context systemContext() throws Exception {
        Class<?> activityThread = Class.forName("android.app.ActivityThread");
        Method current = activityThread.getDeclaredMethod("currentActivityThread");
        current.setAccessible(true);
        Object thread = current.invoke(null);
        if (thread == null) {
            Method systemMain = activityThread.getDeclaredMethod("systemMain");
            systemMain.setAccessible(true);
            thread = systemMain.invoke(null);
        }
        Method getSystemContext = activityThread.getDeclaredMethod("getSystemContext");
        getSystemContext.setAccessible(true);
        return (Context) getSystemContext.invoke(thread);
    }

    private static void initDevice(Context context) {
        try {
            acClass = Class.forName("android.hardware.bydauto.ac.BYDAutoAcDevice");
            acDevice = getInstance(acClass, context);
            deviceReady = acDevice != null;
            Log.i(TAG, "BYDAutoAcDevice 初始化" + (deviceReady ? "成功" : "失败"));
        } catch (Throwable e) {
            deviceReady = false;
            acDevice = null;
            Log.w(TAG, "BYDAutoAcDevice 不可用: " + e);
        }
    }

    private static void initManager(Context context) {
        try {
            managerClass = Class.forName("android.hardware.BYDAutoManager");
            managerGetInt = managerClass.getDeclaredMethod("getInt", int.class, int.class);
            managerGetInt.setAccessible(true);
            managerSetInt = managerClass.getDeclaredMethod("setInt", int.class, int.class, int.class);
            managerSetInt.setAccessible(true);
            try {
                managerGetInt1 = managerClass.getDeclaredMethod("getInt", int.class);
                managerGetInt1.setAccessible(true);
            } catch (NoSuchMethodException ignored) {
            }
            try {
                managerSetInt2 = managerClass.getDeclaredMethod("setInt", int.class, int.class);
                managerSetInt2.setAccessible(true);
            } catch (NoSuchMethodException ignored) {
            }
            try {
                managerSetIntArray = managerClass.getDeclaredMethod("setIntArray",
                        int.class, int[].class, int[].class);
                managerSetIntArray.setAccessible(true);
            } catch (NoSuchMethodException ignored) {
            }
            if (context != null) {
                autoManager = context.getSystemService("auto");
            }
            managerReady = autoManager != null;
            Log.i(TAG, "BYDAutoManager 初始化" + (managerReady ? "成功" : "失败（服务为空）"));
        } catch (Throwable e) {
            managerReady = false;
            autoManager = null;
            Log.w(TAG, "BYDAutoManager 不可用: " + e);
        }
    }

    /**
     * 初始化档位 / 能耗统计设备（参考千古桌面）
     * 档位：android.hardware.bydauto.gearbox.BYDAutoGearboxDevice
     * 能耗：android.hardware.bydauto.statistic.BYDAutoStatisticDevice
     */
    private static void initVehicleDevices(Context context) {
        try {
            gearboxClass = Class.forName("android.hardware.bydauto.gearbox.BYDAutoGearboxDevice");
            gearboxDevice = getInstance(gearboxClass, context);
            Log.i(TAG, "BYDAutoGearboxDevice 初始化"
                    + (gearboxDevice != null ? "成功" : "失败"));
        } catch (Throwable e) {
            gearboxDevice = null;
            gearboxClass = null;
            Log.w(TAG, "BYDAutoGearboxDevice 不可用: " + e);
        }
        try {
            statisticClass = Class.forName("android.hardware.bydauto.statistic.BYDAutoStatisticDevice");
            statisticDevice = getInstance(statisticClass, context);
            Log.i(TAG, "BYDAutoStatisticDevice 初始化"
                    + (statisticDevice != null ? "成功" : "失败"));
        } catch (Throwable e) {
            statisticDevice = null;
            statisticClass = null;
            Log.w(TAG, "BYDAutoStatisticDevice 不可用: " + e);
        }
        try {
            instrumentClass = Class.forName("android.hardware.bydauto.instrument.BYDAutoInstrumentDevice");
            instrumentDevice = getInstance(instrumentClass, context);
            Log.i(TAG, "BYDAutoInstrumentDevice 初始化"
                    + (instrumentDevice != null ? "成功" : "失败"));
        } catch (Throwable e) {
            instrumentDevice = null;
            instrumentClass = null;
            Log.w(TAG, "BYDAutoInstrumentDevice 不可用: " + e);
        }
        try {
            settingClass = Class.forName("android.hardware.bydauto.setting.BYDAutoSettingDevice");
            settingDevice = getInstance(settingClass, context);
            Log.i(TAG, "BYDAutoSettingDevice 初始化"
                    + (settingDevice != null ? "成功" : "失败"));
        } catch (Throwable e) {
            settingDevice = null;
            settingClass = null;
            Log.w(TAG, "BYDAutoSettingDevice 不可用: " + e);
        }
        try {
            tyreClass = Class.forName("android.hardware.bydauto.tyre.BYDAutoTyreDevice");
            tyreDevice = getInstance(tyreClass, context);
            Log.i(TAG, "BYDAutoTyreDevice 初始化"
                    + (tyreDevice != null ? "成功" : "失败"));
        } catch (Throwable e) {
            tyreDevice = null;
            tyreClass = null;
            Log.w(TAG, "BYDAutoTyreDevice 不可用: " + e);
        }
    }

    /**
     * 读取 android.hardware.bydauto.BYDAutoFeatureIds 的静态常量，建立 名称 -> ID 映射
     */
    private static void loadFeatureIds() {
        try {
            Class<?> cls = Class.forName("android.hardware.bydauto.BYDAutoFeatureIds");
            collectFeatureIds(cls);
            // 特性常量分散在 BYDAutoFeatureIds$Setting / $Ota / $Adas 等内部类中
            for (Class<?> inner : cls.getDeclaredClasses()) {
                collectFeatureIds(inner);
            }
            Log.i(TAG, "BYDAutoFeatureIds 加载数量: " + FEATURE_IDS.size());
        } catch (Throwable e) {
            Log.w(TAG, "BYDAutoFeatureIds 不可用，使用兜底 ID: " + e);
        }
    }

    private static void collectFeatureIds(Class<?> cls) {
        for (Field field : cls.getFields()) {
            if (field.getType() != int.class) {
                continue;
            }
            try {
                FEATURE_IDS.put(field.getName(), field.getInt(null));
            } catch (Throwable ignored) {
            }
        }
    }

    private static Object getInstance(Class<?> cls, Context context) {
        try {
            Method method = cls.getMethod("getInstance", Context.class);
            method.setAccessible(true);
            return method.invoke(null, context);
        } catch (Throwable ignored) {
        }
        try {
            Method method = cls.getMethod("getInstance");
            method.setAccessible(true);
            return method.invoke(null);
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void serve() {
        ServerSocket serverSocket = null;
        try {
            serverSocket = new ServerSocket(PORT);
            Log.i(TAG, "监听 127.0.0.1:" + PORT);
            while (true) {
                final Socket socket = serverSocket.accept();
                Thread worker = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        handleClient(socket);
                    }
                }, "ac-core-client");
                worker.start();
            }
        } catch (Throwable e) {
            Log.e(TAG, "服务异常退出: " + e);
        } finally {
            if (serverSocket != null) {
                try {
                    serverSocket.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static void handleClient(Socket socket) {
        try {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), "UTF-8"));
            OutputStream out = socket.getOutputStream();
            String line;
            while ((line = reader.readLine()) != null) {
                String response = handleCommand(line.trim());
                out.write((response + "\n").getBytes("UTF-8"));
                out.flush();
            }
        } catch (Throwable e) {
            Log.w(TAG, "客户端连接结束: " + e);
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static String handleCommand(String command) {
        if (command.isEmpty()) {
            return "ERR EMPTY";
        }
        // 车辆状态查询会被 UI 周期性调用，避免刷屏只打 debug 日志
        if ("VEHICLE".equalsIgnoreCase(command)) {
            Log.d(TAG, "命令: " + command);
            return vehicleLine();
        }
        if ("ADAS".equalsIgnoreCase(command)) {
            Log.d(TAG, "命令: " + command);
            return adasLine();
        }
        Log.i(TAG, "命令: " + command);
        if ("STATE".equalsIgnoreCase(command)) {
            return stateLine();
        }
        if (command.toUpperCase().startsWith("TRUNK ")) {
            String[] parts = command.split("\\s+");
            if (parts.length != 2) {
                return "ERR FORMAT";
            }
            try {
                return controlTrunk(Integer.parseInt(parts[1]));
            } catch (NumberFormatException e) {
                return "ERR VALUE";
            }
        }
        if (command.toUpperCase().startsWith("WINDOWS ")) {
            String[] parts = command.substring(8).split(",");
            if (parts.length != 4) {
                return "ERR FORMAT";
            }
            int[] values = new int[4];
            try {
                for (int i = 0; i < 4; i++) {
                    values[i] = Integer.parseInt(parts[i].trim());
                }
            } catch (NumberFormatException e) {
                return "ERR VALUE";
            }
            return controlAllWindows(values);
        }
        if (command.toUpperCase().startsWith("STATES ")) {
            String rest = command.substring(7).trim();
            StringBuilder builder = new StringBuilder("STATES");
            if (!rest.isEmpty()) {
                for (String name : rest.split(",")) {
                    String feature = name.trim();
                    if (feature.isEmpty()) {
                        continue;
                    }
                    builder.append(' ').append(feature).append('=')
                            .append(readFeatureValue(feature));
                }
            }
            return builder.toString();
        }
        if (command.toUpperCase().startsWith("GETF ")) {
            String[] parts = command.split("\\s+");
            if (parts.length != 2) {
                return "ERR FORMAT";
            }
            return getFeatureValue(parts[1]);
        }
        if (command.toUpperCase().startsWith("SETF ")) {
            String[] parts = command.split("\\s+");
            if (parts.length != 3) {
                return "ERR FORMAT";
            }
            try {
                return setFeatureValue(parts[1], Integer.parseInt(parts[2]));
            } catch (NumberFormatException e) {
                return "ERR VALUE";
            }
        }
        if (command.toUpperCase().startsWith("TOGGLE ")) {
            String[] parts = command.split("\\s+");
            if (parts.length != 4) {
                return "ERR FORMAT";
            }
            try {
                String state = "-".equals(parts[1]) ? null : parts[1];
                return toggleFeatureValue(state, parts[2], Integer.parseInt(parts[3]));
            } catch (NumberFormatException e) {
                return "ERR VALUE";
            }
        }
        if (command.toUpperCase().startsWith("CAMERA_START")) {
            String[] parts = command.split("\\s+");
            int width = 1280;
            int height = 720;
            if (parts.length >= 3) {
                try {
                    width = Integer.parseInt(parts[1]);
                    height = Integer.parseInt(parts[2]);
                } catch (NumberFormatException ignored) {
                }
            }
            return CameraCore.start(width, height);
        }
        if ("CAMERA_STOP".equalsIgnoreCase(command)) {
            return CameraCore.stop();
        }
        if ("CAMERA_STATE".equalsIgnoreCase(command)) {
            return "OK CAMERA_STATE running=" + (CameraCore.isRunning() ? 1 : 0);
        }
        if (command.toUpperCase().startsWith("SET ")) {
            String[] parts = command.split("\\s+");
            if (parts.length != 3) {
                return "ERR FORMAT";
            }
            try {
                return setValue(parts[1], Integer.parseInt(parts[2]));
            } catch (NumberFormatException e) {
                return "ERR VALUE";
            }
        }
        return "ERR UNKNOWN_CMD";
    }

    private static String stateLine() {
        if (!deviceReady && !managerReady) {
            return "ERR BYD_SDK_UNAVAILABLE";
        }
        StringBuilder builder = new StringBuilder("STATE");
        builder.append(" power=").append(readState("power"));
        builder.append(" temp=").append(readState("temp"));
        builder.append(" wind=").append(readState("wind"));
        builder.append(" mode=").append(readState("mode"));
        builder.append(" cycle=").append(readState("cycle"));
        builder.append(" front=").append(readState("frontDefrost"));
        builder.append(" rear=").append(readState("rearDefrost"));
        return builder.toString();
    }

    /**
     * 车辆状态：档位 + 电量/续航 + 油量/续航
     * 协议：VEHICLE gear=4 elec=85 elecRange=120 fuel=-1 fuelRange=-1 dvr=0
     *        tpfl=230 tpfr=231 tprl=229 tprr=232 lock=1
     *   gear: 1=P 2=R 3=N 4=D 5=M 6=S，-1 表示该车型未提供
     *   dvr: 1=录像中 2=已关闭 0=无效 -1=不可用
     *   tp*: 胎压 kPa，-1 不可用
     *   lock: 1=已上锁 0=已解锁 -1=不可用
     */
    private static String vehicleLine() {
        StringBuilder builder = new StringBuilder("VEHICLE");
        builder.append(" gear=").append(readGear());
        builder.append(" elec=").append(readStatisticPercent("getElecPercentageValue"));
        builder.append(" elecRange=").append(readStatisticInt("getElecDrivingRangeValue"));
        builder.append(" fuel=").append(readStatisticPercent("getFuelPercentageValue"));
        builder.append(" fuelRange=").append(readStatisticInt("getFuelDrivingRangeValue"));
        builder.append(" dvr=").append(readDrivingRecorder());
        builder.append(" tpfl=").append(readTyrePressure(1));
        builder.append(" tpfr=").append(readTyrePressure(2));
        builder.append(" tprl=").append(readTyrePressure(3));
        builder.append(" tprr=").append(readTyrePressure(4));
        ensureManagerSubscribed();
        builder.append(" lock=").append(readDoorLock());
        return builder.toString();
    }

    /**
     * ADAS 状态查询：LCC/LKS/ACC 等相关信号（模块 1038）
     * 失败时对应字段返回 -1
     */
    private static String adasLine() {
        if (autoManager == null || managerGetInt == null) {
            return "ERR NO_MANAGER";
        }
        ensureManagerSubscribed();
        StringBuilder builder = new StringBuilder("ADAS");
        builder.append(" lks=").append(readAdasFeature("ADAS_LKS_MODE"));
        builder.append(" sens=").append(readAdasFeature("ADAS_LKS_SENSITIVITY"));
        builder.append(" ldsw=").append(readAdasFeature("ADAS_LDSW_TYPE"));
        builder.append(" tja=").append(readAdasFeature("ADAS_TJA_ICA_STATE"));
        builder.append(" lka=").append(readAdasFeature("ADAS_EPS_LKA_CONTROL_STATE"));
        builder.append(" acc=").append(readAdasFeature("ADAS_ACC_MODE"));
        builder.append(" left=").append(readAdasFeature("ADAS_LEFT_LINE_TRACKING_STATUS"));
        builder.append(" right=").append(readAdasFeature("ADAS_RIGHT_LINE_TRACKING_STATUS"));
        builder.append(" hasLks=").append(readAdasFeature("ADAS_HAS2_LKS"));
        builder.append(" hasAcc=").append(readAdasFeature("ADAS_HAS2_ACC"));
        builder.append(" hasTja=").append(readAdasFeature("ADAS_HAS2_TJA"));
        return builder.toString();
    }

    /** 读取 ADAS 模块（1038）特性，读取失败返回 -1 */
    private static int readAdasFeature(String name) {
        Integer id = featureIdAnywhere(name);
        if (id == null) {
            return -1;
        }
        int value = readManagerInt(1038, id);
        return value >= 0 ? value : -1;
    }

    /**
     * 胎压：getTyrePressureValue(area)，单位 kPa
     * area：1=左前 2=右前 3=左后 4=右后
     */
    private static int readTyrePressure(int area) {
        if (tyreClass == null || tyreDevice == null) {
            return -1;
        }
        Method method = findMethod(tyreClass, new String[]{"getTyrePressureValue", "getTyrePressure"}, 1);
        if (method == null) {
            return -1;
        }
        try {
            method.setAccessible(true);
            Object result = method.invoke(tyreDevice, area);
            if (!(result instanceof Number)) {
                return -1;
            }
            int value = (int) Math.round(((Number) result).doubleValue());
            // 0 或超出量程视为未采集到
            return value > 0 && value <= 4094 ? value : -1;
        } catch (Throwable e) {
            Log.d(TAG, "读取胎压失败: " + e);
            return -1;
        }
    }

    /**
     * 车门锁状态：1=已上锁 0=已解锁 -1=不可用
     * 1) 门锁设备 1041 的各门锁状态（1=解锁 2=上锁）
     * 2) OTA 左前门锁（特性号随车型 CAN 类型变化，运行时反射获取）
     * 3) 车身设备 1001 的整车锁类型兜底（1=解锁 2=上锁）
     */
    private static int readDoorLock() {
        // 1) 门锁设备 1041 是最直接的状态源，优先用左前门判断
        int lf = readManagerInt(1041, 0x39400034);
        if (lf == 1) {
            return 0;
        }
        if (lf == 2) {
            return 1;
        }
        int[] featureIds = {0x39400036, 0x39400038, 0x3940003A};
        boolean hasLocked = false;
        boolean hasUnlocked = false;
        for (int featureId : featureIds) {
            int value = readManagerInt(1041, featureId);
            if (value == 1) {
                hasUnlocked = true;
            } else if (value == 2) {
                hasLocked = true;
            }
        }
        if (hasLocked) {
            return 1;
        }
        if (hasUnlocked) {
            return 0;
        }
        // 2) OTA 左前门锁：特性号随车型变化，运行时获取；1=上锁 2=解锁（与 1041 相反）
        Integer otaId = otaFeatureId("OTA_LF_DOOR_LOCK");
        if (otaId != null) {
            int otaLock = readManagerInt(1032, otaId);
            if (otaLock == 1) {
                return 1;
            }
            if (otaLock == 2) {
                return 0;
            }
        }
        // 3) 车身设备整车锁
        int whole = readManagerInt(1001, 0x38400032);
        if (whole == 1) {
            return 0;
        }
        if (whole == 2) {
            return 1;
        }
        return -1;
    }

    private static void ensureManagerSubscribed() {
        if (managerSubscribed || !managerReady) {
            return;
        }
        managerSubscribed = true;
        try {
            Class<?> listenerClass = Class.forName("android.hardware.BYDAutoManager$OnBYDAutoListener");
            Object listener = Proxy.newProxyInstance(listenerClass.getClassLoader(),
                    new Class<?>[]{listenerClass}, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            return null;
                        }
                    });
            managerClass.getMethod("registerListener", listenerClass).invoke(autoManager, listener);
            Log.i(TAG, "车机事件订阅完成");
        } catch (Throwable e) {
            Log.w(TAG, "车机事件订阅失败: " + e);
        }
    }

    /** 运行时读取 OTA 特性号：不同车型（CAN/CANFD/丰田）特性号不同 */
    private static Integer otaFeatureId(String fieldName) {
        try {
            Class<?> otaClass = Class.forName("android.hardware.bydauto.BYDAutoFeatureIds$Ota");
            Field field = otaClass.getField(fieldName);
            int value = field.getInt(null);
            return value > 0 ? value : null;
        } catch (Throwable e) {
            Log.d(TAG, "读取 OTA 特性号失败: " + fieldName + ", " + e);
            return null;
        }
    }

    private static Field forbidField;

    /** 清除 BYDAutoManager 的调用禁令（shell 语境下会被策略服务置为 true） */
    private static void ensureCallable() {
        if (managerClass == null) {
            return;
        }
        try {
            if (forbidField == null) {
                forbidField = managerClass.getDeclaredField("mForbidCall");
                forbidField.setAccessible(true);
            }
            forbidField.setBoolean(null, false);
        } catch (Throwable e) {
            Log.w(TAG, "清除 mForbidCall 失败: " + e);
        }
    }

    private static int settingFeature(String name) throws Exception {
        Integer id = FEATURE_IDS.get(name);
        if (id != null) {
            return id;
        }
        Class<?> cls = Class.forName("android.hardware.bydauto.BYDAutoFeatureIds$Setting");
        Field field = cls.getField(name);
        return field.getInt(null);
    }

    /**
     * 后备箱控制：SET_VOICE_CTRL_BACK_DOOR_SET（设备 1023）
     * cmd：1=打开 2=暂停 3=关闭
     */
    private static String controlTrunk(int cmd) {
        if (cmd < 1 || cmd > 3) {
            return "ERR RANGE";
        }
        if (autoManager == null || managerSetInt == null) {
            return "ERR NO_MANAGER";
        }
        try {
            int featureId = settingFeature("SET_VOICE_CTRL_BACK_DOOR_SET");
            ensureCallable();
            Object result = managerSetInt.invoke(autoManager, 1023, featureId, cmd);
            int ret = result instanceof Number ? ((Number) result).intValue() : Integer.MIN_VALUE;
            Log.i(TAG, "后备箱控制 cmd=" + cmd + " -> " + ret);
            return ret == 0 ? "OK TRUNK " + cmd : "ERR TRUNK " + ret;
        } catch (Throwable e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            Log.w(TAG, "后备箱控制失败 cmd=" + cmd, cause);
            return "ERR TRUNK " + cause.getClass().getSimpleName() + ": " + cause.getMessage();
        }
    }

    /** 通用特性读写使用的模块（设备类型）候选 */
    private static final int[] FEATURE_MODULES = {1000, 1001, 1002, 1003, 1023, 1032, 1041, 1042, 1043, 0};

    /** 一键车窗的四个特性号（叁迪助手 z0.f 反编译所得） */
    private static final int[] WINDOW_FEATURE_IDS = {
            1125122104, 1125122112, 1125122107, 1125122115
    };

    /** 这些开关在车机里的“开”值是 2，其余为 0（叁迪助手 z0.j 的特例表） */
    private static final java.util.Set<String> TOGGLE_TO_TWO =
            new java.util.HashSet<>(Arrays.asList(
                    "BODYWORK_SUNSHADE_PANEL_CTL_SET",
                    "CHARGING_SOC_SAVE_SWITCH_SET",
                    "CHARGING_CHARGE_WIRELESS_CHARGING_SWITCH_SET",
                    "SET_DR_ENERGY_FB_SET",
                    "ADAS_CMD_HDC_SWITCH_SET",
                    "DOOR_LOCK_COMMAND_AREA_CHILDLOCK_LEFT_SET",
                    "DOOR_LOCK_COMMAND_AREA_CHILDLOCK_RIGHT_SET"
            ));

    /** 模块号映射，与叁迪助手 z0.g.h 一致 */
    private static int moduleForFeature(String featureName) {
        if (featureName == null) {
            return -1;
        }
        int index = featureName.indexOf('_');
        String prefix = index > 0 ? featureName.substring(0, index) : featureName;
        switch (prefix) {
            case "AC":
                return 1000;
            case "BODYWORK":
                return 1001;
            case "LIGHT":
                return 1004;
            case "INSTRUMENT":
                return 1007;
            case "PM2P5":
                return 1008;
            case "CHARGING":
                return 1009;
            case "SET":
                return 1023;
            case "ADAS":
                return 1038;
            case "DOOR":
                return 1041;
            default:
                return -1;
        }
    }


    /** 按名称获取特性 ID：先查已加载的表，再扫描 BYDAutoFeatureIds 及其内部类 */
    private static Integer featureIdAnywhere(String name) {
        Integer id = FEATURE_IDS.get(name);
        if (id != null && id > 0) {
            return id;
        }
        try {
            Class<?> cls = Class.forName("android.hardware.bydauto.BYDAutoFeatureIds");
            return findStaticInt(cls, name, 2);
        } catch (Throwable e) {
            return null;
        }
    }

    private static Integer findStaticInt(Class<?> cls, String name, int depth) {
        try {
            Field field = cls.getField(name);
            if (field.getType() == int.class) {
                int value = field.getInt(null);
                if (value > 0) {
                    return value;
                }
            }
        } catch (Throwable ignored) {
        }
        if (depth > 0) {
            for (Class<?> inner : cls.getDeclaredClasses()) {
                Integer value = findStaticInt(inner, name, depth - 1);
                if (value != null) {
                    return value;
                }
            }
        }
        return null;
    }

    /**
     * 开关类特性：读取状态特性后下发目标值，读不到时写 fallback（通常 1024）。
     * 语义与叁迪助手 z0.j.b 一致。
     */
    private static String toggleFeatureValue(String stateName, String cmdName, int fallback) {
        Integer cmdId = featureIdAnywhere(cmdName);
        if (cmdId == null) {
            return "ERR NO_FEATURE";
        }
        String actualState = stateName != null && !stateName.isEmpty()
                ? stateName : stripSetSuffix(cmdName);
        Integer stateId = featureIdAnywhere(actualState);
        int stateValue = -1;
        int module = moduleForFeature(cmdName);
        if (stateId != null && module >= 0) {
            stateValue = readManagerInt(module, stateId);
        }
        int target;
        if (stateId != null && stateValue >= 0) {
            target = 0;
            if (TOGGLE_TO_TWO.contains(cmdName) || cmdId == 1125122118) {
                target = 2;
            }
            if ("ADAS_TJA_ICA_SWITCH_SET".equals(cmdName)) {
                target++;
            }
            if ("SET_VOICE_CTRL_BACK_DOOR_SET".equals(cmdName) && target == 0) {
                target = 3;
            }
            if ("OTA_LF_DOOR_LOCK".equals(cmdName)) {
                target++;
            }
        } else {
            target = fallback >= 0 ? fallback : 1024;
        }
        String result = setFeatureValue(cmdName, target);
        if (result.startsWith("OK")) {
            Log.i(TAG, "特性切换: " + cmdName + " -> " + target
                    + " (state=" + stateValue + ")");
            return "OK TOGGLE " + cmdName + "=" + target;
        }
        return result;
    }

    private static String stripSetSuffix(String name) {
        if (name != null && name.endsWith("_SET")) {
            return name.substring(0, name.length() - 4);
        }
        return name;
    }

    /**
     * 读取任意特性值（GETF）。不同特性归属不同设备模块，逐个尝试，返回首个有效值。
     */
    private static String getFeatureValue(String name) {
        if (autoManager == null || managerGetInt == null) {
            return "ERR NO_MANAGER";
        }
        if (featureIdAnywhere(name) == null) {
            return "ERR NO_FEATURE";
        }
        int value = readFeatureValue(name);
        return value >= 0 ? "VAL " + name + "=" + value : "ERR READ_FAIL";
    }

    /** 只读特性，失败返回 -1；用于 GETF 与批量状态查询 */
    private static int readFeatureValue(String name) {
        Integer id = featureIdAnywhere(name);
        if (id == null) {
            return -1;
        }
        int primary = moduleForFeature(name);
        if (primary >= 0) {
            int value = readManagerInt(primary, id);
            if (value >= 0) {
                return value;
            }
        }
        for (int module : FEATURE_MODULES) {
            if (module == primary) {
                continue;
            }
            int value = readManagerInt(module, id);
            if (value >= 0) {
                return value;
            }
        }
        if (managerGetInt1 != null) {
            try {
                Object result = managerGetInt1.invoke(autoManager, id);
                int value = result instanceof Number ? ((Number) result).intValue() : -1;
                if (value >= 0) {
                    return value;
                }
            } catch (Throwable e) {
                Log.d(TAG, "特性读取(自动路由)失败: " + name + ", " + e);
            }
        }
        return -1;
    }

    /**
     * 写入任意特性值（SETF）。与 GETF 对称，依次尝试各设备模块，
     * 同一值重复下发是幂等的，不会造成开关反复切换。
     */
    private static String setFeatureValue(String name, int value) {
        if (autoManager == null || managerSetInt == null) {
            return "ERR NO_MANAGER";
        }
        Integer id = featureIdAnywhere(name);
        if (id == null) {
            return "ERR NO_FEATURE";
        }
        ensureCallable();
        boolean success = false;
        int lastRet = Integer.MIN_VALUE;
        int primary = moduleForFeature(name);
        if (primary >= 0) {
            try {
                Object result = managerSetInt.invoke(autoManager, primary, id, value);
                int ret = result instanceof Number ? ((Number) result).intValue() : Integer.MIN_VALUE;
                lastRet = ret;
                if (ret == 0) {
                    success = true;
                    Log.i(TAG, "特性写入成功: " + name + "=" + value + ", module=" + primary);
                }
            } catch (Throwable e) {
                Log.d(TAG, "特性写入失败: " + name + "=" + value + ", module=" + primary + ", " + e);
            }
        }
        if (!success) {
            for (int module : FEATURE_MODULES) {
                if (module == primary) {
                    continue;
                }
                try {
                    Object result = managerSetInt.invoke(autoManager, module, id, value);
                    int ret = result instanceof Number ? ((Number) result).intValue() : Integer.MIN_VALUE;
                    lastRet = ret;
                    if (ret == 0) {
                        success = true;
                        Log.i(TAG, "特性写入成功: " + name + "=" + value + ", module=" + module);
                    }
                } catch (Throwable e) {
                    Log.d(TAG, "特性写入失败: " + name + "=" + value + ", module=" + module + ", " + e);
                }
            }
        }
        if (!success && managerSetInt2 != null) {
            try {
                Object result = managerSetInt2.invoke(autoManager, id, value);
                int ret = result instanceof Number ? ((Number) result).intValue() : Integer.MIN_VALUE;
                lastRet = ret;
                if (ret == 0) {
                    success = true;
                    Log.i(TAG, "特性写入成功(自动路由): " + name + "=" + value);
                }
            } catch (Throwable e) {
                Log.d(TAG, "特性写入(自动路由)失败: " + name + "=" + value + ", " + e);
            }
        }
        return success ? "OK SETF " + name + "=" + value : "ERR SETF " + lastRet;
    }

    private static void initBodyworkDevice(Context context) {
        try {
            bodyworkClass = Class.forName("android.hardware.bydauto.bodywork.BYDAutoBodyworkDevice");
            bodyworkDevice = getInstance(bodyworkClass, context);
            Log.i(TAG, "BYDAutoBodyworkDevice 初始化"
                    + (bodyworkDevice != null ? "成功" : "失败"));
        } catch (Throwable e) {
            bodyworkDevice = null;
            bodyworkClass = null;
            Log.w(TAG, "BYDAutoBodyworkDevice 不可用: " + e);
        }
    }

    /**
     * 一键车窗：优先 setAllWindowState，其次逐窗 setWindowState(area, value)
     * area：1=左前 2=右前 3=左后 4=右后
     */
    private static String controlAllWindows(int[] values) {
        // 与叁迪助手一致：优先用 BYDAutoManager.setIntArray 一次下发四个车窗
        if (autoManager != null && managerSetIntArray != null) {
            try {
                ensureCallable();
                Object result = managerSetIntArray.invoke(autoManager, 1001, WINDOW_FEATURE_IDS, values);
                int ret = result instanceof Number ? ((Number) result).intValue() : 0;
                Log.i(TAG, "一键车窗(Manager) " + Arrays.toString(values) + " -> " + ret);
                if (ret >= 0) {
                    return "OK WINDOWS";
                }
            } catch (Throwable e) {
                Log.w(TAG, "一键车窗(Manager)失败: " + e);
            }
        }
        if (bodyworkClass == null || bodyworkDevice == null) {
            return "ERR NO_BODYWORK";
        }
        try {
            for (Method method : bodyworkClass.getMethods()) {
                if (!"setAllWindowState".equals(method.getName())) {
                    continue;
                }
                Class<?>[] types = method.getParameterTypes();
                if (types.length == 4 && types[0] == int.class && types[1] == int.class
                        && types[2] == int.class && types[3] == int.class) {
                    method.setAccessible(true);
                    method.invoke(bodyworkDevice, values[0], values[1], values[2], values[3]);
                    Log.i(TAG, "一键车窗(4参): " + Arrays.toString(values));
                    return "OK WINDOWS";
                }
                if (types.length == 1 && types[0] == int[].class) {
                    method.setAccessible(true);
                    method.invoke(bodyworkDevice, (Object) values);
                    Log.i(TAG, "一键车窗(数组): " + Arrays.toString(values));
                    return "OK WINDOWS";
                }
            }
            Method perWindow = findMethod(bodyworkClass,
                    new String[]{"setWindowState", "setWindow"}, 2);
            if (perWindow != null) {
                perWindow.setAccessible(true);
                for (int i = 0; i < 4; i++) {
                    perWindow.invoke(bodyworkDevice, i + 1, windowPercent(values[i]));
                }
                Log.i(TAG, "一键车窗(逐窗): " + Arrays.toString(values));
                return "OK WINDOWS";
            }
            return "ERR NO_WINDOW_API";
        } catch (Throwable e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            Log.w(TAG, "一键车窗失败", cause);
            return "ERR WINDOWS " + cause.getClass().getSimpleName();
        }
    }

    /** 逐窗 API 一般使用 0-100 百分比，把全窗控制码换算成百分比 */
    private static int windowPercent(int code) {
        switch (code) {
            case 1:
                return 100;
            case 2:
                return 0;
            case 4:
                return 50;
            case 5:
                return 25;
            default:
                return code;
        }
    }

    private static int readManagerInt(int deviceId, int featureId) {        if (autoManager == null || managerGetInt == null) {
            return Integer.MIN_VALUE;
        }
        try {
            managerGetInt.setAccessible(true);
            Object result = managerGetInt.invoke(autoManager, deviceId, featureId);
            return result instanceof Number ? ((Number) result).intValue() : Integer.MIN_VALUE;
        } catch (Throwable e) {
            Log.d(TAG, "读取特性失败: dev=" + deviceId + ", fid=0x"
                    + Integer.toHexString(featureId) + ", " + e);
            return Integer.MIN_VALUE;
        }
    }

    /**
     * 行车记录仪：优先仪表 getDrivingRecorder，其次设置设备
     * 状态值 > 0 视为录像中
     */
    /**
     * 行车记录仪状态，取值顺序与原车 SystemUI 一致：
     * 先读系统属性 sys.byd.cdr_recording（bit0=1 录像中，原车 initialization 就是这么读的），
     * 读不到再退回设置设备的 getDrivingRecorderSwitchState / SET_CAR_DRVING_RECORD_DET。
     */
    private static int readDrivingRecorder() {
        String property = readSystemProperty("sys.byd.cdr_recording");
        if (property != null && !property.isEmpty()) {
            try {
                return (Integer.parseInt(property.trim()) & 1) != 0 ? 1 : 2;
            } catch (NumberFormatException ignored) {
            }
        }
        int attribute = readSettingInt("getDrivingRecorderSwitchState");
        if (attribute != Integer.MIN_VALUE) {
            return (attribute & 1) != 0 ? 1 : 2;
        }
        int detect = readSettingInt("getDrivingRecorder");
        if (detect != Integer.MIN_VALUE) {
            return detect > 0 ? 1 : 2;
        }
        return -1;
    }

    /** app_process（shell 身份）下可直接反射 SystemProperties 读系统属性 */
    private static String readSystemProperty(String key) {
        try {
            Class<?> properties = Class.forName("android.os.SystemProperties");
            Object value = properties.getMethod("get", String.class).invoke(null, key);
            return value instanceof String ? (String) value : null;
        } catch (Throwable e) {
            return null;
        }
    }

    private static int readInstrumentInt(String name) {
        Object result = invokeNoArg(instrumentClass, instrumentDevice, new String[]{name});
        return result instanceof Number ? ((Number) result).intValue() : Integer.MIN_VALUE;
    }

    private static int readSettingInt(String name) {
        Object result = invokeNoArg(settingClass, settingDevice, new String[]{name});
        return result instanceof Number ? ((Number) result).intValue() : Integer.MIN_VALUE;
    }

    /** 档位：BYDAutoGearboxDevice.getGearboxAutoModeType() */
    private static int readGear() {
        Object result = invokeNoArg(gearboxClass, gearboxDevice,
                new String[]{"getGearboxAutoModeType", "getCurrentGear"});
        return result instanceof Number ? ((Number) result).intValue() : -1;
    }

    private static int readStatisticInt(String name) {
        Object result = invokeNoArg(statisticClass, statisticDevice, new String[]{name});
        if (!(result instanceof Number)) {
            return -1;
        }
        double value = ((Number) result).doubleValue();
        if (Double.isNaN(value) || Double.isInfinite(value) || value < 0 || value > 9999) {
            return -1;
        }
        return (int) Math.round(value);
    }

    private static int readStatisticPercent(String name) {
        Object result = invokeNoArg(statisticClass, statisticDevice, new String[]{name});
        if (!(result instanceof Number)) {
            return -1;
        }
        double value = ((Number) result).doubleValue();
        if (Double.isNaN(value) || Double.isInfinite(value) || value < 0 || value > 100) {
            return -1;
        }
        return (int) Math.round(value);
    }

    private static Object invokeNoArg(Class<?> cls, Object device, String[] names) {
        if (cls == null || device == null) {
            return null;
        }
        Method method = findMethod(cls, names, 0);
        if (method == null) {
            return null;
        }
        try {
            method.setAccessible(true);
            return method.invoke(device);
        } catch (Throwable e) {
            Log.w(TAG, "读取失败: " + names[0] + ", " + e);
            return null;
        }
    }

    /** 优先 AcDevice 方法，其次 Manager 特性 ID */
    private static int readState(String key) {
        int value = readDevice(key);
        if (value < 0) {
            value = readManager(key);
        }
        return value;
    }

    private static int readDevice(String key) {
        String[] names = DEVICE_GETTERS.get(key);
        if (!deviceReady || names == null) {
            return -1;
        }
        Method method = findMethod(acClass, names, 0);
        if (method == null) {
            return -1;
        }
        try {
            method.setAccessible(true);
            Object result = method.invoke(acDevice);
            return result instanceof Number ? ((Number) result).intValue() : -1;
        } catch (Throwable e) {
            Log.w(TAG, "读取失败: " + names[0] + ", " + e);
            return -1;
        }
    }

    private static int readManager(String key) {
        if (!managerReady) {
            return -1;
        }
        String featureName = stateFeatureName(key);
        Integer id = featureId(featureName, STATE_FALLBACK.get(featureName));
        if (id == null) {
            return -1;
        }
        int value = managerGetInt(0, id);
        if (value < 0) {
            value = managerGetInt(1000, id);
        }
        return value;
    }

    private static int managerGetInt(int module, int featureId) {
        try {
            Object result = managerGetInt.invoke(autoManager, module, featureId);
            return result instanceof Number ? ((Number) result).intValue() : -1;
        } catch (Throwable e) {
            Log.w(TAG, "Manager.getInt 失败: module=" + module + ", feature=" + featureId + ", " + e);
            return -1;
        }
    }

    private static String setValue(String key, int value) {
        if (!deviceReady && !managerReady) {
            return "ERR BYD_SDK_UNAVAILABLE";
        }
        if (!checkRange(key, value)) {
            return "ERR RANGE";
        }
        if (deviceReady && setDevice(key, value)) {
            Log.i(TAG, "写入成功(AcDevice): " + key + "=" + value);
            return "OK " + key + "=" + value;
        }
        if (managerReady && setManager(key, value)) {
            Log.i(TAG, "写入成功(Manager): " + key + "=" + value);
            return "OK " + key + "=" + value;
        }
        return "ERR NO_SETTER_" + key;
    }

    private static boolean setDevice(String key, int value) {
        String[] setters = DEVICE_SETTERS.get(key);
        if (!deviceReady || setters == null) {
            return false;
        }
        Method method = findMethod(acClass, setters, 1);
        if (method == null) {
            return false;
        }
        try {
            method.setAccessible(true);
            method.invoke(acDevice, convert(method.getParameterTypes()[0], value));
            return true;
        } catch (Throwable e) {
            Log.w(TAG, "写入失败(AcDevice): " + key + "=" + value + ", " + e);
            return false;
        }
    }

    private static boolean setManager(String key, int value) {
        if (!managerReady) {
            return false;
        }
        if ("power".equals(key)) {
            boolean ok = managerSetInt("AC_POWER_STATE_SET", value);
            if (value == 0) {
                managerSetInt("AC_REAR_POWER_STATE_SET", 0);
            }
            return ok;
        }
        String featureName = setFeatureName(key);
        if (featureName == null) {
            return false;
        }
        return managerSetInt(featureName, value);
    }

    private static boolean managerSetInt(String featureName, int value) {
        Integer id = featureId(featureName, SET_FALLBACK.get(featureName));
        if (id == null) {
            return false;
        }
        try {
            managerSetInt.invoke(autoManager, 1000, id, value);
            return true;
        } catch (Throwable e) {
            Log.w(TAG, "Manager.setInt 失败: " + featureName + "=" + value + ", " + e);
            return false;
        }
    }

    private static Integer featureId(String name, Integer fallback) {
        Integer id = FEATURE_IDS.get(name);
        return id != null ? id : fallback;
    }

    private static String setFeatureName(String key) {
        switch (key) {
            case "temp":
                return "AC_TEMP_MAIN_SET";
            case "wind":
                return "AC_WIND_LEVEL_SET";
            case "mode":
                return "AC_WIND_MODE_SET";
            case "cycle":
                return "AC_CYCLE_MODE_SET";
            case "frontDefrost":
                return "AC_DEFROST_FRONT_STATE_SET";
            case "rearDefrost":
                return "AC_DEFROST_REAR_STATE_SET";
            case "compressor":
                return "AC_COMPRESSOR_MODE_SET";
            case "auto":
                return "AC_CTRL_MODE_SET";
            case "ventilation":
                return "AC_VENTILATION_STATE_SET";
            case "separate":
                return "AC_TEMPCTRL_SEPARATE_STATE_SET";
            case "airClean":
                return "AC_QUICK_CLEAN_AIR_SET";
            default:
                return null;
        }
    }

    private static String stateFeatureName(String key) {
        switch (key) {
            case "power":
                return "AC_POWER_STATE";
            case "temp":
                return "AC_TEMP_MAIN";
            case "wind":
                return "AC_WIND_LEVEL";
            case "mode":
                return "AC_WIND_MODE";
            case "cycle":
                return "AC_CYCLE_MODE";
            case "frontDefrost":
                return "AC_DEFROST_FRONT_STATE";
            case "rearDefrost":
                return "AC_DEFROST_REAR_STATE";
            default:
                return null;
        }
    }

    private static boolean checkRange(String key, int value) {
        switch (key) {
            case "power":
            case "cycle":
            case "frontDefrost":
            case "rearDefrost":
            case "compressor":
            case "auto":
            case "ventilation":
            case "separate":
            case "airClean":
                return value == 0 || value == 1;
            case "temp":
                return value >= 16 && value <= 33;
            case "wind":
            case "mode":
                return value >= 0 && value <= 7;
            default:
                return false;
        }
    }

    private static Method findMethod(Class<?> cls, String[] names, int paramCount) {
        if (cls == null) {
            return null;
        }
        for (String name : names) {
            for (Method method : cls.getMethods()) {
                if (method.getName().equals(name)
                        && method.getParameterTypes().length == paramCount) {
                    return method;
                }
            }
        }
        return null;
    }

    private static Object convert(Class<?> type, int value) {
        if (type == int.class || type == Integer.class) {
            return value;
        }
        if (type == boolean.class || type == Boolean.class) {
            return value != 0;
        }
        if (type == byte.class || type == Byte.class) {
            return (byte) value;
        }
        if (type == short.class || type == Short.class) {
            return (short) value;
        }
        if (type == long.class || type == Long.class) {
            return (long) value;
        }
        if (type == float.class || type == Float.class) {
            return (float) value;
        }
        if (type == double.class || type == Double.class) {
            return (double) value;
        }
        return value;
    }
}
