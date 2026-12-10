package com.safewalk.settings

import android.content.Context

/**
 * 웨어러블(M5StickS3 BLE)·워치에서 SOS 신호를 받았을 때 폰이 사용자에게 알리는 방식.
 * 기기마다 저장한다 (로그아웃해도 유지). 설정 화면: [com.safewalk.settings.view.SettingsActivity]
 */
object SosAlertSettings {

    enum class Mode {
        /** 알람 소리 (알람 볼륨, 무음 모드에서도 울림) */
        ALARM,
        /** 진동만 */
        VIBRATION,
    }

    val DEFAULT = Mode.ALARM

    private const val PREFS = "sos_alert_settings"
    private const val KEY_MODE = "wearable_sos_alert_mode"

    fun mode(context: Context): Mode {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, null)
        return Mode.values().firstOrNull { it.name == saved } ?: DEFAULT
    }

    fun setMode(context: Context, mode: Mode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MODE, mode.name).apply()
    }
}
