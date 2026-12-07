package com.safewalk.report.view

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.safewalk.map.model.RouteSafetyScorer
import com.safewalk.report.AdminRiskArea
import com.safewalk.report.RiskAreaAdminRepository
import com.safewalk.report.RiskAreaDraft
import com.safewalk.watch.PhoneLocation
import com.safewalk.watch.WatchState
import java.util.Locale

/**
 * 관리자 위험구역 입력 창 (등록·수정, 제보 승인).
 * 값 범위는 서버와 같게 미리 검사한다: 반경 10~2000m, 위험 점수 0 초과 1 이하.
 */
object RiskAreaForms {

    private const val MIN_RADIUS = 10.0
    private const val MAX_RADIUS = 2000.0

    /** 위험구역 등록(existing == null) 또는 수정 */
    fun showAreaEditor(context: Context, existing: AdminRiskArea?, onSave: (RiskAreaDraft) -> Unit) {
        val form = form(context)
        val typeCodes = RiskAreaAdminRepository.RISK_TYPES.map { it.first }
        val type = Spinner(context).apply {
            adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_dropdown_item,
                RiskAreaAdminRepository.RISK_TYPES.map { it.second },
            )
            setSelection(typeCodes.indexOf(existing?.riskType).takeIf { it >= 0 } ?: typeCodes.indexOf("OTHER"))
        }
        val (defaultLat, defaultLng) = existing?.let { it.lat to it.lng } ?: currentOrCenter(context)
        val lat = numberField(context, "위도 (lat)", format(defaultLat, 6), signed = true)
        val lng = numberField(context, "경도 (lng)", format(defaultLng, 6), signed = true)
        val useCurrent = Button(context).apply {
            text = "현재 위치로 채우기"
            isAllCaps = false
            textSize = 12f
            setOnClickListener {
                val current = currentLocation(context)
                if (current == null) {
                    Toast.makeText(context, "현재 위치를 알 수 없습니다. 위치 권한을 확인해 주세요.", Toast.LENGTH_SHORT).show()
                } else {
                    lat.setText(format(current.first, 6))
                    lng.setText(format(current.second, 6))
                }
            }
        }
        val radius = numberField(context, "반경 (m, 10~2000)",
            format(existing?.radius ?: RiskAreaAdminRepository.DEFAULT_RADIUS, 0))
        val score = numberField(context, "위험 점수 (0 초과 1 이하)",
            format(existing?.riskScore ?: RiskAreaAdminRepository.DEFAULT_RISK_SCORE, 2))
        val description = EditText(context).apply {
            hint = "설명 (알림 문구에 쓰입니다, 선택)"
            setText(existing?.description.orEmpty())
        }
        form.addView(label(context, "위험 유형"))
        form.addView(type)
        form.addView(lat)
        form.addView(lng)
        form.addView(useCurrent)
        form.addView(radius)
        form.addView(score)
        form.addView(description)
        form.addView(hint(context, "위험 점수는 경로 구간 감점의 최대값이에요. 구역 중심에서 가장 크고 경계에서 0이 됩니다. (기존 구역 0.5~0.7)"))

