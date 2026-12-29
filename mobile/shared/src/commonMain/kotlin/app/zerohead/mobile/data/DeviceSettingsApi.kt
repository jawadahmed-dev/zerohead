package app.zerohead.mobile.data

import app.zerohead.mobile.model.ConnectStatus
import app.zerohead.mobile.model.PairedDevice
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.put

val Computer.deviceSettings get() = DeviceSettingsApi(this)

class DeviceSettingsApi internal constructor(private val computer: Computer) {
    suspend fun status(): ConnectStatus = computer.read("connect.status").field("status")

    suspend fun paired(): List<PairedDevice> = computer.read("devices.list").field("devices")

    suspend fun refuse(id: String) {
        computer.change("connect.refuse") { put("connect_device_id", id) }
    }

    suspend fun allow(id: String) {
        computer.change("connect.allow") { put("connect_device_id", id) }
    }

    suspend fun remove(id: String) {
        computer.change("connect.remove_device") { put("connect_device_id", id) }
    }

    suspend fun revoke(id: String) {
        computer.change("devices.revoke") { put("device_id", id) }
    }
}

object DeviceSettingsChanges {
    fun connected(event: ServerEvent) = event.name == "connect.changed"
}
