package com.safewalk.report;

/**
 * 관리자 위험구역 API 요청.
 *
 * 값 범위 (RiskAreaAdminService에서 검사, 벗어나면 400)
 *  - radius: 10 ~ 2000 (m)
 *  - riskScore: 0 초과 1 이하. 경로 구간 감점의 최대값(구역 중심에서 최대, 경계에서 0). 목업 구역은 0.5~0.7
 *  - description: 500자 이하
 */
public final class RiskAreaAdminRequests {

    private RiskAreaAdminRequests() {
    }

    /**
     * POST /api/admin/risk-areas — 직접 등록 (출처 PUBLIC_DATA)
     * { "riskType": "DARK_ROAD", "lat": 36.81, "lng": 127.15, "radius": 150, "riskScore": 0.6, "description": "..." }
     * riskType·lat·lng·radius·riskScore 필수.
     */
    public record Create(String riskType, Double lat, Double lng, Double radius, Double riskScore, String description) {
    }

    /**
     * PATCH /api/admin/risk-areas/{riskAreaId} — 보낸 값만 바꾼다.
     * status: ACTIVE(다시 사용) / RESOLVED(해결 — 경로 점수·알림에서 빠짐)
     * description을 빈 문자열로 보내면 설명을 지운다. lat·lng는 함께 보내야 한다.
     */
    public record Update(String riskType, Double lat, Double lng, Double radius, Double riskScore,
                         String description, String status) {
    }

    /**
     * POST /api/admin/risk-reports/{reportId}/approve — 제보를 위험구역으로 등록 (출처 USER_REPORT)
     * { "radius": 150, "riskScore": 0.6, "description": "..." }
     * 위치·유형은 제보 값을 쓴다. description을 생략하면 제보 내용을 쓴다. radius·riskScore 필수.
     */
    public record Approve(Double radius, Double riskScore, String description) {
    }

    /**
     * POST /api/admin/risk-reports/{reportId}/reject — 제보 반려
     * { "reason": "중복 제보" } — 선택. 생략하거나 빈 값이면 사유 없이 반려. 200자 이하.
     * 앱은 "중복 제보 / 위치 확인 불가 / 이미 해결됨 / 안전과 관련 없음" 중에서 고르거나 직접 입력한다.
     */
    public record Reject(String reason) {
    }

    /** 승인 결과: 처리된 제보와 새로 만든 위험구역 */
    public record Approved(RiskReportResponse report, RiskAreaResponse riskArea) {
    }
}
