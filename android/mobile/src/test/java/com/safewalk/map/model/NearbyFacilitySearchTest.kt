package com.safewalk.map.model

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NearbyFacilitySearchTest {
    @Test
    fun `route search subdivides overflowing areas and collects every page`() {
        val bounds = WmsBounds(127.0, 36.0, 127.02, 36.02)
        val places = (0 until 80).map { index ->
            place("$index", "편의점", "가정,생활 > 편의점")
                .put("x", 127.001 + index % 10 * .002)
                .put("y", 36.001 + index / 10 * .0025)
        }
        val calls = mutableListOf<Pair<WmsBounds, Int>>()
        val result = NearbyFacilitySearch("").collectFacilities(FacilityType.CONVENIENCE_STORE, bounds, true) { area, page ->
            calls += area to page
            val matches = places.filter { it.getDouble("x") in area.west..area.east && it.getDouble("y") in area.south..area.north }
            val available = matches.take(45)
            JSONObject().put("documents", JSONArray(available.drop((page - 1) * 15).take(15)))
                .put("meta", JSONObject().put("total_count", matches.size).put("pageable_count", available.size)
                    .put("is_end", page * 15 >= available.size))
        }
        assertEquals(80, result.size)
        assertEquals(80, result.map { it.id }.toSet().size)
        assertEquals(listOf(1), calls.filter { it.first == bounds }.map { it.second })
        assertTrue(calls.any { it.first != bounds && it.second == 2 })
    }

    @Test
    fun `duplicate facilities on tile boundaries are counted once`() {
        val bounds = WmsBounds(127.0, 36.0, 127.02, 36.02)
        val result = NearbyFacilitySearch("").collectFacilities(FacilityType.CONVENIENCE_STORE, bounds, true) { area, _ ->
            val overflow = area == bounds
            JSONObject().put("documents", JSONArray().put(place("same", "편의점", "가정,생활 > 편의점")))
                .put("meta", JSONObject().put("total_count", if (overflow) 60 else 1)
                    .put("pageable_count", if (overflow) 45 else 1).put("is_end", !overflow))
        }
        assertEquals(1, result.size)
    }

    @Test(expected = java.io.IOException::class)
    fun `unresolved overflow fails instead of silently using incomplete facilities`() {
        NearbyFacilitySearch("").collectFacilities(FacilityType.CONVENIENCE_STORE, RouteSearchArea.facilityBounds, true) { _, _ ->
            JSONObject().put("documents", JSONArray()).put("meta", JSONObject()
                .put("total_count", 100).put("pageable_count", 45).put("is_end", false))
        }
    }

    private fun place(id: String, name: String, category: String) = JSONObject()
        .put("id", id).put("place_name", name).put("category_name", category)
        .put("y", "36.8069940948302").put("x", "127.149558180884")

    @Test
    fun `actual police agencies are accepted while police schools and associations are excluded`() {
        val data = JSONArray()
            .put(place("1", "문성파출소", "사회,공공기관 > 행정기관 > 경찰서 > 파출소"))
            .put(place("2", "청소년경찰학교", "교육,학문 > 교육단체 > 체험학습장"))
            .put(place("3", "경찰삼단봉협회", "사회,공공기관 > 단체,협회"))
        val results = NearbyFacilitySearch.parseFacilities(data, FacilityType.SECURITY)
        assertEquals(listOf("문성파출소"), results.map { it.name })
    }

    @Test
    fun `fire equipment shops are not interpreted as fire stations`() {
        val data = JSONArray()
            .put(place("1", "소방자재백화점", "서비스,산업 > 건설,건축 > 소방기구,소방설비"))
            .put(place("2", "119안전센터", "사회,공공기관 > 행정기관 > 소방서 > 119안전센터"))
            .put(place("3", "소방서", "사회,공공기관 > 행정기관 > 소방서"))
        assertEquals(listOf("2", "3"), NearbyFacilitySearch.parseFacilities(data, FacilityType.FIRE).map { it.id })
    }

    @Test
    fun `convenience category and coordinates are validated`() {
        val data = JSONArray()
            .put(place("1", "편의점", "가정,생활 > 편의점"))
            .put(place("2", "기타", "가정,생활").put("category_group_code", "CS2"))
            .put(place("3", "비대상", "서비스,산업"))
            .put(place("4", "편의점", "가정,생활 > 편의점").put("y", "NaN"))
        assertEquals(listOf("1", "2"), NearbyFacilitySearch.parseFacilities(data, FacilityType.CONVENIENCE_STORE).map { it.id })
    }

    @Test
    fun `route evaluation keeps stores beyond the marker display limit`() {
        val stores = (0 until 25).map { Facility("$it", FacilityType.CONVENIENCE_STORE, "편의점", "", 36.81, 127.1467 + it * .0001) }
        val search = NearbyFacilitySearch("")
        assertEquals(20, search.selectFacilities(stores, RouteSearchArea.facilityBounds, forRoute = false).size)
        assertEquals(25, search.selectFacilities(stores, RouteSearchArea.facilityBounds, forRoute = true).size)
    }

    @Test
    fun `route facility bounds cover the whole road search plus support radius`() {
        val bounds = RouteSearchArea.facilityBounds
        val lat = RouteSafetyScorer.CENTER_LATITUDE
        val lon = RouteSafetyScorer.CENTER_LONGITUDE
        assertTrue(RouteSafetyScorer.haversineMeters(lat, lon, bounds.north, lon) > RouteSearchArea.RADIUS_METERS + 140)
        assertTrue(RouteSafetyScorer.haversineMeters(lat, lon, lat, bounds.east) > RouteSearchArea.RADIUS_METERS + 140)
        assertTrue(36.8069940948302 in bounds.south..bounds.north)
        assertTrue(127.149558180884 in bounds.west..bounds.east)
    }
}
