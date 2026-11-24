package com.safewalk.map.model

import android.content.Context
import com.safewalk.common.network.AuthenticatedApiClient
import org.json.JSONObject
import java.io.IOException

enum class RouteAgeBand(val label: String, val legacySafetyWeight: Double) {
    // legacySafetyWeight는 이전 거리 혼합 탐색의 비교용 값이다.
    // 현재 안전 탐색의 연령 차이는 DB 시설 가중치(미만 0.40 / 이상 0.30)로 반영한다.
    UNDER_14("14세 미만", 0.85), AGE_14_PLUS("14세 이상", 0.55),
}

/** 경찰·편의점·소방서는 한 그룹으로 평가한다. 거리 감쇠는 RouteSafetyScorer가 담당한다. */
data class RouteSafetyWeights(val facilityWeights: Map<String, Double>) {
    init {
        require(facilityWeights.keys.containsAll(FACILITY_TYPES)) { "시설 가중치가 누락되었습니다." }
        require(facilityWeights.values.all { it.isFinite() && it >= 0.0 }) { "시설 가중치가 올바르지 않습니다." }
        require(HELP_FACILITY_TYPES.map { facilityWeights.getValue(it) }.distinct().size == 1) {
            "도움 요청 시설에는 같은 가중치를 적용해야 합니다. 13번 SQL 적용 여부를 확인해 주세요."
        }
        require(facilityWeights.getValue("EMERGENCY_BELL") == 0.0) { "비상벨은 데이터 연동 전까지 0이어야 합니다." }
        require(effectiveBudget <= MAX_TOTAL_BONUS + 1e-9) { "환경·시설 보너스 합계는 0.50 이하여야 합니다." }
    }

    fun bonus(type: String): Double = facilityWeights.getValue(type)
    val effectiveBudget: Double get() = bonus("CCTV") + bonus("STREET_LIGHT") + bonus("POLICE")

    companion object {
        val FACILITY_TYPES = setOf("CCTV", "STREET_LIGHT", "POLICE", "EMERGENCY_BELL", "CONVENIENCE_STORE", "FIRE_STATION")
        val HELP_FACILITY_TYPES = setOf("POLICE", "CONVENIENCE_STORE", "FIRE_STATION")
        const val MAX_TOTAL_BONUS = 0.50
        // 비회원은 연령을 추정하지 않고 14세 이상과 같은 기본 정책을 사용한다.
        val DEFAULT = RouteSafetyWeights(FACILITY_TYPES.associateWith {
            when (it) { "CCTV" -> 0.04; "STREET_LIGHT" -> 0.06; in HELP_FACILITY_TYPES -> 0.30; else -> 0.0 }
        })
    }
}

data class RouteSafetyProfile(val ageBand: RouteAgeBand?, val weights: RouteSafetyWeights) {
    val legacySafetyWeight: Double get() = ageBand?.legacySafetyWeight ?: RouteAgeBand.AGE_14_PLUS.legacySafetyWeight

    companion object {
        fun fromJson(data: JSONObject): RouteSafetyProfile {
            if (data.getBoolean("birthDateRequired")) throw BirthDateRequiredException()
            val ageBand = RouteAgeBand.valueOf(data.getString("ageBand"))
            val values = data.getJSONObject("facilityWeights")
            return RouteSafetyProfile(ageBand, RouteSafetyWeights(
                RouteSafetyWeights.FACILITY_TYPES.associateWith { values.getDouble(it) },
            ))
        }
    }
}

class BirthDateRequiredException : IOException("경로 안내용 연령 정보를 확인하려면 생년월일을 입력해 주세요.")

class RouteSafetyProfileRepository(context: Context) {
    private val api = AuthenticatedApiClient(context)

    fun load(): RouteSafetyProfile = RouteSafetyProfile.fromJson(api.getObject("/api/routes/safety-profile"))

    fun updateBirthDate(birthDate: String) {
        api.patchObject("/api/users/me/birth-date", JSONObject().put("birthDate", birthDate))
    }
}
