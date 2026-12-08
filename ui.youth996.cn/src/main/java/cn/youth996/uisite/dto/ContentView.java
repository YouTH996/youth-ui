package cn.youth996.uisite.dto;

import cn.youth996.uisite.domain.SiteContent;

public record ContentView(String key, String title, String html, int sortOrder) {

    public static ContentView from(SiteContent content) {
        return new ContentView(content.getContentKey(), content.getTitle(), content.getContentHtml(), content.getSortOrder());
    }
}
