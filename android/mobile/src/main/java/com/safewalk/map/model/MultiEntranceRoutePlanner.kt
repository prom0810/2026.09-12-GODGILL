package com.safewalk.map.model

sealed interface RoutePlan {
    data object OutOfArea : RoutePlan
    data object AccessUnavailable : RoutePlan
    data class Complete(val shortest: RouteAStar.RouteResult?, val safe: RouteAStar.RouteResult?) : RoutePlan
}

/** 장소 대표 좌표의 한 노드에 고정하지 않고, 등록된 출구 각각에서 목적지까지 탐색한다. */
internal class MultiEntranceRoutePlanner(private val access: StationAccessCatalog) {
    fun calculate(graph: RouteGraph, start: Place, end: Place): RoutePlan {
        val station = access.stationFor(start)
        val starts = if (station != null) {
            station.entrances.mapNotNull { entrance ->
                graph.nodes[entrance.node.id]?.let { RouteStartAccess(entrance.name, it) }
            }
        } else {
            listOfNotNull(graph.nearestNode(start.latitude, start.longitude)?.let { RouteStartAccess("", it) })
        }
        if (station != null && starts.isEmpty()) return RoutePlan.AccessUnavailable
        val endNode = graph.nearestNode(end.latitude, end.longitude) ?: return RoutePlan.OutOfArea
        if (starts.isEmpty()) return RoutePlan.OutOfArea

        fun annotate(result: RouteAStar.RouteResult, entrance: RouteStartAccess) =
            result.copy(startAccess = entrance.takeIf { station != null })

        val shortestCandidates = starts.mapNotNull { entrance ->
            val result = if (entrance.node.id == endNode.id) {
                RouteAStar.RouteResult(emptyList(), 0.0, 0.5)
            } else RouteAStar.findRoute(graph, entrance.node.id, endNode.id, safetyWeight = 0.0)
            result?.let { entrance to annotate(it, entrance) }
        }
        val shortest = shortestCandidates.minWithOrNull(compareBy<Pair<RouteStartAccess, RouteAStar.RouteResult>> {
            it.second.totalDistanceMeters
        }.thenBy { it.first.node.id })?.second ?: return RoutePlan.Complete(null, null)

        // 안전 경로의 20% 상한은 양쪽 출구를 비교한 전역 최단 거리로 잡는다.
        val maxDistance = shortest.totalDistanceMeters * (1 + SafeRouteSearch.MAX_DETOUR_RATIO)
        val safe = shortestCandidates.asSequence()
            .filter { it.second.totalDistanceMeters <= maxDistance + 1e-6 }
            .mapNotNull { (entrance, result) ->
                if (result.segments.isEmpty()) result else {
                    SafeRouteSearch.findRoute(graph, entrance.node.id, endNode.id, maxDistance)?.let { annotate(it, entrance) }
                }
            }.minWithOrNull(compareBy<RouteAStar.RouteResult> { it.environmentExposureCost }
                .thenBy { it.totalDistanceMeters }.thenBy { it.startAccess?.node?.id.orEmpty() })
        return RoutePlan.Complete(shortest, safe)
    }
}
