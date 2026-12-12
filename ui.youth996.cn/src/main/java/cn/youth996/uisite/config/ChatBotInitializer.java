package cn.youth996.uisite.config;

import cn.youth996.uisite.service.ChatService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 启动时确保机器人账号存在，并注册为“始终在线”的成员。
 */
@Component
public class ChatBotInitializer implements ApplicationRunner {

    private final ChatService chatService;
    private final boolean botEnabled;

    public ChatBotInitializer(ChatService chatService,
                              @Value("${site.chat.bot.enabled:true}") boolean botEnabled) {
        this.chatService = chatService;
        this.botEnabled = botEnabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (botEnabled) {
            chatService.ensureBotUser();
        }
    }
}
