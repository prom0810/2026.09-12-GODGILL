package com.safewalk.report

import android.content.Context
import com.safewalk.common.network.AuthenticatedApiClient
import com.safewalk.common.network.ApiClient
import org.json.JSONObject

data class RiskReportResult(
    val reportId: Long,
    val riskTypeLabel: String,
    val status: String,
)

data class RiskReportImage(
    val imageId: Long,
    val url: String,
)

data class RiskReportItem(
    val reportId: Long,
    val riskTypeLabel: String,
    val latitude: Double,
    val longitude: Double,
    val address: String,
    val description: String,
    val authorName: String,
    val mine: Boolean,
    val status: String,
    val createdAt: String,
    val images: List<RiskReportImage>,
    /** 반려 사유 (반려된 내 제보·관리자 화면에서만 값이 있음) */
    val rejectReason: String = "",
)

/** 상태별 제보 개수 (서버 ReportStatusSummary) */
data class ReportSummary(
    val pending: Long,
    val approved: Long,
    val rejected: Long,
)

data class RiskReportPage(
    val items: List<RiskReportItem>,
    val page: Int,
    val hasNext: Boolean,
)

class RiskReportRepository(context: Context) {
    private val api = AuthenticatedApiClient(context)

    fun create(
        riskType: String,
        latitude: Double,
        longitude: Double,
        description: String,
        anonymous: Boolean,
        images: List<ApiClient.MultipartPart> = emptyList(),
    ): RiskReportResult {
        val data = api.postMultipartObject(
            "/api/risk-reports",
            mapOf(
                "riskType" to riskType,
                "lat" to latitude.toString(),
                "lng" to longitude.toString(),
                "description" to description,
                "anonymous" to anonymous.toString(),
            ),
            images,
        )
        return RiskReportResult(
            reportId = data.getLong("reportId"),
            riskTypeLabel = data.getString("riskTypeLabel"),
            status = data.getString("status"),
        )
    }

    /** 전체 제보 (반려 제외, 최신순) */
    fun page(page: Int, size: Int = 20): RiskReportPage =
        parsePage(api.getObject("/api/risk-reports?page=$page&size=$size"), page)

    /** 내 제보 (반려 포함, 최신순) */
    fun myPage(page: Int, size: Int = 20): RiskReportPage =
        parsePage(api.getObject("/api/risk-reports/me?page=$page&size=$size"), page)

    /** 내 제보 상태별 개수 */
    fun mySummary(): ReportSummary = parseSummary(api.getObject("/api/risk-reports/me/summary"))

    /** 처리 대기 중인 내 제보에 사진 추가 (제보당 최대 3장) */
    fun addImages(reportId: Long, images: List<ApiClient.MultipartPart>): RiskReportItem =
        parseItem(api.postMultipartObject("/api/risk-reports/$reportId/images", emptyMap(), images))

    /** 처리 대기 중인 내 제보의 사진 1장 삭제 */
    fun deleteImage(reportId: Long, imageId: Long) {
        api.delete("/api/risk-reports/$reportId/images/$imageId")
    }

    fun parsePage(data: JSONObject, page: Int): RiskReportPage {
        val items = data.optJSONArray("items")
        return RiskReportPage(
            items = buildList {
                if (items != null) {
                    for (index in 0 until items.length()) {
                        add(parseItem(items.getJSONObject(index)))
                    }
                }
            },
            page = data.optInt("page", page),
            hasNext = data.optBoolean("hasNext"),
        )
    }

    fun detail(reportId: Long): RiskReportItem =
        parseItem(api.getObject("/api/risk-reports/$reportId"))

    fun parseItem(data: JSONObject): RiskReportItem {
        val images = data.optJSONArray("images")
        return RiskReportItem(
            reportId = data.getLong("reportId"),
            riskTypeLabel = data.optString("riskTypeLabel", "안전 제보"),
            latitude = data.optDouble("lat"),
            longitude = data.optDouble("lng"),
            address = data.stringOrEmpty("address"),
            description = data.stringOrEmpty("description"),
            authorName = data.optString("authorName", "익명"),
            mine = data.optBoolean("mine"),
            status = data.optString("status", "PENDING"),
            createdAt = data.optString("createdAt"),
            rejectReason = data.stringOrEmpty("rejectReason"),
            images = buildList {
                if (images != null) {
                    for (index in 0 until images.length()) {
                        val image = images.getJSONObject(index)
                        val url = image.optString("url")
                        if (url.isNotBlank()) {
                            add(RiskReportImage(image.getLong("imageId"), url))
                        }
                    }
                }
            },
        )
    }

    private fun JSONObject.stringOrEmpty(name: String): String =
        if (isNull(name)) "" else optString(name)

    companion object {
        fun parseSummary(data: JSONObject) = ReportSummary(
            pending = data.optLong("pending"),
            approved = data.optLong("approved"),
            rejected = data.optLong("rejected"),
        )
    }
}
