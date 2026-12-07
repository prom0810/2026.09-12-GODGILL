package com.safewalk.map.model

import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

data class Place(
    val name: String,
    val address: String,
    val latitude: Double,
    val longitude: Double,
    val id: String = "",
    val category: String = "",
    val phone: String = "",
) {
    override fun toString(): String = "$name\n$address"
}

class PlaceSearchException(val statusCode: Int) : IOException()

class KakaoPlaceSearch(private val apiKey: String) {
    fun search(query: String): List<Place> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        return request("query=$encoded&size=15")
    }

    fun findMapPlace(place: Place): Place? {
        val encoded = URLEncoder.encode(place.name, "UTF-8")
        val candidates = request("query=$encoded&x=${place.longitude}&y=${place.latitude}&radius=300&sort=distance&size=15")
        return matchMapPlace(place, candidates)
    }

    private fun request(query: String): List<Place> {
        val connection = URL("https://dapi.kakao.com/v2/local/search/keyword.json?$query")
            .openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Authorization", "KakaoAK $apiKey")
            val code = connection.responseCode
            if (code != 200) throw PlaceSearchException(code)
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parsePlaces(body)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        internal fun parsePlaces(body: String): List<Place> {
            val documents = JSONObject(body).getJSONArray("documents")
            return (0 until documents.length()).mapNotNull { index ->
                val item = documents.getJSONObject(index)
                val latitude = item.optString("y").toDoubleOrNull() ?: return@mapNotNull null
                val longitude = item.optString("x").toDoubleOrNull() ?: return@mapNotNull null
                val name = item.optString("place_name").trim()
                if (name.isBlank() || latitude !in -90.0..90.0 || longitude !in -180.0..180.0) {
                    return@mapNotNull null
                }
                Place(name,
                    item.optString("road_address_name").ifBlank { item.optString("address_name") },
                    latitude, longitude, item.optString("id"),
                    item.optString("category_name"), item.optString("phone"))
            }
        }

        internal fun matchMapPlace(selected: Place, candidates: List<Place>): Place? {
            if (selected.id.isNotBlank()) {
                candidates.firstOrNull { it.id == selected.id }?.let { return it }
            }
            // 지도 POI ID와 로컬 장소 ID가 다를 수 있다. 근처의 이름이 같은 장소만 보완한다.
            val normalizedName = selected.name.filterNot(Char::isWhitespace)
            return candidates.filter { it.name.filterNot(Char::isWhitespace) == normalizedName }
                .map { it to RouteSafetyScorer.haversineMeters(
                    selected.latitude, selected.longitude, it.latitude, it.longitude,
                ) }
                .filter { it.second <= 100.0 }
                .minByOrNull { it.second }?.first
        }
    }
}
