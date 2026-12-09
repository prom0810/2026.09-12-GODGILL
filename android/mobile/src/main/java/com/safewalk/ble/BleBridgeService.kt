package com.safewalk.ble

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.safewalk.watch.Protocol
import com.safewalk.watch.SensorAlertCoordinator
import org.json.JSONObject

/**
 * M5StickS3(GODGILL-W) BLE 수신 -> 기존 워치 SOS 처리 흐름으로 전달.
 *
 * 기기 -> 폰 (EVT notify): "<단계>:<종류>:<번호>"  단계 PRE/CAN/FIRE, 종류 FALL/SOS
 * 폰 -> 기기 (CTL write):  "ACK:<번호>"  (FIRE 수신 확인)
 *
 * 연결 규칙은 워치와 같다.
 *  - SOS(수동)  : 바로 서버 SOS  -> SensorAlertCoordinator.onManualSos
 *  - FALL(자동) : 경로 안내 중에만 팝업/SOS -> SensorAlertCoordinator.onWatchEvent
 *                 (서버도 경로 안내 중 + 연결된 웨어러블이 있어야 FALL을 받는다)
 *
 * 시작: BleBridgeService.start(context)  (앱이 화면에 떠 있을 때, 블루투스 권한 허용 후)
 * 중지: BleBridgeService.stop(context)
 */
