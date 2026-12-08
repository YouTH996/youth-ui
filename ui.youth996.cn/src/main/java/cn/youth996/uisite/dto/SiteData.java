package cn.youth996.uisite.dto;

import java.util.List;
import java.util.Map;

public record SiteData(Map<String, String> settings, List<ContentView> contents) {
}
