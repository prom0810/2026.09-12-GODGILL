package com.safewalk.map.model

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 도로 구간(edge)의 안전도 점수를 계산한다.
 * 지도 시설 데이터와 계산 전에 조회한 이미지 분석 결과를 사용한다.
 * 이 계산 자체는 추가 네트워크 요청을 하지 않는다.
 *
 * 시설 존재는 제한적인 환경 지표다. 실제 조도·촬영 범위·범죄 확률로 해석하지 않는다.
 * 고정 기준 점수 = clamp(0.5 - 위험감점 + 제한된 근접 보너스, 0, 1).
 *
 * 점수 내역([ScoreBreakdown]: 위험구역·이미지 감점 합, 보너스를 준 시설)은 안내 시작 시 서버에 함께 저장된다
 * (route_segment.risk_score, segment_facility).
 * 이미지의 개별 검출 항목은 imageRisk에 다시 더하지 않아 중복 감점을 피한다.
 */
object RouteSafetyScorer {

    // CheonanCctvRepository / SecurityLightRepository와 동일한 기준 좌표(천안역)
    const val CENTER_LATITUDE = 36.8100
    const val CENTER_LONGITUDE = 127.1467

    /**
     * 서버(risk_area)에서 받지 못했을 때 쓰는 목업 위험구역 4개.
     * DB 시드(backend/db/v3/10_risk_area_seed_20261116.sql)와 같은 구역이다 (천안역 기준 북/동 오프셋 m).
     */
    val MOCK_RISK_ZONES: List<RiskZone> = listOf(
        mockZone(-1, -600.0, 300.0, 250.0, 0.7, "범죄주의구간"),
        mockZone(-2, 700.0, -400.0, 200.0, 0.55, "범죄주의구간"),
        mockZone(-3, 200.0, 900.0, 180.0, 0.6, "범죄주의구간"),
        mockZone(-4, -1100.0, -700.0, 220.0, 0.5, "범죄주의구간"),
    )

    /** 경로 감점·안내 중 알림에 쓰는 위험구역. 앱 시작 시 캐시, 이후 서버 값으로 바뀐다 ([RiskZoneRepository]) */
    @Volatile
    var riskZones: List<RiskZone> = MOCK_RISK_ZONES

    // 검색 거리 감쇠용 휴리스틱이며 실제 촬영·조명 도달 범위가 아니다.
    internal const val CCTV_BOOST_RADIUS_M = 150.0
    internal const val SECURITY_LIGHT_BOOST_RADIUS_M = 100.0
    internal const val FACILITY_BOOST_RADIUS_M = 150.0
    private const val IMAGE_RADIUS_M = 50.0
    private const val IMAGE_RISK_WEIGHT = 0.15
    private const val NEUTRAL_SCORE = 0.5

    /**
     * 구간 점수 계산 결과와 그 내역.
     *
     * @param raw 고정 기준 점수. 값이 같으면 다른 도로가 추가되어도 점수가 같다.
     * @param riskPenalty 목업 위험구역과 이미지 위험 감점의 합 (서버 route_segment.risk_score로 저장)
     * @param facilities 보너스를 준 시설 (서버 segment_facility로 저장)
     */
    data class ScoreBreakdown(
        val raw: Double,
        val riskPenalty: Double,
        val facilities: List<AppliedFacility>,
    )

    /**
     * 도로망의 최솟값·최댓값에 의존하지 않는 고정 기준 점수.
     */
    fun rawSafetyScore(
        midLat: Double,
        midLon: Double,
        cctvSites: List<CctvSite>,
        securityLightSites: List<SecurityLightSite>,
        facilities: List<Facility>,
        weights: RouteSafetyWeights = RouteSafetyWeights.DEFAULT,
        roadImages: List<RoadImageObservation> = emptyList(),
    ): Double = score(midLat, midLon, cctvSites, securityLightSites, facilities, weights, roadImages).raw

