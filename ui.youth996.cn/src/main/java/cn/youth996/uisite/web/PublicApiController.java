package cn.youth996.uisite.web;

import cn.youth996.uisite.dto.SiteData;
import cn.youth996.uisite.dto.VersionView;
import cn.youth996.uisite.service.SiteService;
import cn.youth996.uisite.service.VersionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
public class PublicApiController {

    private final SiteService siteService;
    private final VersionService versionService;

    public PublicApiController(SiteService siteService, VersionService versionService) {
        this.siteService = siteService;
        this.versionService = versionService;
    }

    @GetMapping("/site")
    public SiteData site() {
        return new SiteData(siteService.getSettings(), siteService.getContents());
    }

    @GetMapping("/versions")
    public List<VersionView> versions(@RequestParam(required = false) String platform) {
        return versionService.list(platform);
    }
}
