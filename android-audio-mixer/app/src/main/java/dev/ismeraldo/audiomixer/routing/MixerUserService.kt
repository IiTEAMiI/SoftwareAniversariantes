package dev.ismeraldo.audiomixer.routing

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Process
import android.system.Os
import androidx.annotation.Keep
import dev.ismeraldo.audiomixer.IMixerUserService

/**
 * Runs inside the Shizuku user-service process. That process is UID 2000 when Shizuku
 * was started from wireless debugging or adb, and UID 0 when Shizuku was started as root.
 * UID 0 is refused. Hidden audio policy calls happen here, never in the app UID.
 */
class MixerUserService : IMixerUserService.Stub {
    private var appContext: Context? = null

    constructor()

    @Keep
    constructor(context: Context) {
        appContext = context
    }

    init {
        exemptHiddenApis()
    }

    override fun destroy() {
        System.exit(0)
    }

    override fun probe(): String = try {
        val context = contextOrNull() ?: return failReply("NO_CONTEXT", "sem Context")
        val uid = Os.getuid()
        val permission = combinePermission(
            selfPermissionGranted(context, uid),
            packagePermissionGranted(context),
        )
        val token = when (permission) {
            true -> "granted"
            false -> "denied"
            null -> "unknown"
        }
        okReply("uid=$uid permission=$token")
    } catch (error: Throwable) {
        failReply("UNKNOWN", rootMessage(error))
    }

    override fun applyRoutes(
        packages: Array<out String>,
        deviceTypes: IntArray,
        deviceAddresses: Array<out String>,
        deviceIds: IntArray,
    ): String = try {
        doApply(packages, deviceTypes, deviceAddresses, deviceIds)
    } catch (error: Throwable) {
        failReply("BUILD_FAILED", rootMessage(error))
    }

    override fun playbackSnapshot(): String = try {
        snapshotPlayback()
    } catch (error: Throwable) {
        failReply("BUILD_FAILED", rootMessage(error))
    }

    private fun doApply(
        packages: Array<out String>,
        deviceTypes: IntArray,
        deviceAddresses: Array<out String>,
        deviceIds: IntArray,
    ): String {
        if (packages.size != deviceTypes.size ||
            packages.size != deviceAddresses.size ||
            packages.size != deviceIds.size
        ) {
            return failReply("BUILD_FAILED", "listas de rota com tamanhos diferentes")
        }
        val context = contextOrNull() ?: return failReply("NO_CONTEXT", "sem Context")
        val uid = Os.getuid()
        val permission = combinePermission(
            selfPermissionGranted(context, uid),
            packagePermissionGranted(context),
        )
        when (classifyShell(uid, permission)) {
            ShellIdentity.ROOT -> return failReply("ROOT_REFUSED", "uid=0")
            ShellIdentity.NOT_SHELL -> return failReply("NOT_SHELL_UID", "uid=$uid")
            ShellIdentity.UNVERIFIED -> return failReply("PERMISSION_UNVERIFIED")
            ShellIdentity.LACKS_PERMISSION -> return failPermissionAndClear(context)
            ShellIdentity.GRANTED -> Unit
        }
        val router = router(context)
        if (packages.isEmpty()) {
            val error = router.clear()
            return if (error == null) okReply("registered=0") else failReply("REGISTRATION_REJECTED", error)
        }
        val specs = packages.mapIndexed { index, packageName ->
            RouteSpec(packageName, deviceTypes[index], deviceAddresses[index], deviceIds[index])
        }
        return when (val result = router.replace(specs)) {
            is PolicyCall.Ok -> okReply("registered=${result.count}")
            is PolicyCall.Failed ->
                if (result.code == "SHELL_LACKS_MODIFY_AUDIO_ROUTING") {
                    failPermissionAndClear(context, result.detail)
                } else {
                    failReply(result.code, result.detail)
                }
        }
    }

    private fun failPermissionAndClear(context: Context, priorDetail: String? = null): String {
        val cleanup = try {
            router(context).clear()
        } catch (error: Throwable) {
            rootMessage(error)
        }
        val detail = when {
            cleanup != null -> "still-registered $cleanup"
            !priorDetail.isNullOrBlank() -> priorDetail
            else -> null
        }
        return failReply("SHELL_LACKS_MODIFY_AUDIO_ROUTING", detail)
    }

