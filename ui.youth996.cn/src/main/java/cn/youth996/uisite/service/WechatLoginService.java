package cn.youth996.uisite.service;

import cn.youth996.uisite.dto.ChatLoginResponse;
import cn.youth996.uisite.dto.WechatProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 微信开放平台网站应用扫码登录：构造授权跳转、用 code 换取用户资料，并签发一次性登录票据。
 */
@Service
public class WechatLoginService {

    private static final Logger log = LoggerFactory.getLogger(WechatLoginService.class);

    private static final String AUTHORIZE_URL = "https://open.weixin.qq.com/connect/qrconnect";
    private static final String ACCESS_TOKEN_URL = "https://api.weixin.qq.com/sns/oauth2/access_token";
    private static final String USER_INFO_URL = "https://api.weixin.qq.com/sns/userinfo";
    private static final Duration STATE_TTL = Duration.ofMinutes(10);
    private static final Duration TICKET_TTL = Duration.ofMinutes(2);
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(8);

    private record Ticket(ChatLoginResponse response, Instant expiresAt) {
    }

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String appId;
    private final String appSecret;
    private final String redirectUri;
    private final Map<String, Instant> states = new ConcurrentHashMap<>();
    private final Map<String, Ticket> tickets = new ConcurrentHashMap<>();

    public WechatLoginService(ObjectMapper objectMapper,
                              @Value("${site.chat.wechat.app-id:}") String appId,
                              @Value("${site.chat.wechat.app-secret:}") String appSecret,
                              @Value("${site.chat.wechat.redirect-uri:}") String redirectUri) {
        this.objectMapper = objectMapper;
        this.appId = appId == null ? "" : appId.strip();
        this.appSecret = appSecret == null ? "" : appSecret.strip();
        this.redirectUri = redirectUri == null ? "" : redirectUri.strip();
        this.httpClient = HttpClient.newBuilder().connectTimeout(HTTP_TIMEOUT).build();
    }

    public boolean isEnabled() {
        return !appId.isEmpty() && !appSecret.isEmpty();
    }

    /**
     * 生成微信扫码授权地址，并把一次性 state 保存在内存中。
     */
    public String authorizeUrl() {
        purgeExpired();
        String state = UUID.randomUUID().toString().replace("-", "");
        states.put(state, Instant.now().plus(STATE_TTL));
        return AUTHORIZE_URL
                + "?appid=" + encode(appId)
                + "&redirect_uri=" + encode(redirectUri)
                + "&response_type=code&scope=snsapi_login"
                + "&state=" + encode(state)
                + "#wechat_redirect";
    }

    /**
     * 校验 state 并用 code 换取微信用户资料。
     */
    public WechatProfile fetchProfile(String code, String state) {
        if (state == null || !consumeState(state)) {
            throw new WechatLoginException("登录会话已过期，请重新扫码");
        }
        if (code == null || code.isBlank()) {
            throw new WechatLoginException("微信登录已取消");
        }
        Map<String, Object> tokenBody = getJson(ACCESS_TOKEN_URL
                + "?appid=" + encode(appId)
                + "&secret=" + encode(appSecret)
                + "&code=" + encode(code)
                + "&grant_type=authorization_code");
        String accessToken = stringValue(tokenBody.get("access_token"));
        String openId = stringValue(tokenBody.get("openid"));
        if (accessToken == null || openId == null) {
            throw new WechatLoginException("微信授权失败，请重新扫码");
        }
        Map<String, Object> userBody = getJson(USER_INFO_URL
                + "?access_token=" + encode(accessToken)
                + "&openid=" + encode(openId));
        String unionId = stringValue(tokenBody.get("unionid"));
        if (unionId == null) {
            unionId = stringValue(userBody.get("unionid"));
        }
        return new WechatProfile(
                openId,
                unionId,
                stringValue(userBody.get("nickname")),
                stringValue(userBody.get("headimgurl"))
        );
    }

    public String createTicket(ChatLoginResponse response) {
        purgeExpired();
        String ticket = UUID.randomUUID().toString().replace("-", "");
        tickets.put(ticket, new Ticket(response, Instant.now().plus(TICKET_TTL)));
        return ticket;
    }

    public ChatLoginResponse consumeTicket(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            throw new IllegalArgumentException("缺少登录凭证");
        }
        Ticket stored = tickets.remove(ticket.strip());
        if (stored == null || stored.expiresAt().isBefore(Instant.now())) {
            throw new IllegalArgumentException("登录凭证已失效，请重新扫码");
        }
        return stored.response();
    }

    private boolean consumeState(String state) {
        Instant expiresAt = states.remove(state);
        return expiresAt != null && expiresAt.isAfter(Instant.now());
    }

    private void purgeExpired() {
        Instant now = Instant.now();
        states.entrySet().removeIf(entry -> entry.getValue().isBefore(now));
        tickets.entrySet().removeIf(entry -> entry.getValue().expiresAt().isBefore(now));
    }

    private Map<String, Object> getJson(String url) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(HTTP_TIMEOUT)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new WechatLoginException("微信服务连接中断，请稍后重试");
        } catch (Exception ex) {
            log.warn("调用微信接口失败: {}", ex.getMessage());
            throw new WechatLoginException("微信服务暂时不可用，请稍后重试");
        }
        if (response.statusCode() != 200) {
            log.warn("微信接口返回异常状态码: {}", response.statusCode());
            throw new WechatLoginException("微信服务暂时不可用，请稍后重试");
        }
        Map<String, Object> body;
        try {
            body = objectMapper.readValue(response.body(), new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception ex) {
            log.warn("解析微信接口响应失败: {}", ex.getMessage());
            throw new WechatLoginException("微信登录失败，请稍后重试");
        }
        Object errcode = body.get("errcode");
        if (errcode != null && !"0".equals(String.valueOf(errcode))) {
            log.warn("微信接口返回错误: errcode={}, errmsg={}", errcode, body.get("errmsg"));
            throw new WechatLoginException("微信登录失败，请重新扫码");
        }
        return body;
    }

    private static String stringValue(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).strip();
        return text.isEmpty() ? null : text;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
