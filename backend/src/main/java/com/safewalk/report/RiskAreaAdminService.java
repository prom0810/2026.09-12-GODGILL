package com.safewalk.report;

import com.safewalk.user.UserService;
import java.util.List;
import java.util.Locale;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 관리자 기능: 위험구역 등록·수정(해결 처리 포함)과 제보 승인·반려.
 * 관리자는 DB users.is_admin으로 지정한다. 관리자가 아니면 모든 기능이 403.
 *
 * 바뀐 위험구역은 앱이 다음에 GET /api/risk-areas를 받을 때(앱 시작, 6시간마다, 관리자 앱은 수정 직후)
 * 경로 점수와 안내 중 알림에 반영된다.
 */
@Service
public class RiskAreaAdminService {

    static final double MIN_RADIUS = 10;
    static final double MAX_RADIUS = 2000;
    static final int MAX_DESCRIPTION = 500;
    static final int MAX_REJECT_REASON = 200;
    static final int MAX_PAGE_SIZE = 50;

    private final RiskAreaRepository riskAreaRepository;
    private final RiskReportRepository reportRepository;
    private final RiskReportImageRepository imageRepository;
    private final RiskReportImageService imageService;
    private final UserService userService;

    public RiskAreaAdminService(
            RiskAreaRepository riskAreaRepository,
            RiskReportRepository reportRepository,
            RiskReportImageRepository imageRepository,
            RiskReportImageService imageService,
            UserService userService
    ) {
        this.riskAreaRepository = riskAreaRepository;
        this.reportRepository = reportRepository;
        this.imageRepository = imageRepository;
        this.imageService = imageService;
        this.userService = userService;
    }

    // ── 위험구역 ─────────────────────────────────────────────────────────

    /** GET /api/admin/risk-areas — 해결된 구역까지 전체, 최근 등록순 */
    @Transactional(readOnly = true)
    public List<RiskAreaResponse> list(Long adminId) {
        userService.getActiveAdmin(adminId);
        return riskAreaRepository.findAllByOrderByRiskAreaIdDesc().stream()
                .map(RiskAreaResponse::from)
                .toList();
    }

    /** POST /api/admin/risk-areas — 직접 등록 */
    @Transactional
    public RiskAreaResponse create(Long adminId, RiskAreaAdminRequests.Create request) {
        userService.getActiveAdmin(adminId);
        if (request == null) {
            throw new IllegalArgumentException("요청 본문이 없습니다.");
        }
        RiskType riskType = RiskType.from(request.riskType());
        if (request.lat() == null || request.lng() == null) {
            throw new IllegalArgumentException("lat과 lng를 입력해 주세요.");
        }
        validateCoordinate(request.lat(), request.lng());
        double radius = requireRadius(request.radius());
        double riskScore = requireRiskScore(request.riskScore());
        RiskArea area = new RiskArea(riskType, RiskAreaSource.PUBLIC_DATA, request.lat(), request.lng(),
                radius, riskScore, cleanDescription(request.description()));
        return RiskAreaResponse.from(riskAreaRepository.save(area));
    }

    /** PATCH /api/admin/risk-areas/{riskAreaId} — 보낸 값만 바꾼다 */
    @Transactional
    public RiskAreaResponse update(Long adminId, Long riskAreaId, RiskAreaAdminRequests.Update request) {
        userService.getActiveAdmin(adminId);
        if (request == null) {
            throw new IllegalArgumentException("요청 본문이 없습니다.");
        }
        RiskArea area = riskAreaRepository.findById(riskAreaId)
                .orElseThrow(() -> new RiskAreaNotFoundException("위험구역을 찾을 수 없습니다."));

        // 모두 검사한 뒤에 바꾼다 (일부만 바뀐 채 400이 나가지 않게)
        RiskType riskType = request.riskType() == null ? null : RiskType.from(request.riskType());
        if ((request.lat() == null) != (request.lng() == null)) {
            throw new IllegalArgumentException("lat과 lng는 함께 보내야 합니다.");
        }
        if (request.lat() != null) {
            validateCoordinate(request.lat(), request.lng());
        }
        Double radius = request.radius() == null ? null : requireRadius(request.radius());
        Double riskScore = request.riskScore() == null ? null : requireRiskScore(request.riskScore());
        RiskAreaStatus status = request.status() == null ? null : parseStatus(request.status());
        String description = request.description() == null ? null : cleanDescription(request.description());

        if (riskType != null) {
            area.changeRiskType(riskType);
        }
        if (request.lat() != null) {
            area.moveTo(request.lat(), request.lng());
        }
        if (radius != null) {
            area.changeRadius(radius);
        }
        if (riskScore != null) {
            area.changeRiskScore(riskScore);
        }
        if (request.description() != null) {
            area.changeDescription(description);
        }
        if (status != null) {
            area.changeStatus(status);
        }
        area.touch();
        return RiskAreaResponse.from(area);
    }

