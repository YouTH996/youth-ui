package cn.youth996.uisite.web;

import cn.youth996.uisite.config.ChatWebSocketProperties;
import cn.youth996.uisite.domain.ChatUser;
import cn.youth996.uisite.dto.ChatCreateRoomRequest;
import cn.youth996.uisite.dto.ChatLoginResponse;
import cn.youth996.uisite.dto.ChatMessageView;
import cn.youth996.uisite.dto.ChatRoomView;
import cn.youth996.uisite.dto.ChatUploadView;
import cn.youth996.uisite.dto.ChatUserView;
import cn.youth996.uisite.dto.ChatWechatExchangeRequest;
import cn.youth996.uisite.dto.QqProfile;
import cn.youth996.uisite.dto.WechatProfile;
import cn.youth996.uisite.service.ChatService;
import cn.youth996.uisite.service.ChatUploadService;
import cn.youth996.uisite.service.QqLoginException;
import cn.youth996.uisite.service.QqLoginService;
import cn.youth996.uisite.service.WechatLoginException;
import cn.youth996.uisite.service.WechatLoginService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/chat")
public class ChatApiController {

    private final ChatService chatService;
    private final ChatUploadService uploadService;
    private final WechatLoginService wechatLoginService;
    private final QqLoginService qqLoginService;
    private final ChatWebSocketProperties websocketProperties;
    private final boolean guestEnabled;

    public ChatApiController(ChatService chatService,
                             ChatUploadService uploadService,
                             WechatLoginService wechatLoginService,
                             QqLoginService qqLoginService,
                             ChatWebSocketProperties websocketProperties,
                             @Value("${site.chat.guest.enabled:true}") boolean guestEnabled) {
        this.chatService = chatService;
        this.uploadService = uploadService;
        this.wechatLoginService = wechatLoginService;
        this.qqLoginService = qqLoginService;
        this.websocketProperties = websocketProperties;
        this.guestEnabled = guestEnabled;
    }

    @GetMapping("/config")
    public Map<String, Object> chatConfig() {
        return Map.of(
                "websocketPath", websocketProperties.getPath(),
                "websocketUrl", websocketProperties.getUrl()
        );
    }

    @GetMapping("/wechat/status")
    public Map<String, Object> wechatStatus() {
        return Map.of(
                "enabled", wechatLoginService.isEnabled(),
                "qqEnabled", qqLoginService.isEnabled(),
                "guestEnabled", guestEnabled
        );
    }

    /**
     * 微信审核通过前的临时登录：自动生成游客身份，token 绑定本机并记录客户端 IP 摘要。
     */
    @PostMapping("/guest/login")
    public ChatLoginResponse guestLogin(@RequestHeader(value = "X-Chat-Token", required = false) String token,
                                        HttpServletRequest request) {
        if (!guestEnabled) {
            throw new IllegalArgumentException("游客登录已关闭，请使用微信或 QQ 登录");
        }
        String ip = clientIp(request);
        String userAgent = request.getHeader("User-Agent");
        return chatService.loginAsGuest(hashIp(ip), hashDevice(ip, userAgent), token);
    }

    @GetMapping("/wechat/authorize")
    public ResponseEntity<Void> wechatAuthorize() {
        if (!wechatLoginService.isEnabled()) {
            return redirectWithError("微信扫码登录尚未配置");
        }
        return redirect(wechatLoginService.authorizeUrl());
    }

    @GetMapping("/wechat/callback")
    public ResponseEntity<Void> wechatCallback(@RequestParam(required = false) String code,
                                               @RequestParam(required = false) String state) {
        try {
            if (!wechatLoginService.isEnabled()) {
                return redirectWithError("微信扫码登录尚未配置");
            }
            WechatProfile profile = wechatLoginService.fetchProfile(code, state);
            ChatLoginResponse login = chatService.loginWithWechat(
                    profile.openId(), profile.unionId(), profile.nickname(), profile.avatarUrl());
            return redirect("/chat?wechatTicket=" + encode(wechatLoginService.createTicket(login)));
        } catch (WechatLoginException | IllegalArgumentException ex) {
            return redirectWithError(ex.getMessage());
        }
    }

