package com.safewalk.map.model

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RoadImageSafetyTest {
    private val latitude = 36.83
    private val longitude = 127.18

    private fun score(images: List<RoadImageObservation>) = RouteSafetyScorer.score(
        latitude, longitude, emptyList(), emptyList(), emptyList(), roadImages = images,
    )

    @Test
    fun `existing API fields decode while missing nonfinite and out of range risks are excluded`() {
        fun row(id: Long, risk: Any) = JSONObject().put("imageAnalysisId", id)
            .put("latitude", latitude).put("longitude", longitude).put("imageRisk", risk)
        val rows = JSONArray().put(row(1, .8)).put(row(2, JSONObject.NULL))
            .put(row(3, 80)).put(row(4, -1)).put(row(5, "NaN"))
            .put(row(6, .3).put("latitude", 91)).put(JSONObject())
        assertEquals(listOf(RoadImageObservation(1, latitude, longitude, .8)), RoadImageSafetyRepository.decode(rows))
    }

    @Test
    fun `nearby image risk affects the local score while absent and distant images are neutral`() {
        val image = RoadImageObservation(1, latitude, longitude, .8)
        val near = score(listOf(image))
        assertEquals(.12, near.riskPenalty, 1e-9)
        assertEquals(.38, near.raw, 1e-9)
        assertEquals(.5, score(emptyList()).raw, 1e-9)
        assertEquals(.5, score(listOf(image.copy(latitude = latitude + .002))).raw, 1e-9)
        assertTrue(score(listOf(image.copy(latitude = latitude + .0002))).raw > near.raw)
        assertEquals(.5, score(listOf(image.copy(imageRisk = Double.NaN))).raw, 1e-9)
    }

    @Test
    fun `image risk also attenuates help facility support`() {
        val image = RoadImageObservation(1, latitude, longitude, .8)
        val help = Facility("help", FacilityType.FIRE, "시설", "", latitude, longitude)
        val observed = RouteSafetyScorer.score(latitude, longitude, emptyList(), emptyList(), listOf(help), roadImages = listOf(image))
        assertEquals(.20 * (1 - .12), observed.facilities.single().appliedScore, 1e-9)
        assertEquals(.5 - .12 + .20 * (1 - .12), observed.raw, 1e-9)
    }

    @Test
    fun `several camera directions at the same site use the highest risk without accumulating pictures`() {
        val images = listOf(RoadImageObservation(1, latitude, longitude, .8), RoadImageObservation(2, latitude, longitude, .2))
        assertEquals(.12, score(images).riskPenalty, 1e-9)
        assertEquals(score(images), score(images.reversed()))
    }

    @Test
    fun `image near an endpoint of a long road edge is matched and its risk is saved in guidance`() {
        val from = RouteNode("1", latitude, longitude)
        val to = RouteNode("2", latitude, longitude + .004)
        val json = """{"elements":[
            {"type":"node","id":1,"lat":${from.lat},"lon":${from.lon}},
            {"type":"node","id":2,"lat":${to.lat},"lon":${to.lon}},
            {"type":"way","id":10,"nodes":[1,2]}]}"""
        val image = RoadImageObservation(1, latitude, longitude, .8)
        val data = RouteSafetyData(emptyList(), emptyList(), emptyList(), roadImages = listOf(image))
        val graph = OverpassGraphParser().parse(json, data)
        val edge = graph.adjacency.getValue("1").single()
        assertEquals(.12, edge.riskPenalty, 1e-9)
        assertEquals(edge.riskPenalty, graph.adjacency.getValue("2").single().riskPenalty, 1e-9)
        val route = RouteAStar.findRoute(graph, "1", "2", .55)!!
        val request = buildRouteStartRequest(route, "A", "B").getJSONArray("segments").getJSONObject(0)
        assertEquals(.12, request.getDouble("riskScore"), 1e-9)
        assertEquals(.38, request.getDouble("safetyScore"), 1e-9)
    }

    @Test
    fun `image risk changes the chosen route only near the observed alternative`() {
        val a = RouteNode("1", latitude, longitude)
        val left = RouteNode("2", latitude + .002, longitude - .0022)
        val right = RouteNode("3", latitude + .002, longitude + .0024)
        val b = RouteNode("4", latitude + .004, longitude)
        val json = """{"elements":[
            {"type":"node","id":1,"lat":${a.lat},"lon":${a.lon}},
            {"type":"node","id":2,"lat":${left.lat},"lon":${left.lon}},
            {"type":"node","id":3,"lat":${right.lat},"lon":${right.lon}},
            {"type":"node","id":4,"lat":${b.lat},"lon":${b.lon}},
            {"type":"way","id":10,"nodes":[1,2,4]},
            {"type":"way","id":11,"nodes":[1,3,4]}]}"""
        val images = listOf(a to left, left to b).mapIndexed { i, (start, end) ->
            RoadImageObservation((i + 1).toLong(), (start.lat + end.lat) / 2, (start.lon + end.lon) / 2, .9)
        }
        val parser = OverpassGraphParser()
        fun graph(images: List<RoadImageObservation>) = parser.parse(json,
            RouteSafetyData(emptyList(), emptyList(), emptyList(), roadImages = images))
        assertEquals("2", RouteAStar.findRoute(graph(emptyList()), "1", "4", .55)!!.segments.first().to.id)
        val observed = graph(images)
        assertEquals("3", RouteAStar.findRoute(observed, "1", "4", .55)!!.segments.first().to.id)
        assertEquals(.5, observed.adjacency.getValue("1").single { it.toNodeId == "3" }.safetyScore, 1e-9)
    }
}
