package cn.youth996.uisite.service;

import cn.youth996.uisite.dto.ChatMessageView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 豆包机器人：群聊里 @豆包 时会调用火山方舟（Ark）的对话接口并回复。
 * 未配置 DOUBAO_API_KEY / DOUBAO_MODEL 时只给出提示，不影响群聊。
 */
@Service
public class ChatBotService {

    private static final Logger log = LoggerFactory.getLogger(ChatBotService.class);

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    private final boolean enabled;
    private final String botName;
    private final String apiKey;
    private final String model;
    private final String baseUrl;
    private final String systemPrompt;

    public ChatBotService(ObjectMapper objectMapper,
                          @Value("${site.chat.bot.enabled:true}") boolean enabled,
                          @Value("${site.chat.bot.name:豆包}") String botName,
                          @Value("${site.chat.bot.api-key:}") String apiKey,
                          @Value("${site.chat.bot.model:}") String model,
                          @Value("${site.chat.bot.base-url:https://ark.cn-beijing.volces.com/api/v3}") String baseUrl,
                          @Value("${site.chat.bot.system-prompt:你是群聊助手豆包，回答简洁友好，200 字以内。}") String systemPrompt) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
        this.enabled = enabled;
        this.botName = botName;
        this.apiKey = apiKey == null ? "" : apiKey.strip();
        this.model = model == null ? "" : model.strip();
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.systemPrompt = systemPrompt;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isConfigured() {
        return !apiKey.isEmpty() && !model.isEmpty();
    }

    public String botName() {
        return botName;
    }

    /**
     * 文本里出现「@豆包」时触发；不区分大小写，允许前后有其它内容。
     */
    public boolean shouldReply(String content) {
        if (!enabled || content == null || content.isBlank()) {
            return false;
        }
        return content.toLowerCase().contains("@" + botName.toLowerCase());
    }

    /**
     * 基于最近若干条群聊记录请求豆包回答，异常时返回可直接展示的提示语。
     */
    public String reply(List<ChatMessageView> history) {
        if (!isConfigured()) {
            return "我是" + botName + "，管理员还没有配置我的密钥（DOUBAO_API_KEY / DOUBAO_MODEL），配置后就能回答啦。";
        }
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt));
        for (ChatMessageView message : history) {
            if (message == null || message.recalled()) {
                continue;
            }
            if (message.contentType() != null && !"TEXT".equals(message.contentType())) {
                continue;
            }
            String content = message.content();
            if (content == null || content.isBlank()) {
                continue;
            }
            boolean fromBot = botName.equals(message.nickname());
            messages.add(Map.of(
                    "role", fromBot ? "assistant" : "user",
                    "content", fromBot ? content : message.nickname() + "：" + content
            ));
        }
        if (messages.size() == 1) {
            return "想问我点什么？在群聊里 @我 就行。";
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("messages", messages);
        payload.put("temperature", 0.6);
        payload.put("max_tokens", 600);

        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                    .timeout(Duration.ofSeconds(45))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("doubao api status {} body {}", response.statusCode(), abbreviate(response.body()));
                return "豆包暂时回答不了（接口返回 " + response.statusCode() + "），请稍后再试。";
            }
            String answer = extractAnswer(response.body());
            if (answer == null || answer.isBlank()) {
                return "豆包没有想好怎么回答，再问一次试试？";
            }
            return answer.strip();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return "豆包暂时回答不了，请稍后再试。";
        } catch (Exception ex) {
            log.warn("doubao request failed: {}", ex.getMessage());
            return "豆包暂时回答不了，请稍后再试。";
        }
    }

    private String extractAnswer(String raw) {
        try {
            Map<String, Object> body = objectMapper.readValue(raw, new TypeReference<Map<String, Object>>() {
            });
            Object choices = body.get("choices");
            if (!(choices instanceof List<?> list) || list.isEmpty()) {
                return null;
            }
            if (!(list.get(0) instanceof Map<?, ?> first)) {
                return null;
            }
            Object message = first.get("message");
            if (!(message instanceof Map<?, ?> messageMap)) {
                return null;
            }
            Object content = messageMap.get("content");
            return content instanceof String text ? text : null;
        } catch (Exception ex) {
            log.warn("parse doubao response failed: {}", ex.getMessage());
            return null;
        }
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() > 300 ? text.substring(0, 300) + "…" : text;
    }
}
