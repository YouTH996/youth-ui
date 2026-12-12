package cn.youth996.uisite.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * 群聊违禁词，命中的文本内容会被替换为等长星号。
 */
@Entity
@Table(name = "chat_banned_word")
@Getter
@Setter
@NoArgsConstructor
public class ChatBannedWord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 32)
    private String word;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public ChatBannedWord(String word) {
        this.word = word;
    }
}
