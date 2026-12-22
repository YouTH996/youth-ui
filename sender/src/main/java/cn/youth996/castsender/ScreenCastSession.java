package cn.youth996.castsender;

import android.content.Context;
import android.content.res.Resources;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.Surface;
import android.view.WindowManager;

import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * 最小验证版投屏会话：屏幕采集 -> H.264 编码 -> TCP 推送到车机
 *
 * 与车机接收端约定：
 *   [4 字节长度 大端][1 字节类型][payload]
 *   type 1 = AnnexB SPS/PPS，type 2 = H.264 帧，type 3 = JSON 控制
 */
public class ScreenCastSession {

    private static final String TAG = "ScreenCastSession";

    public static final int PORT = 9010;

    /** 采集画面长边上限：车机端全屏显示足够清晰，同时控制手机编码压力 */
    private static final int MAX_LONG_SIDE = 1600;
    private static final int DPI = 160;
    /** 基准帧率与码率：用户调整帧率时按比例换算码率 */
    private static final int BASE_FRAME_RATE = 30;
    private static final int BASE_BIT_RATE = 4_000_000;
    private static final int MIN_BIT_RATE = 1_500_000;
    private static final int MAX_BIT_RATE = 8_000_000;
    private static final int I_FRAME_INTERVAL = 2;
    /** 断线重连等待：车机侧短暂抖动（如切换应用、解码器重建）后尽快恢复画面 */
    private static final long RECONNECT_MIN_MS = 400;
    private static final long RECONNECT_MAX_MS = 2000;

    /** 画面填充方式：完整显示 / 铺满裁切 / 拉伸铺满 */
    public static final int FILL_FIT = 0;
    public static final int FILL_CROP = 1;
    public static final int FILL_STRETCH = 2;

    public interface Listener {
        void onState(String text);
    }

    private final Context context;
    private final MediaProjection projection;
    private final String host;
    private final Listener listener;
    private final RemoteTouch touch;
    private volatile boolean configPending;

    /** 编码帧率，由用户选择 */
    private final int frameRate;
    /** 车机端显示比例（宽/高），0 表示跟随手机原始比例 */
    private volatile float displayAspect;
    /** 车机端填充方式，见 FILL_* 常量 */
    private volatile int fillMode;

    /** 采集分辨率：跟随手机当前横竖屏方向，旋转后重新计算 */
    private volatile int captureWidth;
    private volatile int captureHeight;
    /** 最近一次检测到的屏幕方向，用于感知横竖屏切换 */
    private volatile int lastRotation;
    private long lastRotationCheckMs;

    private volatile boolean stopped;

    private Thread worker;
    private Thread controlThread;

    private volatile Socket socket;
    private DataOutputStream out;
    private volatile DataInputStream in;

    private MediaCodec codec;
    private Surface inputSurface;
    private VirtualDisplay virtualDisplay;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

    /** 待随下一帧发送的编码参数 */
    private byte[] codecConfig;
    /** 最近一次编码参数，重连后补发给车机的新解码器 */
    private byte[] lastCodecConfig;

    public ScreenCastSession(Context context, MediaProjection projection, String host, int frameRate,
                             float displayAspect, int fillMode, boolean allowTouch, Listener listener) {
        this.context = context == null ? null : context.getApplicationContext();
        this.projection = projection;
        this.host = host;
        this.frameRate = frameRate > 0 ? frameRate : BASE_FRAME_RATE;
        this.displayAspect = displayAspect;
        this.fillMode = fillMode;
        this.listener = listener;
        int[] size = computeCaptureSize();
        this.captureWidth = size[0];
        this.captureHeight = size[1];
        this.lastRotation = currentRotation();
        this.touch = new RemoteTouch(this.context, getDefaultDisplay(), allowTouch);
    }

    /**
     * 投屏过程中实时调整车机端画面比例与填充方式（无需重新建立连接）
     */
    public void updateDisplayConfig(float aspect, int mode) {
        this.displayAspect = aspect;
        this.fillMode = mode;
        // 统一由编码线程写 Socket，主线程修改显示方式或关闭触控时不阻塞。
        configPending = true;
    }

