package cn.youth996.uisite.web;

import cn.youth996.uisite.config.ChatHandshakeInterceptor;
import cn.youth996.uisite.dto.ChatMessageView;
import cn.youth996.uisite.dto.ChatUserView;
import cn.youth996.uisite.service.ChatAuthException;
import cn.youth996.uisite.service.ChatBotService;
import cn.youth996.uisite.service.ChatPresenceService;
import cn.youth996.uisite.service.ChatService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 群聊 WebSocket 处理器：加入群组、发送消息、撤回、输入状态与在线成员广播。
 */
@Component
public class ChatWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(ChatWebSocketHandler.class);

    private final ObjectMapper objectMapper;
    private final ChatService chatService;
    private final ChatPresenceService presenceService;
    private final ChatBotService chatBotService;
    /** 记录每个连接最近一次拍一拍时间，避免刷屏。 */
    private final Map<String, Long> lastNudgeAt = new ConcurrentHashMap<>();
    /** 记录每个群组最近一次机器人回答时间，避免连续 @ 时刷屏。 */
    private final Map<Long, Long> lastBotReplyAt = new ConcurrentHashMap<>();

    public ChatWebSocketHandler(ObjectMapper objectMapper,
                                ChatService chatService,
                                ChatPresenceService presenceService,
                                ChatBotService chatBotService) {
        this.objectMapper = objectMapper;
        this.chatService = chatService;
        this.presenceService = presenceService;
        this.chatBotService = chatBotService;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        ChatUserView user = (ChatUserView) session.getAttributes().get(ChatHandshakeInterceptor.ATTR_USER);
        if (user == null) {
            session.close(CloseStatus.NOT_ACCEPTABLE.withReason("身份验证失败"));
            return;
        }
        presenceService.register(session, user);
        Map<String, Object> connected = new LinkedHashMap<>();
        connected.put("type", "CONNECTED");
        connected.put("user", user);
        presenceService.send(session, connected);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        ChatUserView user = presenceService.userOf(session);
        if (user == null) {
            return;
        }
        Map<String, Object> payload = readPayload(message.getPayload(), session);
        if (payload == null) {
            return;
        }
        String type = stringValue(payload.get("type"));
        try {
            switch (type == null ? "" : type) {
                case "JOIN" -> handleJoin(session, payload);
                case "LEAVE" -> handleLeave(session);
                case "SEND_MESSAGE" -> handleSendMessage(session, user, payload);
                case "RECALL" -> handleRecall(user, payload);
                case "TYPING" -> handleTyping(session, user, payload);
                case "NUDGE" -> handleNudge(session, user, payload);
                case "PING" -> presenceService.send(session, Map.of("type", "PONG"));
                default -> sendError(session, "不支持的操作");
            }
        } catch (ChatAuthException | IllegalArgumentException | NoSuchElementException ex) {
            sendError(session, ex.getMessage());
        } catch (Exception ex) {
            log.warn("处理群聊消息失败: {}", ex.getMessage(), ex);
            sendError(session, "操作失败，请稍后重试");
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Long roomId = presenceService.remove(session);
        if (roomId != null) {
            broadcastRoomState(roomId);
            broadcastPresence(roomId);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("群聊连接异常: {}", exception.getMessage());
    }

    private void handleJoin(WebSocketSession session, Map<String, Object> payload) {
        Long roomId = longValue(payload.get("roomId"));
        if (roomId == null) {
            throw new IllegalArgumentException("缺少群组 ID");
        }
        Long previousRoomId = presenceService.roomOf(session);
        chatService.getRoomView(roomId);
        presenceService.join(session, roomId);
        if (previousRoomId != null && !previousRoomId.equals(roomId)) {
            broadcastRoomState(previousRoomId);
            broadcastPresence(previousRoomId);
        }
        broadcastRoomState(roomId);
        broadcastPresence(roomId);
    }

    private void handleLeave(WebSocketSession session) {
        Long roomId = presenceService.leave(session);
        if (roomId != null) {
            broadcastRoomState(roomId);
            broadcastPresence(roomId);
        }
    }

    private void handleSendMessage(WebSocketSession session, ChatUserView user, Map<String, Object> payload) {
        Long roomId = longValue(payload.get("roomId"));
        if (roomId == null) {
            throw new IllegalArgumentException("缺少群组 ID");
        }
        if (!Objects.equals(presenceService.roomOf(session), roomId)) {
            throw new IllegalArgumentException("请先进入该群组");
        }
        ChatMessageView view = chatService.sendMessage(
                user,
                roomId,
                stringValue(payload.get("contentType")),
                stringValue(payload.get("content")),
                longList(payload.get("mentionIds")),
                longValue(payload.get("quoteId"))
        );
        Map<String, Object> messageEvent = new LinkedHashMap<>();
        messageEvent.put("type", "MESSAGE");
        messageEvent.put("message", view);
        presenceService.broadcastRoom(roomId, messageEvent);

        presenceService.broadcastAll(activityEvent(view, ChatService.preview(view)));
        triggerBot(roomId, view);
    }

    /**
     * 文本里出现「@豆包」时异步请求机器人回答，同一群组 3 秒内只答一次。
     */
    private void triggerBot(Long roomId, ChatMessageView view) {
        if (!chatBotService.isEnabled() || !"TEXT".equals(view.contentType())
                || !chatBotService.shouldReply(view.content())) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = lastBotReplyAt.get(roomId);
        if (last != null && now - last < 3000) {
            return;
        }
        lastBotReplyAt.put(roomId, now);
        CompletableFuture.runAsync(() -> {
            try {
                List<ChatMessageView> history = chatService.listMessages(roomId, null, 8);
                chatService.sendBotMessage(roomId, chatBotService.reply(history));
            } catch (RuntimeException ex) {
                log.warn("doubao reply failed: {}", ex.getMessage());
            }
        });
    }

    private void handleRecall(ChatUserView user, Map<String, Object> payload) {
        Long messageId = longValue(payload.get("messageId"));
        ChatMessageView view = chatService.recallMessage(user, messageId);

        Map<String, Object> recallEvent = new LinkedHashMap<>();
        recallEvent.put("type", "MESSAGE_RECALLED");
        recallEvent.put("roomId", view.roomId());
        recallEvent.put("messageId", view.id());
        recallEvent.put("nickname", user.nickname());
        presenceService.broadcastRoom(view.roomId(), recallEvent);

        presenceService.broadcastAll(activityEvent(view, "消息已撤回"));
    }

    /**
     * 拍一拍：只广播给当前群组在线成员，不落库；同一连接 3 秒内只允许一次。
     */
    private void handleNudge(WebSocketSession session, ChatUserView user, Map<String, Object> payload) {
        Long roomId = longValue(payload.get("roomId"));
        Long targetUserId = longValue(payload.get("targetUserId"));
        if (roomId == null || targetUserId == null
                || !Objects.equals(presenceService.roomOf(session), roomId)
                || targetUserId.equals(user.id())) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = lastNudgeAt.get(session.getId());
        if (last != null && now - last < 3000) {
            return;
        }
        lastNudgeAt.put(session.getId(), now);

        ChatUserView target = presenceService.members(roomId).stream()
                .filter(member -> targetUserId.equals(member.id()))
                .findFirst()
                .orElse(null);
        if (target == null) {
            return;
        }
        Map<String, Object> nudge = new LinkedHashMap<>();
        nudge.put("type", "NUDGE");
        nudge.put("roomId", roomId);
        nudge.put("fromUserId", user.id());
        nudge.put("fromNickname", user.nickname());
        nudge.put("toUserId", target.id());
        nudge.put("toNickname", target.nickname());
        presenceService.broadcastRoom(roomId, nudge);
    }

    private void handleTyping(WebSocketSession session, ChatUserView user, Map<String, Object> payload) {
        Long roomId = longValue(payload.get("roomId"));
        if (roomId == null || !Objects.equals(presenceService.roomOf(session), roomId)) {
            return;
        }
        Map<String, Object> typingEvent = new LinkedHashMap<>();
        typingEvent.put("type", "TYPING");
        typingEvent.put("roomId", roomId);
        typingEvent.put("userId", user.id());
        typingEvent.put("nickname", user.nickname());
        presenceService.broadcastRoomExcept(roomId, session.getId(), typingEvent);
    }

    private Map<String, Object> activityEvent(ChatMessageView view, String preview) {
        Map<String, Object> activity = new LinkedHashMap<>();
        activity.put("type", "ROOM_ACTIVITY");
        activity.put("roomId", view.roomId());
        activity.put("messageId", view.id());
        activity.put("userId", view.userId());
        activity.put("nickname", view.nickname());
        activity.put("preview", preview);
        activity.put("createdAt", view.createdAt());
        return activity;
    }

    private void broadcastRoomState(Long roomId) {
        List<ChatUserView> members = presenceService.members(roomId);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("type", "ROOM_STATE");
        state.put("roomId", roomId);
        state.put("onlineCount", members.size());
        state.put("members", members);
        presenceService.broadcastRoom(roomId, state);
    }

    private void broadcastPresence(Long roomId) {
        Map<String, Object> presence = new LinkedHashMap<>();
        presence.put("type", "ROOM_PRESENCE");
        presence.put("roomId", roomId);
        presence.put("onlineCount", presenceService.onlineCount(roomId));
        presenceService.broadcastAll(presence);
    }

    private Map<String, Object> readPayload(String text, WebSocketSession session) {
        try {
            return objectMapper.readValue(text, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception ex) {
            sendError(session, "消息格式不正确");
            return null;
        }
    }

    private void sendError(WebSocketSession session, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("type", "ERROR");
        error.put("message", message == null ? "操作失败" : message);
        presenceService.send(session, error);
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static List<Long> longList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (Object item : list) {
            Long id = longValue(item);
            if (id != null) {
                ids.add(id);
            }
        }
        return ids;
    }
}
