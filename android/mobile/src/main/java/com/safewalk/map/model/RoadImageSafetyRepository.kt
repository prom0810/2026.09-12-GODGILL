package com.safewalk.map.model

import com.safewalk.common.network.ApiClient
import org.json.JSONArray
import java.io.IOException

/** imageRisk는 0~1이며 높을수록 위험하다는 계약으로만 사용한다. 범위 밖 값은 추정 변환하지 않는다. */
data class RoadImageObservation(
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    val imageRisk: Double,
) {
    val isValid: Boolean get() = id > 0 && latitude.isFinite() && latitude in -90.0..90.0 &&
        longitude.isFinite() && longitude in -180.0..180.0 && imageRisk.isFinite() && imageRisk in 0.0..1.0
}

/** 기존 공개 분석 조회 API를 계산당 한 번 호출한다. 도로 구간마다 네트워크 요청하지 않는다. */
class RoadImageSafetyRepository {
    fun load(): List<RoadImageObservation> {
        val data = ApiClient.get("/api/road-images") as? JSONArray
            ?: throw IOException("이미지 분석 응답을 읽을 수 없습니다.")
        return decode(data).also {
            if (data.length() > 0 && it.isEmpty()) throw IOException("사용할 수 있는 이미지 위험도(0~1)가 없습니다.")
        }
    }

    companion object {
        fun decode(data: JSONArray): List<RoadImageObservation> = (0 until data.length()).mapNotNull { index ->
            val item = data.optJSONObject(index) ?: return@mapNotNull null
            RoadImageObservation(
                id = item.optLong("imageAnalysisId", -1),
                latitude = item.optDouble("latitude", Double.NaN),
                longitude = item.optDouble("longitude", Double.NaN),
                imageRisk = item.optDouble("imageRisk", Double.NaN),
            ).takeIf { it.isValid }
        }
    }
}
