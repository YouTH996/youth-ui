package cn.youth996.uisite.repository;

import cn.youth996.uisite.domain.ChatUser;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ChatUserRepository extends JpaRepository<ChatUser, Long> {

    Optional<ChatUser> findByToken(String token);

    Optional<ChatUser> findByOpenId(String openId);

    boolean existsByNickname(String nickname);
}
