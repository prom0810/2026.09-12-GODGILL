package com.safewalk.map.model

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class RouteScoringOptimizationTest {
    @Test
    fun `indexed scoring matches full scans including image risk and facility details`() {
        val random = Random(42)
        fun lat() = 36.81 + random.nextDouble(-.015, .015)
        fun lon() = 127.1467 + random.nextDouble(-.015, .015)
        val cctv = List(200) { CctvSite(lat(), lon(), "주소", if (it % 3 == 0) "교통단속" else "생활방범", 1) }
        val lights = List(1000) { SecurityLightSite(lat(), lon(), "보안등", "주소", 1) }
        val facilities = List(150) { Facility("$it", FacilityType.entries[it % 3], "시설", "주소", lat(), lon()) }
        val images = listOf(RoadImageObservation(1, 36.81, 127.1467, .8))
        val data = RouteSafetyData(cctv, lights, facilities, RouteSafetyWeights.DEFAULT, images)
        val elements = JSONArray()
        val ids = JSONArray()
        repeat(40) { index ->
            elements.put(JSONObject().put("type", "node").put("id", index + 1)
                .put("lat", 36.808 + index * .0001).put("lon", 127.1467))
            ids.put(index + 1)
        }
        elements.put(JSONObject().put("type", "way").put("id", 100).put("nodes", ids))

        val graph = OverpassGraphParser().parse(JSONObject().put("elements", elements).toString(), data)

        assertEquals(78, graph.adjacency.values.sumOf { it.size })
        graph.adjacency.forEach { (fromId, edges) ->
            edges.forEach { edge ->
                val from = graph.nodes.getValue(fromId)
                val to = graph.nodes.getValue(edge.toNodeId)
                val expected = RouteSafetyScorer.score((from.lat + to.lat) / 2, (from.lon + to.lon) / 2,
                    cctv, lights, facilities, data.weights, images, from to to)
                assertEquals(expected.raw, edge.safetyScore, 1e-12)
                assertEquals(expected.riskPenalty, edge.riskPenalty, 1e-12)
                assertEquals(expected.facilities.map { it.type to (it.lat to it.lon) }, edge.facilities.map { it.type to (it.lat to it.lon) })
                expected.facilities.zip(edge.facilities).forEach { (expectedFacility, actual) ->
                    assertEquals(expectedFacility.distanceMeters, actual.distanceMeters, 1e-9)
                    assertEquals(expectedFacility.appliedScore, actual.appliedScore, 1e-12)
                }
            }
        }
    }

    @Test
    fun `spatial candidates keep all nearby points in source order while excluding distant points`() {
        val sites = listOf(
            CctvSite(36.8101, 127.1467, "북", "방범", 1),
            CctvSite(36.8099, 127.1467, "남", "방범", 1),
            CctvSite(36.81134, 127.1467, "150m 이내", "방범", 1),
            CctvSite(36.81, 127.14838, "150m 이내", "방범", 1),
        ) + List(500) { CctvSite(36.82 + it * .001, 127.17, "먼 곳", "방범", 1) }
        val index = NearbyPointIndex(sites, CctvSite::latitude, CctvSite::longitude)

        val candidates = index.candidates(36.81, 127.1467, 150.0)

        assertEquals(sites.take(4), candidates)
        assertTrue(candidates.size < sites.size / 100)
    }
}
