package com.safewalk.ble

import java.util.UUID

object BleConstants {
    const val DEVICE_NAME = "GODGILL-W"
    val SVC_UUID: UUID = UUID.fromString("6f3a0001-6b1d-4c1e-9a3b-5a1d6e0a0001")
    val EVT_UUID: UUID = UUID.fromString("6f3a0002-6b1d-4c1e-9a3b-5a1d6e0a0001")
    val CTL_UUID: UUID = UUID.fromString("6f3a0003-6b1d-4c1e-9a3b-5a1d6e0a0001")
}
