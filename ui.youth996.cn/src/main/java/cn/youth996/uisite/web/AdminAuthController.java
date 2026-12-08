package cn.youth996.uisite.web;

import cn.youth996.uisite.dto.LoginRequest;
import cn.youth996.uisite.service.AdminTokenService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/admin")
public class AdminAuthController {

    private final AdminTokenService tokenService;

    @Value("${site.admin.username:admin}")
    private String adminUsername;

    @Value("${site.admin.password:youth996}")
    private String adminPassword;

    public AdminAuthController(AdminTokenService tokenService) {
        this.tokenService = tokenService;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request) {
        if (!adminUsername.equals(request.username()) || !adminPassword.equals(request.password())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", "账号或密码不正确"));
        }
        return ResponseEntity.ok(tokenService.issue(adminUsername));
    }

    @PostMapping("/logout")
    public Map<String, Boolean> logout(@RequestHeader(value = "X-Admin-Token", required = false) String token) {
        tokenService.revoke(token);
        return Map.of("success", true);
    }
}
