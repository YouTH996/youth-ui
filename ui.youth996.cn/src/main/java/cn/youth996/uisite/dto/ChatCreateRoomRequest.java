package cn.youth996.uisite.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChatCreateRoomRequest(
        @NotBlank(message = "请输入群组名称")
        @Size(max = 20, message = "群组名称最多 20 个字符")
        String name,

        @Size(max = 80, message = "群组简介最多 80 个字符")
        String description,

        @Size(max = 200, message = "群公告最多 200 个字符")
        String announcement
) {
}
