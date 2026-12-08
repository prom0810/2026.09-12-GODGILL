package com.safewalk.map.viewmodel

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.safewalk.BuildConfig
import com.safewalk.R
import com.safewalk.auth.TokenStore
import com.safewalk.common.network.ApiClient
import com.safewalk.location.GpsSharingService
import com.safewalk.location.RiskZoneMonitor
import com.safewalk.location.RouteDeviationMonitor
import com.safewalk.map.model.DefaultMapRepository
import com.safewalk.map.model.MapRepository
import com.safewalk.map.model.Place
import com.safewalk.map.model.PlaceSearchException
import com.safewalk.map.model.RoutePlan
import com.safewalk.map.model.SafeRouteSearch
import com.safewalk.map.model.HistoryKind
import com.safewalk.map.model.RouteGraph
import com.safewalk.map.model.RouteGuidanceRepository
import com.safewalk.map.model.RouteSafetyProfile
import com.safewalk.map.model.RouteSafetyProfileRepository
import com.safewalk.map.model.RouteSafetyWeights
import com.safewalk.map.model.RoadImageSafetyRepository
import com.safewalk.map.model.RoadImageObservation
import com.safewalk.map.model.Facility
import com.safewalk.map.model.CctvSite
import com.safewalk.map.model.SecurityLightSite
import com.safewalk.map.model.BirthDateRequiredException
import com.safewalk.map.model.RiskZone
import com.safewalk.map.model.RouteSafetyScorer
import com.safewalk.map.model.MAX_ROUTE_POINTS
import com.safewalk.map.model.SearchHistoryItem
import com.safewalk.map.model.SearchHistoryStore
import com.safewalk.watch.GuidanceStore
import com.safewalk.watch.WatchConnectionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MapViewModel(application: Application) : AndroidViewModel(application) {
    private val repository: MapRepository = DefaultMapRepository(
        safeMapServiceKey = BuildConfig.SAFEMAP_SERVICE_KEY,
        kakaoRestApiKey = BuildConfig.KAKAO_REST_API_KEY,
        assets = application.assets,
    )

    private val historyStore = SearchHistoryStore(application)
    private val guidanceRepository = RouteGuidanceRepository(application)
    private val tokenStore = TokenStore(application)
    private val safetyProfiles = RouteSafetyProfileRepository(application)
    private val roadImages = RoadImageSafetyRepository()
    private var graphProfile: RouteSafetyProfile? = null
    private var graphRoadImages: List<RoadImageObservation> = emptyList()
    private var graphFacilities: List<Facility> = emptyList()
    private var graphCctvSites: List<CctvSite> = emptyList()
    private var graphLightSites: List<SecurityLightSite> = emptyList()
    private var graphRiskZones: List<RiskZone> = emptyList()
    private var cctvLoaded = false
    private var securityLightsLoaded = false

    private val _uiState = MutableStateFlow(MapUiState(history = historyStore.load()))
    val uiState: StateFlow<MapUiState> = _uiState.asStateFlow()

    private val _effects = Channel<MapEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    private var lastViewport: MapViewport? = null
    private var routeGraph: RouteGraph? = null
    private var safeMapJob: Job? = null
    private var facilityJob: Job? = null
    private var cctvJob: Job? = null
    private var securityLightJob: Job? = null
    private var searchJob: Job? = null
    private var placeDetailsJob: Job? = null
    private var routeJob: Job? = null
    private var guidanceJob: Job? = null
    private var routeFacilityWarmupJob: Job? = null

    init {
        restoreActiveGuidance()
    }

    fun onMapReady() {
        _uiState.update { it.copy(isMapReady = true) }
        loadCctvSites()
        loadSecurityLights()
        if (routeFacilityWarmupJob == null) {
            routeFacilityWarmupJob = viewModelScope.launch {
                // 장소를 검색하는 동안 경로용 전체 시설을 미리 준비한다. 실패는 실제 계산 때 재시도한다.
                runCatchingIo { repository.loadRouteFacilities() }
            }
        }
    }

    fun onMapUnavailable() {
        _uiState.update { it.copy(isMapReady = false) }
    }

    fun onViewportChanged(viewport: MapViewport) {
        lastViewport = viewport
        loadSafeMap(viewport)
        loadFacilities(viewport)
    }

    fun onCameraMoveStarted() {
        safeMapJob?.cancel()
        facilityJob?.cancel()
    }

    fun setFacilitiesEnabled(enabled: Boolean) {
        _uiState.update { it.copy(facilitiesEnabled = enabled) }
        if (enabled) lastViewport?.let(::loadFacilities)
    }

    fun setCctvEnabled(enabled: Boolean) {
        _uiState.update { it.copy(cctvEnabled = enabled) }
        if (enabled) loadCctvSites()
    }

    fun setSecurityLightsEnabled(enabled: Boolean) {
        _uiState.update { it.copy(securityLightsEnabled = enabled) }
        if (enabled) loadSecurityLights()
    }

    fun setSafeMapEnabled(enabled: Boolean) {
        _uiState.update { it.copy(safeMapEnabled = enabled) }
        if (enabled) lastViewport?.let(::loadSafeMap) else safeMapJob?.cancel()
    }

    fun searchPlaces(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            showMessage(R.string.search_empty_query)
            return
        }
        if (!repository.canSearchPlaces) {
            showMessage(R.string.search_key_missing)
            return
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(isSearching = true, searchResults = emptyList()) }
            showMessage(R.string.search_loading)
            runCatchingIo { repository.searchPlaces(trimmed) }
                .onSuccess { places ->
                    _uiState.update { it.copy(isSearching = false, searchResults = places) }
                    showMessage(if (places.isEmpty()) R.string.search_empty else R.string.search_count, places.size)
                }
                .onFailure { error ->
                    _uiState.update { it.copy(isSearching = false) }
                    showMessage(when ((error as? PlaceSearchException)?.statusCode) {
                        401, 403 -> R.string.search_auth_error
                        429 -> R.string.search_limit_error
                        else -> R.string.search_failed
                    })
                }
        }
    }

    fun selectSearchResult(place: Place) {
        _uiState.update { it.copy(searchResults = emptyList()) }
        emitEffect(MapEffect.MoveCamera(place.toGeoPoint()))
    }

    fun selectMapPlace(place: Place, canLookupDetails: Boolean = true) {
        placeDetailsJob?.cancel()
        val lookup = canLookupDetails && repository.canSearchPlaces
        _uiState.update { it.copy(selectedPlace = PlaceSelectionUiState(
            place, isLoading = lookup,
            message = if (lookup) null else UiText(R.string.map_place_details_unavailable),
        )) }
        if (!lookup) return
        placeDetailsJob = viewModelScope.launch {
            runCatchingIo { repository.findMapPlace(place) }
                .onSuccess { details ->
                    _uiState.update { it.copy(selectedPlace = PlaceSelectionUiState(
                        // 출발·도착에는 사용자가 지도에서 선택한 좌표를 유지한다.
                        place = place.copy(
                            address = details?.address.orEmpty(),
                            category = details?.category.orEmpty(),
                            phone = details?.phone.orEmpty(),
                        ),
                        message = if (details == null) UiText(R.string.map_place_details_unavailable) else null,
                    )) }
                }
                .onFailure {
                    _uiState.update { it.copy(selectedPlace = PlaceSelectionUiState(
                        place, message = UiText(R.string.map_place_details_failed),
                    )) }
                }
        }
    }

    fun dismissMapPlace() {
        placeDetailsJob?.cancel()
        _uiState.update { it.copy(selectedPlace = null) }
    }

    fun searchRoutePoint(query: String, isStart: Boolean) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            showMessage(R.string.search_empty_query)
            return
        }
        if (!repository.canSearchPlaces) {
            showMessage(R.string.search_key_missing)
            return
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            showMessage(R.string.route_point_searching, trimmed)
            runCatchingIo { repository.searchPlaces(trimmed) }
                .onSuccess { places ->
                    when {
                        places.isEmpty() -> showMessage(R.string.route_point_not_found, trimmed)
                        places.size == 1 -> selectRoutePoint(places[0], isStart)
                        else -> emitEffect(MapEffect.ChooseRoutePoint(isStart, places))
                    }
                }
                .onFailure { showMessage(R.string.route_point_not_found, trimmed) }
        }
    }

    fun selectRoutePoint(place: Place, isStart: Boolean) {
        routeJob?.cancel()
        val point = place.toGeoPoint()
        _uiState.update { state ->
            state.copy(route = if (isStart) {
                state.route.copy(startPoint = point, startName = place.name, shortestResult = null, safeResult = null, extendedSafeResult = null, isLoading = false)
            } else {
                state.route.copy(endPoint = point, endName = place.name, shortestResult = null, safeResult = null, extendedSafeResult = null, isLoading = false)
            })
        }
        saveHistory(SearchHistoryItem.place(place))
        emitEffect(MapEffect.FillRouteQueries(
            startName = place.name.takeIf { isStart },
            endName = place.name.takeIf { !isStart },
        ))
        showMessage(if (isStart) R.string.route_start_set else R.string.route_end_set, place.name)
        emitEffect(MapEffect.MoveCamera(point))
    }

    fun showRoute(isSafeRoute: Boolean, extendedSafeRoute: Boolean = false) {
        val state = _uiState.value
        val start = state.route.startPoint
        val end = state.route.endPoint
        if (!state.isMapReady) {
            showMessage(R.string.search_map_wait)
            return
        }
        if (start == null || end == null) {
            showMessage(R.string.route_need_points)
            return
        }
        routeJob?.cancel()
        routeJob = viewModelScope.launch {
            val startedAt = System.nanoTime()
            _uiState.update { it.copy(route = it.route.copy(isLoading = true)) }
            showMessage(R.string.route_loading)
            // 표시 필터와 관계없이 두 자료를 준비하고, 로딩 중인 빈 목록으로 계산하지 않는다.
            loadCctvSites()
            loadSecurityLights()
            // 서로 의존하지 않는 요청은 함께 시작해 네트워크 대기 시간이 누적되지 않게 한다.
            // 연령·가중치는 매번 조회하고, 지역 시설은 저장소의 짧은 캐시를 재사용한다.
            val profileRequest = async {
                runCatchingIo {
                    if (tokenStore.isLoggedIn()) safetyProfiles.load()
                        else RouteSafetyProfile(null, RouteSafetyWeights.DEFAULT)
                }
            }
            val imagesRequest = async { runCatchingIo { roadImages.load() } }
            val facilitiesRequest = async { runCatchingIo { repository.loadRouteFacilities() } }
            cctvJob?.join()
            securityLightJob?.join()
            if (!cctvLoaded || !securityLightsLoaded) {
                _uiState.update { it.copy(route = it.route.copy(isLoading = false)) }
                return@launch
            }
            val cctvSites = _uiState.value.cctvSites
            val lightSites = _uiState.value.securityLightSites
            // 경로용 시설은 지도 화면 범위·표시 개수 제한과 별도로 전체 도로 탐색 범위에서 조회한다.
            val profile = profileRequest.await().getOrElse { error ->
                _uiState.update { it.copy(route = it.route.copy(isLoading = false)) }
                when {
                    error is BirthDateRequiredException -> emitEffect(MapEffect.RequestBirthDate(isSafeRoute, extendedSafeRoute))
                    (error as? ApiClient.ApiException)?.statusCode == 401 -> showMessage(R.string.route_guidance_need_login)
                    else -> showMessage(R.string.route_safety_profile_failed)
                }
                return@launch
            }
            val images = imagesRequest.await().getOrElse {
                showMessage(R.string.route_image_data_unavailable)
                emptyList()
            }
            val facilities = facilitiesRequest.await().getOrElse {
                showMessage(R.string.route_facility_data_unavailable)
                _uiState.update { it.copy(route = it.route.copy(isLoading = false)) }
                return@launch
            }
            val riskZones = RouteSafetyScorer.riskZones
            val sameGraphInputs = profile == graphProfile && images == graphRoadImages && facilities == graphFacilities &&
                cctvSites == graphCctvSites && lightSites == graphLightSites && riskZones == graphRiskZones
            val previousGraph = routeGraph.takeIf { sameGraphInputs }
            val inputsReadyAt = System.nanoTime()
            // 그래프를 만드는 작업은 CPU 작업자에서 실행하고, 완성된 캐시는 메인 작업자에서만 교체한다.
            val graph = try {
                withContext(Dispatchers.Default) {
                    previousGraph ?: repository.buildRouteGraph(
                        cctvSites,
                        lightSites,
                        facilities,
                        profile.weights,
                        images,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.update { it.copy(route = it.route.copy(isLoading = false)) }
                showMessage(R.string.route_network_failed)
                return@launch
            }
            routeGraph = graph
            graphProfile = profile
            graphRoadImages = images
            graphFacilities = facilities
            graphCctvSites = cctvSites
            graphLightSites = lightSites
            graphRiskZones = riskZones
            val graphReadyAt = System.nanoTime()
            runCatchingCalculation {
                if (previousGraph != null && state.route.shortestResult != null && state.route.safeResult != null && state.route.extendedSafeResult != null) {
                    return@runCatchingCalculation RoutePlan.Complete(state.route.shortestResult, state.route.safeResult, state.route.extendedSafeResult)
                }
                when (val plan = repository.calculateRoutes(graph,
                    Place(state.route.startName, "", start.latitude, start.longitude),
                    Place(state.route.endName, "", end.latitude, end.longitude),
                )) {
                    is RoutePlan.Complete -> plan.copy(
                        shortest = plan.shortest?.copy(safetyAgeBand = profile.ageBand),
                        safe = plan.safe?.copy(safetyAgeBand = profile.ageBand),
                        extendedSafe = plan.extendedSafe?.copy(safetyAgeBand = profile.ageBand),
                    )
                    else -> plan
                }
            }.onSuccess { result ->
                when (result) {
                    RoutePlan.OutOfArea -> {
                        _uiState.update { it.copy(route = it.route.copy(isLoading = false)) }
                        showMessage(R.string.route_out_of_area)
                    }
                    RoutePlan.AccessUnavailable -> {
                        _uiState.update { it.copy(route = it.route.copy(isLoading = false)) }
                        showMessage(R.string.route_station_access_unavailable)
                    }
                    is RoutePlan.Complete -> {
                        if (BuildConfig.DEBUG) {
                            val finishedAt = System.nanoTime()
                            Log.d("RouteCalculation", "inputsMs=${(inputsReadyAt - startedAt) / 1_000_000} graphMs=${(graphReadyAt - inputsReadyAt) / 1_000_000} searchMs=${(finishedAt - graphReadyAt) / 1_000_000} totalMs=${(finishedAt - startedAt) / 1_000_000} graphReused=${previousGraph != null}")
                            Log.d("RouteCalculation", "shortestStartAccess=${result.shortest?.startAccess?.name} safeStartAccess=${result.safe?.startAccess?.name}")
                            Log.d("RouteCalculation", "policy=MAX_AVERAGE_SCORE maxDetourRatio=${SafeRouteSearch.EXTENDED_MAX_DETOUR_RATIO} extendedStartAccess=${result.extendedSafe?.startAccess?.name} extendedMeters=${result.extendedSafe?.totalDistanceMeters} extendedScore=${result.extendedSafe?.averageSafetyScore}")
                            val same = result.shortest != null && result.safe != null &&
                                result.shortest.segments.map { it.from.id to it.to.id } == result.safe.segments.map { it.from.id to it.to.id }
                            Log.d("RouteCalculation", "policy=MIN_EXPOSURE maxDetourRatio=${SafeRouteSearch.MAX_DETOUR_RATIO} age=${profile.ageBand} weights=${profile.weights.facilityWeights} facilities=${facilities.groupingBy { it.type }.eachCount()} cctv=${cctvSites.size} lights=${lightSites.size} images=${images.size} sameRoute=$same shortestMeters=${result.shortest?.totalDistanceMeters} safeMeters=${result.safe?.totalDistanceMeters} shortestScore=${result.shortest?.averageSafetyScore} safeScore=${result.safe?.averageSafetyScore} shortestExposure=${result.shortest?.environmentExposureCost} safeExposure=${result.safe?.environmentExposureCost}")
                        }
                        if (result.shortest != null || result.safe != null) saveRouteHistory(state.route)
                        _uiState.update {
                            it.copy(route = it.route.copy(
                                shortestResult = result.shortest,
                                safeResult = result.safe,
                                extendedSafeResult = result.extendedSafe,
                                displayedIsSafe = isSafeRoute || extendedSafeRoute,
                                displayedExtendedSafe = extendedSafeRoute,
                                isLoading = false,
                            ))
                        }
                        if (_uiState.value.route.displayedResult == null) {
                            showMessage(R.string.route_not_found)
                        }
                    }
                }
            }.onFailure {
                _uiState.update { it.copy(route = it.route.copy(isLoading = false)) }
                showMessage(R.string.route_network_failed)
            }
        }
    }

    private fun saveHistory(item: SearchHistoryItem) {
        val next = historyStore.add(item)
        _uiState.update { it.copy(history = next) }
    }

    fun saveBirthDateAndShowRoute(birthDate: String, isSafeRoute: Boolean, extendedSafeRoute: Boolean = false) {
        routeJob?.cancel()
        routeJob = viewModelScope.launch {
            _uiState.update { it.copy(route = it.route.copy(isLoading = true)) }
            runCatchingIo { safetyProfiles.updateBirthDate(birthDate) }
                .onSuccess {
                    routeGraph = null
                    _uiState.update { it.copy(route = it.route.copy(shortestResult = null, safeResult = null, extendedSafeResult = null, isLoading = false)) }
                    showRoute(isSafeRoute, extendedSafeRoute)
                }
                .onFailure {
                    _uiState.update { it.copy(route = it.route.copy(isLoading = false)) }
                    showMessage(R.string.route_birth_date_save_failed)
                }
        }
    }

    /** 경로 계산에 성공한 출발지→도착지를 '경로' 기록으로 저장한다. */
    private fun saveRouteHistory(route: RouteUiState) {
        val start = route.startPoint ?: return
        val end = route.endPoint ?: return
        saveHistory(SearchHistoryItem.route(
            startName = route.startName.ifBlank { "출발지" }, startLat = start.latitude, startLng = start.longitude,
            endName = route.endName.ifBlank { "도착지" }, endLat = end.latitude, endLng = end.longitude,
        ))
    }

    /**
     * 기록을 눌렀을 때. 장소(PLACE)는 눌러 둔 입력창(isStart)의 출발/도착으로,
     * 경로(ROUTE)는 출발·도착을 한 번에 복원한다(경로는 버튼으로 다시 계산).
     */
    fun applyHistory(item: SearchHistoryItem, isStart: Boolean) {
        when (item.kind) {
            HistoryKind.PLACE -> {
                selectRoutePoint(item.toPlace(), isStart)
                emitEffect(MapEffect.FillRouteQueries(
                    startName = if (isStart) item.name else null,
                    endName = if (isStart) null else item.name,
                ))
            }
            HistoryKind.ROUTE -> {
                val start = GeoPoint(item.latitude, item.longitude)
                val end = GeoPoint(item.endLatitude, item.endLongitude)
                routeJob?.cancel()
                _uiState.update {
                    it.copy(route = RouteUiState(
                        startPoint = start, endPoint = end,
                        startName = item.name, endName = item.endName,
                        guidance = it.route.guidance,
                        guidanceBusy = it.route.guidanceBusy,
                    ))
                }
                saveHistory(item.copy(savedAt = System.currentTimeMillis()))
                emitEffect(MapEffect.FillRouteQueries(item.name, item.endName))
                emitEffect(MapEffect.MoveCamera(start))
                showMessage(R.string.route_history_applied, item.name, item.endName)
            }
        }
    }

    fun deleteHistory(item: SearchHistoryItem) {
        _uiState.update { it.copy(history = historyStore.remove(item)) }
    }

    fun clearHistory() {
        historyStore.clear()
        _uiState.update { it.copy(history = emptyList()) }
    }

    fun resetRoute() {
        routeJob?.cancel()
        // 안내 중에 초기화하면 서버 기록도 '안내 취소'로 닫는다
        _uiState.value.route.guidance?.let { finishGuidance(completed = false) }
        _uiState.update { it.copy(route = RouteUiState(guidance = it.route.guidance, guidanceBusy = it.route.guidanceBusy)) }
    }

    // ---- 경로 안내 기록 (서버 /api/routes) ----

    /** 화면에 보이는 경로(최단/안전)로 안내를 시작하고 서버에 저장한다. 로그인한 경우만. */
    fun startGuidance() {
        val route = _uiState.value.route
        val result = route.displayedResult
        if (route.guidanceBusy || route.guidance != null) return
        if (result == null || result.segments.isEmpty()) {
            showMessage(R.string.route_guidance_need_route)
            return
        }
        if (!tokenStore.isLoggedIn()) {
            showMessage(R.string.route_guidance_need_login)
            return
        }
        if (result.segments.size >= MAX_ROUTE_POINTS) {
            showMessage(R.string.route_guidance_too_long)
            return
        }
        val startName = result.startAccess?.name ?: route.startName.ifBlank { "출발지" }
        val endName = route.endName.ifBlank { "도착지" }
        guidanceJob?.cancel()
        guidanceJob = viewModelScope.launch {
            setGuidanceBusy(true)
            // 안내가 시작되면 워치를 바꿀 수 없으므로, 붙어 있는 등록 워치를 먼저 연결(이미 연결 중이면 시각 갱신)한다.
            // 다른 워치로 바꿀지 묻는 화면은 프론트가 WatchConnectionManager.state를 보고 띄운다. 실패해도 안내는 시작한다
            WatchConnectionManager.refreshForGuidance(getApplication<Application>())
            runCatchingIo { guidanceRepository.start(result, startName, endName) }
                .onSuccess { started ->
                    _uiState.update {
                        it.copy(route = it.route.copy(
                            guidance = GuidanceState(started.routeId, startName, endName),
                            guidanceBusy = false,
                        ))
                    }
                    showMessage(R.string.route_guidance_started, startName, endName)
                    if (started.cancelledRouteId != null) showMessage(R.string.route_guidance_replaced)
                    // 안내 중에만 워치 이상 감지(낙상·심박) 팝업을 띄운다
                    val app = getApplication<Application>()
                    GuidanceStore.set(app, started.routeId)
                    // 경로 이탈 감지용 좌표 (서버에 보낸 지점과 같은 순서)
                    val nodes = listOf(result.segments.first().from) + result.segments.map { it.to }
                    GuidanceStore.setPath(app, started.routeId, nodes.map { doubleArrayOf(it.lat, it.lon) })
                    RouteDeviationMonitor.reset(app)
                    RiskZoneMonitor.reset(app)
                    startGuidanceLocation()
                }
                .onFailure { error ->
                    setGuidanceBusy(false)
                    showMessage(when ((error as? ApiClient.ApiException)?.statusCode) {
                        401 -> R.string.route_guidance_need_login
                        400 -> R.string.route_guidance_recalculate
                        else -> R.string.route_guidance_failed
                    })
                }
        }
    }

    /** completed=true면 도착 완료, false면 안내 종료(취소) */
    fun finishGuidance(completed: Boolean) {
        val guidance = _uiState.value.route.guidance ?: return
        guidanceJob?.cancel()
        guidanceJob = viewModelScope.launch {
            setGuidanceBusy(true)
            runCatchingIo { guidanceRepository.finish(guidance.routeId, completed) }
                .onSuccess {
                    clearGuidance(guidance.routeId)
                    showMessage(if (completed) R.string.route_guidance_completed else R.string.route_guidance_cancelled)
                }
                .onFailure { error ->
                    when ((error as? ApiClient.ApiException)?.statusCode) {
                        // 이미 끝났거나(409, 예: 6시간 방치로 서버가 자동 취소) 없는 경로(404) → 화면에서도 정리
                        404, 409 -> {
                            clearGuidance(guidance.routeId)
                            showMessage(R.string.route_guidance_cancelled)
                        }
                        else -> {
                            setGuidanceBusy(false)
                            showMessage(R.string.route_guidance_failed)
                        }
                    }
                }
        }
    }

    /** 앱을 다시 켰을 때 서버에 진행 중 경로가 있으면 이어서 도착/종료할 수 있게 복원한다. */
    private fun restoreActiveGuidance() {
        if (!tokenStore.isLoggedIn()) return
        guidanceJob = viewModelScope.launch {
            runCatchingIo { guidanceRepository.active() }
                .onSuccess { active ->
                    if (active == null || _uiState.value.route.guidance != null) return@onSuccess
                    val startName = active.startName ?: "출발지"
                    val endName = active.endName ?: "도착지"
                    _uiState.update {
                        it.copy(route = it.route.copy(guidance = GuidanceState(active.routeId, startName, endName)))
                    }
                    val app = getApplication<Application>()
                    GuidanceStore.set(app, active.routeId)
                    showMessage(R.string.route_guidance_restored, startName, endName)
                    // 경로 좌표가 없으면(앱 재설치·다른 기기 등) 서버에서 받아 둔다. 실패하면 이탈 감지만 쉰다
                    if (GuidanceStore.path(app, active.routeId) == null) {
                        runCatchingIo { guidanceRepository.path(active.routeId) }
                            .onSuccess { path -> if (path != null) GuidanceStore.setPath(app, active.routeId, path) }
                    }
                    startGuidanceLocation()
                }
            // 복원 실패(오프라인 등)는 조용히 넘어간다. 서버가 6시간 뒤 자동 취소한다.
        }
    }

    private fun setGuidanceBusy(busy: Boolean) {
        _uiState.update { it.copy(route = it.route.copy(guidanceBusy = busy)) }
    }

    /**
     * 경로 이탈 감지는 위치 공유(GpsSharingService)가 넘겨주는 위치로 한다 → 안내 중에는 위치 공유를 켠다.
     * 이미 사용자가 켜 둔 공유면 그대로 두고, 안내가 켠 경우만 표시해 두었다가 안내가 끝날 때 끈다.
     * 위치 권한이 없으면 켜지 않는다 (지도 화면이 권한을 요청한다).
     */
    private fun startGuidanceLocation() {
        val app = getApplication<Application>()
        if (GpsSharingService.isSharing(app)) return
        val granted = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return
        if (runCatching { GpsSharingService.start(app) }.isSuccess) GuidanceStore.setAutoSharing(app, true)
    }

    private fun clearGuidance(routeId: Long) {
        val app = getApplication<Application>()
        if (GuidanceStore.activeRouteId(app) == routeId) {
            if (GuidanceStore.isAutoSharing(app)) runCatching { GpsSharingService.stop(app) }
            GuidanceStore.clear(app)
            RouteDeviationMonitor.reset(app)
            RiskZoneMonitor.reset(app)
        }
        _uiState.update {
            if (it.route.guidance?.routeId == routeId) {
                it.copy(route = it.route.copy(guidance = null, guidanceBusy = false))
            } else {
                it.copy(route = it.route.copy(guidanceBusy = false))
            }
        }
    }

    private fun loadSafeMap(viewport: MapViewport) {
        if (!_uiState.value.safeMapEnabled || !repository.canLoadSafeMap) return
        safeMapJob?.cancel()
        safeMapJob = viewModelScope.launch {
            runCatchingIo { repository.loadSafeMap(viewport) }
                .onSuccess { emitEffect(MapEffect.SafeMapImageReady(it, viewport.bounds)) }
                .onFailure { showMessage(R.string.safemap_load_failed) }
        }
    }

    private fun loadFacilities(viewport: MapViewport) {
        if (!repository.canSearchPlaces) return
        facilityJob?.cancel()
        facilityJob = viewModelScope.launch {
            runCatchingIo { repository.loadFacilities(viewport.bounds) }
                .onSuccess { facilities ->
                    _uiState.update { it.copy(facilities = facilities) }
                }
        }
    }

    private fun loadCctvSites() {
        if (cctvLoaded || cctvJob?.isActive == true) return
        cctvJob = viewModelScope.launch {
            runCatchingIo(repository::loadCctvSites)
                .onSuccess { sites ->
                    cctvLoaded = true
                    _uiState.update { it.copy(cctvSites = sites) }
                }
                .onFailure { showMessage(R.string.cctv_load_failed) }
        }
    }

    private fun loadSecurityLights() {
        if (securityLightsLoaded || securityLightJob?.isActive == true) return
        securityLightJob = viewModelScope.launch {
            runCatchingIo(repository::loadSecurityLightSites)
                .onSuccess { sites ->
                    securityLightsLoaded = true
                    _uiState.update { it.copy(securityLightSites = sites) }
                }
                .onFailure { showMessage(R.string.security_light_load_failed) }
        }
    }

    private suspend fun <T> runCatchingIo(block: () -> T): Result<T> = try {
        Result.success(withContext(Dispatchers.IO) { block() })
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Throwable) {
        Result.failure(error)
    }

    private suspend fun <T> runCatchingCalculation(block: () -> T): Result<T> = try {
        Result.success(withContext(Dispatchers.Default) { block() })
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        Result.failure(error)
    }

    private fun showMessage(resourceId: Int, vararg arguments: Any) {
        emitEffect(MapEffect.ShowMessage(UiText(resourceId, arguments.toList())))
    }

    private fun emitEffect(effect: MapEffect) {
        _effects.trySend(effect)
    }

    private fun Place.toGeoPoint() = GeoPoint(latitude, longitude)
}
