package cn.youth996.uisite.dto;

import cn.youth996.uisite.domain.ChatUser;

public record ChatUserView(Long id, String nickname, String avatarColor, String avatarUrl, boolean guest) {

    public static ChatUserView from(ChatUser user) {
        return new ChatUserView(
                user.getId(),
                user.getNickname(),
                user.getAvatarColor(),
                user.getAvatarUrl(),
                user.getOpenId() == null
        );
    }
}
