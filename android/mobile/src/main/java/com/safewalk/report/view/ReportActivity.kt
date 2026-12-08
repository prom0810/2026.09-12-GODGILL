package com.safewalk.report.view

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.kakao.vectormap.KakaoMap
import com.kakao.vectormap.KakaoMapReadyCallback
import com.kakao.vectormap.LatLng
import com.kakao.vectormap.MapLifeCycleCallback
import com.kakao.vectormap.MapView
import com.kakao.vectormap.camera.CameraUpdateFactory
import com.kakao.vectormap.label.Label
import com.kakao.vectormap.label.LabelOptions
import com.safewalk.BuildConfig
import com.safewalk.R
import com.safewalk.auth.TokenStore
import com.safewalk.common.network.ApiClient
import com.safewalk.login.LoginActivity
import com.safewalk.main.navigation.BaseMainTabActivity
import com.safewalk.main.navigation.MainTab
import com.safewalk.map.model.RiskZoneRepository
import com.safewalk.report.ReportImageLoader
import com.safewalk.report.ReportImageParts
import com.safewalk.report.ReportSummary
import com.safewalk.report.RiskAreaAdminRepository
import com.safewalk.report.RiskReportItem
import com.safewalk.report.RiskReportPage
import com.safewalk.report.RiskReportRepository
import com.safewalk.watch.PhoneLocation
import com.safewalk.watch.WatchState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 제보 탭. 로그인 응답의 admin 값(TokenStore.isAdmin)으로 상단 메뉴를 바꾼다.
 *  - 일반 사용자: 전체 제보 / 내 제보 / 제보 작성
 *  - 관리자    : 처리 대기 / 전체 제보 / 위험구역 (+ 작성 버튼으로 제보 작성)
 * 위험구역 관리는 이 탭의 "위험구역" 메뉴에 있고, 마이페이지 버튼은 [intent]로 이 메뉴를 연다.
 */
class ReportActivity : BaseMainTabActivity() {
    override val layoutResource: Int = R.layout.activity_report
    override val selectedTab: MainTab = MainTab.REPORT

    enum class Tab { ALL, MINE, PENDING, WRITE, AREAS }

    private lateinit var repository: RiskReportRepository
    private lateinit var adminRepository: RiskAreaAdminRepository
    private lateinit var reportList: LinearLayout
    private lateinit var feedStatus: TextView
    private lateinit var loadMore: Button
    private lateinit var feedSection: View
    private lateinit var formSection: View
    private lateinit var areaSection: View
    private lateinit var summaryRow: View
    private lateinit var tabButtons: List<Button>
    private var areaAdmin: RiskAreaAdminSection? = null

