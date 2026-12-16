package dev.ismeraldo.audiomixer.data

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import dev.ismeraldo.audiomixer.model.DeviceKey

data class OutputDevice(
    val key: DeviceKey,
    val label: String,
)

object DeviceInventory {
    private val supportedTypes = setOf(
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_HEARING_AID,
    )

    fun list(audioManager: AudioManager): List<OutputDevice> {
        val seen = LinkedHashMap<String, AudioDeviceInfo>()
        for (device in audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (!device.isSink || device.type !in supportedTypes) continue
            val identity = if (device.address.isNotEmpty()) {
                "${device.type}|${device.address}"
            } else {
                "${device.type}|id:${device.id}"
            }
            seen.putIfAbsent(identity, device)
        }
        return seen.values.map { device ->
            OutputDevice(
                key = DeviceKey(device.type, device.address, device.id),
                label = label(device),
            )
        }
    }

    fun label(device: AudioDeviceInfo): String {
        val kind = when (device.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Alto-falante"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headset com fio"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Fone com fio"
            AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
            AudioDeviceInfo.TYPE_USB_HEADSET -> "Headset USB"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO (voz)"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE"
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Alto-falante Bluetooth LE"
            AudioDeviceInfo.TYPE_HEARING_AID -> "Aparelho auditivo"
            else -> "Saída ${device.type}"
        }
        val product = device.productName?.toString()?.trim()?.takeIf { name ->
            name.isNotEmpty() &&
                !name.equals(Build.MODEL, ignoreCase = true) &&
                !name.equals(Build.DEVICE, ignoreCase = true)
        }
        return if (product == null) kind else "$kind · $product"
    }
}
