package com.safewalk.map.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KakaoPlaceSearchTest {
    @Test
    fun `place details include road address category and phone`() {
        val places = KakaoPlaceSearch.parsePlaces("""
            {"documents":[{
                "id":"123", "place_name":"안심카페", "y":"36.81", "x":"127.1467",
                "road_address_name":"충남 천안시 안심로 1", "address_name":"천안시 1번지",
                "category_name":"음식점 > 카페", "phone":"041-123-4567"
            }]}
        """.trimIndent())
        assertEquals(Place("안심카페", "충남 천안시 안심로 1", 36.81, 127.1467,
            "123", "음식점 > 카페", "041-123-4567"), places.single())
    }

    @Test
    fun `missing details use land address and empty optional fields`() {
        val places = KakaoPlaceSearch.parsePlaces("""
            {"documents":[{
                "place_name":"공원", "y":"36.81", "x":"127.1467",
                "road_address_name":"", "address_name":"천안시 1번지"
            }]}
        """.trimIndent())
        assertEquals(Place("공원", "천안시 1번지", 36.81, 127.1467), places.single())
    }

    @Test
    fun `invalid coordinates or unnamed results are ignored`() {
        assertEquals(emptyList<Place>(), KakaoPlaceSearch.parsePlaces("""
            {"documents":[
                {"place_name":"가게", "y":"NaN", "x":"127.1"},
                {"place_name":"가게", "y":"91", "x":"127.1"},
                {"place_name":"가게", "y":"36.8", "x":"oops"},
                {"place_name":"", "y":"36.8", "x":"127.1"}
            ]}
        """.trimIndent()))
    }

    @Test
    fun `exact place id takes precedence over a nearby branch with the same name`() {
        val selected = Place("카페", "", 36.81, 127.1467, id = "selected")
        val otherBranch = selected.copy(id = "other", phone = "other phone")
        val samePlace = selected.copy(name = "카페 본점", longitude = 127.147, phone = "correct phone")
        assertEquals(samePlace, KakaoPlaceSearch.matchMapPlace(selected, listOf(otherBranch, samePlace)))
    }

    @Test
    fun `map ids can differ so matching names nearby can supply details`() {
        val selected = Place("안심 카페", "", 36.81, 127.1467, id = "map-id")
        val nearby = selected.copy(name = "안심카페", id = "local-id", longitude = 127.1468)
        assertEquals(nearby, KakaoPlaceSearch.matchMapPlace(selected, listOf(nearby)))
    }

    @Test
    fun `unrelated neighbors and distant branches are not shown as the selected place`() {
        val selected = Place("카페 본점", "", 36.81, 127.1467)
        val neighbor = selected.copy(name = "옆집카페", longitude = 127.1468)
        val differentBranch = selected.copy(name = "카페 천안점", longitude = 127.1468)
        val distant = selected.copy(latitude = 37.5)
        assertNull(KakaoPlaceSearch.matchMapPlace(selected, listOf(neighbor, differentBranch, distant)))
        assertNull(KakaoPlaceSearch.matchMapPlace(selected, emptyList()))
    }
}
