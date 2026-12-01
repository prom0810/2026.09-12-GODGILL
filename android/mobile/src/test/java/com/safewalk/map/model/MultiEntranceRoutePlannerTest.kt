package com.safewalk.map.model

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MultiEntranceRoutePlannerTest {
    private fun asset(name: String) = requireNotNull(javaClass.classLoader?.getResourceAsStream(name))
        .bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun catalog() = StationAccessCatalog { asset("station_access_points.json") }
    private fun realGraph(access: StationAccessCatalog) = access.connect(
        OverpassGraphParser().parse(asset("road_network.json"), RouteSafetyData(emptyList(), emptyList(), emptyList())),
        RouteSafetyData(emptyList(), emptyList(), emptyList()),
    )
    private val station = Place("천안역", "", 36.80907913057255, 127.14677293470254)

    @Test
    fun `west destination automatically selects exit 2 and avoids the old east detour`() {
        val access = catalog()
        val graph = realGraph(access)
        val target = Place("서쪽 목적지", "", 36.81399937225787, 127.13601105620249)
        val end = requireNotNull(graph.nearestNode(target.latitude, target.longitude))
        val oldStart = graph.nodes.values.filterNot { it.id.startsWith("station:") }.minBy {
            RouteSafetyScorer.haversineMeters(it.lat, it.lon, station.latitude, station.longitude)
        }
        val oldRoute = requireNotNull(RouteAStar.findRoute(graph, oldStart.id, end.id, 0.0))

        val plan = MultiEntranceRoutePlanner(access).calculate(graph, station, target) as RoutePlan.Complete
        val shortest = requireNotNull(plan.shortest)

        assertEquals("천안역 2번 출구", shortest.startAccess?.name)
        assertEquals("station:cheonan:exit-2", shortest.segments.first().from.id)
        assertEquals("13092559070", shortest.segments.first().to.id)
        assertTrue(shortest.totalDistanceMeters + 500 < oldRoute.totalDistanceMeters)
        assertTrue(requireNotNull(plan.safe).totalDistanceMeters <= shortest.totalDistanceMeters * 1.2 + 1e-6)
        println("Cheonan west destination: old=${oldRoute.totalDistanceMeters}m new=${shortest.totalDistanceMeters}m exit=${shortest.startAccess?.name}")
    }

    @Test
    fun `east destination selects exit 1 without asking the user to choose an exit`() {
        val access = catalog()
        val graph = realGraph(access)
        val plan = MultiEntranceRoutePlanner(access).calculate(graph, station,
            Place("동쪽 목적지", "", 36.8100, 127.1520)) as RoutePlan.Complete

        assertEquals("천안역 1번 출구", plan.shortest?.startAccess?.name)
        assertEquals("station:cheonan:exit-1", plan.shortest?.segments?.first()?.from?.id)
    }

    @Test
    fun `subway station alias also resolves exits while nearby businesses and other stations do not`() {
        val access = catalog()
        assertNotNull(access.stationFor(Place("천안역 1호선", "", 36.81052305989757, 127.14648879876161)))
        assertNull(access.stationFor(station.copy(name = "천안역 앞 편의점")))
        assertNull(access.stationFor(station.copy(name = "천안역 1호선 2번출구")))
        assertNull(access.stationFor(station.copy(latitude = 37.0)))
    }

    @Test
    fun `ordinary origins retain their original single start node`() {
        val access = catalog()
        val graph = realGraph(access)
        val start = Place("일반 장소", "", 36.8100, 127.1520)
        val end = Place("목적지", "", 36.8120, 127.1520)
        val plan = MultiEntranceRoutePlanner(access).calculate(graph, start, end) as RoutePlan.Complete
        val expected = RouteAStar.findRoute(graph, graph.nearestNode(start.latitude, start.longitude)!!.id,
            graph.nearestNode(end.latitude, end.longitude)!!.id, 0.0)!!
        assertNull(plan.shortest?.startAccess)
        assertEquals(expected.totalDistanceMeters, plan.shortest!!.totalDistanceMeters, 1e-9)
    }

    private fun syntheticAccess() = StationAccessCatalog {
        """{"stations":[{"names":["가상역"],"latitude":0,"longitude":0,"matchRadiusMeters":50,
            "maxConnectionMeters":10,"entrances":[
            {"id":"exit-east","name":"동쪽 출구","latitude":0,"longitude":0.00001,"roadNodeId":"east"},
            {"id":"exit-west","name":"서쪽 출구","latitude":0,"longitude":-0.00001,"roadNodeId":"west"}]}]}"""
    }

    private fun syntheticGraph(westDistance: Double, westConnected: Boolean = true): RouteGraph = RouteGraph(
        mapOf("east" to RouteNode("east", 0.0, .00001), "west" to RouteNode("west", 0.0, -.00001),
            "end" to RouteNode("end", 0.0, .00002)),
        mapOf("east" to listOf(RouteEdge("end", 100.0, .3)),
            "west" to if (westConnected) listOf(RouteEdge("end", westDistance, 1.0)) else emptyList()),
    )

    private fun syntheticPlan(westDistance: Double, westConnected: Boolean = true): RoutePlan.Complete {
        val access = syntheticAccess()
        val graph = access.connect(syntheticGraph(westDistance, westConnected), RouteSafetyData(emptyList(), emptyList(), emptyList()))
        return MultiEntranceRoutePlanner(access).calculate(graph, Place("가상역", "", 0.0, 0.0),
            Place("목적지", "", 0.0, .00002)) as RoutePlan.Complete
    }

    @Test
    fun `safe search compares both exits within the globally shortest route budget`() {
        val plan = syntheticPlan(westDistance = 119.0)
        assertEquals("동쪽 출구", plan.shortest?.startAccess?.name)
        assertEquals("서쪽 출구", plan.safe?.startAccess?.name)
        assertEquals(119.0, plan.safe!!.totalDistanceMeters, 1e-9)
        val overBudget = syntheticPlan(westDistance = 125.0)
        assertEquals("동쪽 출구", overBudget.safe?.startAccess?.name)
        assertEquals(100.0, overBudget.safe!!.totalDistanceMeters, 1e-9)
    }

    @Test
    fun `unreachable exit does not prevent the other exit from producing a route`() {
        val plan = syntheticPlan(westDistance = 50.0, westConnected = false)
        assertEquals("동쪽 출구", plan.shortest?.startAccess?.name)
        assertEquals("동쪽 출구", plan.safe?.startAccess?.name)
    }

    @Test
    fun `missing entrances produce an explicit failure instead of reverting to the representative point`() {
        val access = syntheticAccess()
        assertEquals(RoutePlan.AccessUnavailable, MultiEntranceRoutePlanner(access).calculate(
            syntheticGraph(100.0), Place("가상역", "", 0.0, 0.0), Place("목적지", "", 0.0, .00002)))
    }

    @Test
    fun `connections are bounded scored and do not bridge the station interior`() {
        val access = catalog()
        val graph = realGraph(access)
        val west = graph.adjacency.getValue("station:cheonan:exit-2").single()
        assertEquals("13092559070", west.toNodeId)
        assertEquals(26.626683261246985, west.distanceMeters, 1e-6)
        assertTrue(west.distanceMeters <= 60.0)
        assertTrue(graph.adjacency.getValue("station:cheonan:exit-1").none { it.toNodeId == "station:cheonan:exit-2" })
        val entrance = graph.nodes.getValue("station:cheonan:exit-2")
        val road = graph.nodes.getValue(west.toNodeId)
        val expected = RouteSafetyScorer.score((entrance.lat + road.lat) / 2, (entrance.lon + road.lon) / 2,
            emptyList(), emptyList(), emptyList(), segment = entrance to road)
        assertEquals(expected.raw, west.safetyScore, 1e-12)
        assertEquals(expected.riskPenalty, west.riskPenalty, 1e-12)
        assertEquals(expected.facilities, west.facilities)
    }

    @Test
    fun `outdated distant anchors are not connected and failed station matches do not jump across the railway`() {
        val source = JSONObject(asset("station_access_points.json"))
        source.getJSONArray("stations").getJSONObject(0).put("maxConnectionMeters", 1)
        val access = StationAccessCatalog { source.toString() }
        val graph = realGraph(access)
        assertFalse(graph.nodes.containsKey("station:cheonan:exit-1"))
        assertFalse(graph.nodes.containsKey("station:cheonan:exit-2"))
        assertEquals(RoutePlan.AccessUnavailable, MultiEntranceRoutePlanner(access).calculate(graph, station,
            Place("동쪽 목적지", "", 36.8100, 127.1520)))
    }
}
