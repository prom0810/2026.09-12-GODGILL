package com.safewalk.map.model

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RouteAgeWeightsTest {
    private val under14 = RouteSafetyWeights(RouteSafetyWeights.DEFAULT.facilityWeights +
        RouteSafetyWeights.HELP_FACILITY_TYPES.associateWith { .40 })
    private val age14Plus = RouteSafetyWeights.DEFAULT

    private fun profile(band: RouteAgeBand): RouteSafetyProfile = RouteSafetyProfile.fromJson(JSONObject()
        .put("birthDateRequired", false).put("ageBand", band.name)
        .put("facilityWeights", JSONObject(if (band == RouteAgeBand.UNDER_14) under14.facilityWeights else age14Plus.facilityWeights)))

    @Test
    fun `child prioritizes help access while older profile avoids an excessive facility detour`() {
        val start = RouteNode("1", 36.8300, 127.1800)
        val left = RouteNode("2", 36.8320, 127.1755)
        val right = RouteNode("3", 36.8320, 127.1822)
        val end = RouteNode("4", 36.8340, 127.1800)
        fun midpoint(a: RouteNode, b: RouteNode) = (a.lat + b.lat) / 2 to (a.lon + b.lon) / 2
        val facilities = listOf(start to left, left to end).mapIndexed { index, (a, b) ->
            val (lat, lon) = midpoint(a, b)
            Facility("help-$index", FacilityType.CONVENIENCE_STORE, "도움 요청 시설", "", lat, lon)
        }
        val cctv = listOf(start to right, right to end).map { (a, b) ->
            val (lat, lon) = midpoint(a, b)
            CctvSite(lat, lon, "", "방범", 1)
        }
        val lights = cctv.map { SecurityLightSite(it.latitude, it.longitude, "", "", 1) }
        val json = """{"elements":[
            {"type":"node","id":1,"lat":${start.lat},"lon":${start.lon}},
            {"type":"node","id":2,"lat":${left.lat},"lon":${left.lon}},
            {"type":"node","id":3,"lat":${right.lat},"lon":${right.lon}},
            {"type":"node","id":4,"lat":${end.lat},"lon":${end.lon}},
            {"type":"way","id":10,"nodes":[1,2,4]},
            {"type":"way","id":11,"nodes":[1,3,4]}]}"""
        val provider = RoadNetworkProvider(mirrors = emptyList(), bundledDataSource = BundledRoadNetworkDataSource { json })
        fun route(profile: RouteSafetyProfile) = RouteAStar.findRoute(
            provider.buildGraph(cctv, lights, facilities, profile.weights), "1", "4", profile.legacySafetyWeight,
        )!!
        val older = route(profile(RouteAgeBand.AGE_14_PLUS))
        val child = route(profile(RouteAgeBand.UNDER_14))
        assertEquals("3", older.segments.first().to.id)
        assertEquals("2", child.segments.first().to.id)
        assertEquals(.40, child.segments.first().facilities.single().appliedScore, 1e-9)
        assertEquals("CONVENIENCE_STORE", child.segments.first().facilities.single().type)
        assertTrue(child.totalDistanceMeters > older.totalDistanceMeters)
    }

    @Test
    fun `all help facility types have equal impact and only the nearest one contributes`() {
        fun facility(id: String, type: FacilityType, offset: Double = 0.0) =
            Facility(id, type, "시설", "", 36.83 + offset, 127.18)
        val scores = FacilityType.values().map { type ->
            RouteSafetyScorer.score(36.83, 127.18, emptyList(), emptyList(), listOf(facility("one", type)), under14).raw
        }
        scores.forEach { assertEquals(.90, it, 1e-9) }
        val all = listOf(facility("police", FacilityType.SECURITY, .0002),
            facility("store", FacilityType.CONVENIENCE_STORE), facility("fire", FacilityType.FIRE, .0001))
        val result = RouteSafetyScorer.score(36.83, 127.18, emptyList(), emptyList(), all, under14)
        assertEquals(.90, result.raw, 1e-9)
        assertEquals(1, result.facilities.size)
        assertEquals("CONVENIENCE_STORE", result.facilities.single().type)
        assertEquals(.50, under14.effectiveBudget, 1e-9)
        assertEquals(.40, age14Plus.effectiveBudget, 1e-9)
    }

    @Test
    fun `increased facility preference changes the route while shortest remains distance based`() {
        // 도움 시설 쪽은 35% 길다. 이전 0.20에서는 조명·CCTV 쪽, 새 0.30에서는 시설 쪽을 선택한다.
        val nodes = listOf("start", "help", "environment", "end").associateWith { RouteNode(it, 0.0, 0.0) }
        fun graph(helpWeight: Double): RouteGraph {
            val helpScore = RouteSafetyScorer.fixedScore(0.0, helpWeight)
            val environmentScore = RouteSafetyScorer.fixedScore(0.0, age14Plus.bonus("CCTV") + age14Plus.bonus("STREET_LIGHT"))
            return RouteGraph(nodes, mapOf(
                "start" to listOf(RouteEdge("help", 67.5, helpScore), RouteEdge("environment", 50.0, environmentScore)),
                "help" to listOf(RouteEdge("end", 67.5, helpScore)),
                "environment" to listOf(RouteEdge("end", 50.0, environmentScore)),
            ))
        }
        fun choice(graph: RouteGraph, weight: Double) = RouteAStar.findRoute(graph, "start", "end", weight)!!.segments.first().to.id
        assertEquals("environment", choice(graph(.20), .55))
        val current = graph(age14Plus.bonus("POLICE"))
        assertEquals("help", choice(current, .55))
        assertEquals("environment", choice(current, 0.0))
        assertTrue(age14Plus.bonus("POLICE") > age14Plus.bonus("CCTV") + age14Plus.bonus("STREET_LIGHT"))
    }

    @Test
    fun `server weights are decoded and calculation band is saved with guidance`() {
        val profile = profile(RouteAgeBand.UNDER_14)
        assertEquals(under14, profile.weights)
        val a = RouteNode("a", 36.83, 127.18)
        val b = RouteNode("b", 36.831, 127.18)
        val result = RouteAStar.RouteResult(listOf(RouteAStar.RouteSegment(a, b)), 111.0, .5, profile.ageBand)
        assertEquals("UNDER_14", buildRouteStartRequest(result, "A", "B").getString("safetyAgeBand"))
    }

    @Test(expected = BirthDateRequiredException::class)
    fun `unknown age requests input without defaulting to age14plus`() {
        RouteSafetyProfile.fromJson(JSONObject().put("birthDateRequired", true))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invalid configuration cannot produce nan scores`() {
        RouteSafetyWeights(under14.facilityWeights + ("CCTV" to Double.NaN))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `effective support cannot exceed the budget`() {
        RouteSafetyWeights(under14.facilityWeights + ("CCTV" to .05))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `different weights by help facility role are rejected`() {
        RouteSafetyWeights(under14.facilityWeights + ("POLICE" to .20))
    }

    @Test
    fun `child accepts a longer low risk route while shortest ignores age`() {
        val nodes = listOf("start", "short", "detour", "end").associateWith { RouteNode(it, 0.0, 0.0) }
        fun edge(to: String, distance: Double, risk: Double) = RouteEdge(
            to, distance, RouteSafetyScorer.fixedScore(risk, 0.0), risk,
        )
        val graph = RouteGraph(nodes, mapOf(
            "start" to listOf(edge("short", 50.0, .3), edge("detour", 70.0, 0.0)),
            "short" to listOf(edge("end", 50.0, .3)),
            "detour" to listOf(edge("end", 70.0, 0.0)),
        ))
        fun route(weight: Double) = RouteAStar.findRoute(graph, "start", "end", weight)!!
        assertEquals("short", route(profile(RouteAgeBand.AGE_14_PLUS).legacySafetyWeight).segments.first().to.id)
        assertEquals("detour", route(profile(RouteAgeBand.UNDER_14).legacySafetyWeight).segments.first().to.id)
        assertEquals("short", route(0.0).segments.first().to.id)
        assertEquals(.55, RouteSafetyProfile(null, RouteSafetyWeights.DEFAULT).legacySafetyWeight, 0.0)
    }

    @Test
    fun `age differences do not force a detour when only one path is available`() {
        val a = RouteNode("a", 36.83, 127.18)
        val b = RouteNode("b", 36.831, 127.18)
        val graph = RouteGraph(mapOf("a" to a, "b" to b), mapOf("a" to listOf(RouteEdge("b", 111.0, .5))))
        assertEquals(RouteAStar.findRoute(graph, "a", "b", profile(RouteAgeBand.AGE_14_PLUS).legacySafetyWeight),
            RouteAStar.findRoute(graph, "a", "b", profile(RouteAgeBand.UNDER_14).legacySafetyWeight))
    }
}
