package com.safewalk.report;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RiskReportRepository extends JpaRepository<RiskReport, Long> {

    /** 반려된 제보를 제외한 커뮤니티 목록. 같은 시각에는 최신 ID가 먼저 온다. */
    Slice<RiskReport> findByStatusNotOrderByCreatedAtDescReportIdDesc(
            ReportStatus status,
            Pageable pageable
    );

    /** 내가 작성한 제보 목록 (반려 포함, 최신순). 같은 시각에는 최신 ID가 먼저 온다. */
    Slice<RiskReport> findByUser_UserIdOrderByCreatedAtDescReportIdDesc(Long userId, Pageable pageable);

    /** 관리자 처리 대기 목록: 오래된 제보부터 (먼저 들어온 제보를 먼저 처리) */
    Slice<RiskReport> findByStatusOrderByCreatedAtAscReportIdAsc(ReportStatus status, Pageable pageable);

    /** 관리자 목록 (등록·반려된 제보): 최신순 */
    Slice<RiskReport> findByStatusOrderByCreatedAtDescReportIdDesc(ReportStatus status, Pageable pageable);

    /** 상태별 개수 (관리자 처리 대기 배지 등) */
    long countByStatus(ReportStatus status);

    /** 내 제보의 상태별 개수 (내 제보 화면 요약) */
    long countByUser_UserIdAndStatus(Long userId, ReportStatus status);

    /** 본인이 작성한 제보 1건 */
    Optional<RiskReport> findByReportIdAndUser_UserId(Long reportId, Long userId);

    /**
     * 본인이 작성한 제보 1건을 쓰기 잠금과 함께 조회한다.
     * 같은 제보에 사진 추가가 동시에 들어와도 "제보당 최대 장수" 규칙이 깨지지 않게 하기 위함.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RiskReport r where r.reportId = :reportId and r.user.userId = :userId")
    Optional<RiskReport> findOwnedForUpdate(@Param("reportId") Long reportId, @Param("userId") Long userId);

    /** 관리자 승인·반려용: 제보 1건을 쓰기 잠금과 함께 조회 (같은 제보를 동시에 처리하지 않게) */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RiskReport r where r.reportId = :reportId")
    Optional<RiskReport> findByIdForUpdate(@Param("reportId") Long reportId);
}
