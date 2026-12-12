package cn.youth996.uisite.repository;

import cn.youth996.uisite.domain.ChatUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ChatUserRepository extends JpaRepository<ChatUser, Long> {

    Optional<ChatUser> findByToken(String token);

    Optional<ChatUser> findByOpenId(String openId);

    Optional<ChatUser> findFirstByNicknameIgnoreCase(String nickname);

    boolean existsByNickname(String nickname);

    boolean existsByGuestIpHashAndBannedTrue(String guestIpHash);

    /**
     * 同一设备（IP + User-Agent 摘要）最近使用的游客身份，用于避免每次进入都生成新身份。
     */
    Optional<ChatUser> findFirstByGuestDeviceHashOrderByLastActiveAtDesc(String guestDeviceHash);

    /**
     * @ 提及的候选用户：未被封禁，按最近活跃排序。
     */
    @Query("""
            select u from ChatUser u
            where u.banned = false
              and (:keyword = '' or lower(u.nickname) like lower(concat('%', :keyword, '%')))
            order by u.lastActiveAt desc
            """)
    List<ChatUser> searchMentionable(@Param("keyword") String keyword, Pageable pageable);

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
