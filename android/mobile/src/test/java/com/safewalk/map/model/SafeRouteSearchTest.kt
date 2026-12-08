package com.safewalk.map.model

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class SafeRouteSearchTest {
    private fun graph(adjacency: Map<String, List<RouteEdge>>): RouteGraph {
        val ids = adjacency.keys + adjacency.values.flatten().map { it.toNodeId }
        return RouteGraph(ids.associateWith { RouteNode(it, 0.0, 0.0) }, adjacency)
    }

    @Test
    fun facilityCorridorWinsWithinBudgetEvenWhenPreviousDistanceMixRejectedIt() {
        val graph = graph(mapOf(
            "start" to listOf(RouteEdge("short", 555.5, .689), RouteEdge("stores", 614.5, .728)),
            "short" to listOf(RouteEdge("end", 555.5, .689)),
            "stores" to listOf(RouteEdge("end", 614.5, .728)),
        ))
        assertEquals("short", RouteAStar.findRoute(graph, "start", "end", .55)!!.segments.first().to.id)
        val result = SafeRouteSearch.findRoute(graph, "start", "end", 1111 * 1.2)!!
        assertEquals("stores", result.segments.first().to.id)
        assertEquals(1229.0, result.totalDistanceMeters, 1e-9)
        assertEquals(.728, result.averageSafetyScore, 1e-9)
        assertTrue(result.environmentExposureCost < 1111 * (1 - .689))
        assertEquals("short", SafeRouteSearch.findRoute(graph, "start", "end", 1111 * 1.05)!!.segments.first().to.id)
    }

    @Test
    fun shorterLabelIsRetainedWhenLowerExposureLabelCannotAffordTheSaferSuffix() {
        val graph = graph(mapOf(
            "start" to listOf(RouteEdge("long", 50.0, 1.0), RouteEdge("short", 40.0, .9625)),
            "long" to listOf(RouteEdge("merge", 50.0, 1.0)),
            "short" to listOf(RouteEdge("merge", 40.0, .9625)),
            "merge" to listOf(RouteEdge("end", 10.0, 0.0), RouteEdge("slow", 15.0, 1.0)),
            "slow" to listOf(RouteEdge("end", 15.0, 1.0)),
        ))
        val result = SafeRouteSearch.findRoute(graph, "start", "end", 120.0)!!
        assertEquals(listOf("short", "merge", "slow", "end"), result.segments.map { it.to.id })
        assertEquals(3.0, result.environmentExposureCost, 1e-9)
    }

    @Test
    fun equalEnvironmentScoresFavorShorterRouteAndSinglePathIsUnchanged() {
        val graph = graph(mapOf(
            "start" to listOf(RouteEdge("short", 50.0, .6), RouteEdge("long", 60.0, .6)),
            "short" to listOf(RouteEdge("end", 50.0, .6)),
            "long" to listOf(RouteEdge("end", 60.0, .6)),
        ))
        assertEquals("short", SafeRouteSearch.findRoute(graph, "start", "end", 120.0)!!.segments.first().to.id)
        val single = graph(mapOf("start" to listOf(RouteEdge("end", 100.0, .6))))
        assertEquals(100.0, SafeRouteSearch.findRoute(single, "start", "end", 120.0)!!.totalDistanceMeters, 1e-9)
        assertNull(SafeRouteSearch.findRoute(single, "start", "end", 99.0))
        assertNull(SafeRouteSearch.findRoute(single, "start", "missing", 120.0))
    }

    @Test
    fun zeroExposureCyclesDoNotAddDetoursAndAppliedFacilitiesArePreserved() {
        val facility = AppliedFacility("CONVENIENCE_STORE", 36.8, 127.1, 1, 0.0, .4)
        val graph = graph(mapOf(
            "start" to listOf(RouteEdge("middle", 10.0, 1.0, .1, listOf(facility))),
            "middle" to listOf(RouteEdge("start", 10.0, 1.0), RouteEdge("end", 10.0, 1.0)),
        ))
        val result = SafeRouteSearch.findRoute(graph, "start", "end", 100.0)!!
        assertEquals(20.0, result.totalDistanceMeters, 1e-9)
        assertEquals(listOf(facility), result.segments.first().facilities)
        assertEquals(.1, result.segments.first().riskPenalty, 1e-9)
    }

    @Test
    fun ageWeightsStillProduceDifferentChoicesWithinSameDetourBudget() {
        fun weightedGraph(helpWeight: Double) = graph(mapOf(
            "start" to listOf(RouteEdge("environment", 50.0, .6),
                RouteEdge("help", 57.5, RouteSafetyScorer.fixedScore(0.0, helpWeight * .5))),
            "environment" to listOf(RouteEdge("end", 50.0, .6)),
            "help" to listOf(RouteEdge("end", 57.5, RouteSafetyScorer.fixedScore(0.0, helpWeight * .5))),
        ))
        assertEquals("environment", SafeRouteSearch.findRoute(weightedGraph(.30), "start", "end", 120.0)!!.segments.first().to.id)
        assertEquals("help", SafeRouteSearch.findRoute(weightedGraph(.40), "start", "end", 120.0)!!.segments.first().to.id)
    }

    @Test
    fun highestAverageAcceptsHigherTotalExposureWithinBudget() {
        val graph = graph(mapOf(
            "start" to listOf(RouteEdge("end", 100.0, .70), RouteEdge("safer", 75.0, .78)),
            "safer" to listOf(RouteEdge("end", 75.0, .78)),
        ))
        assertEquals(100.0, SafeRouteSearch.findRoute(graph, "start", "end", 150.0)!!.totalDistanceMeters, 1e-9)
        val result = SafeRouteSearch.findHighestAverageRoute(graph, "start", "end", 150.0)!!
        assertEquals(150.0, result.totalDistanceMeters, 1e-9)
        assertEquals(.78, result.averageSafetyScore, 1e-9)
        assertEquals(100.0, SafeRouteSearch.findHighestAverageRoute(graph, "start", "end", 149.0)!!.totalDistanceMeters, 1e-9)
    }

    @Test
    fun highestAverageDoesNotPadScoreWithCyclesAndBreaksTiesByDistance() {
        val graph = graph(mapOf(
            "start" to listOf(RouteEdge("end", 100.0, .7), RouteEdge("loop", 10.0, 1.0),
                RouteEdge("long", 60.0, .7)),
            "loop" to listOf(RouteEdge("start", 10.0, 1.0)),
            "long" to listOf(RouteEdge("end", 60.0, .7)),
        ))
        val result = SafeRouteSearch.findHighestAverageRoute(graph, "start", "end", 150.0)!!
        assertEquals(100.0, result.totalDistanceMeters, 1e-9)
        assertEquals(.7, result.averageSafetyScore, 1e-9)
        assertNull(SafeRouteSearch.findHighestAverageRoute(graph, "start", "end", 99.0))
    }

    @Test
    fun highestAverageMatchesExhaustiveSimplePaths() {
        val random = Random(20261207)
        repeat(100) {
            val adjacency = (0 until 6).associate { from -> from.toString() to (0 until 6).filter {
                it != from && random.nextDouble() < .4
            }.map { RouteEdge(it.toString(), random.nextInt(5, 31).toDouble(), listOf(.1, .5, .8, 1.0).random(random)) } }
            val graph = graph(adjacency)
            val budget = random.nextInt(20, 81).toDouble()
            var bestScore = -1.0
            var bestDistance = Double.POSITIVE_INFINITY
            fun enumerate(id: String, visited: Set<String>, distance: Double, exposure: Double) {
                if (id == "5") {
                    val score = 1.0 - exposure / distance
                    if (score > bestScore + 1e-12 || kotlin.math.abs(score - bestScore) <= 1e-12 && distance < bestDistance) {
                        bestScore = score
                        bestDistance = distance
                    }
                    return
                }
                for (edge in graph.adjacency[id].orEmpty()) {
                    if (edge.toNodeId in visited || distance + edge.distanceMeters > budget) continue
                    enumerate(edge.toNodeId, visited + edge.toNodeId, distance + edge.distanceMeters,
                        exposure + edge.distanceMeters * (1 - edge.safetyScore))
                }
            }
            enumerate("0", setOf("0"), 0.0, 0.0)
            val result = SafeRouteSearch.findHighestAverageRoute(graph, "0", "5", budget)
            if (bestScore < 0.0) assertNull(result) else {
                assertNotNull(result)
                assertEquals(bestScore, result!!.averageSafetyScore, 1e-9)
                assertEquals(bestDistance, result.totalDistanceMeters, 1e-9)
            }
        }
    }

    @Test
    fun directedGraphsMatchExhaustiveSimplePathSearchUnderDistanceConstraint() {
        val random = Random(20261124)
        repeat(100) {
            val adjacency = (0 until 6).associate { from -> from.toString() to (0 until 6).filter {
                it != from && random.nextDouble() < .4
            }.map { RouteEdge(it.toString(), random.nextInt(5, 31).toDouble(), listOf(.1, .5, .8, 1.0).random(random)) } }
            val graph = graph(adjacency)
            val budget = random.nextInt(20, 81).toDouble()
            var bestCost = Double.POSITIVE_INFINITY
            var bestDistance = Double.POSITIVE_INFINITY
            fun enumerate(id: String, visited: Set<String>, distance: Double, exposure: Double) {
                if (id == "5") {
                    if (exposure < bestCost || exposure == bestCost && distance < bestDistance) {
                        bestCost = exposure; bestDistance = distance
                    }
                    return
                }
                for (edge in graph.adjacency[id].orEmpty()) {
                    if (edge.toNodeId in visited || distance + edge.distanceMeters > budget) continue
                    enumerate(edge.toNodeId, visited + edge.toNodeId, distance + edge.distanceMeters,
                        exposure + edge.distanceMeters * (1 - edge.safetyScore))
                }
            }
            enumerate("0", setOf("0"), 0.0, 0.0)
            val result = SafeRouteSearch.findRoute(graph, "0", "5", budget)
            if (bestCost.isInfinite()) assertNull(result) else {
                assertNotNull(result)
                assertEquals(bestCost, result!!.environmentExposureCost, 1e-7)
                assertEquals(bestDistance, result.totalDistanceMeters, 1e-7)
                assertTrue(result.totalDistanceMeters <= budget)
            }
        }
    }
}