    // ── 제보 승인·반려 ───────────────────────────────────────────────────

    /**
     * POST /api/admin/risk-reports/{reportId}/approve — 제보 위치·유형으로 위험구역을 만들고 제보를 승인(지도 반영)한다.
     * 처리 전(PENDING) 제보만 가능, 이미 처리됐으면 409.
     */
    @Transactional
    public RiskAreaAdminRequests.Approved approve(Long adminId, Long reportId, RiskAreaAdminRequests.Approve request) {
        userService.getActiveAdmin(adminId);
        if (request == null) {
            throw new IllegalArgumentException("요청 본문이 없습니다.");
        }
        double radius = requireRadius(request.radius());
        double riskScore = requireRiskScore(request.riskScore());

        RiskReport report = findPending(reportId);
        String description = request.description() != null
                ? cleanDescription(request.description())
                : cleanDescription(report.getDescription());
        RiskArea area = riskAreaRepository.save(new RiskArea(report.getRiskType(), RiskAreaSource.USER_REPORT,
                report.getLat(), report.getLng(), radius, riskScore, description));
        report.approve(area.getRiskAreaId());
        return new RiskAreaAdminRequests.Approved(toResponse(report, adminId), RiskAreaResponse.from(area));
    }

    /** 사유 없이 반려 */
    @Transactional
    public RiskReportResponse reject(Long adminId, Long reportId) {
        return reject(adminId, reportId, null);
    }

    /**
     * POST /api/admin/risk-reports/{reportId}/reject — 처리 전(PENDING) 제보만 가능.
     * 사유(reason)는 선택이고 200자 이하. 작성자는 내 제보에서 사유를 본다.
     */
    @Transactional
    public RiskReportResponse reject(Long adminId, Long reportId, RiskAreaAdminRequests.Reject request) {
        userService.getActiveAdmin(adminId);
        String reason = cleanRejectReason(request == null ? null : request.reason());
        RiskReport report = findPending(reportId);
        report.reject(reason);
        return toResponse(report, adminId);
    }

    // ── 제보 목록 (관리자) ───────────────────────────────────────────────

    /**
     * GET /api/admin/risk-reports?status=PENDING&page=0&size=20 — 상태별 제보 목록 (반려 포함, 모든 사용자).
     * PENDING(기본)은 오래된 제보부터, APPROVED·REJECTED는 최신순.
     */
    @Transactional(readOnly = true)
    public RiskReportPageResponse listReports(Long adminId, String status, int page, int size) {
        userService.getActiveAdmin(adminId);
        ReportStatus reportStatus = parseReportStatus(status);
        if (page < 0) {
            throw new IllegalArgumentException("page는 0 이상이어야 합니다.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size는 1~" + MAX_PAGE_SIZE + " 사이여야 합니다.");
        }
        PageRequest pageable = PageRequest.of(page, size);
        Slice<RiskReport> reports = reportStatus == ReportStatus.PENDING
                ? reportRepository.findByStatusOrderByCreatedAtAscReportIdAsc(reportStatus, pageable)
                : reportRepository.findByStatusOrderByCreatedAtDescReportIdDesc(reportStatus, pageable);
        List<RiskReportResponse> items = reports.getContent().stream()
                .map(report -> toResponse(report, adminId))
                .toList();
        return new RiskReportPageResponse(items, page, size, reports.hasNext());
    }

