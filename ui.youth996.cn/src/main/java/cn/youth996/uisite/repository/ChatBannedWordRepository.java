package cn.youth996.uisite.repository;

import cn.youth996.uisite.domain.ChatBannedWord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ChatBannedWordRepository extends JpaRepository<ChatBannedWord, Long> {

    Optional<ChatBannedWord> findByWord(String word);

    boolean existsByWord(String word);

    List<ChatBannedWord> findAllByOrderByIdDesc();
}
