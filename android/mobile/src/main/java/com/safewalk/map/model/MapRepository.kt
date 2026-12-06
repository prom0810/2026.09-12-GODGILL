package com.safewalk.map.model

import android.content.res.AssetManager
import com.safewalk.map.viewmodel.MapViewport

interface MapRepository {
    val canLoadSafeMap: Boolean
    val canSearchPlaces: Boolean

    fun loadSafeMap(viewport: MapViewport): android.graphics.Bitmap
    fun loadFacilities(bounds: WmsBounds): List<Facility>
    fun loadRouteFacilities(): List<Facility>
    fun loadCctvSites(): List<CctvSite>
    fun loadSecurityLightSites(): List<SecurityLightSite>
    fun searchPlaces(query: String): List<Place>
    fun findMapPlace(place: Place): Place?
    fun calculateRoutes(graph: RouteGraph, start: Place, end: Place): RoutePlan
    fun buildRouteGraph(
        cctvSites: List<CctvSite>,
        securityLightSites: List<SecurityLightSite>,
        facilities: List<Facility>,
        weights: RouteSafetyWeights,
        roadImages: List<RoadImageObservation>,
    ): RouteGraph
}

class DefaultMapRepository(
    safeMapServiceKey: String,
    kakaoRestApiKey: String,
    private val assets: AssetManager,
    private val routeGraphProvider: RouteGraphProvider = RoadNetworkProvider(
        bundledDataSource = AssetRoadNetworkDataSource(assets),
        preferBundled = true,
    ),
) : MapRepository {
    private val safeMapClient: SafeMapDataSource? =
        safeMapServiceKey.takeIf(String::isNotBlank)?.let(::SafeMapWmsClient)
    private val facilitySearch = kakaoRestApiKey.takeIf(String::isNotBlank)?.let(::NearbyFacilitySearch)
    private val placeSearch = kakaoRestApiKey.takeIf(String::isNotBlank)?.let(::KakaoPlaceSearch)
    private val cctvRepository = CheonanCctvRepository(assets)
    private val securityLightRepository = SecurityLightRepository(assets)
    private val routeFacilities = TimedDataCache<List<Facility>>(5 * 60_000L)
    private val stationAccess = StationAccessCatalog(assets)
    private val routePlanner = MultiEntranceRoutePlanner(stationAccess)

    override val canLoadSafeMap: Boolean = safeMapClient != null
    override val canSearchPlaces: Boolean = placeSearch != null

    override fun loadSafeMap(viewport: MapViewport) = requireNotNull(safeMapClient) {
        "SafeMap service key is missing"
    }.load(viewport.bounds, viewport.width, viewport.height)

    override fun loadFacilities(bounds: WmsBounds): List<Facility> =
        facilitySearch?.search(bounds).orEmpty()

    override fun loadRouteFacilities(): List<Facility> = routeFacilities.get {
        requireNotNull(facilitySearch) { "경로 평가용 시설 API 키가 없습니다." }
            .search(RouteSearchArea.facilityBounds, forRoute = true)
    }

    override fun loadCctvSites(): List<CctvSite> = cctvRepository.loadNearCheonanStation()

    override fun loadSecurityLightSites(): List<SecurityLightSite> =
        securityLightRepository.loadNearCheonanStation()

    override fun searchPlaces(query: String): List<Place> = requireNotNull(placeSearch) {
        "Kakao REST API key is missing"
    }.search(query)

    override fun findMapPlace(place: Place): Place? = placeSearch?.findMapPlace(place)

    override fun calculateRoutes(graph: RouteGraph, start: Place, end: Place): RoutePlan =
        routePlanner.calculate(graph, start, end)

    override fun buildRouteGraph(
        cctvSites: List<CctvSite>,
        securityLightSites: List<SecurityLightSite>,
        facilities: List<Facility>,
        weights: RouteSafetyWeights,
        roadImages: List<RoadImageObservation>,
    ): RouteGraph = stationAccess.connect(
        routeGraphProvider.buildGraph(cctvSites, securityLightSites, facilities, weights, roadImages),
        RouteSafetyData(cctvSites, securityLightSites, facilities, weights, roadImages),
    )
}