    private var admin = false
    private var currentTab = Tab.ALL
    private var pendingCount: Long? = null
    private var selectedImages: List<Uri> = emptyList()
    private var nextPage = 0
    private var loading = false
    /** 메뉴를 바꾸면 늘어난다. 이전 메뉴의 늦게 온 응답은 버린다 */
    private var listGeneration = 0
    private var locationMapView: MapView? = null
    private var locationMap: KakaoMap? = null
    private var locationMarker: Label? = null
    private var reportPosition: LatLng? = null

    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        selectedImages = uris.distinct().take(ReportImageParts.MAX_IMAGES)
        findViewById<TextView>(R.id.report_images_status).text =
            if (selectedImages.isEmpty()) "선택된 사진 없음" else "사진 ${selectedImages.size}장 선택됨"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.containsKey("report_latitude") == true) {
            reportPosition = LatLng.from(
                savedInstanceState.getDouble("report_latitude"),
                savedInstanceState.getDouble("report_longitude"),
            )
        }
        repository = RiskReportRepository(this)
        adminRepository = RiskAreaAdminRepository(this)
        reportList = findViewById(R.id.report_list)
        feedStatus = findViewById(R.id.report_feed_status)
        loadMore = findViewById(R.id.report_load_more)
        feedSection = findViewById(R.id.report_feed_section)
        formSection = findViewById(R.id.report_form_section)
        areaSection = findViewById(R.id.report_area_section)
        summaryRow = findViewById(R.id.report_summary)
        tabButtons = listOf(
            findViewById(R.id.report_tab_1),
            findViewById(R.id.report_tab_2),
            findViewById(R.id.report_tab_3),
        )
        tabButtons.forEachIndexed { index, button ->
            button.setOnClickListener { menu().getOrNull(index)?.let { show(it.first) } }
        }
        findViewById<Button>(R.id.report_write_button).setOnClickListener { show(Tab.WRITE) }
        findViewById<Button>(R.id.submit_report_button).setOnClickListener { submitReport() }
        findViewById<Button>(R.id.report_select_images).setOnClickListener { imagePicker.launch("image/*") }
        findViewById<Button>(R.id.report_use_current_location).setOnClickListener { useCurrentLocation() }
        loadMore.setOnClickListener { loadPage(reset = false) }

        admin = TokenStore(this).isAdmin()
        applyRole()
        show(requestedTab(intent) ?: defaultTab(), reload = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 바로 뒤에 오는 onResume에서 이 메뉴를 불러온다
        requestedTab(intent)?.let { show(it, reload = false) }
    }

    override fun onResume() {
        super.onResume()
        locationMapView?.resume()
        if (!::repository.isInitialized) return
        // 다른 탭에서 로그아웃·다시 로그인했을 수 있다
        val nowAdmin = TokenStore(this).isAdmin()
        if (nowAdmin != admin) {
            admin = nowAdmin
            applyRole()
            if (!isAllowed(currentTab)) currentTab = defaultTab()
        }
        show(currentTab)
    }

    // ── 메뉴 ──────────────────────────────────────────────────────────────

    private fun menu(): List<Pair<Tab, String>> = if (admin) {
        listOf(
            Tab.PENDING to (pendingCount?.let { "처리 대기 $it" } ?: "처리 대기"),
            Tab.ALL to "전체 제보",
            Tab.AREAS to "위험구역",
        )
    } else {
        listOf(Tab.ALL to "전체 제보", Tab.MINE to "내 제보", Tab.WRITE to "제보 작성")
    }

    private fun defaultTab(): Tab = if (admin) Tab.PENDING else Tab.ALL

    private fun isAllowed(tab: Tab): Boolean = when (tab) {
        Tab.PENDING, Tab.AREAS -> admin
        Tab.MINE -> !admin
        Tab.ALL, Tab.WRITE -> true
    }

    private fun requestedTab(intent: Intent?): Tab? {
        val name = intent?.getStringExtra(EXTRA_TAB) ?: return null
        val tab = Tab.values().firstOrNull { it.name == name } ?: return null
        return if (isAllowed(tab)) tab else null
    }

    /** 관리자 배지·작성 버튼, 위험구역 메뉴 준비 */
    private fun applyRole() {
        findViewById<View>(R.id.report_admin_badge).visibility = if (admin) View.VISIBLE else View.GONE
        findViewById<View>(R.id.report_write_button).visibility = if (admin) View.VISIBLE else View.GONE
        if (admin && areaAdmin == null) {
            areaAdmin = RiskAreaAdminSection(
                activity = this,
                status = findViewById(R.id.report_area_status),
                list = findViewById(R.id.report_area_list),
                activeFilter = findViewById(R.id.report_area_active),
                resolvedFilter = findViewById(R.id.report_area_resolved),
                addButton = findViewById(R.id.report_area_add),
                onLoginExpired = ::openLogin,
            )
        }
        styleTabs()
    }

    private fun show(tab: Tab, reload: Boolean = true) {
        currentTab = if (isAllowed(tab)) tab else defaultTab()
        val listTab = currentTab == Tab.ALL || currentTab == Tab.MINE || currentTab == Tab.PENDING
        feedSection.visibility = if (listTab) View.VISIBLE else View.GONE
        summaryRow.visibility = if (currentTab == Tab.MINE) View.VISIBLE else View.GONE
        formSection.visibility = if (currentTab == Tab.WRITE) View.VISIBLE else View.GONE
        areaSection.visibility = if (currentTab == Tab.AREAS) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.report_subtitle).text = when (currentTab) {
            Tab.ALL -> "이웃이 공유한 위험 요소를 확인하고 새로운 제보를 남겨 보세요."
            Tab.MINE -> "내가 남긴 제보가 어떻게 처리됐는지 확인할 수 있어요."
            Tab.WRITE -> "지금 있는 곳의 위험 요소를 알려 주세요."
            Tab.PENDING -> "제보를 확인하고 위험구역으로 등록하거나 반려해요."
            Tab.AREAS -> "경로 추천에 반영되는 위험구역을 관리해요."
        }
        styleTabs()
        if (currentTab == Tab.WRITE) startLocationMap()
        if (!reload) {
            // onCreate·onNewIntent 직후에는 onResume이 곧 불러온다
            return
        }
        when {
            listTab -> {
                loadPage(reset = true)
                if (currentTab == Tab.MINE) loadMySummary()
            }
            currentTab == Tab.AREAS -> areaAdmin?.load()
        }
        if (admin) loadPendingCount()
    }

    private fun styleTabs() {
        menu().forEachIndexed { index, (tab, label) ->
            val button = tabButtons[index]
            val selected = tab == currentTab
            button.text = label
            button.backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (selected) "#252A28" else "#E9EEEB"))
            button.setTextColor(Color.parseColor(if (selected) "#FFFFFF" else "#343A37"))
        }
    }

    // ── 목록 ──────────────────────────────────────────────────────────────

    private fun loadPage(reset: Boolean) {
        if (!reset && loading) return
        if (!TokenStore(this).isLoggedIn()) {
            reportList.removeAllViews()
            feedStatus.text = if (currentTab == Tab.MINE) {
                "로그인하면 내 제보를 확인할 수 있어요."
            } else {
                "로그인하면 이웃의 안전 제보를 확인할 수 있어요."
            }
            loadMore.visibility = View.GONE
            return
        }
        if (reset) {
            listGeneration++
            nextPage = 0
            reportList.removeAllViews()
            loadMore.visibility = View.GONE
        }
        val generation = listGeneration
        val tab = currentTab
        val page = nextPage
        loading = true
        feedStatus.text = "제보를 불러오는 중…"
        lifecycleScope.launch {
            try {
                val result: RiskReportPage = withContext(Dispatchers.IO) {
                    when (tab) {
                        Tab.MINE -> repository.myPage(page)
                        Tab.PENDING -> adminRepository.reportPage("PENDING", page)
                        else -> repository.page(page)
                    }
                }
                if (generation != listGeneration) return@launch
                result.items.forEach { reportList.addView(reportCard(it, tab)) }
                nextPage = result.page + 1
                loadMore.visibility = if (result.hasNext) View.VISIBLE else View.GONE
                feedStatus.text = listStatus(tab, reportList.childCount)
            } catch (error: Exception) {
                if (generation == listGeneration) handleFeedError(error)
            } finally {
                if (generation == listGeneration) loading = false
            }
        }
    }

    private fun listStatus(tab: Tab, count: Int): String = when (tab) {
        Tab.MINE -> if (count == 0) "아직 남긴 제보가 없어요." else "내 제보 ${count}건 · 반려된 제보는 나에게만 보여요"
        Tab.PENDING -> if (count == 0) "처리할 제보가 없어요." else "처리 대기 ${count}건 · 오래된 제보부터 보여요"
        else -> if (count == 0) "아직 등록된 제보가 없습니다. 첫 제보를 남겨주세요." else "최신 제보 ${count}건 · 반려된 제보는 보이지 않아요"
    }

    private fun loadMySummary() {
        if (!TokenStore(this).isLoggedIn()) return
        lifecycleScope.launch {
            try {
                val summary = withContext(Dispatchers.IO) { repository.mySummary() }
                renderSummary(summary)
            } catch (_: Exception) {
                // 요약은 보조 정보라 실패해도 목록은 그대로 둔다
            }
        }
    }

    private fun renderSummary(summary: ReportSummary) {
        findViewById<TextView>(R.id.report_summary_pending).text = "${summary.pending}\n처리 대기"
        findViewById<TextView>(R.id.report_summary_approved).text = "${summary.approved}\n위험구역 등록"
        findViewById<TextView>(R.id.report_summary_rejected).text = "${summary.rejected}\n반려"
    }

    /** 관리자 "처리 대기 N" 배지 */
    private fun loadPendingCount() {
        lifecycleScope.launch {
            try {
                val summary = withContext(Dispatchers.IO) { adminRepository.reportSummary() }
                pendingCount = summary.pending
                styleTabs()
            } catch (_: Exception) {
                // 배지는 보조 정보라 실패해도 그대로 둔다
            }
        }
    }

    private fun reportCard(item: RiskReportItem, tab: Tab): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(16))
        setBackgroundResource(R.drawable.map_panel_background)
        if (item.status == "REJECTED") backgroundTintList = ColorStateList.valueOf(Color.parseColor("#F3F5F4"))
        elevation = dp(2).toFloat()
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }

        addView(LinearLayout(this@ReportActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(textView(item.riskTypeLabel, 16f, "#171A19", true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            addView(ReportStatusUi.chip(this@ReportActivity, item.status))
        })
        val author = if (item.mine) "내 제보" else item.authorName
        val photos = if (item.images.isNotEmpty()) "  ·  사진 ${item.images.size}장" else ""
        addView(textView("$author  ·  ${formatTime(item.createdAt)}$photos", 12f, "#737A77").withTopMargin(5))
        if (item.description.isNotBlank()) {
            addView(textView(item.description, 14f, "#343A37").withTopMargin(10))
        }
        if (item.address.isNotBlank()) {
            addView(textView("위치  ${item.address}", 12f, "#737A77").withTopMargin(8))
        }
        if (item.images.isNotEmpty() && tab != Tab.PENDING) {
            addView(imageStrip(item).withTopMargin(12))
        }
        if (item.status == "REJECTED" && item.rejectReason.isNotBlank()) {
            addView(textView("반려 사유  ${item.rejectReason}", 13f, "#4A504D", true).withTopMargin(10))
        }

        if (tab == Tab.PENDING && admin && item.status == "PENDING") {
            addView(adminActions(item).withTopMargin(12))
        } else {
            val hint = when {
                item.mine && item.status == "PENDING" -> "처리 전이라 사진을 추가하거나 지울 수 있어요 ›"
                else -> "눌러서 자세히 보기 ›"
            }
            addView(textView(hint, 12f, "#4E7B64", true).withTopMargin(10))
        }
        setOnClickListener {
            startActivity(ReportDetailActivity.intent(this@ReportActivity, item.reportId))
        }
    }

    /** 처리 대기 카드에서 바로 반려 / 위험구역으로 등록 */
    private fun adminActions(item: RiskReportItem): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(actionButton("반려", "#FFFFFF", "#343A37").apply {
            setOnClickListener {
                RiskAreaForms.showRejectDialog(this@ReportActivity) { reason ->
                    runAdminAction("제보를 반려했습니다.") { it.rejectReport(item.reportId, reason) }
                }
            }
        }, LinearLayout.LayoutParams(0, dp(46), 1f))
        addView(actionButton("위험구역으로 등록", "#4E7B64", "#FFFFFF").apply {
            setOnClickListener {
                RiskAreaForms.showApproveEditor(this@ReportActivity, item.description) { radius, riskScore, description ->
                    runAdminAction("위험구역으로 등록했습니다.") {
                        it.approveReport(item.reportId, radius, riskScore, description)
                    }
                }
            }
        }, LinearLayout.LayoutParams(0, dp(46), 2f).apply { marginStart = dp(8) })
    }

    private fun runAdminAction(successMessage: String, action: (RiskAreaAdminRepository) -> Unit) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    action(adminRepository)
                    // 이 폰의 경로 점수·알림에 새 위험구역을 바로 반영
                    RiskZoneRepository.refresh(applicationContext, force = true)
                }
                Toast.makeText(this@ReportActivity, successMessage, Toast.LENGTH_SHORT).show()
                show(currentTab)
            } catch (error: Exception) {
                val message = when {
                    error is ApiClient.ApiException && error.statusCode == 401 -> {
                        openLogin()
                        return@launch
                    }
                    error is ApiClient.ApiException && error.statusCode == 403 ->
                        "관리자 권한이 없습니다. 관리자로 지정된 뒤에는 다시 로그인해 주세요."
                    error is ApiClient.ApiException && error.statusCode == 409 -> {
                        show(currentTab)
                        "이미 처리된 제보입니다."
                    }
                    else -> error.message ?: "요청을 처리하지 못했습니다."
                }
                Toast.makeText(this@ReportActivity, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun imageStrip(item: RiskReportItem): View = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(LinearLayout(this@ReportActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            item.images.forEachIndexed { index, image ->
                val imageView = ImageView(this@ReportActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(Color.parseColor("#E9EEEB"))
                    contentDescription = "${item.riskTypeLabel} 제보 사진 ${index + 1}"
                    layoutParams = LinearLayout.LayoutParams(dp(230), dp(150)).apply {
                        if (index > 0) marginStart = dp(8)
                    }
                }
                addView(imageView)
                loadRemoteImage(imageView, image.url)
            }
        })
    }

    private fun loadRemoteImage(view: ImageView, url: String) {
        lifecycleScope.launch {
            val bitmap = ReportImageLoader.load(url)
            if (bitmap != null && view.isAttachedToWindow) view.setImageBitmap(bitmap)
        }
    }

    // ── 작성 ──────────────────────────────────────────────────────────────

    private fun startLocationMap() {
        if (locationMapView != null) return
        val status = findViewById<TextView>(R.id.report_location_status)
        if (BuildConfig.KAKAO_NATIVE_APP_KEY.isBlank()) {
            status.text = "지도를 표시할 수 없습니다. 지도 설정을 확인해 주세요."
            return
        }
        if (reportPosition == null) {
            PhoneLocation.refresh(this)
            val latitude = WatchState.lastLat
            val longitude = WatchState.lastLon
            if (latitude != null && longitude != null) reportPosition = LatLng.from(latitude, longitude)
        }
        val initialPosition = reportPosition ?: LatLng.from(37.5665, 126.9780)
        val view = MapView(this)
        locationMapView = view
        findViewById<FrameLayout>(R.id.report_location_map).addView(view, FrameLayout.LayoutParams(-1, -1))
        view.start(object : MapLifeCycleCallback() {
            override fun onMapDestroy() = Unit

            override fun onMapError(error: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        locationMap = null
                        locationMarker = null
                        status.text = "지도를 불러오지 못했습니다. 인터넷 연결을 확인해 주세요."
                    }
                }
            }
        }, object : KakaoMapReadyCallback() {
            override fun getPosition(): LatLng = initialPosition
            override fun getZoomLevel(): Int = 17

            override fun onMapReady(kakaoMap: KakaoMap) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    locationMap = kakaoMap
                    kakaoMap.setOnMapClickListener { _, position, _, _ ->
                        runOnUiThread { selectReportPosition(position) }
                    }
                    val position = reportPosition
                    if (position != null) {
                        selectReportPosition(position, center = true)
                    } else {
                        status.text = "현재 위치를 확인할 수 없습니다. 지도를 눌러 제보 위치를 선택해 주세요."
                    }
                }
            }
        })
    }

    private fun selectReportPosition(position: LatLng, center: Boolean = false) {
        val map = locationMap ?: return
        val marker = locationMarker
        if (marker == null) {
            locationMarker = map.labelManager?.layer?.addLabel(
                LabelOptions.from("report-location", position).setStyles(
                    ReportLocationMarker.style(this),
                ),
            )
        } else {
            marker.moveTo(position, 0)
        }
        if (locationMarker == null) {
            findViewById<TextView>(R.id.report_location_status).text = "제보 위치 마커를 표시하지 못했습니다."
            return
        }
        reportPosition = position
        if (center) map.moveCamera(CameraUpdateFactory.newCenterPosition(position, 17))
        findViewById<TextView>(R.id.report_location_status).text =
            "제보 위치: %.6f, %.6f\n빨간 마커의 끝이 제보할 위치입니다.".format(position.latitude, position.longitude)
    }

    private fun useCurrentLocation() {
        PhoneLocation.refresh(this)
        val latitude = WatchState.lastLat
        val longitude = WatchState.lastLon
        if (latitude == null || longitude == null) {
            findViewById<TextView>(R.id.report_location_status).text =
                "현재 위치를 확인할 수 없습니다. 위치 권한과 GPS를 확인하거나 지도를 눌러 선택해 주세요."
            return
        }
        selectReportPosition(LatLng.from(latitude, longitude), center = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        reportPosition?.let {
            outState.putDouble("report_latitude", it.latitude)
            outState.putDouble("report_longitude", it.longitude)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        locationMapView?.finish()
        locationMapView = null
        locationMap = null
        locationMarker = null
        super.onDestroy()
    }

    override fun onPause() {
        locationMapView?.pause()
        super.onPause()
    }

    private fun submitReport() {
        if (!TokenStore(this).isLoggedIn()) {
            Toast.makeText(this, "제보를 등록하려면 로그인해 주세요.", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, LoginActivity::class.java))
            return
        }
        val riskType = when (findViewById<RadioGroup>(R.id.report_category).checkedRadioButtonId) {
            R.id.report_dark_road -> "DARK_ROAD"
            R.id.report_damaged_sidewalk -> "DAMAGED_SIDEWALK"
            R.id.report_construction -> "CONSTRUCTION"
            R.id.report_illegal_parking -> "ILLEGAL_PARKING"
            R.id.report_other -> "OTHER"
            else -> null
        }
        val detail = findViewById<EditText>(R.id.report_detail).text.toString().trim()
        if (riskType == null || detail.isEmpty()) {
            Toast.makeText(this, "제보 유형과 내용을 입력해 주세요.", Toast.LENGTH_SHORT).show()
            return
        }
        val position = reportPosition
        if (position == null || locationMarker == null) {
            findViewById<TextView>(R.id.report_status).text =
                "지도에서 마커로 제보 위치를 확인해 주세요."
            return
        }
        val submit = findViewById<Button>(R.id.submit_report_button)
        val status = findViewById<TextView>(R.id.report_status)
        submit.isEnabled = false
        status.text = "제보를 등록하는 중…"
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    repository.create(
                        riskType,
                        position.latitude,
                        position.longitude,
                        detail,
                        findViewById<CheckBox>(R.id.report_anonymous).isChecked,
                        selectedImages.map { ReportImageParts.read(this@ReportActivity, it) },
                    )
                }
                Toast.makeText(
                    this@ReportActivity,
                    "${result.riskTypeLabel} 제보가 등록되었습니다.",
                    Toast.LENGTH_SHORT,
                ).show()
                clearForm()
                // 일반 사용자는 처리 상태를 볼 수 있는 "내 제보"로, 관리자는 전체 제보로
                show(if (admin) Tab.ALL else Tab.MINE)
            } catch (error: Exception) {
                status.text = error.message ?: "제보 등록에 실패했습니다."
            } finally {
                submit.isEnabled = true
            }
        }
    }

    private fun clearForm() {
        findViewById<EditText>(R.id.report_detail).text.clear()
        findViewById<RadioGroup>(R.id.report_category).clearCheck()
        findViewById<CheckBox>(R.id.report_anonymous).isChecked = false
        findViewById<TextView>(R.id.report_status).text = "지도에 표시된 마커 위치로 제보합니다."
        selectedImages = emptyList()
        findViewById<TextView>(R.id.report_images_status).text = "선택된 사진 없음"
    }

    // ── 공통 ──────────────────────────────────────────────────────────────

    private fun handleFeedError(error: Exception) {
        if (error is ApiClient.ApiException && error.statusCode == 401) {
            feedStatus.text = "로그인이 만료되었습니다. 다시 로그인해 주세요."
            return
        }
        if (error is ApiClient.ApiException && error.statusCode == 403) {
            feedStatus.text = "관리자 권한이 없습니다. 관리자로 지정된 뒤에는 다시 로그인해 주세요."
            return
        }
        feedStatus.text = error.message ?: "제보 목록을 불러오지 못했습니다."
    }

    private fun openLogin() {
        startActivity(Intent(this, LoginActivity::class.java))
    }

    private fun actionButton(label: String, background: String, textColor: String) = Button(this).apply {
        text = label
        textSize = 14f
        isAllCaps = false
        setTypeface(typeface, Typeface.BOLD)
        backgroundTintList = ColorStateList.valueOf(Color.parseColor(background))
        setTextColor(Color.parseColor(textColor))
    }

    private fun textView(text: String, size: Float, color: String, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(Color.parseColor(color))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun <T : View> T.withTopMargin(value: Int): T = apply {
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(value) }
    }

    private fun formatTime(raw: String): String = raw
        .replace('T', ' ')
        .take(16)
        .ifBlank { "시간 정보 없음" }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val EXTRA_TAB = "report_tab"

        /** 특정 메뉴로 제보 탭 열기 (마이페이지 → 위험구역). 이미 열려 있으면 그 화면을 앞으로 가져온다 */
        fun intent(context: Context, tab: Tab): Intent =
            Intent(context, ReportActivity::class.java)
                .putExtra(EXTRA_TAB, tab.name)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    }
}
