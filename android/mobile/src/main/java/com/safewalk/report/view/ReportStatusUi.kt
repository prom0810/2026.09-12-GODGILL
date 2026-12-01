package com.safewalk.report.view

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView

/**
 * 제보 상태 표시 (목록 카드·상세 공용). 색과 글자를 같이 써서 색만으로 구분하지 않는다.
 *  - PENDING  : 처리 대기 (주황)
 *  - APPROVED : 위험구역 등록 (초록)
 *  - REJECTED : 반려 (회색)
 */
object ReportStatusUi {

    fun label(status: String): String = when (status) {
        "APPROVED" -> "위험구역 등록"
        "REJECTED" -> "반려"
        else -> "처리 대기"
    }

    /** 상세 화면 한 줄 설명 */
    fun description(status: String): String = when (status) {
        "APPROVED" -> "위험구역으로 등록되어 경로 추천에 반영되고 있어요."
        "REJECTED" -> "관리자가 반려한 제보예요. 나에게만 보여요."
        else -> "관리자가 확인 중이에요. 처리 결과는 '내 제보'에서 확인할 수 있어요."
    }

    private fun colors(status: String): Pair<String, String> = when (status) {
        "APPROVED" -> "#E3F1E8" to "#2F6B4F"
        "REJECTED" -> "#E2E5E3" to "#4A504D"
        else -> "#FFF1D6" to "#8A5300"
    }

    /** 둥근 상태 배지 */
    fun chip(context: Context, status: String): TextView {
        val density = context.resources.displayMetrics.density
        val (fillColor, labelColor) = colors(status)
        return TextView(context).apply {
            text = label(status)
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor(labelColor))
            gravity = Gravity.CENTER
            minHeight = (24 * density).toInt()
            setPadding((10 * density).toInt(), (3 * density).toInt(), (10 * density).toInt(), (3 * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 12 * density
                setColor(Color.parseColor(fillColor))
            }
        }
    }
}
