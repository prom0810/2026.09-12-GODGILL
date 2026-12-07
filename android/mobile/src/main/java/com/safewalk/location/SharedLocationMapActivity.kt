package com.safewalk.location

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.kakao.vectormap.KakaoMap
import com.kakao.vectormap.KakaoMapReadyCallback
import com.kakao.vectormap.LatLng
import com.kakao.vectormap.MapLifeCycleCallback
import com.kakao.vectormap.MapView
import com.kakao.vectormap.label.Label
import com.kakao.vectormap.label.LabelOptions
import com.kakao.vectormap.label.LabelStyle
import com.safewalk.BuildConfig
import com.safewalk.R
import com.safewalk.common.network.ApiClient
import com.safewalk.login.LoginActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class SharedLocationMapActivity : ComponentActivity() {
    private val repository by lazy { SharedJourneyRepository(this) }
    private var mapView: MapView? = null
    private var map: KakaoMap? = null
    private var routeOverlay: SharedRouteMapOverlay? = null
    private var marker: Label? = null
    private var journey: SharedJourney? = null
    private var cameraCentered = false
    private lateinit var status: TextView
    private lateinit var routeStatus: TextView
    private val userId by lazy { intent.getLongExtra(EXTRA_USER_ID, 0L) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (userId <= 0L) { finish(); return }
        setContentView(R.layout.activity_emergency_map)
        val root = findViewById<View>(R.id.emergency_map_root)
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            }
            insets
        }
        root.requestApplyInsets()
        findViewById<TextView>(R.id.emergency_map_title).apply {
            text = "${intent.getStringExtra(EXTRA_USER_NAME).orEmpty().ifBlank { "보호대상자" }} 님의 위치·경로"
            setTextColor(Color.rgb(25, 118, 210))
        }
        findViewById<TextView>(R.id.emergency_map_subtitle).text = "공유 중인 최신 위치와 안내 경로입니다."
        findViewById<View>(R.id.emergency_resolve_button).visibility = View.GONE
        status = findViewById(R.id.emergency_map_status)
        routeStatus = findViewById(R.id.shared_map_route_status)
        findViewById<Button>(R.id.emergency_map_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.shared_map_fit_route).setOnClickListener { routeOverlay?.fit(journey?.location) }
        startMap()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    try {
                        renderJourney(withContext(Dispatchers.IO) { repository.journey(userId) })
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (error is ApiClient.ApiException && error.statusCode in setOf(401, 403, 404)) {
                            clearSharedData()
                            if (error.statusCode == 401) {
                                startActivity(Intent(this@SharedLocationMapActivity, LoginActivity::class.java)
                                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                                finish()
                            } else status.setText(R.string.shared_location_denied)
                            break
                        }
                        status.setText(R.string.shared_location_retry)
                        routeStatus.setText(R.string.shared_route_failed)
                    }
                    // 화면을 보고 있을 때만 갱신한다. 송신 주기(약 10초)보다 짧게 조회한다.
                    delay(5_000L)
                }
            }
        }
    }

    private fun startMap() {
        val loading = findViewById<TextView>(R.id.emergency_map_loading)
        loading.setText(R.string.map_loading)
        if (BuildConfig.KAKAO_NATIVE_APP_KEY.isBlank()) { loading.setText(R.string.map_key_missing); return }
        val view = MapView(this)
        mapView = view
        findViewById<FrameLayout>(R.id.emergency_map_container).addView(view, 0, FrameLayout.LayoutParams(-1, -1))
        view.start(object : MapLifeCycleCallback() {
            override fun onMapDestroy() = Unit
            override fun onMapError(error: Exception) = runOnUiThread {
                loading.visibility = View.VISIBLE
                loading.setText(R.string.map_load_failed)
            }
        }, object : KakaoMapReadyCallback() {
            override fun onMapReady(kakaoMap: KakaoMap) = runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                map = kakaoMap
                routeOverlay = SharedRouteMapOverlay(kakaoMap, findViewById(R.id.shared_route_overlay),
                    findViewById(R.id.shared_map_header))
                loading.visibility = View.GONE
                journey?.let(::renderJourney)
            }
            override fun getPosition(): LatLng = LatLng.from(36.8100, 127.1467)
            override fun getZoomLevel(): Int = 15
        })
    }

    private fun renderJourney(value: SharedJourney) {
        val previous = journey
        journey = value
        if (!value.sharing) {
            clearSharedData()
            status.setText(R.string.shared_location_stopped)
            return
        }
        val routeChanged = routeOverlay?.render(value.route) == true
        routeStatus.text = value.route?.let {
            getString(R.string.shared_route_summary,
                it.points.first().name.ifBlank { getString(R.string.map_route_start) },
                it.points.last().name.ifBlank { getString(R.string.map_route_end) })
        } ?: getString(R.string.shared_route_none)
        val location = value.location
        if (location == null) {
            // 최신 위치가 만료되면 오래된 마커를 현재 위치처럼 표시하지 않는다.
            marker?.remove(); marker = null
            status.setText(R.string.shared_location_waiting)
        } else {
            val position = LatLng.from(location.latitude, location.longitude)
            val currentMap = map
            if (currentMap != null) {
                if (marker == null) {
                    val icon = requireNotNull(ContextCompat.getDrawable(this, R.drawable.marker_my_location))
                    val bitmap = Bitmap.createBitmap(icon.intrinsicWidth.coerceAtLeast(1),
                        icon.intrinsicHeight.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    icon.setBounds(0, 0, bitmap.width, bitmap.height)
                    icon.draw(Canvas(bitmap))
                    marker = currentMap.labelManager?.layer?.addLabel(LabelOptions.from("shared-location", position)
                        .setStyles(LabelStyle.from(bitmap).setAnchorPoint(.5f, .5f)))
                } else if (previous?.location != location) marker?.moveTo(position, 800)
            }
            val recorded = runCatching { SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.parse(location.recordedAt.take(19)) }.getOrNull()
            val time = recorded?.let { DateFormat.getTimeInstance(DateFormat.SHORT).format(it) }
                ?: location.recordedAt.replace('T', ' ').take(19)
            status.text = getString(if (recorded != null && Date().time - recorded.time > 30_000L)
                R.string.shared_location_stale else R.string.shared_location_updated, time)
        }
        if (map != null && (routeChanged && value.route != null || !cameraCentered && location != null)) {
            routeOverlay?.fit(location)
            cameraCentered = true
        }
    }

    private fun clearSharedData() {
        journey = null
        marker?.remove(); marker = null
        routeOverlay?.render(null)
        routeStatus.text = ""
        cameraCentered = false
    }

    override fun onResume() { super.onResume(); mapView?.resume() }
    override fun onPause() { mapView?.pause(); super.onPause() }
    override fun onDestroy() {
        marker = null; routeOverlay = null; map = null
        mapView?.finish(); mapView = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_USER_ID = "sharedUserId"
        const val EXTRA_USER_NAME = "sharedUserName"
    }
}
