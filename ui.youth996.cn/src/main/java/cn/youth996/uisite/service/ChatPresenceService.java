package cn.youth996.uisite.service;

import cn.youth996.uisite.dto.ChatUserView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 维护 WebSocket 连接、群组在线成员与消息广播。
 */
@Service
public class ChatPresenceService {

    private static final Logger log = LoggerFactory.getLogger(ChatPresenceService.class);

    private static final class SessionState {
        private final WebSocketSession session;
        private volatile ChatUserView user;
        private volatile Long roomId;

        private SessionState(WebSocketSession session, ChatUserView user) {
            this.session = session;
            this.user = user;
        }
    }

    private final Map<String, SessionState> sessions = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper;
    /** 机器人账号：没有 WebSocket 会话，但始终出现在在线成员列表里。 */
    private volatile ChatUserView botUser;

    public ChatPresenceService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void registerBot(ChatUserView bot) {
        this.botUser = bot;
    }

    public void register(WebSocketSession session, ChatUserView user) {
        sessions.put(session.getId(), new SessionState(session, user));
    }

    public ChatUserView userOf(WebSocketSession session) {
        SessionState state = sessions.get(session.getId());
        return state == null ? null : state.user;
    }

    /**
     * 刷新在线会话中缓存的用户信息（例如管理员修改标签后），保证在线成员列表使用最新数据。
     */
    public void refreshUser(ChatUserView user) {
        if (user == null) {
            return;
        }
        for (SessionState state : sessions.values()) {
            if (user.id().equals(state.user.id())) {
                state.user = user;
            }
        }
    }

    public Long roomOf(WebSocketSession session) {
        SessionState state = sessions.get(session.getId());
        return state == null ? null : state.roomId;
    }

    public void join(WebSocketSession session, Long roomId) {
        SessionState state = sessions.get(session.getId());
        if (state != null) {
            state.roomId = roomId;
        }
    }

    /**
     * 离开当前群组，返回离开前的群组 ID。
     */
    public Long leave(WebSocketSession session) {
        SessionState state = sessions.get(session.getId());
        if (state == null) {
            return null;
        }
        Long previous = state.roomId;
        state.roomId = null;
        return previous;
    }

    /**
     * 连接关闭时移除会话，返回关闭前所在群组 ID。
     */
    public Long remove(WebSocketSession session) {
        SessionState state = sessions.remove(session.getId());
        return state == null ? null : state.roomId;
    }

    public List<ChatUserView> members(Long roomId) {
        Map<Long, ChatUserView> unique = new LinkedHashMap<>();
        for (SessionState state : sessions.values()) {
            if (roomId.equals(state.roomId)) {
                unique.putIfAbsent(state.user.id(), state.user);
            }
        }
        ChatUserView bot = botUser;
        if (bot != null) {
            unique.putIfAbsent(bot.id(), bot);
        }
        List<ChatUserView> result = new ArrayList<>(unique.values());
        result.sort(Comparator.comparing(ChatUserView::nickname, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    public int onlineCount(Long roomId) {
        Set<Long> userIds = new HashSet<>();
        for (SessionState state : sessions.values()) {
            if (roomId.equals(state.roomId)) {
                userIds.add(state.user.id());
            }
        }
        ChatUserView bot = botUser;
        if (bot != null) {
            userIds.add(bot.id());
        }
        return userIds.size();
    }

    public void send(WebSocketSession session, Map<String, Object> payload) {
        sendText(session, toJson(payload));
    }

    public void broadcastRoom(Long roomId, Map<String, Object> payload) {
        String json = toJson(payload);
        for (SessionState state : sessions.values()) {
            if (roomId.equals(state.roomId)) {
                sendText(state.session, json);
            }
        }
    }

    public void broadcastRoomExcept(Long roomId, String excludedSessionId, Map<String, Object> payload) {
        String json = toJson(payload);
        for (SessionState state : sessions.values()) {
            if (roomId.equals(state.roomId) && !state.session.getId().equals(excludedSessionId)) {
                sendText(state.session, json);
            }
        }
    }

    public void broadcastAll(Map<String, Object> payload) {
        String json = toJson(payload);
        for (SessionState state : sessions.values()) {
            sendText(state.session, json);
        }
    }

    /**
     * 将指定用户的所有连接通知并断开，返回断开的连接数。
     */
    public int disconnectUser(Long userId, String reason) {
        if (userId == null) {
            return 0;
        }
        String message = reason == null || reason.isBlank() ? "账号已被封禁" : reason;
        Map<String, Object> event = Map.of("type", "BANNED", "message", message);
        int count = 0;
        for (SessionState state : sessions.values()) {
            if (!userId.equals(state.user.id())) {
                continue;
            }
            send(state.session, event);
            try {
                state.session.close(CloseStatus.POLICY_VIOLATION.withReason("账号已被封禁"));
            } catch (Exception ex) {
                log.debug("断开被封禁用户连接失败: {}", ex.getMessage());
            }
            count++;
        }
        return count;
    }

    private void sendText(WebSocketSession session, String json) {
        if (session == null || !session.isOpen()) {
            return;
        }
        try {
            synchronized (session) {
                if (session.isOpen()) {
                    session.sendMessage(new TextMessage(json));
                }
            }
        } catch (Exception ex) {
            log.debug("WebSocket 消息发送失败: {}", ex.getMessage());
        }
    }

    private String toJson(Map<String, Object> payload) {
        return objectMapper.writeValueAsString(payload);
    }
}
