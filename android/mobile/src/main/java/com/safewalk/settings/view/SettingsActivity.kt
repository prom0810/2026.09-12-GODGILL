package com.safewalk.settings.view

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.RadioGroup
import androidx.activity.ComponentActivity
import com.safewalk.R
import com.safewalk.settings.SosAlertPlayer
import com.safewalk.settings.SosAlertSettings

/** 마이페이지 > 설정. 웨어러블·워치 SOS 수신 시 폰 알림 방식(알람/진동)을 고른다. 로그인 없이도 쓸 수 있다 */
class SettingsActivity : ComponentActivity() {

    private lateinit var modeGroup: RadioGroup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<View>(R.id.settings_back).setOnClickListener { finish() }

        modeGroup = findViewById(R.id.settings_sos_alert_mode)
        modeGroup.check(
            when (SosAlertSettings.mode(this)) {
                SosAlertSettings.Mode.ALARM -> R.id.settings_sos_alert_alarm
                SosAlertSettings.Mode.VIBRATION -> R.id.settings_sos_alert_vibration
            }
        )
        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            selectedMode(checkedId)?.let { SosAlertSettings.setMode(this, it) }
        }
        findViewById<Button>(R.id.settings_sos_alert_preview).setOnClickListener {
            selectedMode(modeGroup.checkedRadioButtonId)?.let { SosAlertPlayer.preview(this, it) }
        }
    }

    override fun onPause() {
        super.onPause()
        SosAlertPlayer.stop()   // 미리 확인 중에 화면을 벗어나면 멈춘다
    }

    private fun selectedMode(checkedId: Int): SosAlertSettings.Mode? = when (checkedId) {
        R.id.settings_sos_alert_alarm -> SosAlertSettings.Mode.ALARM
        R.id.settings_sos_alert_vibration -> SosAlertSettings.Mode.VIBRATION
        else -> null
    }
}
