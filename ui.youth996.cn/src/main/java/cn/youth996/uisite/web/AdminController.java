package cn.youth996.uisite.web;

import cn.youth996.uisite.dto.AdminChatMessagePage;
import cn.youth996.uisite.dto.AdminChatUserPage;
import cn.youth996.uisite.dto.ChatBannedWordView;
import cn.youth996.uisite.dto.ChatRoomView;
import cn.youth996.uisite.dto.ChatUserView;
import cn.youth996.uisite.dto.ContentUpdateRequest;
import cn.youth996.uisite.dto.ContentView;
import cn.youth996.uisite.dto.VersionRequest;
import cn.youth996.uisite.dto.VersionView;
import cn.youth996.uisite.service.ChatAdminService;
import cn.youth996.uisite.service.ChatModerationService;
import cn.youth996.uisite.service.ChatService;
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
    private final ChatAdminService chatAdminService;
    private final ChatService chatService;
    private final ChatModerationService moderationService;

    public AdminController(SiteService siteService, VersionService versionService,
                           ChatAdminService chatAdminService, ChatService chatService,
                           ChatModerationService moderationService) {
        this.siteService = siteService;
        this.versionService = versionService;
        this.chatAdminService = chatAdminService;
        this.chatService = chatService;
        this.moderationService = moderationService;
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

    @GetMapping("/chat/rooms")
    public List<ChatRoomView> chatRooms() {
        return chatService.listRooms();
    }

    @GetMapping("/chat/messages")
    public AdminChatMessagePage chatMessages(@RequestParam(required = false) Long roomId,
                                             @RequestParam(required = false) String keyword,
                                             @RequestParam(defaultValue = "0") int page,
                                             @RequestParam(defaultValue = "20") int size) {
        return chatAdminService.listMessages(roomId, keyword, page, size);
    }

    @DeleteMapping("/chat/messages/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteChatMessage(@PathVariable Long id) {
        chatAdminService.deleteMessage(id);
    }

    @GetMapping("/chat/users")
    public AdminChatUserPage chatUsers(@RequestParam(required = false) String keyword,
                                       @RequestParam(required = false) Boolean banned,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "20") int size) {
        return chatAdminService.listUsers(keyword, banned, page, size);
    }

    @PostMapping("/chat/users/{id}/ban")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void banChatUser(@PathVariable Long id, @RequestBody(required = false) Map<String, String> body) {
        chatAdminService.banUser(id, body == null ? null : body.get("reason"));
    }

    @PostMapping("/chat/users/{id}/unban")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unbanChatUser(@PathVariable Long id) {
        chatAdminService.unbanUser(id);
    }

    @PostMapping("/chat/users/{id}/tag")
    public ChatUserView updateChatUserTag(@PathVariable Long id,
                                          @RequestBody(required = false) Map<String, String> body) {
        return chatAdminService.updateTag(id, body == null ? null : body.get("tag"));
    }

    @GetMapping("/chat/banned-words")
    public List<ChatBannedWordView> bannedWords() {
        return moderationService.list();
    }

    @PostMapping("/chat/banned-words")
    @ResponseStatus(HttpStatus.CREATED)
    public ChatBannedWordView addBannedWord(@RequestBody(required = false) Map<String, String> body) {
        return moderationService.add(body == null ? null : body.get("word"));
    }

    @DeleteMapping("/chat/banned-words/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeBannedWord(@PathVariable Long id) {
        moderationService.remove(id);
    }
}
