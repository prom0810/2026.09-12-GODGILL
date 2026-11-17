package com.safewalk.map.model

import org.json.JSONObject
import org.json.JSONArray
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

enum class FacilityType { SECURITY, CONVENIENCE_STORE, FIRE }

data class Facility(
    val id: String,
    val type: FacilityType,
    val name: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
)

class NearbyFacilitySearch(private val apiKey: String) {
    fun search(bounds: WmsBounds, forRoute: Boolean = false): List<Facility> {
        val facilities = buildList {
            addAll(searchKeyword("경찰", FacilityType.SECURITY, bounds))
            addAll(searchCategory("CS2", FacilityType.CONVENIENCE_STORE, bounds))
            addAll(searchKeyword("소방서", FacilityType.FIRE, bounds))
            addAll(searchKeyword("119안전센터", FacilityType.FIRE, bounds))
        }.distinctBy { it.id.ifBlank { "${it.type}:${it.latitude}:${it.longitude}" } }
        return selectFacilities(facilities, bounds, forRoute)
    }

    internal fun selectFacilities(facilities: List<Facility>, bounds: WmsBounds, forRoute: Boolean): List<Facility> {
        // 표시용 20개 제한을 경로 평가에 적용하면 지도 중심에서 먼 도움 시설이 사라진다.
        if (forRoute) return facilities
        val centerLatitude = (bounds.south + bounds.north) / 2
        val centerLongitude = (bounds.west + bounds.east) / 2
        val stores = facilities.asSequence()
            .filter { it.type == FacilityType.CONVENIENCE_STORE }
            .sortedBy {
                val latitudeOffset = it.latitude - centerLatitude
                val longitudeOffset = it.longitude - centerLongitude
                latitudeOffset * latitudeOffset + longitudeOffset * longitudeOffset
            }
            .take(MAX_CONVENIENCE_STORES)
        return facilities.filter { it.type != FacilityType.CONVENIENCE_STORE } + stores
    }

    private fun searchKeyword(
        query: String,
        type: FacilityType,
        bounds: WmsBounds,
    ): List<Facility> = request(
        path = "keyword.json",
        parameters = mapOf("query" to query),
        type = type,
        bounds = bounds,
    )

    private fun searchCategory(
        categoryCode: String,
        type: FacilityType,
        bounds: WmsBounds,
    ): List<Facility> = request(
        path = "category.json",
        parameters = mapOf("category_group_code" to categoryCode),
        type = type,
        bounds = bounds,
    )

    private fun request(
        path: String,
        parameters: Map<String, String>,
        type: FacilityType,
        bounds: WmsBounds,
    ): List<Facility> {
        val results = mutableListOf<Facility>()
        for (page in 1..3) {
            val rect = String.format(
                Locale.US,
                "%.8f,%.8f,%.8f,%.8f",
                bounds.west,
                bounds.south,
                bounds.east,
                bounds.north,
            )
            val query = (parameters + mapOf(
                "rect" to rect,
                "page" to page.toString(),
                "size" to "15",
            )).entries.joinToString("&") { (name, value) ->
                "${encode(name)}=${encode(value)}"
            }
            val connection = URL("https://dapi.kakao.com/v2/local/search/$path?$query")
                .openConnection() as HttpsURLConnection
            try {
                connection.requestMethod = "GET"
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.setRequestProperty("Authorization", "KakaoAK $apiKey")
                val status = connection.responseCode
                if (status != 200) throw PlaceSearchException(status)
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = JSONObject(body)
                val documents = root.getJSONArray("documents")
                results += parseFacilities(documents, type)
                if (root.getJSONObject("meta").getBoolean("is_end")) break
            } finally {
                connection.disconnect()
            }
        }
        return results
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        private const val MAX_CONVENIENCE_STORES = 20

        internal fun parseFacilities(documents: JSONArray, type: FacilityType): List<Facility> =
            (0 until documents.length()).mapNotNull { index ->
                val item = documents.getJSONObject(index)
                val categories = item.optString("category_name").split('>').map(String::trim)
                val publicAgency = categories.firstOrNull() == "사회,공공기관"
                val valid = when (type) {
                    FacilityType.SECURITY -> publicAgency && categories.any { it in setOf("경찰청", "경찰서", "파출소", "지구대", "치안센터") }
                    FacilityType.FIRE -> publicAgency && categories.any { it in setOf("소방서", "소방본부", "119안전센터", "119지역대", "119구조대") }
                    FacilityType.CONVENIENCE_STORE -> item.optString("category_group_code") == "CS2" || "편의점" in categories
                }
                if (!valid) return@mapNotNull null
                val latitude = item.optString("y").toDoubleOrNull() ?: return@mapNotNull null
                val longitude = item.optString("x").toDoubleOrNull() ?: return@mapNotNull null
                if (!latitude.isFinite() || latitude !in -90.0..90.0 || !longitude.isFinite() || longitude !in -180.0..180.0) return@mapNotNull null
                Facility(item.optString("id"), type, item.getString("place_name"),
                    item.optString("road_address_name").ifBlank { item.optString("address_name") }, latitude, longitude)
            }
    }
}
