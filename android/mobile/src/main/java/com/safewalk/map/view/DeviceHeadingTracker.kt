package com.safewalk.map.view

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.view.Surface

/** 화면 위쪽이 향하는 진북 방위각. 화면을 보고 있을 때만 센서를 구독한다. */
internal class DeviceHeadingTracker(
    context: Context,
    private val displayRotation: () -> Int,
    private val onHeadingChanged: (Float?) -> Unit,
) : SensorEventListener {
    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: sensorManager.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
    private val rotationMatrix = FloatArray(9)
    private val screenMatrix = FloatArray(9)
    private val orientation = FloatArray(3)
    private var magneticHeading: Float? = null
    private var declination = 0f
    private var listening = false

    fun start() {
        if (listening) return
        magneticHeading = null
        onHeadingChanged(null)
        rotationSensor?.let {
            listening = sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
        listening = false
        magneticHeading = null
        onHeadingChanged(null)
    }

    fun updateLocation(location: Location) {
        declination = GeomagneticField(
            location.latitude.toFloat(), location.longitude.toFloat(),
            location.altitude.toFloat(), System.currentTimeMillis(),
        ).declination
        publishHeading()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!listening) return
        if (event.accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE) {
            magneticHeading = null
            onHeadingChanged(null)
            return
        }
        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        val (axisX, axisY) = when (displayRotation()) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        if (!SensorManager.remapCoordinateSystem(rotationMatrix, axisX, axisY, screenMatrix)) return
        SensorManager.getOrientation(screenMatrix, orientation)
        magneticHeading = Math.toDegrees(orientation[0].toDouble()).toFloat()
        publishHeading()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE) {
            magneticHeading = null
            onHeadingChanged(null)
        }
    }

    private fun publishHeading() {
        magneticHeading?.let { onHeadingChanged((it + declination + 360f) % 360f) }
    }
}