    private fun snapshotPlayback(): String {
        val context = contextOrNull() ?: return failReply("NO_CONTEXT", "sem Context")
        val uid = Os.getuid()
        val permission = combinePermission(
            selfPermissionGranted(context, uid),
            packagePermissionGranted(context),
        )
        when (classifyShell(uid, permission)) {
            ShellIdentity.ROOT -> return failReply("ROOT_REFUSED", "uid=0")
            ShellIdentity.NOT_SHELL -> return failReply("NOT_SHELL_UID", "uid=$uid")
            ShellIdentity.UNVERIFIED -> return failReply("PERMISSION_UNVERIFIED")
            ShellIdentity.LACKS_PERMISSION -> return failReply("SHELL_LACKS_MODIFY_AUDIO_ROUTING")
            ShellIdentity.GRANTED -> Unit
        }
        val audioManager = context.getSystemService(AudioManager::class.java)
            ?: return failReply("NO_AUDIO_MANAGER", "AudioManager nulo")
        val configClass = Class.forName("android.media.AudioPlaybackConfiguration")
        val uidMethod = try {
            configClass.getMethod("getClientUid")
        } catch (error: Throwable) {
            return failReply("BUILD_FAILED", rootMessage(error))
        }
        val stateMethod = try {
            configClass.getMethod("getPlayerState")
        } catch (_: Throwable) {
            null
        }
        val started = readStaticIntOrNull(configClass.name, "PLAYER_STATE_STARTED")
        val configs: List<AudioPlaybackConfiguration> = audioManager.activePlaybackConfigurations
        val lines = mutableListOf<String>()
        var appPlayers = 0
        for (config in configs) {
            val clientUid = uidMethod.invoke(config) as? Int ?: continue
            if (clientUid < 10_000) continue
            appPlayers += 1
            val state = stateMethod?.invoke(config) as? Int
            val playing = if (started != null && state == started) "1" else "0"
            val usage = config.audioAttributes.usage
            val packages = context.packageManager.getPackagesForUid(clientUid)?.toList().orEmpty()
            if (packages.isEmpty()) {
                lines += "$clientUid\t$playing\t$usage\t\tUID $clientUid"
            } else {
                for (packageName in packages) {
                    val label = applicationLabel(context, packageName)
                    lines += "$clientUid\t$playing\t$usage\t$packageName\t$label"
                }
            }
        }
        if (configs.isNotEmpty() && appPlayers == 0) {
            return "OK ANONYMIZED ${configs.size}"
        }
        return buildString {
            append("OK PRIVILEGED")
            if (lines.isNotEmpty()) {
                append('\n')
                append(lines.joinToString("\n"))
            }
        }
    }

    private fun applicationLabel(context: Context, packageName: String): String = try {
        val info = context.packageManager.getApplicationInfo(packageName, 0)
        context.packageManager.getApplicationLabel(info).toString()
            .replace('\t', ' ')
            .replace('\n', ' ')
    } catch (_: PackageManager.NameNotFoundException) {
        packageName
    }

    private fun selfPermissionGranted(context: Context, uid: Int): Boolean? = try {
        context.checkPermission(MODIFY_AUDIO_ROUTING, Process.myPid(), uid) ==
            PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        null
    }

    private fun packagePermissionGranted(context: Context): Boolean? = try {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(
            "com.android.shell",
            PackageManager.GET_PERMISSIONS,
        )
        val names = info.requestedPermissions ?: return false
        val flags = info.requestedPermissionsFlags ?: return false
        val index = names.indexOf(MODIFY_AUDIO_ROUTING)
        if (index < 0) {
            false
        } else {
            (flags[index] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: Throwable) {
        null
    }

    private var router: AudioPolicyReflect? = null

    private fun router(context: Context): AudioPolicyReflect {
        router?.let { return it }
        return AudioPolicyReflect(context).also { router = it }
    }

    private fun contextOrNull(): Context? {
        appContext?.let { return it }
        val found = try {
            val thread = Class.forName("android.app.ActivityThread")
            thread.getMethod("currentApplication").invoke(null) as? Context
        } catch (_: Throwable) {
            null
        }
        if (found != null) appContext = found
        return found
    }

    private companion object {
        const val MODIFY_AUDIO_ROUTING = "android.permission.MODIFY_AUDIO_ROUTING"
    }
}
