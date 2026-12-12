package cn.youth996.uisite.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * 群聊用户身份。通过微信扫码登录后生成唯一 token，token 同时用于 REST 与 WebSocket 鉴权。
 */
@Entity
@Table(name = "chat_user", indexes = {
        @Index(name = "idx_chat_user_token", columnList = "access_token", unique = true),
        @Index(name = "idx_chat_user_open_id", columnList = "open_id", unique = true)
})
@Getter
@Setter
@NoArgsConstructor
public class ChatUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 24)
    private String nickname;

    @Column(name = "access_token", nullable = false, length = 64)
    private String token;

    @Column(name = "avatar_color", nullable = false, length = 16)
    private String avatarColor;

    @Column(name = "open_id", length = 64)
    private String openId;

    @Column(name = "union_id", length = 64)
    private String unionId;

    @Column(name = "avatar_url", length = 512)
    private String avatarUrl;

    /** 游客身份绑定的客户端 IP 摘要（SHA-256），微信登录用户为空。 */
    @Column(name = "guest_ip_hash", length = 64)
    private String guestIpHash;

    /** 游客身份绑定的设备指纹摘要（IP + User-Agent），用于浏览器本地存储被清空后仍能复用同一身份。 */
    @Column(name = "guest_device_hash", length = 64)
    private String guestDeviceHash;

    /** 管理员分配的身份标签，例如「开发者」；为空表示无标签。 */
    @Column(length = 16)
    private String tag;

    /** 是否被管理员封禁。 */
    @Column(nullable = false, columnDefinition = "boolean default false")
    private boolean banned;

    @Column(name = "banned_at")
    private Instant bannedAt;

    @Column(name = "ban_reason", length = 200)
    private String banReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "last_active_at", nullable = false)
    private Instant lastActiveAt = Instant.now();
}
