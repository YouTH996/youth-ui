package cn.youth996.uisite.dto;

import cn.youth996.uisite.domain.AppVersion;

import java.time.LocalDate;

public record VersionView(
        Long id,
        String platform,
        String versionName,
        Integer versionCode,
        String fileSize,
        String downloadUrl,
        String changelogHtml,
        LocalDate publishedAt
) {

    public static VersionView from(AppVersion version) {
        return new VersionView(
                version.getId(),
                version.getPlatform(),
                version.getVersionName(),
                version.getVersionCode(),
                version.getFileSize(),
                version.getDownloadUrl(),
                version.getChangelogHtml(),
                version.getPublishedAt()
        );
    }
}
