package com.safewalk.map.model

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

internal class OverpassGraphParser {
    @Throws(IOException::class)
    fun parse(json: String, safetyData: RouteSafetyData): RouteGraph = try {
        parseResponse(json, safetyData)
    } catch (error: JSONException) {
        throw IOException("Invalid Overpass response", error)
    }

    private fun parseResponse(json: String, safetyData: RouteSafetyData): RouteGraph {
        val elements = JSONObject(json).getJSONArray("elements")
        val nodes = LinkedHashMap<String, RouteNode>()
        val ways = mutableListOf<List<String>>()

        for (index in 0 until elements.length()) {
            val element = elements.getJSONObject(index)
            when (element.getString("type")) {
                "node" -> {
                    val id = element.getLong("id").toString()
                    nodes[id] = RouteNode(
                        id = id,
                        lat = element.getDouble("lat"),
                        lon = element.getDouble("lon"),
                    )
                }

                "way" -> {
                    val wayNodes = element.getJSONArray("nodes")
                    ways += List(wayNodes.length()) { wayNodes.getLong(it).toString() }
                }
            }
        }

        data class RawEdge(
            val fromId: String,
            val toId: String,
            val distance: Double,
            val breakdown: RouteSafetyScorer.ScoreBreakdown,
        ) {
            val rawSafetyScore: Double get() = breakdown.raw
        }

        val rawEdges = mutableListOf<RawEdge>()
        val cctvIndex = NearbyPointIndex(safetyData.cctvSites, CctvSite::latitude, CctvSite::longitude)
        val lightIndex = NearbyPointIndex(safetyData.securityLightSites, SecurityLightSite::latitude, SecurityLightSite::longitude)
        val facilityIndex = NearbyPointIndex(safetyData.facilities, Facility::latitude, Facility::longitude)

        fun collectEdge(fromId: String, toId: String) {
            val from = nodes[fromId] ?: return
            val to = nodes[toId] ?: return
            val distance = RouteSafetyScorer.haversineMeters(from.lat, from.lon, to.lat, to.lon)
            if (distance <= 0.5) return
            val midLat = (from.lat + to.lat) / 2
            val midLon = (from.lon + to.lon) / 2

            val breakdown = RouteSafetyScorer.score(
                midLat = midLat,
                midLon = midLon,
                cctvSites = cctvIndex.candidates(midLat, midLon, RouteSafetyScorer.CCTV_BOOST_RADIUS_M),
                securityLightSites = lightIndex.candidates(midLat, midLon, RouteSafetyScorer.SECURITY_LIGHT_BOOST_RADIUS_M),
                facilities = facilityIndex.candidates(midLat, midLon, RouteSafetyScorer.FACILITY_BOOST_RADIUS_M),
                weights = safetyData.weights,
                roadImages = safetyData.roadImages,
                segment = Pair(from, to),
            )
            rawEdges += RawEdge(fromId, toId, distance, breakdown)
            rawEdges += RawEdge(toId, fromId, distance, breakdown)
        }

        for (way in ways) {
            for (index in 0 until way.size - 1) {
                collectEdge(way[index], way[index + 1])
            }
        }

        val adjacency = HashMap<String, MutableList<RouteEdge>>()

        for (edge in rawEdges) {
            adjacency.getOrPut(edge.fromId) { mutableListOf() } += RouteEdge(
                toNodeId = edge.toId,
                distanceMeters = edge.distance,
                safetyScore = edge.rawSafetyScore,
                riskPenalty = edge.breakdown.riskPenalty,
                facilities = edge.breakdown.facilities,
            )
        }

        val connectedIds = adjacency.keys + adjacency.values.flatten().map { it.toNodeId }
        return RouteGraph(nodes.filterKeys { it in connectedIds }, adjacency)
    }
}
