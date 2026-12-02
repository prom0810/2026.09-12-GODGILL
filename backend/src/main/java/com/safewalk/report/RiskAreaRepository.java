package com.safewalk.report;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RiskAreaRepository extends JpaRepository<RiskArea, Long> {

    List<RiskArea> findByStatusOrderByRiskAreaIdAsc(RiskAreaStatus status);

    /** 관리자 목록: 전체 상태, 최근 등록순 */
    List<RiskArea> findAllByOrderByRiskAreaIdDesc();
}
