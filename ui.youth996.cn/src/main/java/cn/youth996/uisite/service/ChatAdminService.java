package cn.youth996.uisite.service;

import cn.youth996.uisite.domain.ChatMessage;
import cn.youth996.uisite.domain.ChatUser;
import cn.youth996.uisite.dto.AdminChatMessagePage;
import cn.youth996.uisite.dto.AdminChatMessageView;
import cn.youth996.uisite.dto.AdminChatUserPage;
import cn.youth996.uisite.dto.AdminChatUserView;
import cn.youth996.uisite.dto.ChatUserView;
import cn.youth996.uisite.repository.ChatMessageRepository;
import cn.youth996.uisite.repository.ChatRoomRepository;
import cn.youth996.uisite.repository.ChatUserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * 管理后台群聊消息查询与删除。
 */
@Service
public class ChatAdminService {

    private static final Logger log = LoggerFactory.getLogger(ChatAdminService.class);

    private final ChatMessageRepository messageRepository;
    private final ChatRoomRepository roomRepository;
    private final ChatUserRepository userRepository;
    private final ChatPresenceService presenceService;

    public ChatAdminService(ChatMessageRepository messageRepository,
                            ChatRoomRepository roomRepository,
                            ChatUserRepository userRepository,
                            ChatPresenceService presenceService) {
        this.messageRepository = messageRepository;
        this.roomRepository = roomRepository;
        this.userRepository = userRepository;
        this.presenceService = presenceService;
    }

    @Transactional(readOnly = true)
    public AdminChatMessagePage listMessages(Long roomId, String keyword, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        String query = keyword == null ? "" : keyword.strip();
        Page<ChatMessage> result = messageRepository.searchForAdmin(
                roomId == null || roomId <= 0 ? null : roomId,
                query.isEmpty() ? null : query,
                PageRequest.of(safePage, safeSize));
        Map<Long, String> roomNames = new HashMap<>();
        roomRepository.findAll().forEach(room -> roomNames.put(room.getId(), room.getName()));
        List<AdminChatMessageView> items = result.getContent().stream()
                .map(message -> new AdminChatMessageView(
                        message.getId(),
                        message.getRoomId(),
                        roomNames.getOrDefault(message.getRoomId(), "未知群组"),
                        message.getUserId(),
                        message.getNickname(),
                        message.getAvatarColor(),
                        message.getAvatarUrl(),
                        message.getContentType(),
                        message.getContent(),
                        message.isRecalled(),
                        message.getCreatedAt().toString()
                ))
                .toList();
        return new AdminChatMessagePage(items, result.getTotalElements(), result.getNumber(),
                result.getSize(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public AdminChatUserPage listUsers(String keyword, Boolean banned, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        String query = keyword == null ? "" : keyword.strip();
        Page<ChatUser> result = userRepository.searchForAdmin(
                query.isEmpty() ? null : query,
                banned,
                PageRequest.of(safePage, safeSize));
        List<AdminChatUserView> items = result.getContent().stream()
                .map(this::toUserView)
                .toList();
        return new AdminChatUserPage(items, result.getTotalElements(), result.getNumber(),
                result.getSize(), result.getTotalPages());
    }

    @Transactional
    public void banUser(Long userId, String reason) {
        ChatUser user = userRepository.findById(userId)
                .orElseThrow(() -> new NoSuchElementException("用户不存在"));
        String normalized = reason == null ? "" : reason.strip();
        if (normalized.length() > 200) {
            normalized = normalized.substring(0, 200);
        }
        if (normalized.isEmpty()) {
            normalized = "管理员封禁";
        }
        user.setBanned(true);
        user.setBannedAt(Instant.now());
        user.setBanReason(normalized);
        userRepository.save(user);
        int closed = presenceService.disconnectUser(userId, "账号已被封禁：" + normalized);
        log.info("admin banned user {}, reason={}, closedSessions={}", userId, normalized, closed);
    }

    @Transactional
    public void unbanUser(Long userId) {
        ChatUser user = userRepository.findById(userId)
                .orElseThrow(() -> new NoSuchElementException("用户不存在"));
        user.setBanned(false);
        user.setBannedAt(null);
        user.setBanReason(null);
        userRepository.save(user);
        log.info("admin unbanned user {}", userId);
    }

    /**
     * 为用户分配身份标签（例如「开发者」），传空字符串表示清除。
     */
    @Transactional
    public ChatUserView updateTag(Long userId, String rawTag) {
        ChatUser user = userRepository.findById(userId)
                .orElseThrow(() -> new NoSuchElementException("用户不存在"));
        String tag = rawTag == null ? "" : rawTag.strip();
        if (tag.length() > 16) {
            tag = tag.substring(0, 16);
        }
        user.setTag(tag.isEmpty() ? null : tag);
        userRepository.save(user);
        ChatUserView view = ChatUserView.from(user);
        presenceService.refreshUser(view);
        presenceService.broadcastAll(Map.of("type", "USER_UPDATED", "user", view));
        log.info("admin set tag of user {} to {}", userId, tag);
        return view;
    }

    private AdminChatUserView toUserView(ChatUser user) {
        return new AdminChatUserView(
                user.getId(),
                user.getNickname(),
                user.getAvatarColor(),
                user.getAvatarUrl(),
                user.getOpenId() == null,
                mask(user.getOpenId()),
                mask(user.getGuestIpHash()),
                user.getTag() == null ? "" : user.getTag(),
                user.isBanned(),
                user.getBanReason(),
                user.getCreatedAt().toString(),
                user.getLastActiveAt().toString()
        );
    }

    private static String mask(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        if (value.length() <= 8) {
            return value;
        }
        return value.substring(0, 4) + "****" + value.substring(value.length() - 4);
    }

    @Transactional
    public void deleteMessage(Long messageId) {
        ChatMessage message = messageRepository.findById(messageId)
                .orElseThrow(() -> new NoSuchElementException("消息不存在或已被删除"));
        Long roomId = message.getRoomId();
        messageRepository.delete(message);

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "MESSAGE_DELETED");
        event.put("roomId", roomId);
        event.put("messageId", messageId);
        presenceService.broadcastAll(event);
        log.info("admin deleted chat message {} in room {}", messageId, roomId);
    }
}
