package cn.youth996.uisite.dto;

import java.util.List;

public record AdminChatMessagePage(
        List<AdminChatMessageView> items,
        long total,
        int page,
        int size,
        int pages
) {
}
