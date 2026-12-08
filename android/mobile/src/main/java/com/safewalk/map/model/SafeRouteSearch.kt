package com.safewalk.map.model

import java.util.PriorityQueue

/**
 * 거리 상한 안에서 Σ(거리 × (1 - 환경점수))가 가장 작은 경로를 찾는다.
 * 연령 차이는 그래프를 만들 때 적용한 시설 가중치에 반영되어 있다.
 * 같은 노드라도 이동 거리와 노출 비용이 서로 우열이 없으면 두 후보를 모두 유지한다.
 */
object SafeRouteSearch {
    const val MAX_DETOUR_RATIO = 0.20
    const val EXTENDED_MAX_DETOUR_RATIO = 0.50
    private const val DISTANCE_EPSILON = 1e-6

    private class Label(
        val nodeId: String,
        val distance: Double,
        val exposure: Double,
        val estimate: Double,
        val previous: Label?,
        val edge: RouteEdge?,
    ) {
        var active = true
    }

    fun findRoute(graph: RouteGraph, startId: String, endId: String, maxDistanceMeters: Double): RouteAStar.RouteResult? {
        require(maxDistanceMeters.isFinite() && maxDistanceMeters >= 0.0)
        if (startId == endId || startId !in graph.nodes || endId !in graph.nodes) return null

        // 도착점까지 남은 최단 거리를 구해 거리 상한을 넘을 후보를 미리 제외한다.
        val reverse = mutableMapOf<String, MutableList<Pair<String, RouteEdge>>>()
        graph.adjacency.forEach { (from, edges) ->
            edges.forEach { edge -> reverse.getOrPut(edge.toNodeId) { mutableListOf() } += from to edge }
        }
        val remainingDistance = lowerBounds(reverse, endId) { it.distanceMeters }
        if ((remainingDistance[startId] ?: Double.POSITIVE_INFINITY) > maxDistanceMeters + DISTANCE_EPSILON) return null
        val remainingExposure = lowerBounds(reverse, endId) { exposure(it) }
        val queue = PriorityQueue(11, compareBy<Label> { it.estimate }.thenBy { it.exposure }
            .thenBy { it.distance }.thenBy { it.nodeId })
        val labels = mutableMapOf<String, MutableList<Label>>()
        val start = Label(startId, 0.0, 0.0, remainingExposure.getValue(startId), null, null)
        queue += start
        labels[startId] = mutableListOf(start)

        while (queue.isNotEmpty()) {
            val current = queue.poll() ?: break
            if (!current.active) continue
            if (current.nodeId == endId) return result(graph, current)
            for (edge in graph.adjacency[current.nodeId].orEmpty()) {
                val distance = current.distance + edge.distanceMeters
                val remaining = remainingDistance[edge.toNodeId] ?: continue
                if (distance + remaining > maxDistanceMeters + DISTANCE_EPSILON) continue
                val cost = current.exposure + exposure(edge)
                val existing = labels.getOrPut(edge.toNodeId) { mutableListOf() }
                if (existing.any { it.distance <= distance && it.exposure <= cost }) continue
                existing.removeAll {
                    if (distance <= it.distance && cost <= it.exposure) { it.active = false; true } else false
                }
                val next = Label(edge.toNodeId, distance, cost, cost + remainingExposure.getValue(edge.toNodeId), current, edge)
                existing += next
                queue += next
            }
        }
        return null
    }

