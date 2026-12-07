package com.safewalk.location

import com.safewalk.guardian.toWard
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SharedJourneyModelsTest {
    @Test fun `route preserves ordered waypoints and normalizes absent names`() {
        val route = JSONObject("""{"routeId":7,"points":[
            {"seq":2,"name":"도착","lat":36.82,"lng":127.14},
            {"seq":0,"name":"출발","lat":36.81,"lng":127.14},
            {"seq":1,"name":null,"lat":36.815,"lng":127.145}
        ]}""").toSharedRoute()!!
        assertEquals(7L, route.routeId)
        assertEquals(listOf("출발", "", "도착"), route.points.map { it.name })
        assertEquals(127.145, route.points[1].longitude, 0.0)
    }

    @Test fun `missing or incomplete route does not draw a made up path`() {
        assertNull(JSONObject().toSharedRoute())
        assertNull(JSONObject("""{"routeId":7,"points":[]}""").toSharedRoute())
        assertNull(JSONObject("""{"routeId":7,"points":[{"seq":0,"lat":36.8,"lng":127.1}]}""").toSharedRoute())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invalid coordinates are rejected`() {
        JSONObject("""{"routeId":7,"points":[
            {"seq":0,"lat":91,"lng":127.1},{"seq":1,"lat":36.8,"lng":127.2}
        ]}""").toSharedRoute()
    }

    @Test fun `sharing off suppresses residual location and path`() {
        val journey = JSONObject("""{"sharing":false,"location":{"lat":36.8,"lng":127.1},
            "route":{"routeId":7,"points":[{"seq":0,"lat":36.8,"lng":127.1},{"seq":1,"lat":36.9,"lng":127.2}]}}""")
            .toSharedJourney()
        assertFalse(journey.sharing)
        assertNull(journey.location)
        assertNull(journey.route)
    }

    @Test fun `sharing can be active before first location or without a route`() {
        val journey = JSONObject("""{"sharing":true,"location":null,"route":null}""").toSharedJourney()
        assertTrue(journey.sharing)
        assertNull(journey.location)
        assertNull(journey.route)
    }

    @Test fun `ward response identifies whose location to request`() {
        val ward = JSONObject("""{"guardianId":3,"wardUserId":10,"wardName":"대상자",
            "wardPhone":"010-1234-5678","relationship":"PARENT","canViewLocation":true}""").toWard()
        assertEquals(10L, ward.userId)
        assertEquals(3L, ward.guardianId)
        assertTrue(ward.canViewLocation)
    }
}
