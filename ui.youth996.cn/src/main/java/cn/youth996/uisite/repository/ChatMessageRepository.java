package cn.youth996.uisite.repository;

import cn.youth996.uisite.domain.ChatMessage;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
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
}
