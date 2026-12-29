package cn.youth996.voicebridge;

import android.content.Context;
import android.util.Base64;
import android.util.Log;

import com.tananaev.adblib.AdbBase64;
import com.tananaev.adblib.AdbConnection;
import com.tananaev.adblib.AdbCrypto;
import com.tananaev.adblib.AdbStream;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 本地 ADB 客户端：通过 127.0.0.1:5555 执行 shell 命令。
 *
 * 无障碍绑定卡死后，普通应用无法让系统清掉卡住的绑定记录，
 * 只有 shell 的 am force-stop 才可以，所以这里直连本地 adbd。
 */
public final class LocalAdbClient {

    private static final String TAG = "LocalAdbClient";
    private static final String HOST = "127.0.0.1";
    private static final int PORT = 5555;
    private static final String KEY_PRIVATE = "adbkey";
    private static final String KEY_PUBLIC = "adbkey.pub";
    /** 单条命令最长等待时间，超时按已发出处理 */
    private static final long COMMAND_TIMEOUT_MS = 8000L;

    public interface Callback {
        /** @param success 是否连上并成功发出命令 */
        void onFinished(boolean success, String message);
    }

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();

    private LocalAdbClient() {
    }

    /** 后台连接本地 ADB 执行一条 shell 命令，可用 ; 与 & 组合成脚本 */
    public static void execute(Context context, final String command, final Callback callback) {
        final Context app = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            Socket socket = null;
            AdbConnection connection = null;
            AdbStream stream = null;
            try {
                socket = new Socket();
                socket.connect(new InetSocketAddress(HOST, PORT), 3000);
                socket.setSoTimeout(10000);
                connection = AdbConnection.create(socket, loadOrCreateCrypto(app));
                connection.connect();
                stream = connection.open("shell:" + command);
                StringBuilder output = new StringBuilder();
                long start = System.currentTimeMillis();
                while (System.currentTimeMillis() - start < COMMAND_TIMEOUT_MS) {
                    byte[] data = stream.read();
                    if (data == null) {
                        Thread.sleep(100L);
                        continue;
                    }
                    if (data.length > 0) {
                        output.append(new String(data));
                        break;
                    }
                }
                callback.onFinished(true, output.toString());
            } catch (Throwable e) {
                Log.w(TAG, "本地 ADB 执行失败: " + e);
                callback.onFinished(false, e == null ? "未知错误" : e.getMessage());
            } finally {
                try {
                    if (stream != null) {
                        stream.close();
                    }
                } catch (Throwable ignored) {
                }
                try {
                    if (connection != null) {
                        connection.close();
                    }
                } catch (Throwable ignored) {
                }
                try {
                    if (socket != null) {
                        socket.close();
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** 首次运行时生成 ADB 密钥对，之后复用；车机需已信任本应用的调试密钥 */
    private static AdbCrypto loadOrCreateCrypto(Context context) throws IOException {
        File privateKeyFile = new File(context.getFilesDir(), KEY_PRIVATE);
        File publicKeyFile = new File(context.getFilesDir(), KEY_PUBLIC);
        AdbBase64 base64 = data -> Base64.encodeToString(data, Base64.NO_WRAP);
        if (privateKeyFile.exists() && publicKeyFile.exists()) {
            try {
                return AdbCrypto.loadAdbKeyPair(base64, privateKeyFile, publicKeyFile);
            } catch (Exception e) {
                Log.w(TAG, "加载 ADB 密钥失败，重新生成: " + e.getMessage());
                privateKeyFile.delete();
                publicKeyFile.delete();
            }
        }
        AdbCrypto crypto;
        try {
            crypto = AdbCrypto.generateAdbKeyPair(base64);
        } catch (Exception e) {
            throw new IOException("无法生成 ADB 密钥", e);
        }
        try {
            crypto.saveAdbKeyPair(privateKeyFile, publicKeyFile);
        } catch (Exception e) {
            throw new IOException("无法保存 ADB 密钥", e);
        }
        return crypto;
    }
}
