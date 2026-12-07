package com.safewalk.location

import android.content.Context
import com.safewalk.common.network.AuthenticatedApiClient
import com.safewalk.emergency.EmergencyLocation
import com.safewalk.emergency.toEmergencyLocation
import org.json.JSONObject

data class SharedRoutePoint(val latitude: Double, val longitude: Double, val name: String)
data class SharedRoute(val routeId: Long, val points: List<SharedRoutePoint>)
data class SharedJourney(val sharing: Boolean, val location: EmergencyLocation?, val route: SharedRoute?)

class SharedJourneyRepository(context: Context) {
    private val api = AuthenticatedApiClient(context)

    fun journey(userId: Long): SharedJourney =
        api.getObject("/api/locations/users/$userId/journey").toSharedJourney()

    fun emergencyRoute(emergencyId: Long): SharedRoute? =
        api.getObject("/api/emergencies/$emergencyId/route").toSharedRoute()
}

internal fun JSONObject.toSharedJourney(): SharedJourney {
    val sharing = optBoolean("sharing")
    return SharedJourney(
        sharing,
        if (sharing) optJSONObject("location")?.toEmergencyLocation() else null,
        if (sharing) optJSONObject("route")?.toSharedRoute() else null,
    )
}

internal fun JSONObject.toSharedRoute(): SharedRoute? {
    val id = optLong("routeId")
    val path = optJSONArray("points") ?: return null
    if (id <= 0L || path.length() < 2) return null
    val ordered = (0 until path.length()).map { path.getJSONObject(it) }.sortedBy { it.getInt("seq") }
    val points = ordered.map {
        val lat = it.getDouble("lat")
        val lng = it.getDouble("lng")
        require(lat in -90.0..90.0 && lng in -180.0..180.0) { "경로 좌표가 올바르지 않습니다." }
        SharedRoutePoint(lat, lng, if (it.isNull("name")) "" else it.optString("name"))
    }
    return SharedRoute(id, points)
}
