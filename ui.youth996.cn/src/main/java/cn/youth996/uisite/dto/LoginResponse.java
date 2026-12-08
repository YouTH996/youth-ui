package cn.youth996.uisite.dto;

import java.time.Instant;

public record LoginResponse(String token, String username, Instant expiresAt) {
}
