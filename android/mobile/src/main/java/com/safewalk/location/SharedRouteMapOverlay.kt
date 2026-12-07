package com.safewalk.location

import android.graphics.Color
import android.view.View
import com.kakao.vectormap.KakaoMap
import com.kakao.vectormap.LatLng
import com.kakao.vectormap.camera.CameraUpdateFactory
import com.safewalk.emergency.EmergencyLocation
import com.safewalk.map.view.RouteOverlayView

/** 일반 공유와 SOS에 동일한 출발·도착 마커 및 실제 안내 경로를 표시한다. */
internal class SharedRouteMapOverlay(
    private val map: KakaoMap,
    private val overlay: RouteOverlayView,
    private val header: View,
) {
    private var route: SharedRoute? = null
    private var moving = false
    private var topPadding = -1

    init {
        map.setOnCameraMoveStartListener { _, _ ->
            moving = true
            overlay.visibility = View.INVISIBLE
        }
        map.setOnCameraMoveEndListener { _, _, _ ->
            moving = false
            redraw()
        }
        header.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updatePadding() }
        overlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> redraw() }
        overlay.post { updatePadding(); redraw() }
    }

    fun render(value: SharedRoute?): Boolean {
        val changed = route != value
        route = value
        if (!moving) redraw()
        return changed
    }

    fun fit(location: EmergencyLocation?) {
        val points = route?.points.orEmpty().map { LatLng.from(it.latitude, it.longitude) }.toMutableList()
        location?.let { points.add(LatLng.from(it.latitude, it.longitude)) }
        if (points.isEmpty()) return
        updatePadding()
        if (points.size == 1) map.moveCamera(CameraUpdateFactory.newCenterPosition(points.first(), 17))
        else map.moveCamera(CameraUpdateFactory.fitMapPoints(points.toTypedArray(), dp(28), 17))
    }

    private fun updatePadding() {
        val top = (header.height + dp(32)).coerceAtMost(overlay.height / 2)
        if (top != topPadding) {
            topPadding = top
            map.setPadding(0, top, 0, dp(88))
        }
    }

    private fun redraw() {
        if (moving) return
        val path = route?.points.orEmpty().map { LatLng.from(it.latitude, it.longitude) }
        if (path.size < 2) overlay.clear() else {
            // 좌표 변환이 실패한 지점을 건너뛰어 직선으로 잇지 않는다.
            val screen = path.map { map.toScreenPoint(it) ?: return }
            overlay.setStartEnd(screen.first(), screen.last())
            overlay.setRoute(screen, Color.rgb(46, 125, 50))
        }
        overlay.visibility = View.VISIBLE
    }

    private fun dp(value: Int): Int = (value * overlay.resources.displayMetrics.density).toInt()
}
