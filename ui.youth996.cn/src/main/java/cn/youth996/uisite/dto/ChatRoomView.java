package cn.youth996.uisite.dto;

public record ChatRoomView(
        Long id,
        String name,
        String description,
        String announcement,
        int onlineCount,
        long totalMessages,
        String lastMessage,
        String lastMessageNickname,
        String lastMessageAt
) {
}
