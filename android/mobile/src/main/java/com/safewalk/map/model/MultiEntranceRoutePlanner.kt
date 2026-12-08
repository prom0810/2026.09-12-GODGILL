package com.safewalk.map.model

sealed interface RoutePlan {
    data object OutOfArea : RoutePlan
    data object AccessUnavailable : RoutePlan
    data class Complete(
        val shortest: RouteAStar.RouteResult?,
        val safe: RouteAStar.RouteResult?,
        val extendedSafe: RouteAStar.RouteResult? = null,
    ) : RoutePlan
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

        fun findSafeRoute(detourRatio: Double, highestAverage: Boolean = false): RouteAStar.RouteResult? {
            val maxDistance = shortest.totalDistanceMeters * (1 + detourRatio)
            return shortestCandidates.asSequence()
                .filter { it.second.totalDistanceMeters <= maxDistance + 1e-6 }
                .mapNotNull { (entrance, result) ->
                    if (result.segments.isEmpty()) result else {
                        val route = if (highestAverage) {
                            SafeRouteSearch.findHighestAverageRoute(graph, entrance.node.id, endNode.id, maxDistance)
                        } else SafeRouteSearch.findRoute(graph, entrance.node.id, endNode.id, maxDistance)
                        route?.let { annotate(it, entrance) }
                    }
                }.minWithOrNull(compareBy<RouteAStar.RouteResult> {
                    if (highestAverage) -it.averageSafetyScore else it.environmentExposureCost
                }
                    .thenBy { it.totalDistanceMeters }.thenBy { it.startAccess?.node?.id.orEmpty() })
        }
        return RoutePlan.Complete(
            shortest,
            findSafeRoute(SafeRouteSearch.MAX_DETOUR_RATIO),
            findSafeRoute(SafeRouteSearch.EXTENDED_MAX_DETOUR_RATIO, highestAverage = true),
        )
    }
}
