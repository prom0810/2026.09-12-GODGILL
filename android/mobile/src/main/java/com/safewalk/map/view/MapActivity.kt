package com.safewalk.map.view

import com.safewalk.auth.showBirthDatePicker

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.os.LocaleList
import android.location.Location
import android.os.Looper
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.kakao.vectormap.GestureType
import com.kakao.vectormap.KakaoMap
import com.kakao.vectormap.KakaoMapReadyCallback
import com.kakao.vectormap.LatLng
import com.kakao.vectormap.MapLifeCycleCallback
import com.kakao.vectormap.MapView
import com.kakao.vectormap.camera.CameraUpdateFactory
import com.kakao.vectormap.label.Label
import com.kakao.vectormap.label.LabelOptions
import com.kakao.vectormap.label.LabelStyle
import com.kakao.vectormap.label.LabelStyles
import com.kakao.vectormap.label.TransformMethod
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.safewalk.BuildConfig
import com.safewalk.R
import com.safewalk.auth.TokenStore
import com.safewalk.common.network.ApiClient
import com.safewalk.emergency.EmergencyLocationService
import com.safewalk.emergency.EmergencyMapActivity
import com.safewalk.emergency.EmergencyRepository
import com.safewalk.emergency.EmergencySessionStore
import com.safewalk.main.navigation.MainTab
import com.safewalk.location.GpsSharingService
import com.safewalk.main.navigation.bindBottomNavigation
import com.safewalk.notification.NotificationBadge
import com.safewalk.notification.NotificationEvents
import com.safewalk.map.model.CctvSite
import com.safewalk.map.model.Facility
import com.safewalk.map.model.FacilityType
import com.safewalk.map.model.HistoryKind
import com.safewalk.map.model.Place
import com.safewalk.map.model.RiskZone
import com.safewalk.map.model.RouteSafetyScorer
import com.safewalk.map.model.SearchHistoryItem
import com.safewalk.map.model.SecurityLightSite
import com.safewalk.map.model.WmsBounds
import com.safewalk.map.viewmodel.GeoPoint
import com.safewalk.map.viewmodel.MapEffect
import com.safewalk.map.viewmodel.MapUiState
import com.safewalk.map.viewmodel.MapViewModel
import com.safewalk.map.viewmodel.MapViewport
import com.safewalk.map.viewmodel.PlaceSelectionUiState
import com.safewalk.map.viewmodel.RouteUiState
import com.safewalk.map.viewmodel.UiText
import com.safewalk.watch.WatchConnectionManager
import com.safewalk.ble.BleBridgeService
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.ceil

class MapActivity : ComponentActivity() {
    private val viewModel: MapViewModel by viewModels()

