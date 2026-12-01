package com.safewalk.map.model

import android.content.res.AssetManager
import java.io.IOException
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class CctvSite(
    val latitude: Double,
    val longitude: Double,
    val address: String,
    val purpose: String,
    val cameraCount: Int,
)

/** 공개 CSV 스냅샷을 앱에 포함해 제공 사이트의 장애와 관계없이 표시·경로 평가에 사용한다. */
class CheonanCctvRepository internal constructor(private val readCsv: () -> String) {
    constructor(assets: AssetManager) : this({
        assets.open("cheonan_cctv.csv").bufferedReader(Charsets.UTF_8).use { it.readText() }
    })

    private var cachedSites: List<CctvSite>? = null

    @Synchronized
    fun loadNearCheonanStation(): List<CctvSite> = cachedSites ?: parse(readCsv()).also { cachedSites = it }

    private fun parse(csv: String): List<CctvSite> {
        val lines = csv.lineSequence().filter { it.isNotBlank() }.iterator()
        if (!lines.hasNext()) throw IOException("CCTV CSV가 비어 있습니다.")
        val header = parseCsvLine(lines.next().removePrefix("\uFEFF"))
            .mapIndexed { index, name -> name.trim() to index }.toMap()
        fun column(vararg names: String): Int = names.firstNotNullOfOrNull { header[it] }
            ?: throw IOException("CCTV CSV 필수 열이 없습니다: ${names.joinToString()}")
        val latitudeIndex = column("WGS84위도", "위도")
        val longitudeIndex = column("WGS84경도", "경도")
        val roadAddressIndex = column("소재지도로명주소")
        val lotAddressIndex = column("소재지지번주소")
        val purposeIndex = column("설치목적구분")
        val countIndex = column("카메라대수")
        val lastColumn = maxOf(latitudeIndex, longitudeIndex, roadAddressIndex, lotAddressIndex, purposeIndex, countIndex)
        val grouped = linkedMapOf<String, MutableCctvSite>()
        lines.forEach { line ->
            val columns = parseCsvLine(line)
            if (columns.size <= lastColumn) return@forEach
            val latitude = columns[latitudeIndex].trim().toDoubleOrNull() ?: return@forEach
            val longitude = columns[longitudeIndex].trim().toDoubleOrNull() ?: return@forEach
            if (!latitude.isFinite() || !longitude.isFinite() ||
                latitude !in -90.0..90.0 || longitude !in -180.0..180.0 ||
                distanceKm(STATION_LATITUDE, STATION_LONGITUDE, latitude, longitude) > RADIUS_KM
            ) return@forEach
            val key = String.format(Locale.US, "%.7f,%.7f", latitude, longitude)
            val site = grouped.getOrPut(key) {
                MutableCctvSite(latitude, longitude,
                    columns[roadAddressIndex].ifBlank { columns[lotAddressIndex] }, columns[purposeIndex])
            }
            site.cameraCount += (columns[countIndex].trim().toIntOrNull() ?: 1).coerceAtLeast(1)
            // 같은 좌표의 교통용·방범용 CCTV를 합칠 때 방범 목적이 소실되지 않게 한다.
            if (columns[purposeIndex].contains("방범") && !site.purpose.contains("방범")) {
                site.purpose = columns[purposeIndex]
            }
        }
        return grouped.values.map { it.toCctvSite() }.ifEmpty { throw IOException("천안역 주변 CCTV 좌표가 없습니다.") }
    }

    private fun parseCsvLine(line: String): List<String> {
        val values = mutableListOf<String>()
        val value = StringBuilder()
        var quoted = false
        var index = 0
        while (index < line.length) {
            val character = line[index]
            when {
                character == '"' && quoted && index + 1 < line.length && line[index + 1] == '"' -> {
                    value.append('"')
                    index++
                }
                character == '"' -> quoted = !quoted
                character == ',' && !quoted -> {
                    values += value.toString()
                    value.clear()
                }
                else -> value.append(character)
            }
            index++
        }
        values += value.toString()
        return values
    }

    private fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val latitudeDistance = Math.toRadians(lat2 - lat1)
        val longitudeDistance = Math.toRadians(lon2 - lon1)
        val a = sin(latitudeDistance / 2) * sin(latitudeDistance / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(longitudeDistance / 2) * sin(longitudeDistance / 2)
        return 2 * EARTH_RADIUS_KM * asin(sqrt(a))
    }

    private data class MutableCctvSite(
        val latitude: Double,
        val longitude: Double,
        val address: String,
        var purpose: String,
        var cameraCount: Int = 0,
    ) {
        fun toCctvSite() = CctvSite(latitude, longitude, address, purpose, cameraCount)
    }

    companion object {
        private const val STATION_LATITUDE = 36.8100
        private const val STATION_LONGITUDE = 127.1467
        private const val RADIUS_KM = 1.5
        private const val EARTH_RADIUS_KM = 6371.0
    }
}
