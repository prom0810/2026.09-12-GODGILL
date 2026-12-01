package com.safewalk.map.model

import android.content.res.AssetManager
import org.json.JSONObject

internal data class StationEntrance(val node: RouteNode, val name: String, val roadNodeId: String)

internal data class StationAccess(
    val names: Set<String>,
    val latitude: Double,
    val longitude: Double,
    val matchRadiusMeters: Double,
    val maxConnectionMeters: Double,
    val entrances: List<StationEntrance>,
) {
    fun matches(place: Place): Boolean = normalize(place.name) in names &&
        RouteSafetyScorer.haversineMeters(latitude, longitude, place.latitude, place.longitude) <= matchRadiusMeters

    companion object {
        fun normalize(name: String) = name.filterNot(Char::isWhitespace)
    }
}

/** 출구 좌표와 도로 연결점은 도로 원문과 분리해 갱신한다. 역 내부를 가로지르는 간선은 만들지 않는다. */
internal class StationAccessCatalog(private val readJson: () -> String) {
    constructor(assets: AssetManager) : this({
        assets.open("station_access_points.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
    })

    private val stations: List<StationAccess> by lazy {
        val array = JSONObject(readJson()).getJSONArray("stations")
        List(array.length()) { index ->
            val station = array.getJSONObject(index)
            val names = station.getJSONArray("names")
            val entrances = station.getJSONArray("entrances")
            StationAccess(
                names = (0 until names.length()).map { StationAccess.normalize(names.getString(it)) }.toSet(),
                latitude = station.getDouble("latitude"),
                longitude = station.getDouble("longitude"),
                matchRadiusMeters = station.getDouble("matchRadiusMeters"),
                maxConnectionMeters = station.getDouble("maxConnectionMeters"),
                entrances = List(entrances.length()) { entranceIndex ->
                    val entrance = entrances.getJSONObject(entranceIndex)
                    StationEntrance(
                        RouteNode(entrance.getString("id"), entrance.getDouble("latitude"), entrance.getDouble("longitude")),
                        entrance.getString("name"), entrance.getString("roadNodeId"),
                    )
                },
            )
        }
    }

    fun stationFor(place: Place): StationAccess? = stations.firstOrNull { it.matches(place) }

    fun connect(graph: RouteGraph, safetyData: RouteSafetyData): RouteGraph {
        val nodes = graph.nodes.toMutableMap()
        val adjacency = graph.adjacency.toMutableMap()
        for (station in stations) {
            for (entrance in station.entrances) {
                val start = entrance.node
                fun distance(node: RouteNode) = RouteSafetyScorer.haversineMeters(start.lat, start.lon, node.lat, node.lon)
                fun sameSide(node: RouteNode) = (start.lon < station.longitude) == (node.lon < station.longitude)
                // 원본 OSM 노드가 바뀌면 같은 쪽의 가까운 도로 노드만 사용한다. 멀리 떨어진 길에는 연결하지 않는다.
                val anchor = graph.nodes[entrance.roadNodeId]
                    ?.takeIf { sameSide(it) && distance(it) <= station.maxConnectionMeters }
                    ?: graph.nodes.values.asSequence()
                        .filter { it.id in graph.adjacency && sameSide(it) }
                        .minByOrNull(::distance)
                        ?.takeIf { distance(it) <= station.maxConnectionMeters }
                    ?: continue
                val breakdown = RouteSafetyScorer.score(
                    (start.lat + anchor.lat) / 2, (start.lon + anchor.lon) / 2,
                    safetyData.cctvSites, safetyData.securityLightSites, safetyData.facilities,
                    safetyData.weights, safetyData.roadImages, start to anchor,
                )
                val length = distance(anchor)
                nodes[start.id] = start
                adjacency[start.id] = listOf(RouteEdge(anchor.id, length, breakdown.raw, breakdown.riskPenalty, breakdown.facilities))
                adjacency[anchor.id] = adjacency[anchor.id].orEmpty() +
                    RouteEdge(start.id, length, breakdown.raw, breakdown.riskPenalty, breakdown.facilities)
            }
        }
        return RouteGraph(nodes, adjacency)
    }
}
