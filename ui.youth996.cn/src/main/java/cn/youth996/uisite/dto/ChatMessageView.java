package cn.youth996.uisite.dto;

import java.util.List;

public record ChatMessageView(
        Long id,
        Long roomId,
        Long userId,
        String nickname,
        String avatarColor,
        String avatarUrl,
        String tag,
        String contentType,
        String content,
        boolean recalled,
        List<String> mentions,
        List<Long> mentionIds,
        Long quoteId,
        String quoteNickname,
        String quotePreview,
        String createdAt
) {
}