    @PostMapping("/wechat/exchange")
    public ChatLoginResponse wechatExchange(@Valid @RequestBody ChatWechatExchangeRequest request) {
        return wechatLoginService.consumeTicket(request.ticket());
    }

    @GetMapping("/qq/authorize")
    public ResponseEntity<Void> qqAuthorize() {
        if (!qqLoginService.isEnabled()) {
            return redirectWithError("qqError", "QQ 登录尚未配置");
        }
        return redirect(qqLoginService.authorizeUrl());
    }

    @GetMapping("/qq/callback")
    public ResponseEntity<Void> qqCallback(@RequestParam(required = false) String code,
                                           @RequestParam(required = false) String state) {
        try {
            if (!qqLoginService.isEnabled()) {
                return redirectWithError("qqError", "QQ 登录尚未配置");
            }
            QqProfile profile = qqLoginService.fetchProfile(code, state);
            ChatLoginResponse login = chatService.loginWithQq(
                    profile.openId(), profile.nickname(), profile.avatarUrl());
            return redirect("/chat?qqTicket=" + encode(qqLoginService.createTicket(login)));
        } catch (QqLoginException | IllegalArgumentException ex) {
            return redirectWithError("qqError", ex.getMessage());
        }
    }

    @PostMapping("/qq/exchange")
    public ChatLoginResponse qqExchange(@Valid @RequestBody ChatWechatExchangeRequest request) {
        return qqLoginService.consumeTicket(request.ticket());
    }

    @GetMapping("/me")
    public ChatUserView me(@RequestHeader(value = "X-Chat-Token", required = false) String token) {
        return ChatUserView.from(chatService.requireUser(token));
    }

    /**
     * 修改自己的昵称（游客默认为「访客XXXX」）。
     */
    @PostMapping("/nickname")
    public ChatUserView updateNickname(@RequestHeader(value = "X-Chat-Token", required = false) String token,
                                       @RequestBody Map<String, String> body) {
        return chatService.updateNickname(token, body == null ? null : body.get("nickname"));
    }

    @GetMapping("/rooms")
    public List<ChatRoomView> rooms(@RequestHeader(value = "X-Chat-Token", required = false) String token) {
        chatService.requireUser(token);
        return chatService.listRooms();
    }

    /**
     * @ 提及的候选用户，包含不在线的用户。
     */
    @GetMapping("/users")
    public List<ChatUserView> mentionUsers(@RequestHeader(value = "X-Chat-Token", required = false) String token,
                                           @RequestParam(required = false) String keyword) {
        chatService.requireUser(token);
        return chatService.searchMentionableUsers(keyword);
    }

    @PostMapping("/rooms")
    @ResponseStatus(HttpStatus.CREATED)
    public ChatRoomView createRoom(@RequestHeader(value = "X-Chat-Token", required = false) String token,
                                   @Valid @RequestBody ChatCreateRoomRequest request) {
        ChatUser user = chatService.requireUser(token);
        return chatService.createRoom(ChatUserView.from(user), request);
    }

    @GetMapping("/rooms/{roomId}/messages")
    public List<ChatMessageView> messages(@RequestHeader(value = "X-Chat-Token", required = false) String token,
                                          @PathVariable Long roomId,
                                          @RequestParam(required = false) Long beforeId,
                                          @RequestParam(defaultValue = "30") int limit) {
        chatService.requireUser(token);
        return chatService.listMessages(roomId, beforeId, limit);
    }

    @PostMapping("/upload")
    public ChatUploadView upload(@RequestHeader(value = "X-Chat-Token", required = false) String token,
                                 @RequestParam("file") MultipartFile file) {
        chatService.requireUser(token);
        return new ChatUploadView(uploadService.store(file));
    }

