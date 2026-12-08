package cn.youth996.uisite.repository;

import cn.youth996.uisite.domain.AppVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AppVersionRepository extends JpaRepository<AppVersion, Long> {

    List<AppVersion> findAllByOrderByPublishedAtDescIdDesc();

    List<AppVersion> findByPlatformOrderByPublishedAtDescIdDesc(String platform);
}