    boolean isTouchEnabled() {
        return touch.revision() != 0;
    }

    /** 部分系统仍允许只共享应用窗口。非整屏坐标不能直接投递到默认屏幕。 */
    @SuppressWarnings("deprecation")
    void checkCaptureSize(int width, int height) {
        Display display = getDefaultDisplay();
        if (!isTouchEnabled() || display == null) {
            return;
        }
        DisplayMetrics metrics = new DisplayMetrics();
        display.getRealMetrics(metrics);
        int w = metrics.widthPixels;
        int h = metrics.heightPixels;
        // 系统旋转时，回调和默认屏幕尺寸的更新可能有先后。
        if (!(width == w && height == h) && !(width == h && height == w)) {
            disableTouch("共享范围与手机屏幕不一致，车机触控已关闭");
        }
    }

    void disableTouch(String reason) {
        if (isTouchEnabled()) {
            touch.disable();
            configPending = true;
            notifyState(reason);
        }
    }

    /**
     * H.264 要求宽高为偶数，避免编码器拒绝或裁切
     */
    private static int toEvenSize(int value) {
        int even = value & ~1;
        return Math.max(2, even);
    }

    /**
     * 按手机当前方向计算采集尺寸（横屏时长边为宽），并限制长边上限
     */
    private int[] computeCaptureSize() {
        int width = 0;
        int height = 0;
        Display display = getDefaultDisplay();
        if (display != null) {
            DisplayMetrics metrics = new DisplayMetrics();
            display.getRealMetrics(metrics);
            width = metrics.widthPixels;
            height = metrics.heightPixels;
        }
        if (width <= 0 || height <= 0) {
            DisplayMetrics metrics = Resources.getSystem().getDisplayMetrics();
            width = metrics.widthPixels;
            height = metrics.heightPixels;
        }
        if (width <= 0 || height <= 0) {
            width = 720;
            height = 1280;
        }
        int longSide = Math.max(width, height);
        float scale = Math.min(1f, MAX_LONG_SIDE / (float) longSide);
        return new int[]{
                toEvenSize(Math.round(width * scale)),
                toEvenSize(Math.round(height * scale))};
    }

    @SuppressWarnings("deprecation")
    private Display getDefaultDisplay() {
        if (context == null) {
            return null;
        }
        WindowManager manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        return manager == null ? null : manager.getDefaultDisplay();
    }

    private int currentRotation() {
        Display display = getDefaultDisplay();
        return display == null ? Surface.ROTATION_0 : display.getRotation();
    }

    /**
     * 帧率越高分配越多码率，避免高帧率下画面发糊
     */
    private int computeBitRate() {
        int bitRate = (int) ((long) BASE_BIT_RATE * frameRate / BASE_FRAME_RATE);
        return Math.max(MIN_BIT_RATE, Math.min(MAX_BIT_RATE, bitRate));
    }

    public void start() {
        worker = new Thread(this::run, "cast-sender");
        worker.start();
    }

    public void stop() {
        stopped = true;
        touch.disable();
        closeSocket();
        Thread t = worker;
        if (t != null) {
            t.interrupt();
        }
    }

    private void run() {
        // 采集链路（MediaProjection / VirtualDisplay / 编码器）只初始化一次：
        // Android 14 起同一个 MediaProjection 只允许创建一次 VirtualDisplay，
        // 断线后重建会让投屏永久失败，因此断线时只重连网络，采集与编码保持不变。
        try {
            startEncoder();
        } catch (Exception e) {
            Log.w(TAG, "启动屏幕采集失败", e);
            if (!stopped) {
                notifyState(describeError(e));
            }
            releaseEncoder();
            notifyState("已停止");
            return;
        }

        long retryDelay = RECONNECT_MIN_MS;
        while (!stopped) {
            if (socket == null) {
                if (!tryConnect(retryDelay)) {
                    // 未连接时继续丢弃编码帧，避免编码器输出缓冲堆满导致重连后画面滞后
                    drainFrame();
                    retryDelay = Math.min(RECONNECT_MAX_MS, retryDelay * 2);
                    continue;
                }
                retryDelay = RECONNECT_MIN_MS;
                notifyState("已连接 " + host + "，开始采集屏幕");
            }
            try {
                if (configPending) {
                    configPending = false;
                    sendControl(buildDisplayJson());
                }
                encodeFrame();
            } catch (Exception e) {
                Log.w(TAG, "投屏连接中断", e);
                closeSocket();
                if (!stopped) {
                    notifyState("连接中断，正在重连…");
                }
            }
        }
        releaseEncoder();
        closeSocket();
        notifyState("已停止");
    }

