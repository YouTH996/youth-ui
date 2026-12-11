package cn.youth996.uisite.dto;

public record AdminChatMessageView(
        Long id,
        Long roomId,
        String roomName,
        Long userId,
        String nickname,
        String avatarColor,
        String avatarUrl,
        String contentType,
        String content,
        boolean recalled,
        String createdAt
) {
}
