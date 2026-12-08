package cn.youth996.uisite.web;

import cn.youth996.uisite.dto.ContentUpdateRequest;
import cn.youth996.uisite.dto.ContentView;
import cn.youth996.uisite.dto.VersionRequest;
import cn.youth996.uisite.dto.VersionView;
import cn.youth996.uisite.service.SiteService;
import cn.youth996.uisite.service.VersionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final SiteService siteService;
    private final VersionService versionService;

    public AdminController(SiteService siteService, VersionService versionService) {
        this.siteService = siteService;
        this.versionService = versionService;
    }

    @GetMapping("/settings")
    public Map<String, String> settings() {
        return siteService.getSettings();
    }

    @PutMapping("/settings")
    public Map<String, String> saveSettings(@RequestBody Map<String, String> values) {
        return siteService.saveSettings(values);
    }

    @GetMapping("/contents")
    public List<ContentView> contents() {
        return siteService.getContents();
    }

    @PutMapping("/contents/{key}")
    public ContentView updateContent(@PathVariable String key, @RequestBody ContentUpdateRequest request) {
        return siteService.updateContent(key, request);
    }

    @GetMapping("/versions")
    public List<VersionView> versions(@RequestParam(required = false) String platform) {
        return versionService.list(platform);
    }

    @PostMapping("/versions")
    @ResponseStatus(HttpStatus.CREATED)
    public VersionView createVersion(@Valid @RequestBody VersionRequest request) {
        return versionService.create(request);
    }

    @PutMapping("/versions/{id}")
    public VersionView updateVersion(@PathVariable Long id, @Valid @RequestBody VersionRequest request) {
        return versionService.update(id, request);
    }

    @DeleteMapping("/versions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteVersion(@PathVariable Long id) {
        versionService.delete(id);
    }
}
