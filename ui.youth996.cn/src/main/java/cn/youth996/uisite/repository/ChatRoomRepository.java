package cn.youth996.uisite.repository;

import cn.youth996.uisite.domain.ChatRoom;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ChatRoomRepository extends JpaRepository<ChatRoom, Long> {

    List<ChatRoom> findAllByOrderBySortOrderAscIdAsc();
}
