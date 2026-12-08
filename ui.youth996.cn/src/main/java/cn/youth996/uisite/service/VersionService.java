package cn.youth996.uisite.service;

import cn.youth996.uisite.domain.AppVersion;
import cn.youth996.uisite.dto.VersionRequest;
import cn.youth996.uisite.dto.VersionView;
import cn.youth996.uisite.repository.AppVersionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Set;

@Service
public class VersionService {

    private static final Set<String> PLATFORMS = Set.of("CAR", "SENDER");

    private final AppVersionRepository versionRepository;

    public VersionService(AppVersionRepository versionRepository) {
        this.versionRepository = versionRepository;
    }

    @Transactional(readOnly = true)
    public List<VersionView> list(String platform) {
        List<AppVersion> versions;
        if (platform == null || platform.isBlank()) {
            versions = versionRepository.findAllByOrderByPublishedAtDescIdDesc();
        } else {
            versions = versionRepository.findByPlatformOrderByPublishedAtDescIdDesc(normalizePlatform(platform));
        }
        return versions.stream().map(VersionView::from).toList();
    }

    @Transactional
    public VersionView create(VersionRequest request) {
        AppVersion version = new AppVersion();
        apply(version, request);
        return VersionView.from(versionRepository.save(version));
    }

    @Transactional
    public VersionView update(Long id, VersionRequest request) {
        AppVersion version = versionRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("版本不存在：" + id));
        apply(version, request);
        return VersionView.from(versionRepository.save(version));
    }

    @Transactional
    public void delete(Long id) {
        if (!versionRepository.existsById(id)) {
            throw new NoSuchElementException("版本不存在：" + id);
        }
        versionRepository.deleteById(id);
    }

    private void apply(AppVersion version, VersionRequest request) {
        version.setPlatform(normalizePlatform(request.platform()));
        version.setVersionName(request.versionName().trim());
        version.setVersionCode(request.versionCode());
        version.setFileSize(blankToNull(request.fileSize()));
        version.setDownloadUrl(blankToNull(request.downloadUrl()));
        version.setChangelogHtml(request.changelogHtml());
        version.setPublishedAt(request.publishedAt() == null ? LocalDate.now() : request.publishedAt());
    }

    private String normalizePlatform(String platform) {
        String normalized = platform == null ? "" : platform.trim().toUpperCase(Locale.ROOT);
        if (!PLATFORMS.contains(normalized)) {
            throw new IllegalArgumentException("不支持的平台类型：" + platform);
        }
        return normalized;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
