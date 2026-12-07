package com.safewalk.report.view

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.safewalk.R
import com.safewalk.common.network.ApiClient
import com.safewalk.map.model.RiskZoneRepository
import com.safewalk.report.AdminRiskArea
import com.safewalk.report.RiskAreaAdminRepository
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 제보 탭의 "위험구역" 메뉴 (관리자 전용): 위험구역 목록(사용 중·해결됨), 직접 등록, 수정, 해결 처리/다시 사용.
 * 예전 RiskAreaAdminActivity 화면을 제보 탭 안으로 옮긴 것. 마이페이지 버튼은 이 메뉴를 열기만 한다.
 * 바꾼 뒤에는 이 폰의 위험구역 목록을 바로 다시 받는다 (다른 사용자 폰은 앱 시작·6시간마다 갱신).
 */
class RiskAreaAdminSection(
    private val activity: ComponentActivity,
    private val status: TextView,
    private val list: LinearLayout,
    private val activeFilter: Button,
    private val resolvedFilter: Button,
    addButton: Button,
    /** 401(로그인 만료) 처리 */
    private val onLoginExpired: () -> Unit,
) {
    private val repository = RiskAreaAdminRepository(activity)
    private var areas: List<AdminRiskArea> = emptyList()
    private var showResolved = false
    private var loading = false

    init {
        activeFilter.setOnClickListener { showResolved = false; render() }
        resolvedFilter.setOnClickListener { showResolved = true; render() }
        addButton.setOnClickListener {
            RiskAreaForms.showAreaEditor(activity, null) { draft ->
                runAction("위험구역을 추가했습니다.") { it.create(draft) }
            }
        }
    }

    fun load() {
        if (loading) return
        loading = true
        status.visibility = View.VISIBLE
        status.text = "불러오는 중…"
        activity.lifecycleScope.launch {
            try {
                areas = withContext(Dispatchers.IO) { repository.list() }
                status.visibility = View.GONE
                render()
            } catch (error: Exception) {
                handleError(error)
            } finally {
                loading = false
            }
        }
    }

    private fun render() {
        val active = areas.filter { it.active }
        val resolved = areas.filterNot { it.active }
        styleFilter(activeFilter, "사용 중 ${active.size}", selected = !showResolved)
        styleFilter(resolvedFilter, "해결됨 ${resolved.size}", selected = showResolved)

        list.removeAllViews()
        val shown = if (showResolved) resolved else active
        if (shown.isEmpty()) {
            list.addView(text(if (showResolved) "해결된 위험구역이 없습니다." else "사용 중인 위험구역이 없습니다.",
                13f, "#737A77").apply { setPadding(0, dp(16), 0, 0) })
            return
        }
        shown.forEach { list.addView(card(it)) }
    }

    private fun card(area: AdminRiskArea): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(10))
        setBackgroundResource(R.drawable.map_panel_background)
        elevation = dp(2).toFloat()
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }

        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(text(area.riskTypeLabel, 15f, "#171A19", bold = true))
            addView(sourceTag(area).apply {
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) }
            })
        })
        val meta = buildString {
            append("반경 ${area.radius.toLong()}m · 위험도 ")
            append(String.format(Locale.US, "%.2f", area.riskScore))
            if (area.createdAt.isNotBlank()) append(" · 등록 ${area.createdAt.replace('T', ' ').take(10)}")
        }
        addView(text(meta, 12f, "#737A77").apply { setPadding(0, dp(5), 0, 0) })
        if (area.description.isNotBlank()) {
            addView(text(area.description, 13f, "#343A37").apply { setPadding(0, dp(6), 0, 0) })
        }

        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.END
            setPadding(0, dp(8), 0, 0)
            addView(actionButton("수정") {
                RiskAreaForms.showAreaEditor(activity, area) { draft ->
                    runAction("위험구역을 수정했습니다.") { it.update(area.riskAreaId, draft) }
                }
            })
            if (area.active) {
                addView(actionButton("해결 처리") {
                    AlertDialog.Builder(activity)
                        .setMessage("이 위험구역을 해결 처리할까요?\n경로 점수와 알림에서 빠집니다.")
                        .setNegativeButton("취소", null)
                        .setPositiveButton("해결 처리") { _, _ ->
                            runAction("해결 처리했습니다.") { it.changeStatus(area.riskAreaId, active = false) }
                        }
                        .show()
                })
            } else {
                addView(actionButton("다시 사용") {
                    runAction("다시 사용합니다.") { it.changeStatus(area.riskAreaId, active = true) }
                })
            }
        })
    }

    private fun runAction(successMessage: String, action: (RiskAreaAdminRepository) -> Unit) {
        status.visibility = View.VISIBLE
        status.text = "처리 중…"
        activity.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    action(repository)
                    // 이 폰의 경로 점수·알림에 바로 반영
                    RiskZoneRepository.refresh(activity.applicationContext, force = true)
                }
                Toast.makeText(activity, successMessage, Toast.LENGTH_SHORT).show()
                load()
            } catch (error: Exception) {
                handleError(error)
            }
        }
    }

    private fun handleError(error: Exception) {
        if (error is ApiClient.ApiException && error.statusCode == 401) {
            onLoginExpired()
            return
        }
        status.visibility = View.VISIBLE
        status.text = if (error is ApiClient.ApiException && error.statusCode == 403) {
            "관리자 권한이 없습니다. 관리자로 지정된 뒤에는 다시 로그인해 주세요."
        } else {
            error.message ?: "요청을 처리하지 못했습니다."
        }
    }

    private fun sourceTag(area: AdminRiskArea): TextView {
        val fromReport = area.source == "USER_REPORT"
        return text(if (fromReport) "제보로 등록" else "직접 등록", 11f, if (fromReport) "#2F6B4F" else "#2F527A", bold = true).apply {
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(Color.parseColor(if (fromReport) "#E3F1E8" else "#E6EEF7"))
            }
        }
    }

    private fun styleFilter(button: Button, label: String, selected: Boolean) {
        button.text = label
        button.backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (selected) "#252A28" else "#E9EEEB"))
        button.setTextColor(Color.parseColor(if (selected) "#FFFFFF" else "#343A37"))
    }

    private fun actionButton(label: String, onClick: () -> Unit) = Button(activity).apply {
        text = label
        textSize = 13f
        isAllCaps = false
        backgroundTintList = ColorStateList.valueOf(Color.parseColor("#E9EEEB"))
        setTextColor(Color.parseColor("#343A37"))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-2, dp(44)).apply { marginStart = dp(6) }
    }

    private fun text(value: String, size: Float, color: String, bold: Boolean = false) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(Color.parseColor(color))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()
}
