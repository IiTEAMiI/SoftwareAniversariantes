package dev.ismeraldo.audiomixer.ui

import dev.ismeraldo.audiomixer.model.DeviceKey
import dev.ismeraldo.audiomixer.model.SavedRoute
import dev.ismeraldo.audiomixer.routing.PlayingApp

data class AppRowUi(
    val packageName: String,
    val label: String,
    val playing: Boolean,
    val saved: DeviceKey?,
    val registered: DeviceKey?,
    val savedInStore: Boolean,
)

fun buildRows(
    saved: List<SavedRoute>,
    playing: List<PlayingApp>,
    registered: Map<String, DeviceKey>,
): List<AppRowUi> {
    val savedByPackage = saved.associateBy { it.packageName }
    val playingByPackage = playing
        .filter { it.packageName.isNotEmpty() }
        .groupBy { it.packageName }
    val names = (savedByPackage.keys + playingByPackage.keys + registered.keys).distinct()
    return names.map { packageName ->
        val active = playingByPackage[packageName].orEmpty()
        AppRowUi(
            packageName = packageName,
            label = active.firstOrNull()?.label?.ifBlank { packageName } ?: packageName,
            playing = active.any { it.playing },
            saved = savedByPackage[packageName]?.device,
            registered = registered[packageName],
            savedInStore = savedByPackage.containsKey(packageName),
        )
    }.sortedWith(
        compareByDescending<AppRowUi> { it.playing }.thenBy { it.label.lowercase() },
    )
}

fun rowChip(row: AppRowUi): String = when {
    row.saved != null && row.registered != null && row.saved.sameEndpoint(row.registered) -> "Registrada"
    row.saved != null -> "Não registrada"
    row.registered != null -> "Registrada"
    else -> "Sistema"
}

fun rowStatus(row: AppRowUi, deviceLabel: (DeviceKey) -> String): String {
    val saved = row.saved
    val registered = row.registered
    return when {
        saved == null && registered == null ->
            "Sem mix. Este aplicativo segue a saída do sistema."
        saved != null && registered != null && saved.sameEndpoint(registered) ->
            "Política registrada. O HAL pode recusar o dispositivo."
        saved != null && registered != null ->
            "A preferência mudou, mas a política ainda aponta para ${deviceLabel(registered)}."
        saved == null && registered != null ->
            "A política ainda aponta para ${deviceLabel(registered)}."
        else ->
            "Preferência salva. A AudioPolicy não registrou este mix."
    }
}