    /** [rawSafetyScore]와 같은 계산을 하면서, 감점·시설별 보너스 내역도 함께 돌려준다. */
    fun score(
        midLat: Double,
        midLon: Double,
        cctvSites: List<CctvSite>,
        securityLightSites: List<SecurityLightSite>,
        facilities: List<Facility>,
        weights: RouteSafetyWeights = RouteSafetyWeights.DEFAULT,
        roadImages: List<RoadImageObservation> = emptyList(),
        segment: Pair<RouteNode, RouteNode>? = null,
    ): ScoreBreakdown {
        var riskPenalty = 0.0
        for (zone in riskZones) {
            val dist = haversineMeters(midLat, midLon, zone.lat, zone.lng)
            if (dist < zone.radiusM) {
                riskPenalty += zone.severity * (1.0 - dist / zone.radiusM)
            }
        }
        // 이미지는 촬영 위치에서 도로 구간까지의 거리로 매칭한다. 긴 간선도 중점만으로 누락하지 않는다.
        riskPenalty += imageRiskPenalty(midLat, midLon, roadImages, segment)

        val applied = mutableListOf<AppliedFacility>()

        val risk = riskPenalty.coerceIn(0.0, 1.0)
        // 알려진 위험이 클수록 시설 근접성으로 상쇄할 수 있는 양도 줄인다.
        val supportFactor = 1.0 - risk
        cctvSites.asSequence().filter { it.purpose.contains("방범") }
            .minByOrNull { haversineMeters(midLat, midLon, it.latitude, it.longitude) }?.let { site ->
            val nearest = haversineMeters(midLat, midLon, site.latitude, site.longitude)
            if (nearest < CCTV_BOOST_RADIUS_M && weights.bonus("CCTV") > 0.0 && supportFactor > 0.0) {
                applied += AppliedFacility(
                    type = "CCTV",
                    lat = site.latitude,
                    lon = site.longitude,
                    quantity = site.cameraCount.coerceAtLeast(1),
                    distanceMeters = nearest,
                    appliedScore = weights.bonus("CCTV") * (1.0 - nearest / CCTV_BOOST_RADIUS_M) * supportFactor,
                )
            }
        }

        securityLightSites.minByOrNull { haversineMeters(midLat, midLon, it.latitude, it.longitude) }?.let { site ->
            val nearest = haversineMeters(midLat, midLon, site.latitude, site.longitude)
            if (nearest < SECURITY_LIGHT_BOOST_RADIUS_M && weights.bonus("STREET_LIGHT") > 0.0 && supportFactor > 0.0) {
                applied += AppliedFacility(
                    type = "STREET_LIGHT",
                    lat = site.latitude,
                    lon = site.longitude,
                    quantity = site.lightCount.coerceAtLeast(1),
                    distanceMeters = nearest,
                    appliedScore = weights.bonus("STREET_LIGHT") * (1.0 - nearest / SECURITY_LIGHT_BOOST_RADIUS_M) * supportFactor,
                )
            }
        }

        // 경찰·편의점·소방서는 역할을 나누지 않고 가장 가까운 한 곳만 반영한다.
        facilities.filter { weights.bonus(it.type.serverCode()) > 0.0 }
            .minWithOrNull(compareBy<Facility> { haversineMeters(midLat, midLon, it.latitude, it.longitude) }
                .thenBy { it.id })?.let { facility ->
            val type = facility.type.serverCode()
            val nearest = haversineMeters(midLat, midLon, facility.latitude, facility.longitude)
            if (nearest < FACILITY_BOOST_RADIUS_M && supportFactor > 0.0) {
                applied += AppliedFacility(
                    type = facility.type.serverCode(),
                    lat = facility.latitude,
                    lon = facility.longitude,
                    quantity = 1,
                    distanceMeters = nearest,
                    appliedScore = weights.bonus(type) * (1.0 - nearest / FACILITY_BOOST_RADIUS_M) * supportFactor,
                )
            }
        }

        val raw = fixedScore(riskPenalty, applied.sumOf { it.appliedScore })
        return ScoreBreakdown(raw = raw, riskPenalty = riskPenalty, facilities = applied)
    }

    private fun imageRiskPenalty(
        lat: Double,
        lon: Double,
        observations: List<RoadImageObservation>,
        segment: Pair<RouteNode, RouteNode>?,
    ): Double {
        val distances = observations.asSequence().filter { it.isValid }.map { image ->
            image to if (segment == null) haversineMeters(lat, lon, image.latitude, image.longitude)
                else distanceToSegment(image, segment.first, segment.second)
        }.filter { it.second < IMAGE_RADIUS_M }.toList()
        val nearestDistance = distances.minOfOrNull { it.second } ?: return 0.0
        // 도로와의 거리 차이가 1m 이내인 관측은 가장 큰 위험값을 사용한다.
        // 같은 지점의 사진 수가 많다는 이유로 감점을 누적하지 않는다.
        return distances.filter { it.second <= nearestDistance + 1.0 }.maxOf { (image, distance) ->
            IMAGE_RISK_WEIGHT * image.imageRisk * (1.0 - distance / IMAGE_RADIUS_M)
        }
    }

    private fun distanceToSegment(image: RoadImageObservation, from: RouteNode, to: RouteNode): Double {
        // 50m 근방 매칭용 국소 평면 근사. 도로 양 끝점 사이로 투영하므로 먼 연장선은 매칭하지 않는다.
        val scaleX = 111_320.0 * cos(Math.toRadians(image.latitude))
        val ax = (from.lon - image.longitude) * scaleX
        val ay = (from.lat - image.latitude) * 111_320.0
        val bx = (to.lon - image.longitude) * scaleX
        val by = (to.lat - image.latitude) * 111_320.0
        val dx = bx - ax
        val dy = by - ay
        val lengthSquared = dx * dx + dy * dy
        val t = if (lengthSquared == 0.0) 0.0 else (-(ax * dx + ay * dy) / lengthSquared).coerceIn(0.0, 1.0)
        return sqrt((ax + t * dx) * (ax + t * dx) + (ay + t * dy) * (ay + t * dy))
    }

    /** 앱 시설 종류 → 서버 segment_facility.facility_type 코드 */
    private fun FacilityType.serverCode(): String = when (this) {
        FacilityType.SECURITY -> "POLICE"
        FacilityType.CONVENIENCE_STORE -> "CONVENIENCE_STORE"
        FacilityType.FIRE -> "FIRE_STATION"
    }

    /** appliedSupport는 위험도에 따라 감쇠한 보너스다. 시설은 위험감점 자체를 바꾸지 않는다. */
    internal fun fixedScore(riskPenalty: Double, appliedSupport: Double): Double =
        (NEUTRAL_SCORE - riskPenalty.coerceIn(0.0, 1.0) +
            appliedSupport.coerceIn(0.0, RouteSafetyWeights.MAX_TOTAL_BONUS)).coerceIn(0.0, 1.0)

    private fun mockZone(id: Long, dNorthM: Double, dEastM: Double, radiusM: Double, severity: Double, label: String): RiskZone {
        val (lat, lng) = offsetToLatLon(dNorthM, dEastM)
        return RiskZone(id, lat, lng, radiusM, severity, label)
    }

    private fun offsetToLatLon(dNorthM: Double, dEastM: Double): Pair<Double, Double> {
        val dLat = dNorthM / 111_320.0
        val dLon = dEastM / (111_320.0 * cos(Math.toRadians(CENTER_LATITUDE)))
        return (CENTER_LATITUDE + dLat) to (CENTER_LONGITUDE + dLon)
    }

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * asin(sqrt(a))
    }
}
