package cn.youth996.uisite.service;

import cn.youth996.uisite.dto.LoginResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AdminTokenService {

    private record TokenInfo(String username, Instant expiresAt) {
    }

    private final Map<String, TokenInfo> tokens = new ConcurrentHashMap<>();
    private final long ttlMinutes;

    public AdminTokenService(@Value("${site.admin.token-ttl-minutes:120}") long ttlMinutes) {
        this.ttlMinutes = ttlMinutes;
    }

    public LoginResponse issue(String username) {
        String token = UUID.randomUUID().toString().replace("-", "");
        Instant expiresAt = Instant.now().plus(ttlMinutes, ChronoUnit.MINUTES);
        tokens.put(token, new TokenInfo(username, expiresAt));
        return new LoginResponse(token, username, expiresAt);
    }

    public boolean isValid(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        TokenInfo info = tokens.get(token);
        if (info == null) {
            return false;
        }
        if (info.expiresAt().isBefore(Instant.now())) {
            tokens.remove(token);
            return false;
        }
        return true;
    }

    public void revoke(String token) {
        if (token != null) {
            tokens.remove(token);
        }
    }
}
