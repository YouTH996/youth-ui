package cn.youth996.uisite.service;

import cn.youth996.uisite.domain.ChatBannedWord;
import cn.youth996.uisite.dto.ChatBannedWordView;
import cn.youth996.uisite.repository.ChatBannedWordRepository;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;

/**
 * 违禁词过滤：命中的文本会被替换为等长星号，昵称/群名等资料命中时直接拒绝或打码。
 * 词库可在后台维护，数据库为空时会写入一份内置常用词。
 */
@Service
public class ChatModerationService {

    private static final Logger log = LoggerFactory.getLogger(ChatModerationService.class);

    private static final List<String> DEFAULT_WORDS = List.of(
            "傻逼", "傻b", "煞笔", "二逼", "妈的", "他妈的", "草泥马", "卧槽", "操你", "日你妈", "尼玛", "狗日的",
            "贱人", "婊子", "滚你妈", "去死吧", "fuck", "shit",
            "色情", "黄片", "约炮", "一夜情", "赌博", "博彩", "六合彩", "代开发票", "办证", "刷单", "兼职日结",
            "加微信", "加vx", "贷款秒批", "毒品", "冰毒", "大麻", "枪支", "法轮功", "分裂国家"
    );

    private final ChatBannedWordRepository repository;

    private volatile List<String> words = List.of();

    public ChatModerationService(ChatBannedWordRepository repository) {
        this.repository = repository;
    }

    @PostConstruct
    public void init() {
        try {
            if (repository.count() == 0) {
                DEFAULT_WORDS.forEach(word -> repository.save(new ChatBannedWord(word)));
                log.info("chat banned words seeded: {}", DEFAULT_WORDS.size());
            }
        } catch (RuntimeException ex) {
            log.warn("seed banned words failed: {}", ex.getMessage());
        }
        reload();
    }

    /**
     * 重新加载词库，长词优先，保证「加微信号」不会被「加微信」拆开后漏掉部分字符。
     */
    public void reload() {
        List<String> loaded = repository.findAll().stream()
                .map(ChatBannedWord::getWord)
                .filter(word -> word != null && !word.isBlank())
                .map(String::strip)
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
        this.words = loaded;
        log.info("chat banned words loaded: {}", loaded.size());
    }

    public boolean contains(String text) {
        if (text == null || text.isEmpty() || words.isEmpty()) {
            return false;
        }
        for (String word : words) {
            if (indexOfIgnoreCase(text, word, 0) >= 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * 把命中的违禁词替换为等长星号，保持文本长度与位置不变。
     */
    public String mask(String text) {
        if (text == null || text.isEmpty() || words.isEmpty()) {
            return text;
        }
        boolean[] hit = new boolean[text.length()];
        boolean matched = false;
        for (String word : words) {
            int from = 0;
            while (from <= text.length() - word.length()) {
                int index = indexOfIgnoreCase(text, word, from);
                if (index < 0) {
                    break;
                }
                for (int i = index; i < index + word.length() && i < hit.length; i++) {
                    hit[i] = true;
                }
                matched = true;
                from = index + word.length();
            }
        }
        if (!matched) {
            return text;
        }
        StringBuilder masked = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            masked.append(hit[i] ? '*' : text.charAt(i));
        }
        return masked.toString();
    }

    public List<ChatBannedWordView> list() {
        return repository.findAllByOrderByIdDesc().stream()
                .map(ChatModerationService::view)
                .toList();
    }

    @Transactional
    public ChatBannedWordView add(String rawWord) {
        String word = rawWord == null ? "" : rawWord.replaceAll("\\s+", " ").strip();
        if (word.length() < 2) {
            throw new IllegalArgumentException("违禁词至少 2 个字符");
        }
        if (word.codePointCount(0, word.length()) > 16) {
            throw new IllegalArgumentException("违禁词最多 16 个字符");
        }
        if (repository.existsByWord(word)) {
            throw new IllegalArgumentException("该违禁词已存在");
        }
        ChatBannedWord saved = repository.save(new ChatBannedWord(word));
        reload();
        return view(saved);
    }

    @Transactional
    public void remove(Long id) {
        if (id == null || !repository.existsById(id)) {
            throw new IllegalArgumentException("违禁词不存在");
        }
        repository.deleteById(id);
        reload();
    }

    private static ChatBannedWordView view(ChatBannedWord word) {
        return new ChatBannedWordView(word.getId(), word.getWord(), word.getCreatedAt().toString());
    }

    private static int indexOfIgnoreCase(String text, String word, int from) {
        int max = text.length() - word.length();
        for (int i = Math.max(0, from); i <= max; i++) {
            if (text.regionMatches(true, i, word, 0, word.length())) {
                return i;
            }
        }
        return -1;
    }
}
