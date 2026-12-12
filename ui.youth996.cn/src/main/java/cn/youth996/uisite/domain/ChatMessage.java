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

@Entity
@Table(name = "chat_message", indexes = {
        @Index(name = "idx_chat_message_room", columnList = "room_id,id")
})
@Getter
@Setter
@NoArgsConstructor
public class ChatMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "room_id", nullable = false)
    private Long roomId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false, length = 24)
    private String nickname;

    @Column(name = "avatar_color", nullable = false, length = 16)
    private String avatarColor;

    @Column(name = "avatar_url", length = 512)
    private String avatarUrl;

    /** TEXT / IMAGE */
    @Column(name = "content_type", nullable = false, length = 16)
    private String contentType;

    @Column(columnDefinition = "TEXT")
    private String content;

    /** 被 @ 的用户 ID，逗号分隔；为空表示没有提及任何人。 */
    @Column(name = "mention_ids", length = 255)
    private String mentionIds;

    /** 被引用的消息快照（回复功能），为空表示普通消息。 */
    @Column(name = "quote_id")
    private Long quoteId;

    @Column(name = "quote_nickname", length = 24)
    private String quoteNickname;

    @Column(name = "quote_preview", length = 120)
    private String quotePreview;

    @Column(nullable = false)
    private boolean recalled;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}
