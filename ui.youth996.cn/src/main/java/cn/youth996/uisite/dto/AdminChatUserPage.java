package cn.youth996.uisite.dto;

import java.util.List;

public record AdminChatUserPage(
        List<AdminChatUserView> items,
        long total,
        int page,
        int size,
        int pages
) {
}