        val dialog = AlertDialog.Builder(context)
            .setTitle(if (existing == null) "위험구역 추가" else "위험구역 수정")
            .setView(form)
            .setNegativeButton("취소", null)
            .setPositiveButton("저장", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val latValue = lat.text.toString().toDoubleOrNull()
                val lngValue = lng.text.toString().toDoubleOrNull()
                if (latValue == null || lngValue == null || latValue !in -90.0..90.0 || lngValue !in -180.0..180.0) {
                    toast(context, "위도·경도를 확인해 주세요.")
                    return@setOnClickListener
                }
                val radiusValue = validRadius(context, radius) ?: return@setOnClickListener
                val scoreValue = validScore(context, score) ?: return@setOnClickListener
                dialog.dismiss()
                onSave(
                    RiskAreaDraft(
                        riskType = typeCodes[type.selectedItemPosition],
                        lat = latValue,
                        lng = lngValue,
                        radius = radiusValue,
                        riskScore = scoreValue,
                        description = description.text.toString(),
                    ),
                )
            }
        }
        dialog.show()
    }

    /** 제보를 위험구역으로 등록: 위치·유형은 제보 값, 반경·점수·설명만 입력 */
    fun showApproveEditor(
        context: Context,
        reportDescription: String,
        onApprove: (radius: Double, riskScore: Double, description: String) -> Unit,
    ) {
        val form = form(context)
        val radius = numberField(context, "반경 (m, 10~2000)", format(RiskAreaAdminRepository.DEFAULT_RADIUS, 0))
        val score = numberField(context, "위험 점수 (0 초과 1 이하)", format(RiskAreaAdminRepository.DEFAULT_RISK_SCORE, 2))
        val description = EditText(context).apply {
            hint = "설명 (비우면 제보 내용 사용)"
            setText(reportDescription.take(500))
        }
        form.addView(hint(context, "제보 위치를 중심으로 위험구역을 만들고, 제보는 '위험구역 등록'으로 바뀝니다."))
        form.addView(radius)
        form.addView(score)
        form.addView(description)

        val dialog = AlertDialog.Builder(context)
            .setTitle("위험구역으로 등록")
            .setView(form)
            .setNegativeButton("취소", null)
            .setPositiveButton("등록", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val radiusValue = validRadius(context, radius) ?: return@setOnClickListener
                val scoreValue = validScore(context, score) ?: return@setOnClickListener
                dialog.dismiss()
                onApprove(radiusValue, scoreValue, description.text.toString())
            }
        }
        dialog.show()
    }

    /**
     * 제보 반려: 사유를 고르거나(중복 제보 등) 직접 입력한다. 사유는 제보한 사람에게만 보인다.
     * onReject에는 앞뒤 공백을 뺀 사유(200자 이하)가 넘어간다.
     */
    fun showRejectDialog(context: Context, onReject: (reason: String) -> Unit) {
        val form = form(context)
        val choices = RiskAreaAdminRepository.REJECT_REASONS + CUSTOM_REASON
        val group = RadioGroup(context)
        val buttons = choices.map { choice ->
            RadioButton(context).apply {
                id = View.generateViewId()
                text = choice
                textSize = 14f
            }.also { group.addView(it) }
        }
        val custom = EditText(context).apply {
            hint = "반려 사유 (200자 이하)"
            filters = arrayOf(InputFilter.LengthFilter(RiskAreaAdminRepository.MAX_REJECT_REASON))
            visibility = View.GONE
        }
        group.setOnCheckedChangeListener { _, checkedId ->
            custom.visibility = if (checkedId == buttons.last().id) View.VISIBLE else View.GONE
        }
        form.addView(hint(context, "반려된 제보는 다른 사용자의 목록에서 빠지고, 제보한 사람은 '내 제보'에서 사유를 볼 수 있어요."))
        form.addView(group)
        form.addView(custom)

        val dialog = AlertDialog.Builder(context)
            .setTitle("제보 반려")
            .setView(form)
            .setNegativeButton("취소", null)
            .setPositiveButton("반려", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val index = buttons.indexOfFirst { it.id == group.checkedRadioButtonId }
                if (index < 0) {
                    toast(context, "반려 사유를 선택해 주세요.")
                    return@setOnClickListener
                }
                val reason = if (index == buttons.lastIndex) custom.text.toString().trim() else choices[index]
                if (reason.isEmpty()) {
                    toast(context, "반려 사유를 입력해 주세요.")
                    return@setOnClickListener
                }
                dialog.dismiss()
                onReject(reason)
            }
        }
        dialog.show()
    }

    private const val CUSTOM_REASON = "직접 입력"

    private fun validRadius(context: Context, field: EditText): Double? {
        val value = field.text.toString().toDoubleOrNull()
        if (value == null || value < MIN_RADIUS || value > MAX_RADIUS) {
            toast(context, "반경은 10~2000m 사이로 입력해 주세요.")
            return null
        }
        return value
    }

    private fun validScore(context: Context, field: EditText): Double? {
        val value = field.text.toString().toDoubleOrNull()
        if (value == null || value <= 0.0 || value > 1.0) {
            toast(context, "위험 점수는 0보다 크고 1 이하로 입력해 주세요.")
            return null
        }
        return value
    }

    private fun currentLocation(context: Context): Pair<Double, Double>? {
        PhoneLocation.refresh(context)
        val lat = WatchState.lastLat ?: return null
        val lng = WatchState.lastLon ?: return null
        return lat to lng
    }

    /** 현재 위치를 알 수 없으면 서비스 기준점(천안역) */
    private fun currentOrCenter(context: Context): Pair<Double, Double> =
        currentLocation(context) ?: (RouteSafetyScorer.CENTER_LATITUDE to RouteSafetyScorer.CENTER_LONGITUDE)

    private fun form(context: Context) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val density = context.resources.displayMetrics.density
        setPadding((22 * density).toInt(), (8 * density).toInt(), (22 * density).toInt(), 0)
    }

    private fun numberField(context: Context, hintText: String, value: String, signed: Boolean = false) =
        EditText(context).apply {
            hint = hintText
            setText(value)
            setSingleLine()
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or
                (if (signed) InputType.TYPE_NUMBER_FLAG_SIGNED else 0)
        }

    private fun label(context: Context, text: String) = TextView(context).apply {
        this.text = text
        textSize = 12f
        setTextColor(Color.parseColor("#737A77"))
    }

    private fun hint(context: Context, text: String) = TextView(context).apply {
        this.text = text
        textSize = 11f
        setTextColor(Color.parseColor("#737A77"))
        setPadding(0, (8 * context.resources.displayMetrics.density).toInt(), 0, 0)
    }

    private fun format(value: Double, digits: Int): String =
        if (digits == 0) value.toLong().toString() else String.format(Locale.US, "%.${digits}f", value)

    private fun toast(context: Context, message: String) =
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
