package com.safewalk.report

import android.content.Context
import com.safewalk.common.network.AuthenticatedApiClient
import org.json.JSONObject

/** 관리자 화면의 위험구역 1개 (서버 RiskAreaResponse) */
data class AdminRiskArea(
    val riskAreaId: Long,
    val riskType: String,
    val riskTypeLabel: String,
    val source: String,
    val lat: Double,
    val lng: Double,
    val radius: Double,
    val riskScore: Double,
    val description: String,
    val status: String,
    val createdAt: String,
) {
    val active: Boolean get() = status == "ACTIVE"
    val sourceLabel: String get() = if (source == "USER_REPORT") "제보 승인" else "직접 등록"
}

/** 위험구역 등록·수정 입력값 */
data class RiskAreaDraft(
    val riskType: String,
    val lat: Double,
    val lng: Double,
    val radius: Double,
    val riskScore: Double,
    val description: String,
)

/**
 * 관리자 API (/api/admin/...). 관리자(서버 users.is_admin)가 아니면 서버가 403을 준다.
 * 화면은 [com.safewalk.auth.TokenStore.isAdmin]이 true일 때만 이 기능을 보여 준다.
 */
class RiskAreaAdminRepository(context: Context) {
    private val api = AuthenticatedApiClient(context)
    private val reportParser = RiskReportRepository(context)

    fun list(): List<AdminRiskArea> {
        val array = api.getArray("/api/admin/risk-areas")
        return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.toArea() }
    }

    fun create(draft: RiskAreaDraft): AdminRiskArea =
        api.postObject("/api/admin/risk-areas", draft.toJson()).toArea()

    fun update(riskAreaId: Long, draft: RiskAreaDraft): AdminRiskArea =
        api.patchObject("/api/admin/risk-areas/$riskAreaId", draft.toJson()).toArea()

    /** 해결 처리(RESOLVED) 또는 다시 사용(ACTIVE) */
    fun changeStatus(riskAreaId: Long, active: Boolean): AdminRiskArea =
        api.patchObject(
            "/api/admin/risk-areas/$riskAreaId",
            JSONObject().put("status", if (active) "ACTIVE" else "RESOLVED"),
        ).toArea()

    /** 제보를 위험구역으로 등록 (위치·유형은 제보 값, 설명을 비우면 제보 내용) */
    fun approveReport(reportId: Long, radius: Double, riskScore: Double, description: String): AdminRiskArea {
        val body = JSONObject().put("radius", radius).put("riskScore", riskScore)
        if (description.isNotBlank()) body.put("description", description.trim())
        return api.postObject("/api/admin/risk-reports/$reportId/approve", body)
            .getJSONObject("riskArea").toArea()
    }

    /** 제보 반려. reason이 비어 있으면 사유 없이 반려 (200자 이하) */
    fun rejectReport(reportId: Long, reason: String = "") {
        val body = JSONObject()
        if (reason.isNotBlank()) body.put("reason", reason.trim())
        api.post("/api/admin/risk-reports/$reportId/reject", body)
    }

    /** 상태별 제보 목록: PENDING은 오래된 순, APPROVED·REJECTED는 최신순 */
    fun reportPage(status: String, page: Int, size: Int = 20): RiskReportPage {
        val data = api.getObject("/api/admin/risk-reports?status=$status&page=$page&size=$size")
        return reportParser.parsePage(data, page)
    }

    /** 전체 제보 상태별 개수 (처리 대기 배지) */
    fun reportSummary(): ReportSummary =
        RiskReportRepository.parseSummary(api.getObject("/api/admin/risk-reports/summary"))

    private fun RiskAreaDraft.toJson() = JSONObject()
        .put("riskType", riskType)
        .put("lat", lat)
        .put("lng", lng)
        .put("radius", radius)
        .put("riskScore", riskScore)
        // 빈 문자열이면 서버가 설명을 지운다
        .put("description", description.trim())

    private fun JSONObject.toArea() = AdminRiskArea(
        riskAreaId = getLong("riskAreaId"),
        riskType = optString("riskType"),
        riskTypeLabel = optString("riskTypeLabel").ifBlank { optString("riskType") },
        source = optString("source"),
        lat = getDouble("lat"),
        lng = getDouble("lng"),
        radius = optDouble("radius", 0.0),
        riskScore = optDouble("riskScore", 0.0),
        description = if (isNull("description")) "" else optString("description"),
        status = optString("status", "ACTIVE"),
        createdAt = if (isNull("createdAt")) "" else optString("createdAt"),
    )

    companion object {
        /** 서버 RiskType과 같은 값 (코드, 화면 이름) */
        val RISK_TYPES = listOf(
            "DARK_ROAD" to "어두운 길",
            "DAMAGED_SIDEWALK" to "파손된 보도",
            "CONSTRUCTION" to "공사 구간",
            "ILLEGAL_PARKING" to "불법 주정차",
            "OTHER" to "기타",
        )
        const val DEFAULT_RADIUS = 150.0
        const val DEFAULT_RISK_SCORE = 0.6

        /** 반려 사유 선택지 (마지막에 "직접 입력"이 붙는다). 서버는 200자 이하의 자유 문자열을 받는다 */
        val REJECT_REASONS = listOf("중복 제보", "위치 확인 불가", "이미 해결됨", "안전과 관련 없음")
        const val MAX_REJECT_REASON = 200
    }
}
