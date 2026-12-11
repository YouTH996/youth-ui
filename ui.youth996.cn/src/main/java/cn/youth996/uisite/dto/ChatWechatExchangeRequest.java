package cn.youth996.uisite.dto;

import jakarta.validation.constraints.NotBlank;

public record ChatWechatExchangeRequest(
        @NotBlank(message = "缺少登录凭证")
        String ticket
) {
}