    private var mapView: MapView? = null
    private var kakaoMap: KakaoMap? = null
    private lateinit var status: TextView
    private lateinit var queryInput: EditText
    private lateinit var searchButton: Button
    private lateinit var searchStatus: TextView
    private lateinit var searchResults: ListView
    private lateinit var safeMapOverlay: ImageView
    private lateinit var facilityOverlay: FrameLayout
    private lateinit var cctvOverlay: CctvOverlayView
    private lateinit var securityLightOverlay: SecurityLightOverlayView
    private lateinit var riskZoneOverlay: RiskZoneOverlayView
    private lateinit var riskZonesToggle: CheckBox
    private lateinit var facilitiesToggle: CheckBox
    private lateinit var cctvToggle: CheckBox
    private lateinit var securityLightsToggle: CheckBox
    private lateinit var safeMapToggle: CheckBox
    private lateinit var routeOverlay: RouteOverlayView
    private lateinit var startQuery: EditText
    private lateinit var startSetButton: Button
    private lateinit var endQuery: EditText
    private lateinit var endSetButton: Button
    private lateinit var shortestRouteButton: Button
    private lateinit var safeRouteButton: Button
    private lateinit var extendedSafeRouteButton: Button
    private lateinit var resetRouteButton: Button
    private lateinit var guidanceRow: View
    private lateinit var guidanceButton: Button
    private lateinit var guidanceStopButton: Button
    private lateinit var historyList: ListView
    private lateinit var routeResultText: TextView
    private lateinit var routeSummaryCard: View
    private lateinit var routeSummaryTitle: TextView
    private lateinit var routeSummaryTime: TextView
    private lateinit var routeSummaryDistance: TextView
    private lateinit var routeSummaryScore: TextView
    private lateinit var routeSummaryPolicy: TextView
    private lateinit var routeSummaryContext: TextView
    private lateinit var sosButton: Button
    private lateinit var sosState: TextView
    private lateinit var myLocationButton: Button
    private lateinit var gpsShareButton: Button
    private lateinit var myLocationStatus: TextView
    private var expandedPanel: Int = View.NO_ID
    private val collapsePanelOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (viewModel.uiState.value.selectedPlace != null) viewModel.dismissMapPlace()
            else setExpandedPanel(View.NO_ID)
        }
    }
    private val emergencyRepository by lazy { EmergencyRepository(this) }
    private val emergencySessionStore by lazy { EmergencySessionStore(this) }
    private val locationClient by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private var myLocationMarker: Label? = null
    private var myLocationDotStyle: LabelStyles? = null
    private var myLocationHeadingStyle: LabelStyles? = null
    private var myLocationHasHeading = false
    private var deviceHeading: Float? = null
    private val headingTracker by lazy {
        DeviceHeadingTracker(this, displayRotation = {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }) { heading ->
            deviceHeading = heading
            updateMyLocationHeading()
        }
    }
    private var cameraMoving = false
    private var safeMapImageBounds: WmsBounds? = null
    private var lastMyLocation: Location? = null
    private var myLocationRequested = false
    private var myLocationCentered = false
    private var startSharingAfterPermission = false
    private val myLocationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { renderMyLocation(it, center = !myLocationCentered) }
        }
    }
    private var sosBusy = false
    private var activeEmergencyId: Long? = null
    private var restoredEmergency = false
    private var checkedSharedEmergencies = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        ) {
            showSosConfirmation()
        } else {
            Toast.makeText(this, "SOS 위치 공유를 위해 위치 권한이 필요합니다.", Toast.LENGTH_LONG).show()
        }
    }
    private val blePermissionLauncher = registerForActivityResult(
    ActivityResultContracts.RequestMultiplePermissions()
    ) { BleBridgeService.start(this) }

    private val mapLocationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        ) {
            startMyLocationUpdates()
            refreshMyLocation()
            if (startSharingAfterPermission) startGpsSharing()
        } else {
            myLocationStatus.text = "위치 권한이 필요합니다"
        }
        startSharingAfterPermission = false
    }

    private val gpsStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                GpsSharingService.STATE_STARTING,
                GpsSharingService.STATE_STARTED,
                GpsSharingService.STATE_SENT,
                GpsSharingService.STATE_RETRY -> myLocationStatus.text = GpsSharingService.statusText(this@MapActivity)
                GpsSharingService.STATE_STOPPED -> {
                    myLocationStatus.text = intent.getStringExtra(GpsSharingService.EXTRA_MESSAGE) ?: "위치 공유 종료"
                }
            }
            renderGpsShareButton()
        }
    }

    private val emergencyStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val id = intent?.getLongExtra(EmergencyLocationService.EXTRA_EMERGENCY_ID, 0L) ?: return
            if (id != activeEmergencyId) return
            when (intent.action) {
                EmergencyLocationService.ACTION_TRACKING_STARTED -> sosState.text = "보호자에게 위치 공유 중"
                EmergencyLocationService.ACTION_LOCATION_SENT -> sosState.text = "SOS 진행 중 · 위치 전송됨"
                EmergencyLocationService.ACTION_LOCATION_FAILED -> sosState.text = "SOS 진행 중 · 위치 재전송 대기"
                EmergencyLocationService.ACTION_TRACKING_STOPPED -> {
                    activeEmergencyId = null
                    renderSosState()
                    intent.getStringExtra(EmergencyLocationService.EXTRA_MESSAGE)?.let {
                        Toast.makeText(this@MapActivity, it, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private val shortestRouteColor by lazy { getColor(R.color.route_shortest) }
    private val safeRouteColor by lazy { getColor(R.color.route_safe) }
    private val extendedSafeRouteColor by lazy { getColor(R.color.route_extended_safe) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_map)
        bindBottomNavigation(MainTab.MAP)
        bindViews()
        configureSystemBars()
        configureInteractions()
        configureCollapsiblePanels(savedInstanceState)
        collectViewModel()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                NotificationEvents.incoming.collect {
                    NotificationBadge.refresh(this@MapActivity)
                    activeEmergencyId = emergencySessionStore.activeEmergencyId()
                    renderSosState()
                }
            }
        }
        startMap()
        // 앱 실행 시 워치 연결 상태를 실제 블루투스 연결과 맞춘다 (강제 종료로 남은 연결 정리 포함)
        WatchConnectionManager.syncOnLaunch(this)
        startBleBridge()
    }

    private fun startBleBridge() {
        if (BleBridgeService.hasBlePermissions(this)) {
        BleBridgeService.start(this)
        } else {
            blePermissionLauncher.launch(BleBridgeService.requiredPermissions())
        }
    }

    private fun bindViews() {
        status = findViewById(R.id.map_status)
        queryInput = findViewById(R.id.search_query)
        searchButton = findViewById(R.id.search_button)
        searchStatus = findViewById(R.id.search_status)
        searchResults = findViewById(R.id.search_results)
        safeMapOverlay = findViewById(R.id.safemap_overlay)
        facilityOverlay = findViewById(R.id.facility_overlay)
        cctvOverlay = findViewById(R.id.cctv_overlay)
        securityLightOverlay = findViewById(R.id.security_light_overlay)
        facilitiesToggle = findViewById(R.id.toggle_facilities)
        cctvToggle = findViewById(R.id.toggle_cctv)
        securityLightsToggle = findViewById(R.id.toggle_security_lights)
        safeMapToggle = findViewById(R.id.toggle_safemap)
        riskZoneOverlay = findViewById(R.id.risk_zone_overlay)
        riskZonesToggle = findViewById(R.id.toggle_risk_zones)
        routeOverlay = findViewById(R.id.route_overlay)
        startQuery = findViewById(R.id.route_start_query)
        startSetButton = findViewById(R.id.route_start_button)
        endQuery = findViewById(R.id.route_end_query)
        endSetButton = findViewById(R.id.route_end_button)
        shortestRouteButton = findViewById(R.id.route_shortest_button)
        safeRouteButton = findViewById(R.id.route_safe_button)
        extendedSafeRouteButton = findViewById(R.id.route_extended_safe_button)
        resetRouteButton = findViewById(R.id.route_reset_button)
        guidanceRow = findViewById(R.id.route_guidance_row)
        guidanceButton = findViewById(R.id.route_guidance_button)
        guidanceStopButton = findViewById(R.id.route_guidance_stop_button)
        historyList = findViewById(R.id.route_history_list)
        routeResultText = findViewById(R.id.route_result_text)
        routeSummaryCard = findViewById(R.id.route_summary_card)
        routeSummaryTitle = findViewById(R.id.route_summary_title)
        routeSummaryTime = findViewById(R.id.route_summary_time)
        routeSummaryDistance = findViewById(R.id.route_summary_distance)
        routeSummaryScore = findViewById(R.id.route_summary_score)
        routeSummaryPolicy = findViewById(R.id.route_summary_policy)
        routeSummaryContext = findViewById(R.id.route_summary_context)
        sosButton = findViewById(R.id.sos_button)
        sosState = findViewById(R.id.sos_state)
        myLocationButton = findViewById(R.id.my_location_button)
        gpsShareButton = findViewById(R.id.gps_share_button)
        myLocationStatus = findViewById(R.id.my_location_status)
    }

    private fun configureSystemBars() {
        val container = findViewById<FrameLayout>(R.id.map_container)
        container.setOnApplyWindowInsetsListener { view, insets ->
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
                )
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom,
                )
            }
            insets
        }
        container.requestApplyInsets()
    }

    private fun configureCollapsiblePanels(savedInstanceState: Bundle?) {
        listOf(R.id.search_panel_toggle, R.id.options_panel_toggle, R.id.location_panel_toggle)
            .forEach { id ->
                findViewById<View>(id).setOnClickListener {
                    setExpandedPanel(if (expandedPanel == id) View.NO_ID else id)
                }
            }
        onBackPressedDispatcher.addCallback(this, collapsePanelOnBack)
        setExpandedPanel(savedInstanceState?.getInt(EXPANDED_PANEL_KEY, View.NO_ID) ?: View.NO_ID)
    }

    /** 한 번에 하나만 펼쳐서 검색·옵션·위치 메뉴가 지도를 함께 가리지 않게 한다. */
    private fun setExpandedPanel(panel: Int) {
        if (panel != View.NO_ID) viewModel.dismissMapPlace()
        expandedPanel = panel
        if (panel != R.id.search_panel_toggle) closeHistoryDropdown()
        listOf(
            R.id.search_panel_toggle to R.id.search_panel_content,
            R.id.options_panel_toggle to R.id.options_panel_content,
            R.id.location_panel_toggle to R.id.location_panel_content,
        ).forEach { (toggle, content) ->
            findViewById<View>(content).visibility = if (toggle == panel) View.VISIBLE else View.GONE
        }
        // 입력창에 자동 포커스를 주면 최근 기록과 키보드가 화면 진입 때부터 열린다.
        findViewById<View>(R.id.map_container).requestFocus()
        collapsePanelOnBack.isEnabled = panel != View.NO_ID || viewModel.uiState.value.selectedPlace != null
        renderSearchPanelTitle(viewModel.uiState.value.route)
        findViewById<Button>(R.id.options_panel_toggle).setText(
            if (panel == R.id.options_panel_toggle) R.string.map_options_collapse else R.string.map_options_expand,
        )
        renderSafetyMenuButton()
    }

    private fun renderSearchPanelTitle(route: RouteUiState) {
        findViewById<Button>(R.id.search_panel_toggle).text = when {
            expandedPanel == R.id.search_panel_toggle -> getString(R.string.map_search_collapse)
            route.startName.isNotBlank() || route.endName.isNotBlank() -> getString(
                R.string.map_search_summary,
                route.startName.ifBlank { getString(R.string.map_route_start) },
                route.endName.ifBlank { getString(R.string.map_route_end) },
            )
            else -> getString(R.string.map_search_expand)
        }
    }

    private fun renderSafetyMenuButton() {
        val open = expandedPanel == R.id.location_panel_toggle
        val emergency = activeEmergencyId != null || sosBusy
        val sharing = GpsSharingService.isSharing(this)
        findViewById<ImageButton>(R.id.location_panel_toggle).apply {
            setImageResource(if (open) R.drawable.ic_map_menu_close else R.drawable.ic_map_safety_menu)
            imageTintList = ColorStateList.valueOf(when {
                emergency -> Color.rgb(179, 38, 30)
                sharing -> Color.rgb(46, 125, 50)
                else -> Color.rgb(37, 42, 40)
            })
            contentDescription = listOfNotNull(
                getString(if (open) R.string.map_safety_menu_close else R.string.map_safety_menu_open),
                when {
                    emergency -> getString(R.string.map_safety_menu_emergency)
                    sharing -> getString(R.string.map_safety_menu_sharing)
                    else -> null
                },
            ).joinToString(" · ")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(EXPANDED_PANEL_KEY, expandedPanel)
        super.onSaveInstanceState(outState)
    }

    private fun configureInteractions() {
        findViewById<View>(R.id.map_place_close).setOnClickListener { viewModel.dismissMapPlace() }
        findViewById<View>(R.id.map_place_set_start).setOnClickListener { setSelectedPlaceAsRoutePoint(isStart = true) }
        findViewById<View>(R.id.map_place_set_end).setOnClickListener { setSelectedPlaceAsRoutePoint(isStart = false) }
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            queryInput.imeHintLocales = LocaleList.forLanguageTags("ko-KR,en-US")
        }
        cctvOverlay.onMarkerClick = { site ->
            val details = getString(
                R.string.cctv_details,
                site.address,
                site.purpose,
                site.cameraCount,
            )
            AlertDialog.Builder(this)
                .setTitle(R.string.layer_cctv)
                .setMessage(details)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
        securityLightOverlay.onMarkerClick = { site, count ->
            searchStatus.text = getString(
                R.string.security_light_details,
                site.name,
                site.address,
                count,
            )
        }
        facilitiesToggle.setOnCheckedChangeListener { _, checked ->
            viewModel.setFacilitiesEnabled(checked)
            facilityOverlay.visibility = if (checked) View.VISIBLE else View.INVISIBLE
        }
        cctvToggle.setOnCheckedChangeListener { _, checked ->
            viewModel.setCctvEnabled(checked)
            cctvOverlay.visibility = if (checked) View.VISIBLE else View.INVISIBLE
        }
        securityLightsToggle.setOnCheckedChangeListener { _, checked ->
            viewModel.setSecurityLightsEnabled(checked)
            securityLightOverlay.visibility = if (checked) View.VISIBLE else View.INVISIBLE
        }
        riskZonesToggle.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                kakaoMap?.let(::showRiskZones)
            } else {
                riskZoneOverlay.visibility = View.INVISIBLE
            }
        }
        safeMapToggle.setOnCheckedChangeListener { _, checked ->
            viewModel.setSafeMapEnabled(checked)
            if (!checked) safeMapOverlay.visibility = View.GONE
        }
        searchButton.setOnClickListener { searchPlaces() }
        queryInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                searchPlaces()
                true
            } else {
                false
            }
        }
        startSetButton.setOnClickListener {
            viewModel.searchRoutePoint(startQuery.text.toString(), isStart = true)
        }
        endSetButton.setOnClickListener {
            viewModel.searchRoutePoint(endQuery.text.toString(), isStart = false)
        }
        configureHistoryDropdown()
        shortestRouteButton.setOnClickListener { viewModel.showRoute(isSafeRoute = false) }
        safeRouteButton.setOnClickListener { viewModel.showRoute(isSafeRoute = true) }
        extendedSafeRouteButton.setOnClickListener { viewModel.showRoute(isSafeRoute = true, extendedSafeRoute = true) }
        resetRouteButton.setOnClickListener {
            viewModel.resetRoute()
            startQuery.text.clear()
            endQuery.text.clear()
            routeResultText.text = ""
            routeOverlay.clear()
        }
        guidanceButton.setOnClickListener {
            if (viewModel.uiState.value.route.guidance == null) {
                viewModel.startGuidance()
            } else {
                viewModel.finishGuidance(completed = true)
            }
        }
        guidanceStopButton.setOnClickListener { viewModel.finishGuidance(completed = false) }
        sosButton.setOnClickListener { onSosClicked() }
        myLocationButton.setOnClickListener { refreshMyLocation() }
        gpsShareButton.setOnClickListener {
            // 사용자가 직접 켜고 끈 공유는 안내가 끝나도 그대로 둔다 (안내가 자동으로 켠 표시 해제)
            com.safewalk.watch.GuidanceStore.setAutoSharing(this, false)
            if (GpsSharingService.isSharing(this)) {
                GpsSharingService.stop(this)
                gpsShareButton.isEnabled = false
                myLocationStatus.text = "위치 공유 종료 중…"
            } else if (hasLocationPermission()) {
                startGpsSharing()
            } else {
                startSharingAfterPermission = true
                requestMapLocationPermission()
            }
        }
    }

    private fun collectViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.uiState.collect(::renderState) }
                launch { viewModel.effects.collect(::handleEffect) }
            }
        }
    }

    private fun startMap() {
        if (BuildConfig.KAKAO_NATIVE_APP_KEY.isBlank()) {
            status.setText(R.string.map_key_missing)
            return
        }
        val map = MapView(this)
        findViewById<FrameLayout>(R.id.map_container).addView(
            map,
            0,
            FrameLayout.LayoutParams(-1, -1),
        )
        mapView = map
        map.start(object : MapLifeCycleCallback() {
            override fun onMapDestroy() = Unit

            override fun onMapError(error: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        kakaoMap = null
                        viewModel.onMapUnavailable()
                        status.setText(R.string.map_load_failed)
                        status.visibility = View.VISIBLE
                    }
                }
            }
        }, object : KakaoMapReadyCallback() {
            override fun onMapReady(kakaoMap: KakaoMap) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    this@MapActivity.kakaoMap = kakaoMap
                    lastMyLocation?.let { renderMyLocation(it, center = !myLocationCentered) }
                    configureMapGestures(kakaoMap)
                    configureMapPlaceClicks(kakaoMap)
                    viewModel.onMapReady()
                    status.visibility = View.GONE
                    safeMapOverlay.post {
                        viewportFor(kakaoMap)?.let(viewModel::onViewportChanged)
                        renderMapLayers(viewModel.uiState.value, kakaoMap)
                    }
                }
            }

            override fun getPosition(): LatLng = LatLng.from(36.8100, 127.1467)
            override fun getZoomLevel(): Int = 15
        })
    }

    private fun configureMapGestures(map: KakaoMap) {
        map.setGestureEnable(GestureType.Rotate, true)
        map.setGestureEnable(GestureType.RotateZoom, true)
        map.setGestureEnable(GestureType.Tilt, false)
        map.setOnCameraMoveStartListener { _, _ ->
            cameraMoving = true
            viewModel.onCameraMoveStarted()
            safeMapOverlay.visibility = View.GONE
            facilityOverlay.visibility = View.INVISIBLE
            cctvOverlay.visibility = View.INVISIBLE
            securityLightOverlay.visibility = View.INVISIBLE
            riskZoneOverlay.visibility = View.INVISIBLE
            routeOverlay.visibility = View.INVISIBLE
        }
        map.setOnCameraMoveEndListener { movedMap, _, _ ->
            cameraMoving = false
            viewportFor(movedMap)?.let(viewModel::onViewportChanged)
            renderMapLayers(viewModel.uiState.value, movedMap)
        }
    }

    private fun viewportFor(map: KakaoMap): MapViewport? {
        val width = safeMapOverlay.width
        val height = safeMapOverlay.height
        if (width <= 0 || height <= 0) return null
        val corners = listOf(
            map.fromScreenPoint(0, 0) ?: return null,
            map.fromScreenPoint(width, 0) ?: return null,
            map.fromScreenPoint(width, height) ?: return null,
            map.fromScreenPoint(0, height) ?: return null,
        )
        val bounds = WmsBounds(
            west = corners.minOf { it.longitude },
            south = corners.minOf { it.latitude },
            east = corners.maxOf { it.longitude },
            north = corners.maxOf { it.latitude },
        )
        val scale = minOf(1.0, 1024.0 / maxOf(width, height))
        return MapViewport(
            bounds = bounds,
            width = maxOf(1, (width * scale).toInt()),
            height = maxOf(1, (height * scale).toInt()),
        )
    }

    private fun renderState(state: MapUiState) {
        renderSelectedPlace(state.selectedPlace)
        searchButton.isEnabled = !state.isSearching
        renderSearchResults(state.searchResults)
        kakaoMap?.let { renderMapLayers(state, it) }
        refreshHistoryDropdown()
        renderSearchPanelTitle(state.route)
        renderRouteSummary(state.route)
        renderGuidance(state.route)
    }

    /** 안내 버튼: 경로가 있으면 '안내 시작', 안내 중이면 '도착 완료' + '안내 종료' */
    private fun renderGuidance(route: RouteUiState) {
        val guiding = route.guidance != null
        guidanceRow.visibility = if (guiding || route.displayedResult != null) View.VISIBLE else View.GONE
        guidanceButton.setText(if (guiding) R.string.route_guidance_arrive else R.string.route_guidance_start)
        guidanceStopButton.visibility = if (guiding) View.VISIBLE else View.GONE
        guidanceButton.isEnabled = !route.guidanceBusy
        guidanceStopButton.isEnabled = !route.guidanceBusy
    }

    private fun renderSearchResults(places: List<Place>) {
        searchResults.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, places)
        searchResults.visibility = if (places.isEmpty()) View.GONE else View.VISIBLE
        searchResults.setOnItemClickListener { _, _, position, _ ->
            places.getOrNull(position)?.let(viewModel::selectSearchResult)
        }
    }

    private fun configureMapPlaceClicks(map: KakaoMap) {
        map.setPoiClickable(true)
        // OnMapClickListener는 지도 POI의 이름도 제공한다.
        map.setOnMapClickListener { _, position, _, poi ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!poi.isPoi) {
                    viewModel.dismissMapPlace()
                    return@runOnUiThread
                }
                setExpandedPanel(View.NO_ID)
                currentFocus?.let { focused ->
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                        .hideSoftInputFromWindow(focused.windowToken, 0)
                }
                val name = poi.name.orEmpty().trim()
                viewModel.selectMapPlace(Place(
                    name = name.ifBlank { getString(R.string.map_place_selected) },
                    address = "",
                    latitude = position.latitude,
                    longitude = position.longitude,
                    id = poi.poiId.orEmpty(),
                ), canLookupDetails = name.isNotBlank())
            }
        }
    }

    private fun setSelectedPlaceAsRoutePoint(isStart: Boolean) {
        val place = viewModel.uiState.value.selectedPlace?.place ?: return
        viewModel.selectRoutePoint(place, isStart)
        setExpandedPanel(R.id.options_panel_toggle)
    }

    private fun renderSelectedPlace(selection: PlaceSelectionUiState?) {
        findViewById<View>(R.id.map_place_card).visibility = if (selection == null) View.GONE else View.VISIBLE
        collapsePanelOnBack.isEnabled = selection != null || expandedPanel != View.NO_ID
        if (selection == null) return
        val place = selection.place
        findViewById<TextView>(R.id.map_place_name).text = place.name
        findViewById<TextView>(R.id.map_place_category).apply {
            text = place.category
            visibility = if (place.category.isBlank()) View.GONE else View.VISIBLE
        }
        findViewById<TextView>(R.id.map_place_address).text = place.address.ifBlank {
            getString(R.string.map_place_coordinates, place.latitude, place.longitude)
        }
        findViewById<TextView>(R.id.map_place_phone).apply {
            text = getString(R.string.map_place_phone, place.phone)
            visibility = if (place.phone.isBlank()) View.GONE else View.VISIBLE
        }
        findViewById<TextView>(R.id.map_place_status).apply {
            text = if (selection.isLoading) getString(R.string.map_place_loading) else {
                selection.message?.let { getString(it.resourceId, *it.arguments.toTypedArray()) }.orEmpty()
            }
            visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        }
    }

    private fun renderMapLayers(state: MapUiState, map: KakaoMap) {
        if (cameraMoving) return
        if (state.facilitiesEnabled) {
            showFacilityMarkers(map, state.facilities)
        } else {
            facilityOverlay.visibility = View.INVISIBLE
        }
        if (state.cctvEnabled) {
            showCctvMarkers(map, state.cctvSites)
        } else {
            cctvOverlay.visibility = View.INVISIBLE
        }
        if (state.securityLightsEnabled) {
            showSecurityLightMarkers(map, state.securityLightSites)
        } else {
            securityLightOverlay.visibility = View.INVISIBLE
        }
        if (riskZonesToggle.isChecked) {
            showRiskZones(map)
        } else {
            riskZoneOverlay.visibility = View.INVISIBLE
        }
        redrawRouteOverlay(map, state.route)
        routeOverlay.visibility = View.VISIBLE
        positionSafeMapImage(map)
    }

    private fun positionSafeMapImage(map: KakaoMap) {
        val bounds = safeMapImageBounds ?: return
        val drawable = safeMapOverlay.drawable ?: return
        // WMS 이미지는 북쪽이 위이므로 지리 좌표 네 모서리를 현재 지도에 맞춰 변환한다.
        val corners = listOf(
            LatLng.from(bounds.north, bounds.west),
            LatLng.from(bounds.north, bounds.east),
            LatLng.from(bounds.south, bounds.east),
            LatLng.from(bounds.south, bounds.west),
        ).map { map.toScreenPoint(it) ?: return }
        val width = drawable.intrinsicWidth.toFloat()
        val height = drawable.intrinsicHeight.toFloat()
        val matrix = Matrix()
        if (matrix.setPolyToPoly(
                floatArrayOf(0f, 0f, width, 0f, width, height, 0f, height), 0,
                corners.flatMap { listOf(it.x.toFloat(), it.y.toFloat()) }.toFloatArray(), 0, 4,
            )) {
            safeMapOverlay.imageMatrix = matrix
        }
    }

    /**
     * 위험구역을 반투명 원으로 그린다. 경로 점수·안내 중 알림과 같은 목록([RouteSafetyScorer.riskZones])을 쓴다
     * (앱 시작 시 서버에서 받아 6시간마다 갱신, 못 받으면 목업). 화면 밖 구역은 건너뛴다.
     */
    private fun showRiskZones(map: KakaoMap) {
        val width = riskZoneOverlay.width
        val height = riskZoneOverlay.height
        if (width <= 0 || height <= 0) return
        val circles = RouteSafetyScorer.riskZones.mapNotNull { zone -> riskZoneCircle(map, zone) }
            .filter { c ->
                c.x + c.radiusPx >= 0 && c.x - c.radiusPx <= width &&
                    c.y + c.radiusPx >= 0 && c.y - c.radiusPx <= height
            }
        riskZoneOverlay.setCircles(circles)
        riskZoneOverlay.visibility = View.VISIBLE
    }

    /** 구역 중심과, 중심에서 반경만큼 동쪽 지점을 화면 좌표로 바꿔 원의 반경(px)을 구한다 */
    private fun riskZoneCircle(map: KakaoMap, zone: RiskZone): RiskZoneScreenCircle? {
        val center = map.toScreenPoint(LatLng.from(zone.lat, zone.lng)) ?: return null
        val metersPerLngDegree = 111_320.0 * kotlin.math.cos(Math.toRadians(zone.lat))
        val edge = map.toScreenPoint(LatLng.from(zone.lat, zone.lng + zone.radiusM / metersPerLngDegree))
            ?: return null
        val radiusPx = kotlin.math.hypot((edge.x - center.x).toFloat(), (edge.y - center.y).toFloat())
        if (radiusPx < 1f) return null
        return RiskZoneScreenCircle(center.x.toFloat(), center.y.toFloat(), radiusPx, zone)
    }

    private fun handleEffect(effect: MapEffect) {
        when (effect) {
            is MapEffect.SafeMapImageReady -> {
                if (!viewModel.uiState.value.safeMapEnabled) {
                    effect.bitmap.recycle()
                    return
                }
                val previous = safeMapOverlay.drawable
                safeMapImageBounds = effect.bounds
                safeMapOverlay.setImageBitmap(effect.bitmap)
                kakaoMap?.let(::positionSafeMapImage)
                safeMapOverlay.visibility = if (cameraMoving) View.GONE else View.VISIBLE
                (previous as? BitmapDrawable)?.bitmap
                    ?.takeIf { it !== effect.bitmap && !it.isRecycled }
                    ?.recycle()
            }
            is MapEffect.MoveCamera -> {
                val map = kakaoMap
                if (map == null) {
                    showMessage(UiText(R.string.search_map_wait))
                } else {
                    map.moveCamera(
                        CameraUpdateFactory.newCenterPosition(
                            LatLng.from(effect.point.latitude, effect.point.longitude),
                            16,
                        ),
                    )
                }
            }
            is MapEffect.FillRouteQueries -> {
                effect.startName?.let { startQuery.setText(it) }
                effect.endName?.let { endQuery.setText(it) }
            }
            is MapEffect.ChooseRoutePoint -> showRoutePointPicker(effect.isStart, effect.places)
            is MapEffect.ShowMessage -> showMessage(effect.text)
            is MapEffect.RequestBirthDate -> showBirthDatePicker(this) { birthDate ->
                viewModel.saveBirthDateAndShowRoute(birthDate, effect.isSafeRoute, effect.extendedSafeRoute)
            }
        }
    }

    private fun showRoutePointPicker(isStart: Boolean, places: List<Place>) {
        val labels = places.map { "${it.name}\n${it.address}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(if (isStart) "출발지 선택" else "도착지 선택")
            .setItems(labels) { _, index -> viewModel.selectRoutePoint(places[index], isStart) }
            .setNegativeButton("취소", null)
            .show()
    }

    // ---- 최근 검색(장소·경로) 드롭다운: 출발/도착 입력창을 누르면 아래에 펼쳐진다 ----

    private sealed interface HistoryRow {
        data class Entry(val item: SearchHistoryItem) : HistoryRow
        data object More : HistoryRow
        data object Clear : HistoryRow
    }

    private var historyRows: List<HistoryRow> = emptyList()
    private var historyTargetIsStart = true
    private var historyExpanded = false

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun configureHistoryDropdown() {
        val focusListener = View.OnFocusChangeListener { _, _ -> refreshHistoryDropdown() }
        val textListener = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = refreshHistoryDropdown()
        }
        startQuery.onFocusChangeListener = focusListener
        endQuery.onFocusChangeListener = focusListener
        startQuery.addTextChangedListener(textListener)
        endQuery.addTextChangedListener(textListener)
        startQuery.setOnClickListener { refreshHistoryDropdown() }
        endQuery.setOnClickListener { refreshHistoryDropdown() }

        historyList.setOnItemClickListener { _, _, position, _ ->
            when (val row = historyRows.getOrNull(position)) {
                is HistoryRow.Entry -> {
                    viewModel.applyHistory(row.item, historyTargetIsStart)
                    closeHistoryDropdown()
                }
                HistoryRow.More -> {
                    historyExpanded = true
                    refreshHistoryDropdown()
                }
                HistoryRow.Clear -> {
                    viewModel.clearHistory()
                    closeHistoryDropdown()
                }
                null -> Unit
            }
        }
        historyList.setOnItemLongClickListener { _, _, position, _ ->
            val row = historyRows.getOrNull(position) as? HistoryRow.Entry
            if (row != null) viewModel.deleteHistory(row.item)
            row != null
        }
    }

    /** 포커스가 있는 입력창이 비어 있고 기록이 있을 때만 펼친다. */
    private fun refreshHistoryDropdown() {
        val target = when {
            startQuery.hasFocus() -> startQuery
            endQuery.hasFocus() -> endQuery
            else -> null
        }
        val history = viewModel.uiState.value.history
        if (expandedPanel != R.id.search_panel_toggle ||
            target == null || target.text.isNotBlank() || history.isEmpty()
        ) {
            historyList.visibility = View.GONE
            return
        }
        historyTargetIsStart = target === startQuery
        val hasMore = !historyExpanded && history.size > HISTORY_COLLAPSED_COUNT
        val shown = if (historyExpanded) history else history.take(HISTORY_COLLAPSED_COUNT)
        historyRows = shown.map { HistoryRow.Entry(it) } +
            listOfNotNull(if (hasMore) HistoryRow.More else null, HistoryRow.Clear)
        historyList.adapter = HistoryAdapter(historyRows)
        historyList.visibility = View.VISIBLE
    }

    private fun closeHistoryDropdown() {
        historyExpanded = false
        historyList.visibility = View.GONE
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(startQuery.windowToken, 0)
        currentFocus?.clearFocus()
    }

    private inner class HistoryAdapter(private val rows: List<HistoryRow>) : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = (convertView as? TextView) ?: TextView(this@MapActivity).apply {
                minHeight = dp(44)
                gravity = Gravity.CENTER_VERTICAL
                compoundDrawablePadding = dp(12)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                textSize = 15f
            }
            var iconRes = 0
            when (val row = rows[position]) {
                is HistoryRow.Entry -> {
                    val item = row.item
                    if (item.kind == HistoryKind.ROUTE) {
                        // 출발지 → 도착지 (출발지·화살표는 회색, 도착지는 진하게)
                        val prefix = item.name.length + 3
                        view.text = SpannableString("${item.name} → ${item.endName}").apply {
                            setSpan(ForegroundColorSpan(Color.GRAY), 0, prefix, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                        iconRes = android.R.drawable.ic_menu_directions
                    } else {
                        view.text = item.name
                        iconRes = android.R.drawable.ic_menu_mylocation
                    }
                    view.setTextColor(Color.rgb(32, 33, 36))
                }
                HistoryRow.More -> {
                    view.text = "더보기 ⌄"
                    view.setTextColor(Color.GRAY)
                }
                HistoryRow.Clear -> {
                    view.text = "전체 삭제 (항목을 길게 누르면 삭제)"
                    view.setTextColor(Color.GRAY)
                }
            }
            val icon = if (iconRes != 0) getDrawable(iconRes)?.mutate()?.apply {
                setTint(Color.GRAY)
                setBounds(0, 0, dp(20), dp(20))
            } else null
            view.setCompoundDrawablesRelative(icon, null, null, null)
            return view
        }
    }

    private fun showMessage(text: UiText) {
        val message = getString(text.resourceId, *text.arguments.toTypedArray())
        if (text.resourceId in routeMessageResources) {
            routeResultText.visibility = View.VISIBLE
            routeResultText.text = message
        } else {
            searchStatus.text = message
            if (!searchStatus.isShown) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun searchPlaces() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(queryInput.windowToken, 0)
        viewModel.searchPlaces(queryInput.text.toString())
    }

    private fun showCctvMarkers(map: KakaoMap, sites: List<CctvSite>) {
        if (sites.isEmpty()) {
            cctvOverlay.visibility = View.INVISIBLE
            return
        }
        val width = cctvOverlay.width
        val height = cctvOverlay.height
        val markers = sites.mapNotNull { site ->
            val point = map.toScreenPoint(LatLng.from(site.latitude, site.longitude))
                ?: return@mapNotNull null
            if (point.x !in 0..width || point.y !in 0..height) return@mapNotNull null
            CctvScreenMarker(point, site)
        }
        cctvOverlay.setMarkers(markers, map.zoomLevel)
        cctvOverlay.visibility = View.VISIBLE
    }

    private fun showSecurityLightMarkers(map: KakaoMap, sites: List<SecurityLightSite>) {
        if (sites.isEmpty()) {
            securityLightOverlay.visibility = View.INVISIBLE
            return
        }
        val width = securityLightOverlay.width
        val height = securityLightOverlay.height
        val markers = sites.mapNotNull { site ->
            val point = map.toScreenPoint(LatLng.from(site.latitude, site.longitude))
                ?: return@mapNotNull null
            if (point.x !in 0..width || point.y !in 0..height) return@mapNotNull null
            SecurityLightScreenMarker(point, site)
        }
        securityLightOverlay.setMarkers(markers, map.zoomLevel)
        securityLightOverlay.visibility = View.VISIBLE
    }

    private fun showFacilityMarkers(map: KakaoMap, facilities: List<Facility>) {
        facilityOverlay.removeAllViews()
        val markerWidth = (18 * resources.displayMetrics.density).toInt()
        val markerHeight = (22 * resources.displayMetrics.density).toInt()
        facilities.forEach { facility ->
            val point = map.toScreenPoint(LatLng.from(facility.latitude, facility.longitude))
                ?: return@forEach
            val marker = ImageView(this).apply {
                setImageResource(markerFor(facility.type))
                contentDescription = facility.name
                x = point.x - markerWidth / 2f
                y = point.y - markerHeight.toFloat()
                setOnClickListener {
                    searchStatus.text = "${facility.name}\n${facility.address}"
                }
            }
            facilityOverlay.addView(marker, FrameLayout.LayoutParams(markerWidth, markerHeight))
        }
        facilityOverlay.visibility = View.VISIBLE
    }

    private fun markerFor(type: FacilityType): Int = when (type) {
        FacilityType.SECURITY -> R.drawable.marker_security
        FacilityType.CONVENIENCE_STORE -> R.drawable.marker_convenience
        FacilityType.FIRE -> R.drawable.marker_fire
    }

    private fun redrawRouteOverlay(map: KakaoMap, route: RouteUiState) {
        val result = route.displayedResult
        val startScreen = result?.startAccess?.node?.let {
            map.toScreenPoint(LatLng.from(it.lat, it.lon))
        } ?: route.startPoint?.let {
            map.toScreenPoint(LatLng.from(it.latitude, it.longitude))
        }
        val endScreen = route.endPoint?.let {
            map.toScreenPoint(LatLng.from(it.latitude, it.longitude))
        }
        routeOverlay.setStartEnd(startScreen, endScreen)
        if (result == null) {
            routeOverlay.setRoute(emptyList(), shortestRouteColor)
            return
        }
        val points = mutableListOf<Point>()
        result.segments.forEachIndexed { index, segment ->
            if (index == 0) {
                map.toScreenPoint(LatLng.from(segment.from.lat, segment.from.lon))?.let(points::add)
            }
            map.toScreenPoint(LatLng.from(segment.to.lat, segment.to.lon))?.let(points::add)
        }
        routeOverlay.setRoute(
            points,
            routeColor(route),
        )
    }

    private fun renderRouteSummary(route: RouteUiState) {
        val result = route.displayedResult
        routeSummaryCard.visibility = if (!route.isLoading && result != null) View.VISIBLE else View.GONE
        if (route.isLoading || result == null) return
        routeResultText.visibility = View.GONE
        val title = when {
            route.displayedExtendedSafe -> R.string.route_selected_extended_safe
            route.displayedIsSafe -> R.string.route_selected_safe
            else -> R.string.route_selected_shortest
        }
        val policy = when {
            route.displayedExtendedSafe -> R.string.route_policy_extended_safe
            route.displayedIsSafe -> R.string.route_policy_safe
            else -> R.string.route_policy_shortest
        }
        routeSummaryTitle.setText(title)
        routeSummaryTitle.setTextColor(routeColor(route))
        setRouteMetric(routeSummaryTime, getString(R.string.route_metric_time, estimateWalkingMinutes(result.totalDistanceMeters)))
        setRouteMetric(routeSummaryDistance, getString(R.string.route_metric_distance, result.totalDistanceMeters.toInt()))
        setRouteMetric(routeSummaryScore, getString(R.string.route_metric_score, (result.averageSafetyScore * 100).toInt()))
        routeSummaryPolicy.setText(policy)
        val context = listOfNotNull(
            result.startAccess?.name,
            result.safetyAgeBand?.let { getString(R.string.route_summary_age, it.label) },
        ).joinToString(" · ")
        routeSummaryContext.text = context
        routeSummaryContext.visibility = if (context.isEmpty()) View.GONE else View.VISIBLE
        shortestRouteButton.isSelected = !route.displayedIsSafe
        safeRouteButton.isSelected = route.displayedIsSafe && !route.displayedExtendedSafe
        extendedSafeRouteButton.isSelected = route.displayedExtendedSafe
    }

    private fun routeColor(route: RouteUiState): Int = when {
        route.displayedExtendedSafe -> extendedSafeRouteColor
        route.displayedIsSafe -> safeRouteColor
        else -> shortestRouteColor
    }

    private fun setRouteMetric(view: TextView, text: String) {
        view.text = SpannableString(text).apply {
            val labelStart = text.indexOf('\n') + 1
            setSpan(RelativeSizeSpan(.67f), labelStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(StyleSpan(Typeface.NORMAL), labelStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(Color.rgb(79, 88, 94)), labelStart, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun estimateWalkingMinutes(distanceMeters: Double): Int =
        ceil(distanceMeters / 67.0).toInt().coerceAtLeast(1)

    private fun onSosClicked() {
        if (sosBusy) return
        val activeId = activeEmergencyId
        if (activeId != null) {
            openEmergencyMap(activeId)
            return
        }
        if (!TokenStore(this).isLoggedIn()) {
            Toast.makeText(this, "SOS 보호자 알림을 사용하려면 로그인해 주세요.", Toast.LENGTH_LONG).show()
            return
        }
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            locationPermissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        } else {
            showSosConfirmation()
        }
    }

    private fun showSosConfirmation() {
        val dialog = AlertDialog.Builder(this)
            .setTitle("SOS를 시작할까요?")
            .setMessage("10초 동안 취소할 수 있습니다. 시작하면 연결된 보호자에게 알림과 현재 위치가 공유됩니다.")
            .setPositiveButton("10초 후 전송", null)
            .setNegativeButton("취소", null)
            .create()
        dialog.setOnShowListener {
            val positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            positive.isEnabled = false
            lifecycleScope.launch {
                for (remaining in 10 downTo 1) {
                    if (!dialog.isShowing) return@launch
                    positive.text = "${remaining}초 후 전송"
                    delay(1_000L)
                }
                if (dialog.isShowing) {
                    positive.text = "SOS 전송"
                    positive.isEnabled = true
                    positive.setOnClickListener {
                        dialog.dismiss()
                        collectInitialLocationAndStart()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun collectInitialLocationAndStart() {
        sosBusy = true
        renderSosState("현재 위치 확인 중…")
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (fine != PackageManager.PERMISSION_GRANTED && coarse != PackageManager.PERMISSION_GRANTED) {
            sosBusy = false
            renderSosState()
            Toast.makeText(this, "위치 권한을 확인해 주세요.", Toast.LENGTH_LONG).show()
            return
        }
        val cancellation = CancellationTokenSource()
        var completed = false
        val timeout = Runnable {
            if (!completed) {
                completed = true
                cancellation.cancel()
                createSos(null)
            }
        }
        sosButton.postDelayed(timeout, 10_000L)
        locationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cancellation.token)
            .addOnCompleteListener { task ->
                if (completed) return@addOnCompleteListener
                completed = true
                sosButton.removeCallbacks(timeout)
                createSos(if (task.isSuccessful) task.result else null)
            }
    }

    private fun createSos(location: android.location.Location?) {
        lifecycleScope.launch {
            try {
                val started = withContext(Dispatchers.IO) { emergencyRepository.start(location) }
                activeEmergencyId = started.emergencyId
                emergencySessionStore.setActive(started.emergencyId)
                runCatching { EmergencyLocationService.start(this@MapActivity, started.emergencyId) }
                    .onFailure {
                        Toast.makeText(
                            this@MapActivity,
                            "SOS는 시작됐지만 위치 서비스를 실행하지 못했습니다. 앱을 다시 열어 주세요.",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                val notice = if (started.recoveredExisting) {
                    "이미 진행 중인 SOS를 복구해 위치 전송을 다시 시작했습니다."
                } else if (started.pushGuardians == 0) {
                    "SOS가 시작됐습니다. 앱으로 연결된 보호자가 없어 보호자 설정을 확인해 주세요."
                } else {
                    "보호자 ${started.pushGuardians}명에게 SOS 알림을 보냈습니다."
                }
                Toast.makeText(this@MapActivity, notice, Toast.LENGTH_LONG).show()
                openEmergencyMap(started.emergencyId)
            } catch (error: ApiClient.ApiException) {
                Toast.makeText(
                    this@MapActivity,
                    error.message ?: "SOS를 시작하지 못했습니다.",
                    Toast.LENGTH_LONG,
                ).show()
            } catch (error: Exception) {
                Toast.makeText(
                    this@MapActivity,
                    "서버에 연결하지 못했습니다. 네트워크를 확인해 주세요.",
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                sosBusy = false
                renderSosState()
            }
        }
    }

    private fun openEmergencyMap(emergencyId: Long) {
        startActivity(
            Intent(this, EmergencyMapActivity::class.java)
                .putExtra(EmergencyMapActivity.EXTRA_EMERGENCY_ID, emergencyId),
        )
    }

    private fun restoreActiveEmergency() {
        if (restoredEmergency || !TokenStore(this).isLoggedIn()) return
        restoredEmergency = true
        lifecycleScope.launch {
            try {
                val active = withContext(Dispatchers.IO) { emergencyRepository.active() }
                if (active == null) {
                    EmergencyLocationService.stop(this@MapActivity)
                    emergencySessionStore.clear()
                    activeEmergencyId = null
                } else {
                    activeEmergencyId = active.emergencyId
                    emergencySessionStore.setActive(active.emergencyId)
                    val hasLocation = ContextCompat.checkSelfPermission(
                        this@MapActivity,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasLocation) EmergencyLocationService.start(this@MapActivity, active.emergencyId)
                }
            } catch (_: Exception) {
                activeEmergencyId = emergencySessionStore.activeEmergencyId()
                activeEmergencyId?.let { id ->
                    val hasLocation = ContextCompat.checkSelfPermission(
                        this@MapActivity,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasLocation) runCatching { EmergencyLocationService.start(this@MapActivity, id) }
                }
            } finally {
                renderSosState()
            }
        }
    }

    private fun checkSharedEmergencies() {
        if (checkedSharedEmergencies || !TokenStore(this).isLoggedIn()) return
        checkedSharedEmergencies = true
        lifecycleScope.launch {
            val shared = runCatching {
                withContext(Dispatchers.IO) { emergencyRepository.shared() }
            }.getOrDefault(emptyList())
            val emergency = shared.firstOrNull { it.canViewLocation } ?: return@launch
            if (isFinishing || isDestroyed) return@launch
            AlertDialog.Builder(this@MapActivity)
                .setTitle("진행 중인 보호 대상자 SOS")
                .setMessage("${emergency.userName}님의 SOS가 진행 중입니다. 실시간 위치를 확인할까요?")
                .setPositiveButton("위치 확인") { _, _ ->
                    startActivity(
                        Intent(this@MapActivity, com.safewalk.emergency.EmergencyMapActivity::class.java)
                            .putExtra(
                                com.safewalk.emergency.EmergencyMapActivity.EXTRA_EMERGENCY_ID,
                                emergency.emergencyId,
                            )
                            .putExtra(
                                com.safewalk.emergency.EmergencyMapActivity.EXTRA_WARD_NAME,
                                emergency.userName,
                            ),
                    )
                }
                .setNegativeButton("나중에", null)
                .show()
        }
    }

    private fun requestNotificationPermissionOnce() {
        if (android.os.Build.VERSION.SDK_INT < 33 || !TokenStore(this).isLoggedIn()) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        val prefs = getSharedPreferences("safewalk_push", Context.MODE_PRIVATE)
        if (prefs.getBoolean("notification_permission_requested", false)) return
        prefs.edit().putBoolean("notification_permission_requested", true).apply()
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /**
     * Android 14+: 잠금 화면 위 전체 화면 알림(워치 낙상·심박 이상 팝업)은 사용자가 설정에서 허용해야 한다.
     * 워치를 연결해 둔 사용자에게 한 번만 안내한다. 허용하지 않으면 화면 상단 알림으로만 보인다.
     */
    private fun requestFullScreenIntentOnce() {
        if (android.os.Build.VERSION.SDK_INT < 34 || !TokenStore(this).isLoggedIn()) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        if (!com.safewalk.watch.WatchConnectionManager.hasActiveWatch(this)) return
        val nm = getSystemService(android.app.NotificationManager::class.java)
        if (nm.canUseFullScreenIntent()) return
        val prefs = getSharedPreferences("safewalk_push", Context.MODE_PRIVATE)
        if (prefs.getBoolean("full_screen_intent_requested", false)) return
        prefs.edit().putBoolean("full_screen_intent_requested", true).apply()
        AlertDialog.Builder(this)
            .setTitle("긴급 알림 화면 허용")
            .setMessage("워치가 낙상이나 심박 이상을 감지하면 잠금 화면 위에 바로 확인 화면을 띄웁니다. 다음 화면에서 허용해 주세요.")
            .setPositiveButton("설정 열기") { _, _ ->
                runCatching {
                    startActivity(
                        Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                            .setData(android.net.Uri.parse("package:$packageName")),
                    )
                }
            }
            .setNegativeButton("나중에", null)
            .show()
    }

    private fun renderSosState(overrideText: String? = null) {
        if (!::sosButton.isInitialized) return
        sosButton.isEnabled = !sosBusy
        sosButton.text = if (activeEmergencyId == null) "SOS" else "공유 화면"
        sosState.text = overrideText ?: if (activeEmergencyId == null) {
            "긴급 시 누르세요"
        } else {
            "SOS 진행 중 · 위치 공유 중"
        }
        sosState.visibility = if (activeEmergencyId != null || sosBusy || overrideText != null) View.VISIBLE else View.GONE
        renderSafetyMenuButton()
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestMapLocationPermission() {
        getSharedPreferences("map_location", MODE_PRIVATE).edit().putBoolean("asked", true).apply()
        mapLocationPermissionLauncher.launch(arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ))
    }

    private fun startMyLocationUpdates() {
        if (myLocationRequested || !hasLocationPermission()) return
        try {
            locationClient.requestLocationUpdates(
                LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000L)
                    .setMinUpdateIntervalMillis(9_000L)
                    .build(), myLocationCallback, Looper.getMainLooper(),
            )
            myLocationRequested = true
        } catch (_: SecurityException) {
            myLocationStatus.text = "위치 권한을 확인해 주세요"
        }
    }

    private fun refreshMyLocation() {
        if (!hasLocationPermission()) {
            requestMapLocationPermission()
            return
        }
        myLocationStatus.text = "현재 위치 확인 중…"
        val cancellation = CancellationTokenSource()
        myLocationButton.postDelayed({ cancellation.cancel() }, 10_000L)
        try {
            locationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cancellation.token)
                .addOnCompleteListener { task ->
                    if (task.isSuccessful && task.result != null) {
                        renderMyLocation(task.result, center = true)
                    } else {
                        myLocationStatus.text = "현재 위치를 확인하지 못했습니다"
                    }
                }
        } catch (_: SecurityException) {
            myLocationStatus.text = "위치 권한을 확인해 주세요"
        }
    }

    private fun renderMyLocation(location: Location, center: Boolean) {
        lastMyLocation = location
        headingTracker.updateLocation(location)
        val map = kakaoMap ?: return
        val position = LatLng.from(location.latitude, location.longitude)
        val existing = myLocationMarker
        if (existing == null) {
            val dotStyle = createMyLocationStyle(R.drawable.marker_my_location)
            myLocationDotStyle = dotStyle
            myLocationHeadingStyle = createMyLocationStyle(R.drawable.marker_my_location_heading)
            myLocationHasHeading = false
            myLocationMarker = map.labelManager?.layer?.addLabel(
                LabelOptions.from("my-location", position).setStyles(dotStyle)
                    .setTransform(TransformMethod.AbsoluteRotation),
            )
        } else {
            existing.moveTo(position, 800)
        }
        updateMyLocationHeading()
        if (center) {
            map.moveCamera(CameraUpdateFactory.newCenterPosition(position, 17))
            myLocationCentered = true
        }
        myLocationStatus.text = if (GpsSharingService.isSharing(this)) GpsSharingService.statusText(this) else "내 위치 표시 중"
    }

    private fun createMyLocationStyle(resource: Int): LabelStyles {
        val drawable = requireNotNull(ContextCompat.getDrawable(this, resource))
        val bitmap = Bitmap.createBitmap(drawable.intrinsicWidth.coerceAtLeast(1),
            drawable.intrinsicHeight.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, bitmap.width, bitmap.height)
        drawable.draw(Canvas(bitmap))
        return LabelStyles.from(LabelStyle.from(bitmap).setAnchorPoint(0.5f, 0.5f))
    }

    private fun updateMyLocationHeading() {
        val marker = myLocationMarker ?: return
        // 방위 센서가 없는 기기는 위치에서 제공하는 이동 방향을 사용한다.
        val heading = deviceHeading ?: lastMyLocation?.takeIf { it.hasBearing() }?.bearing
        val hasHeading = heading != null
        if (myLocationHasHeading != hasHeading) {
            val style = if (hasHeading) myLocationHeadingStyle else myLocationDotStyle
            style?.let { marker.changeStyles(it) }
            myLocationHasHeading = hasHeading
        }
        if (heading != null) marker.rotateTo(Math.toRadians(heading.toDouble()).toFloat())
    }

    private fun startGpsSharing() {
        try {
            GpsSharingService.start(this)
            gpsShareButton.text = "위치 공유 종료"
            myLocationStatus.text = "위치 공유 시작 중…"
        } catch (error: Exception) {
            myLocationStatus.text = "위치 공유를 시작하지 못했습니다"
        }
    }

    private fun renderGpsShareButton() {
        gpsShareButton.isEnabled = true
        gpsShareButton.text = if (GpsSharingService.isSharing(this)) "위치 공유 종료" else "위치 공유 시작"
        renderSafetyMenuButton()
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            emergencyStateReceiver,
            IntentFilter().apply {
                addAction(EmergencyLocationService.ACTION_TRACKING_STARTED)
                addAction(EmergencyLocationService.ACTION_LOCATION_SENT)
                addAction(EmergencyLocationService.ACTION_LOCATION_FAILED)
                addAction(EmergencyLocationService.ACTION_TRACKING_STOPPED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        ContextCompat.registerReceiver(this, gpsStateReceiver, IntentFilter().apply {
            addAction(GpsSharingService.STATE_STARTED)
            addAction(GpsSharingService.STATE_STARTING)
            addAction(GpsSharingService.STATE_SENT)
            addAction(GpsSharingService.STATE_RETRY)
            addAction(GpsSharingService.STATE_STOPPED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (hasLocationPermission()) startMyLocationUpdates()
    }

    override fun onStop() {
        unregisterReceiver(emergencyStateReceiver)
        unregisterReceiver(gpsStateReceiver)
        if (myLocationRequested) locationClient.removeLocationUpdates(myLocationCallback)
        myLocationRequested = false
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        NotificationBadge.refresh(this)
        mapView?.resume()
        headingTracker.start()
        activeEmergencyId = emergencySessionStore.activeEmergencyId()
        // 백그라운드(워치 자동 SOS 등)에서 시작하지 못한 위치 공유를 이어서 시작. 이미 돌고 있으면 영향 없음
        activeEmergencyId?.let { id ->
            if (hasLocationPermission()) runCatching { EmergencyLocationService.start(this, id) }
        }
        renderSosState()
        restoreActiveEmergency()
        checkSharedEmergencies()
        requestNotificationPermissionOnce()
        requestFullScreenIntentOnce()
        renderGpsShareButton()
        if (!hasLocationPermission()) {
            val prefs = getSharedPreferences("map_location", MODE_PRIVATE)
            if (!prefs.getBoolean("asked", false)) requestMapLocationPermission()
        }
    }

    override fun onPause() {
        headingTracker.stop()
        mapView?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        (safeMapOverlay.drawable as? BitmapDrawable)?.bitmap
            ?.takeIf { !it.isRecycled }
            ?.recycle()
        kakaoMap = null
        myLocationMarker = null
        mapView?.finish()
        mapView = null
        super.onDestroy()
    }

    private companion object {
        private const val EXPANDED_PANEL_KEY = "map_expanded_panel"
        private const val HISTORY_COLLAPSED_COUNT = 5
        val routeMessageResources = setOf(
            R.string.route_point_searching,
            R.string.route_point_not_found,
            R.string.route_start_set,
            R.string.route_end_set,
            R.string.route_need_points,
            R.string.route_loading,
            R.string.route_network_failed,
            R.string.route_out_of_area,
            R.string.route_station_access_unavailable,
            R.string.route_not_found,
            R.string.route_history_applied,
        )
    }
}
