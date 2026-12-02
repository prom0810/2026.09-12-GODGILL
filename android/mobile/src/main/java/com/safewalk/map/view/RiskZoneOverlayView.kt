package com.safewalk.map.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.safewalk.map.model.RiskZone

/** 화면 좌표로 바꾼 위험구역 1개 (중심 x·y, 반경 px) */
data class RiskZoneScreenCircle(val x: Float, val y: Float, val radiusPx: Float, val zone: RiskZone)

/**
 * 위험구역을 반투명 빨간 원으로 그리는 지도 레이어.
 * 구역 데이터는 경로 점수·안내 중 알림과 같은 [com.safewalk.map.model.RouteSafetyScorer.riskZones]를 쓴다.
 * 위험 점수(severity)가 클수록 진하게 칠하고, 원이 충분히 크면 구역 이름(설명)을 가운데에 쓴다.
 * 터치는 받지 않는다 — 원이 화면 대부분을 덮어도 지도 이동·확대가 그대로 되게 (클릭 정보는 이름 표시로 대신).
 */
class RiskZoneOverlayView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.rgb(211, 47, 47)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(183, 28, 28)
        textAlign = Paint.Align.CENTER
        textSize = 11f * density
        isFakeBoldText = true
    }
    private val labelHaloPaint = Paint(labelPaint).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }
    private var circles: List<RiskZoneScreenCircle> = emptyList()

    fun setCircles(circles: List<RiskZoneScreenCircle>) {
        this.circles = circles
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        circles.forEach { circle ->
            // 위험 점수 0~1 → 채우기 투명도 약 15~35%
            val alpha = (40 + 50 * circle.zone.severity.coerceIn(0.0, 1.0)).toInt()
            fillPaint.color = Color.argb(alpha, 229, 57, 53)
            canvas.drawCircle(circle.x, circle.y, circle.radiusPx, fillPaint)
            canvas.drawCircle(circle.x, circle.y, circle.radiusPx, strokePaint)
            // 원이 충분히 클 때만 이름 표시 (작으면 글자가 원을 덮어서)
            if (circle.radiusPx >= 28f * density && circle.zone.label.isNotBlank()) {
                val text = circle.zone.label.take(12)
                val y = circle.y - (labelPaint.ascent() + labelPaint.descent()) / 2
                canvas.drawText(text, circle.x, y, labelHaloPaint)
                canvas.drawText(text, circle.x, y, labelPaint)
            }
        }
    }
}
