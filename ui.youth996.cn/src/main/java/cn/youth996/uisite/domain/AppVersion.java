package cn.youth996.uisite.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "app_version")
@Getter
@Setter
@NoArgsConstructor
public class AppVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** CAR：车机端；SENDER：手机投屏端 */
    @Column(nullable = false, length = 16)
    private String platform;

    @Column(name = "version_name", nullable = false, length = 32)
    private String versionName;

    @Column(name = "version_code")
    private Integer versionCode;

    @Column(name = "file_size", length = 32)
    private String fileSize;

    @Column(name = "download_url", length = 512)
    private String downloadUrl;

    @Column(name = "changelog_html", columnDefinition = "TEXT")
    private String changelogHtml;

    @Column(name = "published_at")
    private LocalDate publishedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @PrePersist
    @PreUpdate
    void touch() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
    }
}
