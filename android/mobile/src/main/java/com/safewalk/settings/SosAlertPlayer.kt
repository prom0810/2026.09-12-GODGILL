package com.safewalk.settings

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

/**
 * 웨어러블·워치에서 SOS 신호를 받았을 때 폰에서 알람 소리 또는 진동을 낸다 ([SosAlertSettings]에 따라).
 *
 * - 알람: 시스템 기본 알람음을 알람 스트림(USAGE_ALARM)으로 반복 재생. 재생할 수 없으면 진동으로 대신한다.
 * - 진동: 0.8초 진동 / 0.4초 쉼 반복 (USAGE_ALARM).
 * - [DEFAULT_DURATION_MS] 뒤 자동으로 멈춘다. SOS 화면(EmergencyMapActivity)을 열거나 결과 화면을 닫아도 멈춘다.
 *
 * 어느 스레드에서 불러도 된다 (내부는 메인 스레드에서 처리).
 */
object SosAlertPlayer {

    const val DEFAULT_DURATION_MS = 10_000L
    private const val TAG = "SosAlertPlayer"
    /** 대기 0 → 진동 0.8초 → 쉼 0.4초 → 진동 0.8초 → 쉼 0.4초, index 1부터 반복 */
    private val PATTERN = longArrayOf(0, 800, 400, 800, 400)

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private val stopTask = Runnable { stopNow() }

    /** 저장된 설정 방식으로 재생 */
    fun play(context: Context, durationMs: Long = DEFAULT_DURATION_MS) {
        val app = context.applicationContext
        main.post { start(app, SosAlertSettings.mode(app), durationMs) }
    }

    /** 설정 화면 "미리 확인"용: 지정한 방식으로 재생 */
    fun preview(context: Context, mode: SosAlertSettings.Mode, durationMs: Long = 3_000L) {
        val app = context.applicationContext
        main.post { start(app, mode, durationMs) }
    }

    fun stop() {
        main.post { stopNow() }
    }

    private fun start(app: Context, mode: SosAlertSettings.Mode, durationMs: Long) {
        stopNow()
        val ok = when (mode) {
            SosAlertSettings.Mode.ALARM -> playSound(app) || vibrate(app)
            SosAlertSettings.Mode.VIBRATION -> vibrate(app)
        }
        if (ok) main.postDelayed(stopTask, durationMs)
    }

    private fun playSound(app: Context): Boolean {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        // 알람음이 지정되지 않은 기기도 있어 벨소리·알림음 순으로 대신한다
        val uris = listOf(RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_RINGTONE, RingtoneManager.TYPE_NOTIFICATION)
            .mapNotNull { RingtoneManager.getDefaultUri(it) }
        for (uri in uris) {
            val mp = MediaPlayer()
            val started = runCatching {
                mp.setAudioAttributes(attributes)
                mp.setDataSource(app, uri)
                mp.isLooping = true
                mp.prepare()
                mp.start()
            }.onFailure { Log.w(TAG, "알람음 재생 실패: $uri", it) }.isSuccess
            if (started) {
                player = mp
                return true
            }
            mp.release()
        }
        return false
    }

    @Suppress("DEPRECATION")   // API 26~32 진동 호출·VIBRATOR_SERVICE
    private fun vibrate(app: Context): Boolean {
        val v: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
            app.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        if (v == null || !v.hasVibrator()) return false
        return runCatching {
            when {
                Build.VERSION.SDK_INT >= 33 -> v.vibrate(
                    VibrationEffect.createWaveform(PATTERN, 1),
                    VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM),
                )
                Build.VERSION.SDK_INT >= 26 -> v.vibrate(
                    VibrationEffect.createWaveform(PATTERN, 1),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
                )
                else -> v.vibrate(PATTERN, 1)
            }
            vibrator = v
        }.onFailure { Log.w(TAG, "진동 실패", it) }.isSuccess
    }

    private fun stopNow() {
        main.removeCallbacks(stopTask)
        player?.let {
            runCatching { it.stop() }
            it.release()
        }
        player = null
        vibrator?.let { runCatching { it.cancel() } }
        vibrator = null
    }
}
