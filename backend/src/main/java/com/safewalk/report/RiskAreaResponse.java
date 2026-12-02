package com.safewalk.report;

/**
 * 위험구역 응답 (GET /api/risk-areas 항목, 관리자 API 공통).
 * { "riskAreaId": 1, "riskType": "OTHER", "riskTypeLabel": "기타", "source": "PUBLIC_DATA",
 *   "lat": 36.8046, "lng": 127.1501, "radius": 250.0, "riskScore": 0.7, "description": "...",
 *   "status": "ACTIVE", "createdAt": "...", "updatedAt": null }
 * status·createdAt·updatedAt은 2026-11-23에 추가 (공개 목록은 ACTIVE만 주므로 status는 항상 ACTIVE).
 */
public record RiskAreaResponse(
        Long riskAreaId,
        String riskType,
        String riskTypeLabel,
        String source,
        double lat,
        double lng,
        double radius,
        double riskScore,
        String description,
        String status,
        java.time.OffsetDateTime createdAt,
        java.time.OffsetDateTime updatedAt
) {
    public static RiskAreaResponse from(RiskArea area) {
        return new RiskAreaResponse(
                area.getRiskAreaId(),
                area.getRiskType().name(),
                area.getRiskType().getLabel(),
                area.getSource().name(),
                area.getLat(),
                area.getLng(),
                area.getRadius(),
                area.getRiskScore(),
                area.getDescription(),
                area.getStatus().name(),
                area.getCreatedAt(),
                area.getUpdatedAt()
        );
    }
}
