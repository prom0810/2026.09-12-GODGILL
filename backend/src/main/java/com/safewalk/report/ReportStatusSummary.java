package com.safewalk.report;

/**
 * 제보 상태별 개수.
 *  - GET /api/risk-reports/me/summary     : 내 제보 (내 제보 화면 위쪽 요약)
 *  - GET /api/admin/risk-reports/summary  : 전체 제보 (관리자 "처리 대기" 배지)
 */
public record ReportStatusSummary(long pending, long approved, long rejected) {
}