    /**
     * 上传自定义头像：服务端统一裁剪缩放到 100x100。
     */
    @PostMapping("/avatar")
    public ChatUserView uploadAvatar(@RequestHeader(value = "X-Chat-Token", required = false) String token,
                                     @RequestParam("file") MultipartFile file) {
        chatService.requireUser(token);
        return chatService.updateAvatar(token, uploadService.storeAvatar(file));
    }

    /**
     * 使用网络图片作为头像：服务端下载后裁剪缩放到 100x100。
     */
    @PostMapping("/avatar/url")
    public ChatUserView avatarFromUrl(@RequestHeader(value = "X-Chat-Token", required = false) String token,
                                      @RequestBody Map<String, String> body) {
        chatService.requireUser(token);
        return chatService.updateAvatar(token, uploadService.storeAvatarFromUrl(body == null ? null : body.get("url")));
    }

    /**
     * 使用 WeAvatar 生成随机头像（服务端裁剪缩放到 100x100）。
     */
    @PostMapping("/avatar/random")
    public ChatUserView randomAvatar(@RequestHeader(value = "X-Chat-Token", required = false) String token) {
        chatService.requireUser(token);
        return chatService.updateAvatar(token, uploadService.storeRandomAvatar());
    }

    /**
     * 移除自定义头像，恢复昵称首字头像。
     */
    @DeleteMapping("/avatar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeAvatar(@RequestHeader(value = "X-Chat-Token", required = false) String token) {
        chatService.updateAvatar(token, null);
    }

    @PostMapping("/upload/file")
    public ChatUploadView uploadFile(@RequestHeader(value = "X-Chat-Token", required = false) String token,
                                     @RequestParam("file") MultipartFile file) {
        chatService.requireUser(token);
        return new ChatUploadView(uploadService.storeFile(file));
    }

    private static ResponseEntity<Void> redirectWithError(String message) {
        return redirectWithError("wechatError", message == null ? "微信登录失败" : message);
    }

    private static ResponseEntity<Void> redirectWithError(String param, String message) {
        return redirect("/chat?" + param + "=" + encode(message == null ? "登录失败，请重试" : message));
    }

    private static ResponseEntity<Void> redirect(String location) {
        return ResponseEntity.status(HttpStatus.FOUND).header("Location", location).build();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String clientIp(HttpServletRequest request) {
        String ip = firstHeaderValue(request.getHeader("X-Forwarded-For"));
        if (ip == null) {
            ip = firstHeaderValue(request.getHeader("X-Real-IP"));
        }
        if (ip == null) {
            ip = request.getRemoteAddr();
        }
        return normalizeIp(ip);
    }

    private static String firstHeaderValue(String header) {
        if (header == null) {
            return null;
        }
        int comma = header.indexOf(',');
        String value = (comma >= 0 ? header.substring(0, comma) : header).strip();
        return value.isEmpty() ? null : value;
    }

    private static String normalizeIp(String ip) {
        String value = ip == null ? "" : ip.strip();
        if (value.startsWith("[")) {
            int end = value.indexOf(']');
            if (end > 0) {
                return value.substring(1, end);
            }
        }
        int firstColon = value.indexOf(':');
        if (firstColon > 0 && value.indexOf('.') > 0 && value.indexOf(':', firstColon + 1) < 0) {
            return value.substring(0, firstColon);
        }
        return value;
    }

    private static String hashIp(String ip) {
        return sha256("youth-ui-guest:" + ip);
    }

    /**
     * 设备指纹：IP + User-Agent，用于在浏览器本地存储被清空时仍复用同一游客身份。
     */
    private static String hashDevice(String ip, String userAgent) {
        return sha256("youth-ui-device:" + ip + "|" + (userAgent == null ? "" : userAgent));
    }

    private static String sha256(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("无法初始化摘要算法", ex);
        }
    }
}
