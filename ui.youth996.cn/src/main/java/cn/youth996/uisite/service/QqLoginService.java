package cn.youth996.uisite.service;

import cn.youth996.uisite.dto.ChatLoginResponse;
import cn.youth996.uisite.dto.QqProfile;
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
 * QQ 互联网站应用登录：OAuth2 授权跳转、code 换 access_token、拉取 QQ 昵称头像，并签发一次性登录票据。
 */
@Service
public class QqLoginService {

    private static final Logger log = LoggerFactory.getLogger(QqLoginService.class);

    private static final String AUTHORIZE_URL = "https://graph.qq.com/oauth2.0/authorize";
    private static final String ACCESS_TOKEN_URL = "https://graph.qq.com/oauth2.0/token";
    private static final String OPEN_ID_URL = "https://graph.qq.com/oauth2.0/me";
    private static final String USER_INFO_URL = "https://graph.qq.com/user/get_user_info";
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

    public QqLoginService(ObjectMapper objectMapper,
                          @Value("${site.chat.qq.app-id:}") String appId,
                          @Value("${site.chat.qq.app-secret:}") String appSecret,
                          @Value("${site.chat.qq.redirect-uri:}") String redirectUri) {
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
     * 生成 QQ 授权地址，并把一次性 state 保存在内存中。
     */
    public String authorizeUrl() {
        purgeExpired();
        String state = UUID.randomUUID().toString().replace("-", "");
        states.put(state, Instant.now().plus(STATE_TTL));
        return AUTHORIZE_URL
                + "?response_type=code"
                + "&client_id=" + encode(appId)
                + "&redirect_uri=" + encode(redirectUri)
                + "&state=" + encode(state)
                + "&scope=get_user_info";
    }

    /**
     * 校验 state 并用 code 换取 QQ 用户资料。
     */
    public QqProfile fetchProfile(String code, String state) {
        if (state == null || !consumeState(state)) {
            throw new QqLoginException("登录会话已过期，请重新登录");
        }
        if (code == null || code.isBlank()) {
            throw new QqLoginException("QQ 登录已取消");
        }
        Map<String, Object> tokenBody = getJson(ACCESS_TOKEN_URL
                + "?grant_type=authorization_code"
                + "&client_id=" + encode(appId)
                + "&client_secret=" + encode(appSecret)
                + "&code=" + encode(code)
                + "&redirect_uri=" + encode(redirectUri)
                + "&fmt=json");
        if (tokenBody.get("error") != null) {
            log.warn("QQ 换取 access_token 失败: {}", tokenBody);
            throw new QqLoginException("QQ 授权失败，请重新登录");
        }
        String accessToken = stringValue(tokenBody.get("access_token"));
        if (accessToken == null) {
            log.warn("QQ 未返回 access_token: {}", tokenBody);
            throw new QqLoginException("QQ 授权失败，请重新登录");
        }
        String openId = stringValue(tokenBody.get("openid"));
        if (openId == null) {
            openId = fetchOpenId(accessToken);
        }
        if (openId == null) {
            throw new QqLoginException("QQ 授权失败，请重新登录");
        }
        Map<String, Object> userBody = getJson(USER_INFO_URL
                + "?access_token=" + encode(accessToken)
                + "&oauth_consumer_key=" + encode(appId)
                + "&openid=" + encode(openId)
                + "&fmt=json");
        Object ret = userBody.get("ret");
        if (ret != null && !"0".equals(String.valueOf(ret))) {
            log.warn("QQ 获取用户信息失败: ret={}, msg={}", ret, userBody.get("msg"));
            throw new QqLoginException("QQ 用户信息获取失败，请重新登录");
        }
        return new QqProfile(
                openId,
                stringValue(userBody.get("nickname")),
                firstNonNull(
                        stringValue(userBody.get("figureurl_qq_2")),
                        stringValue(userBody.get("figureurl_qq_1")),
                        stringValue(userBody.get("figureurl_2")),
                        stringValue(userBody.get("figureurl")))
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
            throw new IllegalArgumentException("登录凭证已失效，请重新登录");
        }
        return stored.response();
    }

    /**
     * 未在 token 响应中返回 openid 时，通过 /oauth2.0/me 获取。
     */
    private String fetchOpenId(String accessToken) {
        String raw = getRaw(OPEN_ID_URL + "?access_token=" + encode(accessToken) + "&fmt=json");
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            Map<String, Object> body = objectMapper.readValue(raw.substring(start, end + 1),
                    new TypeReference<Map<String, Object>>() {
                    });
            return stringValue(body.get("openid"));
        } catch (Exception ex) {
            log.warn("解析 QQ openid 响应失败: {}", ex.getMessage());
            return null;
        }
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
        String raw = getRaw(url);
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        String json = (start >= 0 && end > start) ? raw.substring(start, end + 1) : raw;
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception ex) {
            log.warn("解析 QQ 接口响应失败: {}", ex.getMessage());
            throw new QqLoginException("QQ 登录失败，请稍后重试");
        }
    }

    private String getRaw(String url) {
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
            throw new QqLoginException("QQ 服务连接中断，请稍后重试");
        } catch (Exception ex) {
            log.warn("调用 QQ 接口失败: {}", ex.getMessage());
            throw new QqLoginException("QQ 服务暂时不可用，请稍后重试");
        }
        if (response.statusCode() != 200) {
            log.warn("QQ 接口返回异常状态码: {}", response.statusCode());
            throw new QqLoginException("QQ 服务暂时不可用，请稍后重试");
        }
        return response.body() == null ? "" : response.body();
    }

    private static String firstNonNull(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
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
