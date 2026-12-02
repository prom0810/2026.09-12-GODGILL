package com.safewalk.map.model

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor

/** 위경도 격자로 후보를 줄이고, 정확한 거리와 가장 가까운 시설은 기존 채점 처리로 판별한다. */
internal class NearbyPointIndex<T>(
    private val items: List<T>,
    latitude: (T) -> Double,
    longitude: (T) -> Double,
) {
    private val cells = items.withIndex().groupBy { cell(latitude(it.value)) to cell(longitude(it.value)) }

    fun candidates(latitude: Double, longitude: Double, radiusMeters: Double): List<T> {
        val latitudeDelta = Math.toDegrees(radiusMeters / 6_371_000.0)
        val maxLatitude = abs(latitude) + latitudeDelta
        if (maxLatitude >= 89.9) return items
        val longitudeDelta = latitudeDelta / cos(Math.toRadians(maxLatitude))
        if (longitude - longitudeDelta < -180 || longitude + longitudeDelta > 180) return items
        return buildList {
            for (latCell in cell(latitude - latitudeDelta)..cell(latitude + latitudeDelta)) {
                for (lonCell in cell(longitude - longitudeDelta)..cell(longitude + longitudeDelta)) {
                    addAll(cells[latCell to lonCell].orEmpty())
                }
            }
        }.sortedBy { it.index }.map { it.value }
    }

    private fun cell(coordinate: Double) = floor(coordinate / CELL_DEGREES).toInt()

    private companion object {
        const val CELL_DEGREES = 0.002
    }
}
