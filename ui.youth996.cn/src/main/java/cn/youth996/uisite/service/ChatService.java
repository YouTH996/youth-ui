package cn.youth996.uisite.service;

import cn.youth996.uisite.domain.ChatMessage;
import cn.youth996.uisite.domain.ChatRoom;
import cn.youth996.uisite.domain.ChatUser;
import cn.youth996.uisite.dto.ChatCreateRoomRequest;
import cn.youth996.uisite.dto.ChatLoginResponse;
import cn.youth996.uisite.dto.ChatMessageView;
import cn.youth996.uisite.dto.ChatRoomView;
import cn.youth996.uisite.dto.ChatUserView;
import cn.youth996.uisite.repository.ChatMessageRepository;
import cn.youth996.uisite.repository.ChatRoomRepository;
import cn.youth996.uisite.repository.ChatUserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class ChatService {

    private static final int MAX_TEXT_LENGTH = 1000;
    private static final int PREVIEW_LENGTH = 40;
    private static final Duration RECALL_WINDOW = Duration.ofMinutes(2);
    private static final Pattern MENTION_PATTERN = Pattern.compile("@([\\p{L}\\p{N}_-]{1,16})");
    private static final String[] AVATAR_COLORS = {
            "#43e6ff", "#ffb457", "#7c9cff", "#4ade80", "#ff8fab",
            "#c084fc", "#facc15", "#38bdf8", "#fb923c", "#2dd4bf"
    };

    private final ChatUserRepository userRepository;
    private final ChatRoomRepository roomRepository;
    private final ChatMessageRepository messageRepository;
    private final ChatPresenceService presenceService;
    private final ChatModerationService moderationService;
    private final ObjectMapper objectMapper;

    private static final String BOT_OPEN_ID = "bot:doubao";

    @Value("${site.chat.bot.name:豆包}")
    private String botName;

    public ChatService(ChatUserRepository userRepository,
                       ChatRoomRepository roomRepository,
                       ChatMessageRepository messageRepository,
                       ChatPresenceService presenceService,
                       ChatModerationService moderationService,
                       ObjectMapper objectMapper) {
        this.userRepository = userRepository;
        this.roomRepository = roomRepository;
        this.messageRepository = messageRepository;
        this.presenceService = presenceService;
        this.moderationService = moderationService;
        this.objectMapper = objectMapper;
    }

    /**
     * 使用微信身份登录：同一 openId 复用同一账号与 token，昵称与头像以最近一次授权为准。
     */
    @Transactional
    public ChatLoginResponse loginWithWechat(String openId, String unionId, String rawNickname, String rawAvatarUrl) {
        return loginWithOpenId(openId, unionId, rawNickname, rawAvatarUrl, "微信用户");
    }

    /**
     * 使用 QQ 身份登录：同一 openId 复用同一账号与 token。
     */
    @Transactional
    public ChatLoginResponse loginWithQq(String openId, String rawNickname, String rawAvatarUrl) {
        return loginWithOpenId(openId, null, rawNickname, rawAvatarUrl, "QQ用户");
    }

    private ChatLoginResponse loginWithOpenId(String openId, String unionId, String rawNickname,
                                              String rawAvatarUrl, String nicknamePrefix) {
        if (openId == null || openId.isBlank()) {
            throw new IllegalArgumentException("登录身份信息不完整");
        }
        String nickname = moderationService.mask(normalizeNickname(rawNickname, openId, nicknamePrefix));
        ChatUser user = userRepository.findByOpenId(openId).orElse(null);
        if (user != null && user.isBanned()) {
            throw new ChatBannedException("账号已被封禁：" + bannedReason(user));
        }
        if (user == null) {
            user = new ChatUser();
            user.setOpenId(openId);
            user.setToken(UUID.randomUUID().toString().replace("-", ""));
        }
        user.setUnionId(unionId);
        user.setNickname(nickname);
        user.setAvatarColor(avatarColor(nickname));
        user.setAvatarUrl(normalizeAvatarUrl(rawAvatarUrl));
        user.setLastActiveAt(Instant.now());
        userRepository.save(user);
        return new ChatLoginResponse(user.getToken(), ChatUserView.from(user));
    }

    /**
     * 游客身份：优先复用 token，其次复用同一设备（IP + User-Agent 摘要）的既有身份，
     * 避免浏览器本地存储被清空后每次进入都变成新用户。
     */
    @Transactional
    public ChatLoginResponse loginAsGuest(String ipHash, String deviceHash, String token) {
        ChatUser existing = findByToken(token);
        if (existing != null) {
            if (existing.isBanned()) {
                throw new ChatBannedException("账号已被封禁：" + bannedReason(existing));
            }
            existing.setLastActiveAt(Instant.now());
            if (existing.getOpenId() == null) {
                existing.setGuestIpHash(ipHash);
                existing.setGuestDeviceHash(deviceHash);
            }
            userRepository.save(existing);
            return new ChatLoginResponse(existing.getToken(), ChatUserView.from(existing));
        }
        ChatUser bound = findBoundGuest(deviceHash);
        if (bound != null) {
            if (bound.isBanned()) {
                throw new ChatBannedException("账号已被封禁：" + bannedReason(bound));
            }
            bound.setGuestIpHash(ipHash);
            bound.setLastActiveAt(Instant.now());
            userRepository.save(bound);
            return new ChatLoginResponse(bound.getToken(), ChatUserView.from(bound));
        }
        if (ipHash != null && !ipHash.isBlank() && userRepository.existsByGuestIpHashAndBannedTrue(ipHash)) {
            throw new ChatBannedException("当前网络已被限制，无法创建新的游客身份");
        }
        ChatUser user = new ChatUser();
        user.setNickname(uniqueGuestNickname());
        user.setToken(UUID.randomUUID().toString().replace("-", ""));
        user.setAvatarColor(avatarColor(user.getNickname()));
        user.setGuestIpHash(ipHash);
        user.setGuestDeviceHash(deviceHash);
        userRepository.save(user);
        return new ChatLoginResponse(user.getToken(), ChatUserView.from(user));
    }

    private ChatUser findBoundGuest(String deviceHash) {
        if (deviceHash == null || deviceHash.isBlank()) {
            return null;
        }
        return userRepository.findFirstByGuestDeviceHashOrderByLastActiveAtDesc(deviceHash).orElse(null);
    }

    public ChatUser findByToken(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        return userRepository.findByToken(token.strip()).orElse(null);
    }

    @Transactional(readOnly = true)
    public ChatUser requireUser(String token) {
        ChatUser user = findByToken(token);
        if (user == null) {
            throw new ChatAuthException("登录状态已失效，请重新进入群聊");
        }
        if (user.isBanned()) {
            throw new ChatBannedException("账号已被封禁：" + bannedReason(user));
        }
        return user;
    }

    /**
     * 修改昵称：游客默认为「访客XXXX」，允许自行修改；历史消息里的昵称与配色快照一并更新。
     */
    @Transactional
    public ChatUserView updateNickname(String token, String rawNickname) {
        ChatUser user = requireUser(token);
        String nickname = validateNickname(rawNickname);
        if (moderationService.contains(nickname)) {
            throw new IllegalArgumentException("昵称包含违禁词，请换一个");
        }
        user.setNickname(nickname);
        user.setAvatarColor(avatarColor(nickname));
        userRepository.save(user);
        messageRepository.updateAuthorProfile(user.getId(), nickname, user.getAvatarColor());
        ChatUserView view = ChatUserView.from(user);
        presenceService.refreshUser(view);
        presenceService.broadcastAll(Map.of("type", "USER_UPDATED", "user", view));
        return view;
    }

    /**
     * 更新头像地址（上传或网络拉取后的本地地址），并同步在线状态。
     */
    @Transactional
    public ChatUserView updateAvatar(String token, String avatarUrl) {
        ChatUser user = requireUser(token);
        String value = avatarUrl == null ? "" : avatarUrl.strip();
        user.setAvatarUrl(value.isEmpty() ? null : value);
        userRepository.save(user);
        ChatUserView view = ChatUserView.from(user);
        presenceService.refreshUser(view);
        presenceService.broadcastAll(Map.of("type", "USER_UPDATED", "user", view));
        return view;
    }

    /**
     * 机器人账号：复用同一 openId，在群聊里以普通用户身份展示。
     */
    @Transactional
    public ChatUser ensureBotUser() {
        ChatUser bot = userRepository.findByOpenId(BOT_OPEN_ID).orElseGet(() -> {
            ChatUser created = new ChatUser();
            created.setOpenId(BOT_OPEN_ID);
            created.setToken("bot-" + UUID.randomUUID().toString().replace("-", ""));
            created.setNickname(botName);
            created.setAvatarColor("#7c9cff");
            created.setTag("AI");
            created.setLastActiveAt(Instant.now());
            return userRepository.save(created);
        });
        // 机器人没有 WS 会话，注册后始终显示在在线成员列表中
        presenceService.registerBot(ChatUserView.from(bot));
        return bot;
    }

    /**
     * 机器人回帖：落库后广播消息与群聊活动，让在线用户即时看到。
     */
    @Transactional
    public ChatMessageView sendBotMessage(Long roomId, String rawContent) {
        getRoom(roomId);
        String content = rawContent == null ? "" : rawContent.strip();
        if (content.isEmpty()) {
            return null;
        }
        if (content.length() > MAX_TEXT_LENGTH) {
            content = content.substring(0, MAX_TEXT_LENGTH);
        }
        ChatUser bot = ensureBotUser();
        ChatMessage message = new ChatMessage();
        message.setRoomId(roomId);
        message.setUserId(bot.getId());
        message.setNickname(bot.getNickname());
        message.setAvatarColor(bot.getAvatarColor());
        message.setAvatarUrl(bot.getAvatarUrl());
        message.setContentType("TEXT");
        message.setContent(moderationService.mask(content));
        messageRepository.save(message);

        ChatMessageView view = toMessageView(message);
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "MESSAGE");
        event.put("message", view);
        presenceService.broadcastRoom(roomId, event);

        Map<String, Object> activity = new LinkedHashMap<>();
        activity.put("type", "ROOM_ACTIVITY");
        activity.put("roomId", roomId);
        activity.put("messageId", view.id());
        activity.put("userId", view.userId());
        activity.put("nickname", view.nickname());
        activity.put("preview", preview(view));
        activity.put("createdAt", view.createdAt());
        presenceService.broadcastAll(activity);
        return view;
    }

    private static String validateNickname(String rawNickname) {
        String nickname = rawNickname == null ? "" : rawNickname
                .replace("@", "")
                .replaceAll("[\\r\\n\\t]", " ")
                .replaceAll("\\s{2,}", " ")
                .strip();
        int length = nickname.codePointCount(0, nickname.length());
        if (length < 2) {
            throw new IllegalArgumentException("昵称至少 2 个字符");
        }
        if (length > 20) {
            throw new IllegalArgumentException("昵称最多 20 个字符");
        }
        return nickname;
    }

    private static String bannedReason(ChatUser user) {
        String reason = user.getBanReason();
        return reason == null || reason.isBlank() ? "请联系管理员" : reason;
    }

    @Transactional(readOnly = true)
    public List<ChatRoomView> listRooms() {
        return roomRepository.findAllByOrderBySortOrderAscIdAsc().stream()
                .map(this::toRoomView)
                .toList();
    }

    @Transactional(readOnly = true)
    public ChatRoomView getRoomView(Long roomId) {
        return toRoomView(getRoom(roomId));
    }

    @Transactional(readOnly = true)
    public ChatRoom getRoom(Long roomId) {
        if (roomId == null) {
            throw new IllegalArgumentException("缺少群组 ID");
        }
        return roomRepository.findById(roomId)
                .orElseThrow(() -> new NoSuchElementException("群组不存在或已被删除"));
    }

    @Transactional
    public ChatRoomView createRoom(ChatUserView user, ChatCreateRoomRequest request) {
        String name = request.name() == null ? "" : request.name().strip();
        if (name.length() < 2 || name.length() > 20) {
            throw new IllegalArgumentException("群组名称需在 2-20 个字符之间");
        }
        if (moderationService.contains(name)
                || moderationService.contains(request.description())
                || moderationService.contains(request.announcement())) {
            throw new IllegalArgumentException("群组名称或简介包含违禁词，请修改后重试");
        }
        ChatRoom room = new ChatRoom();
        room.setName(name);
        room.setDescription(trimTo(request.description(), 80));
        room.setAnnouncement(trimTo(request.announcement(), 200));
        room.setOwnerId(user.id());
        room.setSortOrder((int) Math.min(Integer.MAX_VALUE, roomRepository.count() * 10 + 10));
        roomRepository.save(room);
        return toRoomView(room);
    }

    @Transactional(readOnly = true)
    public List<ChatMessageView> listMessages(Long roomId, Long beforeId, int limit) {
        getRoom(roomId);
        int size = Math.min(Math.max(limit, 1), 100);
        Pageable pageable = PageRequest.of(0, size);
        List<ChatMessage> messages = (beforeId == null || beforeId <= 0)
                ? messageRepository.findByRoomIdOrderByIdDesc(roomId, pageable)
                : messageRepository.findByRoomIdAndIdLessThanOrderByIdDesc(roomId, beforeId, pageable);
        List<ChatMessage> ordered = new ArrayList<>(messages);
        Collections.reverse(ordered);
        return toMessageViews(ordered);
    }

    @Transactional
    public ChatMessageView sendMessage(ChatUserView user, Long roomId, String contentType, String rawContent,
                                       List<Long> requestedMentionIds, Long quoteId) {
        ChatRoom room = getRoom(roomId);
        String type = contentType == null ? "TEXT" : contentType.toUpperCase(Locale.ROOT);
        String content;
        if ("IMAGE".equals(type)) {
            if (rawContent == null || !rawContent.startsWith("/uploads/chat/")) {
                throw new IllegalArgumentException("图片地址不正确");
            }
            content = rawContent.strip();
        } else if ("TEXT".equals(type)) {
            content = rawContent == null ? "" : rawContent.strip();
            if (content.isEmpty()) {
                throw new IllegalArgumentException("消息不能为空");
            }
            if (content.length() > MAX_TEXT_LENGTH) {
                throw new IllegalArgumentException("消息最多 " + MAX_TEXT_LENGTH + " 个字符");
            }
        } else if ("FILE".equals(type)) {
            content = normalizeFileContent(rawContent);
        } else {
            throw new IllegalArgumentException("不支持的消息类型");
        }

        List<Long> mentionIds = "TEXT".equals(type) ? resolveMentions(content, requestedMentionIds) : List.of();
        // 先解析 @ 再过滤违禁词，避免过滤影响提及识别
        if ("TEXT".equals(type)) {
            content = moderationService.mask(content);
        }

        ChatMessage message = new ChatMessage();
        message.setRoomId(room.getId());
        message.setUserId(user.id());
        message.setNickname(user.nickname());
        message.setAvatarColor(user.avatarColor());
        message.setAvatarUrl(user.avatarUrl());
        message.setContentType(type);
        message.setContent(content);
        message.setMentionIds(joinIds(mentionIds));
        ChatMessage quoted = resolveQuotedMessage(room.getId(), quoteId);
        if (quoted != null) {
            message.setQuoteId(quoted.getId());
            message.setQuoteNickname(quoted.getNickname());
            message.setQuotePreview(quotePreview(quoted));
        }
        messageRepository.save(message);
        return toMessageView(message);
    }

    private ChatMessage resolveQuotedMessage(Long roomId, Long quoteId) {
        if (quoteId == null) {
            return null;
        }
        ChatMessage quoted = messageRepository.findById(quoteId).orElse(null);
        if (quoted == null || quoted.isRecalled() || !roomId.equals(quoted.getRoomId())) {
            return null;
        }
        return quoted;
    }

    private static String quotePreview(ChatMessage message) {
        String type = message.getContentType();
        if ("IMAGE".equals(type)) {
            return "[图片]";
        }
        if ("FILE".equals(type)) {
            return "[文件]";
        }
        String content = message.getContent() == null ? "" : message.getContent().strip();
        content = content.replaceAll("\\s+", " ");
        return content.length() > 60 ? content.substring(0, 60) + "…" : content;
    }

    /**
     * 提及候选用户：供前端 @ 联想使用，包含不在线的用户。
     */
    @Transactional(readOnly = true)
    public List<ChatUserView> searchMentionableUsers(String keyword) {
        String query = keyword == null ? "" : keyword.strip();
        return userRepository.searchMentionable(query, PageRequest.of(0, 8)).stream()
                .map(ChatUserView::from)
                .toList();
    }

    @Transactional
    public ChatMessageView recallMessage(ChatUserView user, Long messageId) {
        if (messageId == null) {
            throw new IllegalArgumentException("缺少消息 ID");
        }
        ChatMessage message = messageRepository.findById(messageId)
                .orElseThrow(() -> new NoSuchElementException("消息不存在或已被删除"));
        if (!Objects.equals(message.getUserId(), user.id())) {
            throw new IllegalArgumentException("只能撤回自己发送的消息");
        }
        if (message.isRecalled()) {
            throw new IllegalArgumentException("消息已撤回");
        }
        if (Duration.between(message.getCreatedAt(), Instant.now()).compareTo(RECALL_WINDOW) > 0) {
            throw new IllegalArgumentException("发送超过 2 分钟的消息无法撤回");
        }
        message.setRecalled(true);
        message.setContent("");
        messageRepository.save(message);
        return toMessageView(message);
    }

    private String normalizeFileContent(String rawContent) {
        if (rawContent == null || rawContent.isBlank()) {
            throw new IllegalArgumentException("文件信息不能为空");
        }
        Map<String, Object> payload;
        try {
            payload = objectMapper.readValue(rawContent, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception ex) {
            throw new IllegalArgumentException("文件信息格式不正确");
        }
        String url = payload.get("url") == null ? "" : String.valueOf(payload.get("url")).strip();
        String prefix = "/api/chat/files/";
        if (!url.startsWith(prefix)) {
            throw new IllegalArgumentException("文件地址不正确");
        }
        String filename = url.substring(prefix.length());
        if (!filename.matches("[A-Za-z0-9._-]{1,80}")) {
            throw new IllegalArgumentException("文件地址不正确");
        }
        String name = payload.get("name") == null ? "文件" : String.valueOf(payload.get("name")).strip();
        if (name.isEmpty()) {
            name = "文件";
        }
        if (name.length() > 120) {
            name = name.substring(0, 120);
        }
        long size = 0;
        Object sizeValue = payload.get("size");
        if (sizeValue instanceof Number number) {
            size = number.longValue();
        } else if (sizeValue != null) {
            try {
                size = Long.parseLong(String.valueOf(sizeValue));
            } catch (NumberFormatException ignored) {
                size = 0;
            }
        }
        if (size < 0 || size > 100L * 1024 * 1024) {
            throw new IllegalArgumentException("文件大小不正确");
        }
        Map<String, Object> normalized = new LinkedHashMap<>();
        normalized.put("url", url);
        normalized.put("name", name);
        normalized.put("size", size);
        try {
            return objectMapper.writeValueAsString(normalized);
        } catch (Exception ex) {
            throw new IllegalArgumentException("文件信息格式不正确");
        }
    }

    public static List<String> extractMentions(String content) {
        if (content == null || content.isEmpty()) {
            return List.of();
        }
        Set<String> mentions = new LinkedHashSet<>();
        Matcher matcher = MENTION_PATTERN.matcher(content);
        while (matcher.find()) {
            mentions.add(matcher.group(1));
        }
        return new ArrayList<>(mentions);
    }

    public static String preview(ChatMessageView message) {
        if (message.recalled()) {
            return "消息已撤回";
        }
        if ("IMAGE".equals(message.contentType())) {
            return "[图片]";
        }
        if ("FILE".equals(message.contentType())) {
            return "[文件]";
        }
        String text = message.content() == null ? "" : message.content().replaceAll("\\s+", " ").strip();
        return text.length() > PREVIEW_LENGTH ? text.substring(0, PREVIEW_LENGTH) + "…" : text;
    }

    private ChatRoomView toRoomView(ChatRoom room) {
        ChatMessage last = messageRepository.findFirstByRoomIdOrderByIdDesc(room.getId()).orElse(null);
        String preview = "";
        String lastNickname = "";
        String lastAt = "";
        if (last != null) {
            if (last.isRecalled()) {
                preview = "消息已撤回";
            } else if ("IMAGE".equals(last.getContentType())) {
                preview = "[图片]";
            } else if ("FILE".equals(last.getContentType())) {
                preview = "[文件]";
            } else {
                String text = last.getContent() == null ? "" : last.getContent().replaceAll("\\s+", " ").strip();
                preview = text.length() > PREVIEW_LENGTH ? text.substring(0, PREVIEW_LENGTH) + "…" : text;
            }
            lastNickname = last.getNickname();
            lastAt = last.getCreatedAt().toString();
        }
        return new ChatRoomView(
                room.getId(),
                room.getName(),
                nullable(room.getDescription()),
                nullable(room.getAnnouncement()),
                presenceService.onlineCount(room.getId()),
                messageRepository.countByRoomId(room.getId()),
                preview,
                lastNickname,
                lastAt
        );
    }

    private ChatMessageView toMessageView(ChatMessage message) {
        return toMessageViews(List.of(message)).get(0);
    }

    private List<ChatMessageView> toMessageViews(List<ChatMessage> messages) {
        Set<Long> userIds = new LinkedHashSet<>();
        for (ChatMessage message : messages) {
            userIds.add(message.getUserId());
            userIds.addAll(parseIds(message.getMentionIds()));
        }
        Map<Long, ChatUser> users = new LinkedHashMap<>();
        userRepository.findAllById(userIds).forEach(user -> users.put(user.getId(), user));
        List<ChatMessageView> views = new ArrayList<>(messages.size());
        for (ChatMessage message : messages) {
            views.add(toMessageView(message, users));
        }
        return views;
    }

    private ChatMessageView toMessageView(ChatMessage message, Map<Long, ChatUser> users) {
        boolean recalled = message.isRecalled();
        boolean textMessage = "TEXT".equals(message.getContentType());
        ChatUser author = users.get(message.getUserId());
        String tag = author == null || author.getTag() == null ? "" : author.getTag();
        String avatarUrl = author == null ? message.getAvatarUrl() : author.getAvatarUrl();
        String avatarColor = author == null || author.getAvatarColor() == null
                ? message.getAvatarColor() : author.getAvatarColor();
        List<Long> mentionIds = (recalled || !textMessage) ? List.of() : parseIds(message.getMentionIds());
        List<String> mentions = new ArrayList<>();
        if (!recalled && textMessage) {
            if (!mentionIds.isEmpty()) {
                for (Long mentionId : mentionIds) {
                    ChatUser mentioned = users.get(mentionId);
                    if (mentioned != null) {
                        mentions.add(mentioned.getNickname());
                    }
                }
            } else {
                mentions.addAll(extractMentions(message.getContent()));
            }
        }
        return new ChatMessageView(
                message.getId(),
                message.getRoomId(),
                message.getUserId(),
                message.getNickname(),
                avatarColor,
                avatarUrl,
                tag,
                message.getContentType(),
                recalled ? "" : nullable(message.getContent()),
                recalled,
                mentions,
                mentionIds,
                message.getQuoteId(),
                message.getQuoteNickname(),
                recalled ? "" : nullable(message.getQuotePreview()),
                message.getCreatedAt().toString()
        );
    }

    /**
     * 优先使用前端选中的用户 ID，其次按昵称解析正文中的 @ 文本。
     */
    private List<Long> resolveMentions(String content, List<Long> requestedMentionIds) {
        Set<Long> ids = new LinkedHashSet<>();
        if (requestedMentionIds != null) {
            for (Long id : requestedMentionIds) {
                if (id == null) {
                    continue;
                }
                userRepository.findById(id)
                        .filter(user -> !user.isBanned())
                        .ifPresent(user -> ids.add(user.getId()));
            }
        }
        if (ids.isEmpty()) {
            for (String nickname : extractMentions(content)) {
                userRepository.findFirstByNicknameIgnoreCase(nickname).ifPresent(user -> ids.add(user.getId()));
            }
        }
        return new ArrayList<>(ids);
    }

    private static String joinIds(List<Long> ids) {
        if (ids.isEmpty()) {
            return null;
        }
        StringBuilder builder = new StringBuilder();
        for (Long id : ids) {
            if (builder.length() > 0) {
                builder.append(',');
            }
            builder.append(id);
        }
        return builder.length() > 255 ? builder.substring(0, 255) : builder.toString();
    }

    private static List<Long> parseIds(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (String part : value.split(",")) {
            try {
                ids.add(Long.parseLong(part.strip()));
            } catch (NumberFormatException ignored) {
                // 忽略非法 ID
            }
        }
        return ids;
    }

    private static String trimTo(String value, int max) {
        if (value == null) {
            return "";
        }
        String trimmed = value.strip();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }

    private static String nullable(String value) {
        return value == null ? "" : value;
    }

    private static String avatarColor(String nickname) {
        return AVATAR_COLORS[Math.floorMod(nickname.hashCode(), AVATAR_COLORS.length)];
    }

    private String uniqueGuestNickname() {
        for (int i = 0; i < 20; i++) {
            String candidate = "访客" + (1000 + ThreadLocalRandom.current().nextInt(9000));
            if (!userRepository.existsByNickname(candidate)) {
                return candidate;
            }
        }
        return "访客" + UUID.randomUUID().toString().replace("-", "").substring(0, 6);
    }

    private static String normalizeNickname(String rawNickname, String openId, String prefix) {
        String nickname = rawNickname == null ? "" : rawNickname.strip();
        if (nickname.isEmpty()) {
            String suffix = openId.length() > 4 ? openId.substring(openId.length() - 4) : openId;
            nickname = prefix + suffix;
        }
        return truncate(nickname, 20);
    }

    private static String truncate(String value, int max) {
        if (value.length() <= max) {
            return value;
        }
        int end = max;
        if (Character.isHighSurrogate(value.charAt(end - 1))) {
            end -= 1;
        }
        return value.substring(0, end);
    }

    private static String normalizeAvatarUrl(String rawAvatarUrl) {
        String url = rawAvatarUrl == null ? "" : rawAvatarUrl.strip();
        if (url.isEmpty()) {
            return null;
        }
        if (url.startsWith("http://")) {
            url = "https://" + url.substring("http://".length());
        }
        return url.length() > 512 ? null : url;
    }
}