class BleBridgeService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var scanner: BluetoothLeScanner? = null
    private var gatt: BluetoothGatt? = null
    private var ctl: BluetoothGattCharacteristic? = null
    private var scanning = false
    private var stopped = false
    private var lastFireSeq = -1L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!hasBlePermissions(this)) {
            Log.w(TAG, "블루투스 권한이 없어 중지")
            stopSelf()
            return START_NOT_STICKY
        }
        stopped = false
        startScan()
        return START_STICKY
    }

    override fun onDestroy() {
        stopped = true
        main.removeCallbacksAndMessages(null)
        stopScan()
        closeGatt()
        super.onDestroy()
    }

    // ── 스캔 · 연결 ───────────────────────────────────────────────

    @SuppressLint("MissingPermission")
    private fun startScan() {
        if (stopped || scanning || gatt != null) return
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) {
            Log.w(TAG, "블루투스가 꺼져 있음, 5초 뒤 재시도")
            main.postDelayed({ startScan() }, RETRY_MS)
            return
        }
        scanner = adapter.bluetoothLeScanner
        val filter = ScanFilter.Builder().setDeviceName(BleConstants.DEVICE_NAME).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanning = true
        scanner?.startScan(listOf(filter), settings, scanCallback)
        Log.i(TAG, "스캔 시작")
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        if (!scanning) return
        runCatching { scanner?.stopScan(scanCallback) }
        scanning = false
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (gatt != null) return
            stopScan()
            connect(result.device)
        }

        override fun onScanFailed(errorCode: Int) {
            scanning = false
            Log.w(TAG, "스캔 실패: $errorCode")
            main.postDelayed({ startScan() }, RETRY_MS)
        }
    }

    @SuppressLint("MissingPermission")
    private fun connect(device: BluetoothDevice) {
        Log.i(TAG, "연결 시도: ${device.address}")
        gatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        runCatching { gatt?.close() }
        gatt = null
        ctl = null
    }

    private fun reconnectLater() {
        closeGatt()
        if (!stopped) main.postDelayed({ startScan() }, RETRY_MS)
    }

    // ── GATT ──────────────────────────────────────────────────────

    private val gattCallback = object : BluetoothGattCallback() {

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                g.discoverServices()
            } else {
                Log.i(TAG, "연결 끊김 (status=$status)")
                main.post { reconnectLater() }
            }
        }

        @SuppressLint("MissingPermission")
        @Suppress("DEPRECATION")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val service = g.getService(BleConstants.SVC_UUID)
            val evt = service?.getCharacteristic(BleConstants.EVT_UUID)
            ctl = service?.getCharacteristic(BleConstants.CTL_UUID)
            if (evt == null || ctl == null) {
                Log.w(TAG, "GODGILL 서비스를 찾지 못함")
                main.post { reconnectLater() }
                return
            }
            g.setCharacteristicNotification(evt, true)
            val cccd = evt.getDescriptor(CCCD_UUID)
            if (cccd != null) {
                cccd.value = android.bluetooth.BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                g.writeDescriptor(cccd)
            }
            Log.i(TAG, "알림 구독 완료")
        }

        // Android 12 이하
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            handleMessage(c.value ?: return)
        }

        // Android 13 이상
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            handleMessage(value)
        }
    }

    // ── 메시지 처리 ───────────────────────────────────────────────

    private fun handleMessage(bytes: ByteArray) {
        val text = String(bytes, Charsets.UTF_8).trim()
        val parts = text.split(":")
        if (parts.size != 3) return
        val phase = parts[0]
        val kind = parts[1]
        val seq = parts[2].toLongOrNull() ?: return
        Log.i(TAG, "수신: $text")

        when {
            kind == "SOS" && phase == "FIRE" -> {
                ack(seq)
                if (seq != lastFireSeq) {
                    lastFireSeq = seq
                    SensorAlertCoordinator.onManualSos(applicationContext, seq)
                }
            }
            // 시연용: 낙상 확정을 SOS로 처리한다 (서버가 FALL을 경로 안내 중 + 등록된 워치에서만 받기 때문)
            kind == "FALL" && FALL_AS_SOS -> {
                if (phase == "FIRE") {
                    ack(seq)
                    if (seq != lastFireSeq) {
                        lastFireSeq = seq
                        SensorAlertCoordinator.onManualSos(applicationContext, seq)
                    }
                }
            }
            kind == "FALL" -> {
                val outcome = when (phase) {
                    "PRE" -> "PENDING"
                    "CAN" -> "CANCELLED"
                    "FIRE" -> "CONFIRMED"
                    else -> return
                }
                if (phase == "FIRE") {
                    ack(seq)
                    if (seq == lastFireSeq) return
                    lastFireSeq = seq
                }
                val json = JSONObject()
                    .put("type", Protocol.TYPE_FALL)
                    .put("auto", true)
                    .put("timeMs", seq)          // PRE/CAN/FIRE를 같은 사건으로 묶는 키
                    .put("seconds", 10)
                    .put("outcome", outcome)
                SensorAlertCoordinator.onWatchEvent(applicationContext, json)
            }
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun ack(seq: Long) {
        val g = gatt ?: return
        val c = ctl ?: return
        c.value = "ACK:$seq".toByteArray(Charsets.UTF_8)
        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        g.writeCharacteristic(c)
    }

    // ── 포그라운드 알림 ───────────────────────────────────────────

    private fun startForegroundNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "웨어러블 연결", NotificationManager.IMPORTANCE_MIN)
            )
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("웨어러블 연결 중")
            .setContentText("갓길 웨어러블(GODGILL-W)과 연결을 유지합니다")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "BleBridge"
        /** true: 낙상 확정을 일반 SOS로 보낸다(시연용). false: 경로 안내 중 + 등록된 워치 조건의 FALL 흐름 */
        private const val FALL_AS_SOS = true
        private const val CHANNEL_ID = "safewalk_ble"
        private const val NOTIFICATION_ID = 2301     // 2001·2101·2102·2201과 겹치지 않게
        private const val RETRY_MS = 3_000L
        private val CCCD_UUID = java.util.UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        /** 런타임에 요청해야 하는 블루투스 권한 */
        fun requiredPermissions(): Array<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }

        fun hasBlePermissions(context: Context): Boolean = requiredPermissions().all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

        fun start(context: Context) {
            if (!hasBlePermissions(context)) return
            ContextCompat.startForegroundService(context, Intent(context, BleBridgeService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BleBridgeService::class.java))
        }
    }
}