    fun findHighestAverageRoute(
        graph: RouteGraph,
        startId: String,
        endId: String,
        maxDistanceMeters: Double,
    ): RouteAStar.RouteResult? {
        val seed = findRoute(graph, startId, endId, maxDistanceMeters) ?: return null
        if (seed.totalDistanceMeters == 0.0) return seed
        val reverse = mutableMapOf<String, MutableList<Pair<String, RouteEdge>>>()
        graph.adjacency.forEach { (from, edges) ->
            edges.forEach { edge -> reverse.getOrPut(edge.toNodeId) { mutableListOf() } += from to edge }
        }
        val remainingDistance = lowerBounds(reverse, endId) { it.distanceMeters }
        val maxScore = graph.adjacency.values.asSequence().flatten()
            .maxOf { it.safetyScore.coerceIn(0.0, 1.0) }
        val remainingDeficit = lowerBounds(reverse, endId) {
            it.distanceMeters * (maxScore - it.safetyScore.coerceIn(0.0, 1.0))
        }
        var best = seed
        val pending = ArrayDeque<Label>()
        pending.addLast(Label(startId, 0.0, 0.0, maxScore, null, null))
        while (pending.isNotEmpty()) {
            val current = pending.removeLast()
            if (current.estimate < best.averageSafetyScore - 1e-12) continue
            if (current.estimate <= best.averageSafetyScore + 1e-12 &&
                current.distance + remainingDistance.getValue(current.nodeId) >= best.totalDistanceMeters - DISTANCE_EPSILON
            ) continue
            if (current.nodeId == endId) {
                val candidate = result(graph, current)
                if (candidate.averageSafetyScore > best.averageSafetyScore + 1e-12 ||
                    kotlin.math.abs(candidate.averageSafetyScore - best.averageSafetyScore) <= 1e-12 &&
                    candidate.totalDistanceMeters < best.totalDistanceMeters
                ) best = candidate
                continue
            }
            val nextLabels = graph.adjacency[current.nodeId].orEmpty().mapNotNull { edge ->
                val distance = current.distance + edge.distanceMeters
                val remaining = remainingDistance[edge.toNodeId] ?: return@mapNotNull null
                if (distance + remaining > maxDistanceMeters + DISTANCE_EPSILON) return@mapNotNull null
                var ancestor: Label? = current
                while (ancestor != null) {
                    if (ancestor.nodeId == edge.toNodeId) return@mapNotNull null
                    ancestor = ancestor.previous
                }
                val cost = current.exposure + exposure(edge)
                val deficit = cost - distance * (1.0 - maxScore)
                val upperScore = if (edge.toNodeId == endId) {
                    if (distance == 0.0) 0.0 else 1.0 - cost / distance
                } else maxScore - (deficit + remainingDeficit.getValue(edge.toNodeId)) / maxDistanceMeters
                Label(edge.toNodeId, distance, cost, upperScore, current, edge)
            }
            nextLabels.sortedWith(compareBy<Label> { it.estimate }.thenByDescending { it.distance })
                .forEach(pending::addLast)
        }
        return best
    }

    private fun exposure(edge: RouteEdge): Double = edge.distanceMeters * (1.0 - edge.safetyScore.coerceIn(0.0, 1.0))

    private fun lowerBounds(
        reverse: Map<String, List<Pair<String, RouteEdge>>>,
        endId: String,
        cost: (RouteEdge) -> Double,
    ): Map<String, Double> {
        data class Entry(val id: String, val cost: Double)
        val queue = PriorityQueue(11, compareBy<Entry> { it.cost })
        val best = mutableMapOf(endId to 0.0)
        queue += Entry(endId, 0.0)
        while (queue.isNotEmpty()) {
            val current = queue.poll() ?: break
            if (current.cost > best.getValue(current.id)) continue
            for ((from, edge) in reverse[current.id].orEmpty()) {
                val next = current.cost + cost(edge)
                if (next < (best[from] ?: Double.POSITIVE_INFINITY)) {
                    best[from] = next
                    queue += Entry(from, next)
                }
            }
        }
        return best
    }

    private fun result(graph: RouteGraph, end: Label): RouteAStar.RouteResult {
        val segments = mutableListOf<RouteAStar.RouteSegment>()
        var cursor = end
        while (true) {
            val previous = cursor.previous ?: break
            val edge = requireNotNull(cursor.edge)
            segments += RouteAStar.RouteSegment(graph.nodes.getValue(previous.nodeId), graph.nodes.getValue(cursor.nodeId),
                edge.safetyScore, edge.riskPenalty, edge.facilities)
            cursor = previous
        }
        segments.reverse()
        return RouteAStar.RouteResult(segments, end.distance,
            if (end.distance == 0.0) 0.0 else (1.0 - end.exposure / end.distance).coerceIn(0.0, 1.0))
    }
}
