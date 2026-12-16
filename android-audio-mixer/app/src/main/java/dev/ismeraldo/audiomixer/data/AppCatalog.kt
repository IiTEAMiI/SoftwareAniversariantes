package dev.ismeraldo.audiomixer.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

data class LaunchableApp(
    val packageName: String,
    val label: String,
)

object AppCatalog {
    fun launchable(context: Context): List<LaunchableApp> {
        val manager = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return manager.queryIntentActivities(intent, 0)
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != context.packageName }
            .map { packageName ->
                LaunchableApp(packageName, labelOf(manager, packageName))
            }
            .sortedBy { it.label.lowercase() }
    }

    fun labelOf(manager: PackageManager, packageName: String): String = try {
        val info = manager.getApplicationInfo(packageName, 0)
        manager.getApplicationLabel(info).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        packageName
    }
}
