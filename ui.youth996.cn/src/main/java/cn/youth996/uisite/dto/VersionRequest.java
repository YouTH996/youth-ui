package cn.youth996.uisite.dto;

import jakarta.validation.constraints.NotBlank;

import java.time.LocalDate;

public record VersionRequest(
        @NotBlank(message = "请选择平台") String platform,
        @NotBlank(message = "请输入版本号") String versionName,
        Integer versionCode,
        String fileSize,
        String downloadUrl,
        String changelogHtml,
        LocalDate publishedAt
) {
}
