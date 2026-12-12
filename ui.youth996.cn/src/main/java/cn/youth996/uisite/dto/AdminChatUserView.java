package cn.youth996.uisite.dto;

public record AdminChatUserView(
        Long id,
        String nickname,
        String avatarColor,
        String avatarUrl,
        boolean guest,
        String openId,
        String ipHash,
        String tag,
        boolean banned,
        String banReason,
        String createdAt,
        String lastActiveAt
) {
}
