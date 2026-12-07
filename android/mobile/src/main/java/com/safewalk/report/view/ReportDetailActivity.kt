package com.safewalk.report.view

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.kakao.vectormap.GestureType
import com.kakao.vectormap.KakaoMap
import com.kakao.vectormap.KakaoMapReadyCallback
import com.kakao.vectormap.LatLng
import com.kakao.vectormap.MapLifeCycleCallback
import com.kakao.vectormap.MapView
import com.kakao.vectormap.label.LabelOptions
import com.kakao.vectormap.label.LabelStyle
import com.safewalk.BuildConfig
import com.safewalk.R
import com.safewalk.auth.TokenStore
import com.safewalk.common.network.ApiClient
import com.safewalk.main.navigation.BaseMainTabActivity
import com.safewalk.main.navigation.MainTab
import com.safewalk.map.model.RiskZoneRepository
import com.safewalk.report.ReportImageLoader
import com.safewalk.report.ReportImageParts
import com.safewalk.report.RiskAreaAdminRepository
import com.safewalk.report.RiskReportItem
import com.safewalk.report.RiskReportRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReportDetailActivity : BaseMainTabActivity() {
    override val layoutResource: Int = R.layout.activity_report_detail
    override val selectedTab: MainTab = MainTab.REPORT
    private var mapView: MapView? = null
    private var reportId: Long = -1L

    /** 처리 대기 중인 내 제보에 사진 추가 */
    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) addImages(uris.distinct())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        findViewById<Button>(R.id.report_detail_back).setOnClickListener { finish() }
        reportId = intent.getLongExtra(EXTRA_REPORT_ID, -1L)
        if (reportId <= 0L) {
            showError("제보 번호를 확인할 수 없습니다.")
            return
        }
        loadDetail(reportId)
    }

    private fun loadDetail(reportId: Long) {
        lifecycleScope.launch {
            try {
                val item = withContext(Dispatchers.IO) {
                    RiskReportRepository(this@ReportDetailActivity).detail(reportId)
                }
                render(item)
            } catch (error: Exception) {
                val message = if (error is ApiClient.ApiException && error.statusCode == 404) {
                    "제보가 삭제되었거나 확인할 수 없는 상태입니다."
                } else {
                    error.message ?: "제보 상세 내용을 불러오지 못했습니다."
                }
                showError(message)
            }
        }
    }

    private fun render(item: RiskReportItem) {
        findViewById<TextView>(R.id.report_detail_loading).visibility = View.GONE
        findViewById<View>(R.id.report_detail_content).visibility = View.VISIBLE
        findViewById<TextView>(R.id.report_detail_title).text = item.riskTypeLabel
        val author = if (item.mine) "내 제보" else item.authorName
        findViewById<TextView>(R.id.report_detail_meta).text = "$author  ·  ${formatTime(item.createdAt)}"
        findViewById<TextView>(R.id.report_detail_state).text = ReportStatusUi.label(item.status)
        findViewById<TextView>(R.id.report_detail_state_note).text = stateNote(item)
        findViewById<TextView>(R.id.report_detail_reject_reason).apply {
            val show = item.status == "REJECTED" && item.rejectReason.isNotBlank()
            visibility = if (show) View.VISIBLE else View.GONE
            text = "반려 사유  ${item.rejectReason}"
        }
        renderAdminActions(item)
        findViewById<TextView>(R.id.report_detail_description).text =
            item.description.ifBlank { "작성된 상세 내용이 없습니다." }
        findViewById<TextView>(R.id.report_detail_location).text =
            item.address.ifBlank { "지도에 표시된 위치" }
        // 사진을 바꾼 뒤 다시 그릴 때 지도는 그대로 둔다
        if (mapView == null) startMap(item)

        // 처리 대기 중인 내 제보만 사진을 추가·삭제할 수 있다 (서버 규칙과 같음)
        val editable = item.mine && item.status == "PENDING"
        findViewById<TextView>(R.id.report_detail_images_title).text =
            if (editable) "첨부 사진 ${item.images.size}/${ReportImageParts.MAX_IMAGES}" else "첨부 사진"
        findViewById<Button>(R.id.report_detail_add_image).apply {
            visibility = if (editable && item.images.size < ReportImageParts.MAX_IMAGES) View.VISIBLE else View.GONE
            setOnClickListener { imagePicker.launch("image/*") }
        }

        val container = findViewById<LinearLayout>(R.id.report_detail_images)
        container.removeAllViews()
        if (item.images.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "첨부된 사진이 없습니다."
                textSize = 13f
                setTextColor(Color.parseColor("#737A77"))
                setPadding(0, dp(12), 0, 0)
            })
            return
        }
        item.images.forEachIndexed { index, image ->
            val imageView = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(Color.parseColor("#E9EEEB"))
                contentDescription = "${item.riskTypeLabel} 제보 사진 ${index + 1}"
                layoutParams = LinearLayout.LayoutParams(-1, dp(220)).apply { topMargin = dp(12) }
            }
            container.addView(imageView)
            if (editable) {
                container.addView(Button(this).apply {
                    text = "이 사진 삭제"
                    isAllCaps = false
                    textSize = 13f
                    setOnClickListener { confirmDeleteImage(image.imageId) }
                }, LinearLayout.LayoutParams(-2, dp(44)).apply { gravity = android.view.Gravity.END })
            }
            lifecycleScope.launch {
                val bitmap = ReportImageLoader.load(image.url, maxWidth = 1200, maxHeight = 900)
                if (bitmap != null && imageView.isAttachedToWindow) imageView.setImageBitmap(bitmap)
            }
        }
    }

    private fun stateNote(item: RiskReportItem): String = when {
        item.mine -> ReportStatusUi.description(item.status)
        item.status == "APPROVED" -> "위험구역으로 등록되어 경로 추천에 반영되고 있어요."
        item.status == "REJECTED" -> "반려된 제보예요."
        else -> "관리자가 확인 중인 제보예요."
    }

    private fun addImages(uris: List<Uri>) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val parts = uris.map { ReportImageParts.read(this@ReportDetailActivity, it) }
                    RiskReportRepository(this@ReportDetailActivity).addImages(reportId, parts)
                }
                Toast.makeText(this@ReportDetailActivity, "사진을 추가했습니다.", Toast.LENGTH_SHORT).show()
                loadDetail(reportId)
            } catch (error: Exception) {
                Toast.makeText(
                    this@ReportDetailActivity,
                    error.message ?: "사진을 추가하지 못했습니다.",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun confirmDeleteImage(imageId: Long) {
        android.app.AlertDialog.Builder(this)
            .setMessage("이 사진을 삭제할까요?")
            .setNegativeButton("취소", null)
            .setPositiveButton("삭제") { _, _ ->
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            RiskReportRepository(this@ReportDetailActivity).deleteImage(reportId, imageId)
                        }
                        Toast.makeText(this@ReportDetailActivity, "사진을 삭제했습니다.", Toast.LENGTH_SHORT).show()
                        loadDetail(reportId)
                    } catch (error: Exception) {
                        Toast.makeText(
                            this@ReportDetailActivity,
                            error.message ?: "사진을 삭제하지 못했습니다.",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
            .show()
    }

    /**
     * 관리자 전용: 처리 전(PENDING) 제보를 위험구역으로 등록(승인)하거나 반려.
     * 관리자가 아니거나 이미 처리된 제보면 숨긴다. 서버도 관리자가 아니면 403을 준다.
     */
    private fun renderAdminActions(item: RiskReportItem) {
        val panel = findViewById<View>(R.id.report_detail_admin)
        if (!TokenStore(this).isAdmin() || item.status != "PENDING") {
            panel.visibility = View.GONE
            return
        }
        panel.visibility = View.VISIBLE
        findViewById<Button>(R.id.report_detail_approve).setOnClickListener {
            RiskAreaForms.showApproveEditor(this, item.description) { radius, riskScore, description ->
                runAdminAction("위험구역으로 등록했습니다.") {
                    it.approveReport(item.reportId, radius, riskScore, description)
                }
            }
        }
        findViewById<Button>(R.id.report_detail_reject).setOnClickListener {
            RiskAreaForms.showRejectDialog(this) { reason ->
                runAdminAction("제보를 반려했습니다.") { it.rejectReport(item.reportId, reason) }
            }
        }
    }

    private fun runAdminAction(successMessage: String, action: (RiskAreaAdminRepository) -> Unit) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    action(RiskAreaAdminRepository(this@ReportDetailActivity))
                    // 이 폰의 경로 점수·알림에 새 위험구역을 바로 반영
                    RiskZoneRepository.refresh(applicationContext, force = true)
                }
                Toast.makeText(this@ReportDetailActivity, successMessage, Toast.LENGTH_SHORT).show()
                // 처리 결과(상태·반려 사유)를 다시 받아 그린다. 지도는 그대로 둔다
                loadDetail(reportId)
            } catch (error: Exception) {
                val message = when {
                    error is ApiClient.ApiException && error.statusCode == 403 ->
                        "관리자 권한이 없습니다. 관리자로 지정된 뒤에는 다시 로그인해 주세요."
                    else -> error.message ?: "요청을 처리하지 못했습니다."
                }
                Toast.makeText(this@ReportDetailActivity, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showError(message: String) {
        findViewById<View>(R.id.report_detail_content).visibility = View.GONE
        findViewById<TextView>(R.id.report_detail_loading).apply {
            visibility = View.VISIBLE
            text = message
        }
    }

    private fun startMap(item: RiskReportItem) {
        val status = findViewById<TextView>(R.id.report_detail_map_status)
        if (BuildConfig.KAKAO_NATIVE_APP_KEY.isBlank()) {
            status.text = "지도 설정이 필요합니다. Native App Key를 확인해 주세요."
            return
        }
        val position = LatLng.from(item.latitude, item.longitude)
        val container = findViewById<FrameLayout>(R.id.report_detail_map)
        val view = MapView(this)
        container.addView(view, 0, FrameLayout.LayoutParams(-1, -1))
        mapView = view
        view.start(object : MapLifeCycleCallback() {
            override fun onMapDestroy() = Unit

            override fun onMapError(error: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        status.visibility = View.VISIBLE
                        status.text = "지도를 불러오지 못했습니다. 인터넷 연결을 확인해 주세요."
                    }
                }
            }
        }, object : KakaoMapReadyCallback() {
            override fun onMapReady(kakaoMap: KakaoMap) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    disableGestures(kakaoMap)
                    val style = LabelStyle.from(this@ReportDetailActivity, R.drawable.marker_report)
                        .setAnchorPoint(0.5f, 1f)
                    val labelLayer = kakaoMap.labelManager?.layer
                    if (labelLayer == null) {
                        status.visibility = View.VISIBLE
                        status.text = "제보 위치 마커를 표시하지 못했습니다."
                        return@runOnUiThread
                    }
                    labelLayer.addLabel(
                        LabelOptions.from("report-${item.reportId}", position).setStyles(style),
                    )
                    status.visibility = View.GONE
                }
            }

            override fun getPosition(): LatLng = position
            override fun getZoomLevel(): Int = 16
        })
    }

    private fun disableGestures(map: KakaoMap) {
        listOf(
            GestureType.OneFingerDoubleTap,
            GestureType.TwoFingerSingleTap,
            GestureType.Pan,
            GestureType.Rotate,
            GestureType.Zoom,
            GestureType.Tilt,
            GestureType.LongTapAndDrag,
            GestureType.RotateZoom,
            GestureType.OneFingerZoom,
        ).forEach { map.setGestureEnable(it, false) }
    }

    override fun onDestroy() {
        mapView?.finish()
        mapView = null
        super.onDestroy()
    }

    private fun formatTime(raw: String): String = raw
        .replace('T', ' ')
        .take(16)
        .ifBlank { "시간 정보 없음" }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val EXTRA_REPORT_ID = "report_id"

        fun intent(context: Context, reportId: Long): Intent =
            Intent(context, ReportDetailActivity::class.java).putExtra(EXTRA_REPORT_ID, reportId)
    }
}