    /**
     * 尝试连接车机；失败时按退避时间等待，返回 false 交给上层重试
     */
    private boolean tryConnect(long retryDelay) {
        try {
            connect();
            return true;
        } catch (Exception e) {
            closeSocket();
            if (!stopped) {
                Log.w(TAG, "连接车机失败", e);
                notifyState(describeError(e));
                sleepQuietly(retryDelay);
            }
            return false;
        }
    }

    private void connect() throws IOException {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, PORT), 4000);
            s.setTcpNoDelay(true);
            synchronized (this) {
                if (stopped) {
                    throw new IOException("投屏已停止");
                }
                socket = s;
                out = new DataOutputStream(s.getOutputStream());
                in = new DataInputStream(s.getInputStream());
            }
        } catch (IOException e) {
            s.close();
            throw e;
        }
        // 告知车机解码分辨率与画面显示配置（纵向画面也原样呈现）
        sendControl(buildDisplayJson());
        // 重连后车机的新解码器同样需要 SPS/PPS，这里补发最近一次编码参数
        byte[] config = codecConfig != null ? codecConfig : lastCodecConfig;
        if (config != null) {
            sendPacket(1, config);
            codecConfig = null;
            Log.i(TAG, "已下发编码参数，长度 " + config.length);
        } else {
            Log.w(TAG, "暂无编码参数，等待编码器输出格式");
        }
        startControlReader();
    }

    /**
     * 画面配置随每个连接下发一次，车机据此决定缩放方式
     */
    private String buildDisplayJson() {
        return "{\"width\":" + captureWidth + ",\"height\":" + captureHeight
                + ",\"rotation\":0,\"aspect\":" + displayAspect + ",\"mode\":" + fillMode
                + ",\"touch\":" + touch.revision() + "}";
    }

    /**
     * 初始化编码器与虚拟屏（整个投屏会话只调用一次）
     */
    private void startEncoder() throws IOException {
        MediaCodec encoder = createEncoder(captureWidth, captureHeight);
        Surface surface = encoder.createInputSurface();
        encoder.start();

        synchronized (this) {
            codec = encoder;
            inputSurface = surface;
        }

        virtualDisplay = projection.createVirtualDisplay("youthcast", captureWidth, captureHeight, DPI,
                android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface, null, null);
    }

    /**
     * 取一帧编码结果并推送到车机
     */
    private void encodeFrame() throws IOException {
        // 横竖屏切换后重建编码器，避免车机画面被拉伸或留大片黑边
        maybeSwitchForRotation();
        MediaCodec current = codec;
        if (current == null) {
            sleepQuietly(20);
            return;
        }
        int index = current.dequeueOutputBuffer(info, 5000);
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            captureCodecConfig(current.getOutputFormat());
            return;
        }
        if (index < 0) {
            return;
        }
        if (info.size > 0) {
            ByteBuffer buffer = current.getOutputBuffer(index);
            if (buffer != null) {
                buffer.position(info.offset);
                buffer.limit(info.offset + info.size);
                byte[] data = new byte[info.size];
                buffer.get(data);
                sendVideo(data);
                buffer.clear();
            }
        }
        current.releaseOutputBuffer(index, false);
    }

    /**
     * 未连接车机时丢弃编码帧，保持编码器输出畅通
     */
    private void drainFrame() {
        MediaCodec current = codec;
        if (current == null) {
            return;
        }
        try {
            int index = current.dequeueOutputBuffer(info, 0);
            if (index >= 0) {
                current.releaseOutputBuffer(index, false);
            }
        } catch (IllegalStateException e) {
            Log.w(TAG, "丢弃编码帧失败: " + e.getMessage());
        }
    }

    /**
     * 创建 H.264 Surface 输入编码器
     */
    private MediaCodec createEncoder(int width, int height) throws IOException {
        MediaCodec encoder = MediaCodec.createEncoderByType("video/avc");
        MediaFormat format = MediaFormat.createVideoFormat("video/avc", width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, computeBitRate());
        format.setInteger(MediaFormat.KEY_FRAME_RATE, frameRate);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL);
        // Android 10 起支持让 Surface 输入的编码器按上限丢帧，帧率设置才能真正生效
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            format.setInteger(MediaFormat.KEY_MAX_FPS_TO_ENCODER, frameRate);
        }
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        return encoder;
    }

    /**
     * 轮询屏幕方向，横竖屏切换时按新方向重建编码器
     */
    private void maybeSwitchForRotation() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastRotationCheckMs < 250) {
            return;
        }
        lastRotationCheckMs = now;
        int rotation = currentRotation();
        if (rotation == lastRotation) {
            return;
        }
        touch.rotate();
        lastRotation = rotation;
        int[] size = computeCaptureSize();
        if (size[0] == captureWidth && size[1] == captureHeight) {
            configPending = true;
            return;
        }
        try {
            switchEncoder(size[0], size[1]);
        } catch (Exception e) {
            disableTouch("画面旋转失败，车机触控已关闭");
            Log.w(TAG, "切换编码分辨率失败: " + e.getMessage());
        }
    }

    /**
     * 保持同一个 MediaProjection / VirtualDisplay，仅替换编码器并调整采集尺寸。
     * Android 14 起每个 MediaProjection 只能创建一次 VirtualDisplay，因此必须走 resize。
     */
    private void switchEncoder(int width, int height) throws IOException {
        Log.i(TAG, "屏幕方向变化，切换采集分辨率 " + width + "x" + height);
        MediaCodec newCodec = createEncoder(width, height);
        Surface newSurface = newCodec.createInputSurface();
        newCodec.start();

        MediaCodec oldCodec;
        Surface oldSurface;
        synchronized (this) {
            oldCodec = codec;
            oldSurface = inputSurface;
            codec = newCodec;
            inputSurface = newSurface;
            codecConfig = null;
            lastCodecConfig = null;
        }
        captureWidth = width;
        captureHeight = height;

        try {
            VirtualDisplay display = virtualDisplay;
            if (display != null) {
                display.setSurface(newSurface);
                display.resize(width, height, DPI);
            }
            // 先告知车机新的解码分辨率，再推送新编码参数与画面
            sendControl(buildDisplayJson());
        } finally {
            releaseCodec(oldCodec, oldSurface);
        }
    }

    private void captureCodecConfig(MediaFormat format) {
        ByteBuffer csd0 = format.getByteBuffer("csd-0");
        ByteBuffer csd1 = format.getByteBuffer("csd-1");
        byte[] first = toBytes(csd0);
        byte[] second = toBytes(csd1);
        if (first == null && second == null) {
            return;
        }
        byte[] merged = first == null ? second
                : (second == null ? first : concat(first, second));
        codecConfig = merged;
        lastCodecConfig = merged;
        Log.i(TAG, "编码参数已获取，长度 " + merged.length);
    }

    private void sendVideo(byte[] data) throws IOException {
        if (codecConfig != null) {
            sendPacket(1, codecConfig);
            codecConfig = null;
        }
        sendPacket(2, data);
    }

    private void sendControl(String json) throws IOException {
        byte[] payload = json.getBytes("UTF-8");
        sendPacket(3, payload);
    }

    private void sendPacket(int type, byte[] payload) throws IOException {
        DataOutputStream stream = out;
        Socket current = socket;
        if (stream == null || current == null || current.isClosed()) {
            throw new IOException("连接已断开");
        }
        // 只有编码线程写入。不要在阻塞写期间持锁，否则停止投屏时无法关闭连接。
        stream.writeInt(payload.length);
        stream.writeByte(type);
        stream.write(payload);
        stream.flush();
    }

    /**
     * 解码器就绪后车机会请求关键帧。触控包只接受当前连接、当前屏幕方向的坐标。
     */
    private void startControlReader() {
        // 每次连接使用独立的输入流引用：重连后旧线程只能读旧流并因关闭而退出，
        // 避免新旧两个控制线程同时消费同一条连接的指令
        DataInputStream stream = in;
        controlThread = new Thread(() -> {
            try {
                while (!stopped && in == stream) {
                    int length = stream.readInt();
                    int type = stream.readUnsignedByte();
                    if (length <= 0 || length > 64 * 1024) {
                        break;
                    }
                    byte[] payload = new byte[length];
                    stream.readFully(payload);
                    if (type != 3) {
                        continue;
                    }
                    JSONObject json = new JSONObject(new String(payload, "UTF-8"));
                    if (stopped || in != stream) {
                        break;
                    }
                    String cmd = json.optString("cmd");
                    if ("keyframe".equals(cmd)) {
                        requestSyncFrame();
                    } else if ("touch".equals(cmd) && !touch.handle(json, lastRotation)) {
                        disableTouch("车机触控失败，请检查 Shizuku 授权和系统触控权限");
                    }
                }
            } catch (Exception e) {
                Log.d(TAG, "控制通道结束: " + e.getMessage());
            } finally {
                if (in == stream) {
                    disableTouch("控制连接已断开，车机触控已关闭");
                }
            }
        }, "cast-control");
        controlThread.start();
    }

    private void requestSyncFrame() {
        MediaCodec encoder;
        synchronized (this) {
            encoder = codec;
        }
        if (encoder == null) {
            return;
        }
        try {
            Bundle params = new Bundle();
            params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            encoder.setParameters(params);
            Log.i(TAG, "已请求关键帧");
        } catch (Exception e) {
            Log.w(TAG, "请求关键帧失败: " + e.getMessage());
        }
    }

    private void releaseEncoder() {
        MediaCodec encoder;
        Surface surface;
        VirtualDisplay display;
        synchronized (this) {
            encoder = codec;
            surface = inputSurface;
            display = virtualDisplay;
            codec = null;
            inputSurface = null;
            virtualDisplay = null;
        }
        if (display != null) {
            try {
                display.release();
            } catch (Exception ignored) {
            }
        }
        releaseCodec(encoder, surface);
    }

    private void releaseCodec(MediaCodec encoder, Surface surface) {
        if (surface != null) {
            try {
                surface.release();
            } catch (Exception ignored) {
            }
        }
        if (encoder != null) {
            try {
                encoder.stop();
            } catch (Exception ignored) {
            }
            try {
                encoder.release();
            } catch (Exception ignored) {
            }
        }
    }

    private void closeSocket() {
        Socket current;
        synchronized (this) {
            current = socket;
            socket = null;
            out = null;
            in = null;
        }
        if (current != null) {
            disableTouch("连接已断开，车机触控已关闭");
            try {
                current.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void notifyState(String text) {
        if (listener != null) {
            listener.onState(text);
        }
    }

    /**
     * 把网络异常转换成用户能看懂的提示
     */
    private String describeError(Exception e) {
        if (e instanceof java.net.SocketTimeoutException) {
            return "连接超时：手机与车机可能不在同一 WiFi（" + host + ":" + PORT + "）";
        }
        if (e instanceof java.net.ConnectException) {
            return "无法连接 " + host + ":" + PORT + "：车机不可达或地址有误";
        }
        if (e instanceof java.net.UnknownHostException) {
            return "地址无效：" + host;
        }
        return "投屏失败：" + e.getClass().getSimpleName()
                + (e.getMessage() == null ? "" : "（" + e.getMessage() + "）");
    }

    private static byte[] toBytes(ByteBuffer buffer) {
        if (buffer == null) {
            return null;
        }
        ByteBuffer copy = buffer.duplicate();
        copy.rewind();
        byte[] data = new byte[copy.remaining()];
        copy.get(data);
        return data;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] merged = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, merged, a.length, b.length);
        return merged;
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }
}
