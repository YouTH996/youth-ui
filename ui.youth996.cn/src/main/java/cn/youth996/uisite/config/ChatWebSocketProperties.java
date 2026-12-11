package cn.youth996.uisite.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 群聊 WebSocket 地址配置：路径注册到服务端，完整地址用于反向代理或独立域名场景。
 */
@Component
public class ChatWebSocketProperties {

    private final String path;
    private final String url;

    public ChatWebSocketProperties(@Value("${site.chat.websocket.path:/ws/chat}") String path,
                                   @Value("${site.chat.websocket.url:}") String url) {
        this.path = normalizePath(path);
        this.url = url == null ? "" : url.strip();
    }

    public String getPath() {
        return path;
    }

    public String getUrl() {
        return url;
    }

    private static String normalizePath(String path) {
        String value = path == null ? "" : path.strip();
        if (value.isEmpty()) {
            return "/ws/chat";
        }
        return value.startsWith("/") ? value : "/" + value;
    }
}
