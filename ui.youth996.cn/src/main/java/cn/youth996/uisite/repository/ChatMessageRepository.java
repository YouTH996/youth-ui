package cn.youth996.uisite.repository;

import cn.youth996.uisite.domain.ChatMessage;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    List<ChatMessage> findByRoomIdOrderByIdDesc(Long roomId, Pageable pageable);

    List<ChatMessage> findByRoomIdAndIdLessThanOrderByIdDesc(Long roomId, Long beforeId, Pageable pageable);

    Optional<ChatMessage> findFirstByRoomIdOrderByIdDesc(Long roomId);

    long countByRoomId(Long roomId);

    @Query("""
            select m from ChatMessage m
            where (:roomId is null or m.roomId = :roomId)
              and (:keyword is null
                   or lower(m.content) like lower(concat('%', :keyword, '%'))
                   or lower(m.nickname) like lower(concat('%', :keyword, '%')))
            order by m.id desc
            """)
    Page<ChatMessage> searchForAdmin(@Param("roomId") Long roomId,
                                     @Param("keyword") String keyword,
                                     Pageable pageable);

    /**
     * 用户修改昵称后，同步历史消息里的昵称与头像配色快照。
     */
    @Modifying
    @Query("update ChatMessage m set m.nickname = :nickname, m.avatarColor = :avatarColor where m.userId = :userId")
    int updateAuthorProfile(@Param("userId") Long userId,
                            @Param("nickname") String nickname,
                            @Param("avatarColor") String avatarColor);
}
