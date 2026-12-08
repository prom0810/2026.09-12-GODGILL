package com.safewalk.report.view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.ContextCompat
import com.kakao.vectormap.label.LabelStyle
import com.safewalk.R

internal object ReportLocationMarker {
    fun style(context: Context): LabelStyle {
        val drawable = requireNotNull(ContextCompat.getDrawable(context, R.drawable.marker_report))
        val bitmap = Bitmap.createBitmap(
            drawable.intrinsicWidth.coerceAtLeast(1),
            drawable.intrinsicHeight.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        drawable.setBounds(0, 0, bitmap.width, bitmap.height)
        drawable.draw(Canvas(bitmap))
        return LabelStyle.from(bitmap).setAnchorPoint(0.5f, 1f)
    }
}
