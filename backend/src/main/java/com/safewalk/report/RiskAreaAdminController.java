package com.safewalk.report;

import com.safewalk.global.ApiResponse;
import com.safewalk.global.LoginUser;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 API. "Authorization: Bearer {토큰}"이 필요하고, 관리자(DB users.is_admin)가 아니면 403.
 * 공개 위험구역 조회(GET /api/risk-areas)는 토큰 없이 열려 있어서, 관리 기능은 /api/admin 아래에 둔다.
 *
 *  - GET   /api/admin/risk-areas                         위험구역 전체 (해결된 구역 포함, 최근 등록순)
 *  - POST  /api/admin/risk-areas                         위험구역 직접 등록
 *  - PATCH /api/admin/risk-areas/{riskAreaId}            위험구역 수정·해결 처리 (status=RESOLVED) / 다시 사용 (ACTIVE)
 *  - POST  /api/admin/risk-reports/{reportId}/approve    제보를 위험구역으로 등록 (제보는 "지도 반영")
 *  - POST  /api/admin/risk-reports/{reportId}/reject     제보 반려 (본문 { "reason": "..." } 선택)
 *  - GET   /api/admin/risk-reports?status=PENDING        상태별 제보 목록 (PENDING은 오래된 순, 나머지는 최신순)
 *  - GET   /api/admin/risk-reports/summary               상태별 제보 개수 (처리 대기 배지)
 */
@RestController
@RequestMapping("/api/admin")
public class RiskAreaAdminController {

    private final RiskAreaAdminService adminService;

    public RiskAreaAdminController(RiskAreaAdminService adminService) {
        this.adminService = adminService;
    }

    @GetMapping("/risk-areas")
    public ApiResponse<List<RiskAreaResponse>> list(@LoginUser Long userId) {
        return ApiResponse.ok(adminService.list(userId));
    }

    @PostMapping("/risk-areas")
    public ApiResponse<RiskAreaResponse> create(
            @LoginUser Long userId,
            @RequestBody(required = false) RiskAreaAdminRequests.Create request
    ) {
        return ApiResponse.ok(adminService.create(userId, request));
    }

    @PatchMapping("/risk-areas/{riskAreaId}")
    public ApiResponse<RiskAreaResponse> update(
            @LoginUser Long userId,
            @PathVariable Long riskAreaId,
            @RequestBody(required = false) RiskAreaAdminRequests.Update request
    ) {
        return ApiResponse.ok(adminService.update(userId, riskAreaId, request));
    }

    @PostMapping("/risk-reports/{reportId}/approve")
    public ApiResponse<RiskAreaAdminRequests.Approved> approve(
            @LoginUser Long userId,
            @PathVariable Long reportId,
            @RequestBody(required = false) RiskAreaAdminRequests.Approve request
    ) {
        return ApiResponse.ok(adminService.approve(userId, reportId, request));
    }

    @PostMapping("/risk-reports/{reportId}/reject")
    public ApiResponse<RiskReportResponse> reject(
            @LoginUser Long userId,
            @PathVariable Long reportId,
            @RequestBody(required = false) RiskAreaAdminRequests.Reject request
    ) {
        return ApiResponse.ok(adminService.reject(userId, reportId, request));
    }

    @GetMapping("/risk-reports")
    public ApiResponse<RiskReportPageResponse> reports(
            @LoginUser Long userId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.ok(adminService.listReports(userId, status, page, size));
    }

    @GetMapping("/risk-reports/summary")
    public ApiResponse<ReportStatusSummary> reportSummary(@LoginUser Long userId) {
        return ApiResponse.ok(adminService.summary(userId));
    }
}
