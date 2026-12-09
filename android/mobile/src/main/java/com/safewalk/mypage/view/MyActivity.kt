package com.safewalk.mypage.view

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import com.safewalk.auth.showBirthDatePicker
import com.safewalk.common.network.AuthenticatedApiClient
import com.safewalk.map.model.RouteSafetyProfileRepository
import android.view.View
import androidx.lifecycle.lifecycleScope
import com.safewalk.R
import com.safewalk.auth.TokenStore
import com.safewalk.guardian.GuardianActivity
import com.safewalk.login.LoginActivity
import com.safewalk.main.navigation.BaseMainTabActivity
import com.safewalk.main.navigation.MainTab
import com.safewalk.notification.FcmTokenManager
import com.safewalk.settings.view.SettingsActivity
import com.safewalk.emergency.EmergencyLocationService
import com.safewalk.location.GpsSharingRepository
import com.safewalk.location.GpsSharingService
import kotlinx.coroutines.Dispatchers
import com.safewalk.watch.GuidanceStore
import com.safewalk.watch.SensorStreamRelay
import com.safewalk.watch.WatchConnectionManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MyActivity : BaseMainTabActivity() {
    override val layoutResource: Int = R.layout.activity_my
    override val selectedTab: MainTab = MainTab.MY

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        findViewById<Button>(R.id.my_login_button).setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
        }
        findViewById<Button>(R.id.my_guardian_button).setOnClickListener {
            startActivity(Intent(this, GuardianActivity::class.java))
        }
        findViewById<Button>(R.id.my_risk_area_admin_button).setOnClickListener {
            // 위험구역 관리는 제보 탭의 "위험구역" 메뉴에 있다. 여기서는 그 메뉴를 열기만 한다
            startActivity(
                com.safewalk.report.view.ReportActivity.intent(
                    this,
                    com.safewalk.report.view.ReportActivity.Tab.AREAS,
                ),
            )
        }
        // 설정은 기기에 저장되므로 로그인 없이도 연다 (웨어러블 SOS 알림 방식 등)
        findViewById<Button>(R.id.my_settings_button).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<Button>(R.id.my_logout_button).setOnClickListener {
            lifecycleScope.launch {
                FcmTokenManager.unregisterCurrent(this@MyActivity)
                EmergencyLocationService.stop(this@MyActivity)
                // 워치 연결을 해제해 두어야 다른 계정이 같은 워치를 바로 연결할 수 있다
                WatchConnectionManager.onLogout(this@MyActivity)
                SensorStreamRelay.stop(this@MyActivity)
                GuidanceStore.clear(this@MyActivity)
                com.safewalk.location.RouteDeviationMonitor.reset(this@MyActivity)
                com.safewalk.location.RiskZoneMonitor.reset(this@MyActivity)
                GpsSharingService.stop(this@MyActivity)
                val sessionId = getSharedPreferences("gps_sharing", MODE_PRIVATE).getString("sessionId", null)
                if (sessionId != null) {
                    withContext(Dispatchers.IO) {
                        runCatching { GpsSharingRepository(this@MyActivity).close(sessionId) }
                    }
                }
                TokenStore(this@MyActivity).clear()
                renderSession()
                startActivity(Intent(this@MyActivity, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            }
        }
        renderSession()
        findViewById<Button>(R.id.my_birth_date_button).setOnClickListener { editBirthDate() }
    }

    override fun onResume() {
        super.onResume()
        renderSession()
    }

    private fun renderSession() {
        val store = TokenStore(this)
        val loggedIn = store.isLoggedIn()
        findViewById<Button>(R.id.my_birth_date_button).visibility = if (loggedIn) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.my_login_button).visibility = if (loggedIn) View.GONE else View.VISIBLE
        findViewById<Button>(R.id.my_guardian_button).visibility = if (loggedIn) View.VISIBLE else View.GONE
        // 관리자(DB users.is_admin)에게만 보인다
        findViewById<Button>(R.id.my_risk_area_admin_button).visibility =
            if (loggedIn && store.isAdmin()) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.my_logout_button).visibility = if (loggedIn) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.my_user_title).text = if (loggedIn) store.email() else "비회원 사용자"
        findViewById<TextView>(R.id.my_user_subtitle).text = if (loggedIn) {
            "${if (store.userType() == "MINOR") "미성년 사용자" else "성인 사용자"} · 보호자 연결과 알림을 관리할 수 있어요."
        } else {
            "로그인하면 보호자 연결과 알림 설정을\n저장할 수 있어요."
        }
    }

    private fun editBirthDate() {
        val button = findViewById<Button>(R.id.my_birth_date_button)
        button.isEnabled = false
        lifecycleScope.launch {
            try {
                val user = withContext(Dispatchers.IO) { AuthenticatedApiClient(this@MyActivity).getObject("/api/users/me") }
                showBirthDatePicker(this@MyActivity, user.optString("birthDate")) { birthDate ->
                    lifecycleScope.launch {
                        try {
                            withContext(Dispatchers.IO) { RouteSafetyProfileRepository(this@MyActivity).updateBirthDate(birthDate) }
                            Toast.makeText(this@MyActivity, R.string.my_birth_date_saved, Toast.LENGTH_LONG).show()
                        } catch (error: Exception) {
                            Toast.makeText(this@MyActivity, error.message ?: getString(R.string.route_birth_date_save_failed), Toast.LENGTH_LONG).show()
                        }
                    }
                }
            } catch (error: Exception) {
                Toast.makeText(this@MyActivity, error.message ?: getString(R.string.route_birth_date_save_failed), Toast.LENGTH_LONG).show()
            } finally {
                button.isEnabled = true
            }
        }
    }
}
