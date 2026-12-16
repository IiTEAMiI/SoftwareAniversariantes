package dev.ismeraldo.audiomixer.model

data class DeviceKey(
    val type: Int,
    val address: String,
    val id: Int,
) {
    fun sameEndpoint(other: DeviceKey): Boolean {
        if (type != other.type) return false
        return if (address.isNotEmpty() || other.address.isNotEmpty()) {
            address == other.address
        } else {
            id == other.id
        }
    }
}

data class SavedRoute(
    val packageName: String,
    val device: DeviceKey?,
)

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
    ;

    fun next(): ThemeMode = when (this) {
        SYSTEM -> LIGHT
        LIGHT -> DARK
        DARK -> SYSTEM
    }

    companion object {
        fun fromStored(raw: String?): ThemeMode =
            entries.firstOrNull { it.name == raw } ?: SYSTEM
    }
}

enum class ShizukuGate {
    UNKNOWN,
    NOT_INSTALLED,
    NOT_RUNNING,
    NOT_AUTHORIZED,
    TOO_OLD,
    READY,
}