    /** GET /api/admin/risk-reports/summary — 전체 제보의 상태별 개수 (처리 대기 배지) */
    @Transactional(readOnly = true)
    public ReportStatusSummary summary(Long adminId) {
        userService.getActiveAdmin(adminId);
        return new ReportStatusSummary(
                reportRepository.countByStatus(ReportStatus.PENDING),
                reportRepository.countByStatus(ReportStatus.APPROVED),
                reportRepository.countByStatus(ReportStatus.REJECTED));
    }

    private RiskReport findPending(Long reportId) {
        RiskReport report = reportRepository.findByIdForUpdate(reportId)
                .orElseThrow(() -> new RiskReportNotFoundException("제보를 찾을 수 없습니다."));
        if (report.getStatus() != ReportStatus.PENDING) {
            throw new RiskReportStateException(report.getStatus() == ReportStatus.APPROVED
                    ? "이미 위험구역으로 등록된 제보입니다."
                    : "이미 반려된 제보입니다.");
        }
        return report;
    }

    private RiskReportResponse toResponse(RiskReport report, Long viewerId) {
        List<RiskReportImage> images = imageRepository.findByReport_ReportIdOrderByImageIdAsc(report.getReportId());
        return RiskReportResponse.of(report, viewerId, imageService.toResponses(images));
    }

    // ── 값 검사 ─────────────────────────────────────────────────────────

    static double requireRadius(Double radius) {
        if (radius == null) {
            throw new IllegalArgumentException("radius(반경, m)를 입력해 주세요.");
        }
        if (radius.isNaN() || radius < MIN_RADIUS || radius > MAX_RADIUS) {
            throw new IllegalArgumentException("radius는 " + (int) MIN_RADIUS + "~" + (int) MAX_RADIUS + "m 사이여야 합니다.");
        }
        return radius;
    }

    static double requireRiskScore(Double riskScore) {
        if (riskScore == null) {
            throw new IllegalArgumentException("riskScore(위험 점수)를 입력해 주세요.");
        }
        if (riskScore.isNaN() || riskScore <= 0 || riskScore > 1) {
            throw new IllegalArgumentException("riskScore는 0보다 크고 1 이하여야 합니다.");
        }
        return riskScore;
    }

    static void validateCoordinate(double lat, double lng) {
        if (Double.isNaN(lat) || lat < -90 || lat > 90) {
            throw new IllegalArgumentException("lat은 -90~90 사이여야 합니다.");
        }
        if (Double.isNaN(lng) || lng < -180 || lng > 180) {
            throw new IllegalArgumentException("lng는 -180~180 사이여야 합니다.");
        }
    }

    static RiskAreaStatus parseStatus(String value) {
        try {
            return RiskAreaStatus.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("status는 ACTIVE 또는 RESOLVED여야 합니다.");
        }
    }

    /** 생략하면 PENDING. PENDING / APPROVED / REJECTED (대소문자 무관) */
    static ReportStatus parseReportStatus(String value) {
        if (value == null || value.isBlank()) {
            return ReportStatus.PENDING;
        }
        try {
            return ReportStatus.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("status는 PENDING, APPROVED, REJECTED 중 하나여야 합니다.");
        }
    }

    /** 반려 사유: 앞뒤 공백 제거, 빈 값은 null(사유 없음), 200자 초과는 400 */
    static String cleanRejectReason(String reason) {
        if (reason == null) {
            return null;
        }
        String trimmed = reason.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_REJECT_REASON) {
            throw new IllegalArgumentException("반려 사유는 " + MAX_REJECT_REASON + "자 이하여야 합니다.");
        }
        return trimmed;
    }

    /** 앞뒤 공백 제거, 빈 문자열은 null(설명 없음), 500자 초과는 400 */
    static String cleanDescription(String description) {
        if (description == null) {
            return null;
        }
        String trimmed = description.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_DESCRIPTION) {
            throw new IllegalArgumentException("description은 " + MAX_DESCRIPTION + "자 이하여야 합니다.");
        }
        return trimmed;
    }
}
