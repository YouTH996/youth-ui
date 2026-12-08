package cn.youth996.uisite.repository;

import cn.youth996.uisite.domain.SiteContent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SiteContentRepository extends JpaRepository<SiteContent, Long> {

    Optional<SiteContent> findByContentKey(String contentKey);

    List<SiteContent> findAllByOrderBySortOrderAscIdAsc();
}
