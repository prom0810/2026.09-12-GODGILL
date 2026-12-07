package com.safewalk.report;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 제보 응답. riskType은 코드(DARK_ROAD 등), riskTypeLabel은 화면 표시용 한글.
 * rejectReason: 반려 사유 (반려된 제보만, 없으면 null). 반려된 제보는 작성자 본인(내 제보·상세)과
 * 관리자 API에서만 나오므로 다른 사용자에게는 보이지 않는다.
 */
public record RiskReportResponse(
        Long reportId,
        String riskType,
        String riskTypeLabel,
        double lat,
        double lng,
        String address,
        String description,
        boolean anonymous,
        String authorName,
        boolean mine,
        String status,
        String rejectReason,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        List<RiskReportImageResponse> images
) {

    public static RiskReportResponse of(
            RiskReport report,
            Long viewerId,
            List<RiskReportImageResponse> images
    ) {
        return new RiskReportResponse(
                report.getReportId(),
                report.getRiskType().name(),
                report.getRiskType().getLabel(),
                report.getLat(),
                report.getLng(),
                report.getAddress(),
                report.getDescription(),
                report.isAnonymous(),
                report.isAnonymous() ? "익명" : report.getUser().getName(),
                report.getUser().getUserId().equals(viewerId),
                report.getStatus().name(),
                report.getStatus() == ReportStatus.REJECTED ? report.getRejectReason() : null,
                report.getCreatedAt(),
                report.getUpdatedAt(),
                images
        );
    }
}
