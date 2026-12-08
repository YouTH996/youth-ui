package cn.youth996.uisite.service;

import cn.youth996.uisite.domain.SiteContent;
import cn.youth996.uisite.domain.SiteSetting;
import cn.youth996.uisite.dto.ContentUpdateRequest;
import cn.youth996.uisite.dto.ContentView;
import cn.youth996.uisite.repository.SiteContentRepository;
import cn.youth996.uisite.repository.SiteSettingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

@Service
public class SiteService {

    public static final List<String> SETTING_KEYS = List.of(
            "siteName",
            "slogan",
            "heroBadge",
            "githubUrl",
            "issueUrl",
            "downloadUrl",
            "footerText",
            "copyright"
    );

    private final SiteSettingRepository settingRepository;
    private final SiteContentRepository contentRepository;

    public SiteService(SiteSettingRepository settingRepository, SiteContentRepository contentRepository) {
        this.settingRepository = settingRepository;
        this.contentRepository = contentRepository;
    }

    @Transactional(readOnly = true)
    public Map<String, String> getSettings() {
        Map<String, String> stored = new LinkedHashMap<>();
        settingRepository.findAll().forEach(item -> stored.put(item.getSettingKey(), item.getSettingValue()));

        Map<String, String> result = new LinkedHashMap<>();
        for (String key : SETTING_KEYS) {
            result.put(key, stored.getOrDefault(key, ""));
        }
        return result;
    }

    @Transactional
    public Map<String, String> saveSettings(Map<String, String> values) {
        if (values != null) {
            values.forEach((key, value) -> {
                if (!SETTING_KEYS.contains(key)) {
                    return;
                }
                SiteSetting setting = settingRepository.findBySettingKey(key)
                        .orElseGet(() -> new SiteSetting(key, ""));
                setting.setSettingValue(value == null ? "" : value);
                settingRepository.save(setting);
            });
        }
        return getSettings();
    }

    @Transactional(readOnly = true)
    public List<ContentView> getContents() {
        return contentRepository.findAllByOrderBySortOrderAscIdAsc()
                .stream()
                .map(ContentView::from)
                .toList();
    }

    @Transactional
    public ContentView updateContent(String key, ContentUpdateRequest request) {
        SiteContent content = contentRepository.findByContentKey(key)
                .orElseThrow(() -> new NoSuchElementException("内容不存在：" + key));
        if (request.title() != null && !request.title().isBlank()) {
            content.setTitle(request.title().trim());
        }
        if (request.contentHtml() != null) {
            content.setContentHtml(request.contentHtml());
        }
        return ContentView.from(contentRepository.save(content));
    }
}
