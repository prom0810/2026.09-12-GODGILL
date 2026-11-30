package com.safewalk.map.model

import kotlin.math.cos

/** 도로 탐색 범위와 시설 평가 범위를 함께 관리한다. 지도 확대·이동과 무관하다. */
internal object RouteSearchArea {
    const val RADIUS_METERS = 1_500.0
    private const val FACILITY_MARGIN_METERS = 150.0

    val facilityBounds: WmsBounds get() {
        val latitude = RouteSafetyScorer.CENTER_LATITUDE
        val longitude = RouteSafetyScorer.CENTER_LONGITUDE
        val north = (RADIUS_METERS + FACILITY_MARGIN_METERS) / 111_320.0
        val east = north / cos(Math.toRadians(latitude))
        return WmsBounds(longitude - east, latitude - north, longitude + east, latitude + north)
    }
}
