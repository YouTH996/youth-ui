package cn.youth996.uisite.repository;

import cn.youth996.uisite.domain.ChatUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ChatUserRepository extends JpaRepository<ChatUser, Long> {

    Optional<ChatUser> findByToken(String token);

    Optional<ChatUser> findByOpenId(String openId);

    boolean existsByNickname(String nickname);

    boolean existsByGuestIpHashAndBannedTrue(String guestIpHash);

    @Query("""
            select u from ChatUser u
            where (:keyword is null
                   or lower(u.nickname) like lower(concat('%', :keyword, '%'))
                   or lower(u.openId) like lower(concat('%', :keyword, '%')))
              and (:banned is null or u.banned = :banned)
            order by u.lastActiveAt desc
            """)
    Page<ChatUser> searchForAdmin(@Param("keyword") String keyword,
                                  @Param("banned") Boolean banned,
                                  Pageable pageable);
}
