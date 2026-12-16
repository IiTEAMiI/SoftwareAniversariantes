package dev.ismeraldo.audiomixer.routing

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Looper
import java.lang.reflect.InvocationTargetException

data class RouteSpec(
    val packageName: String,
    val type: Int,
    val address: String,
    val id: Int,
)

sealed class PolicyCall {
    data class Ok(val count: Int) : PolicyCall()
    data class Failed(val code: String, val detail: String?) : PolicyCall()
}

/**
 * Builds and registers an AudioPolicy from the shell process.
 * Each mix is ROUTE_FLAG_RENDER + RULE_MATCH_UID + setDevice.
 * ROUTE_FLAG_LOOP_BACK is never set. Nothing is captured or played back.
 */
class AudioPolicyReflect(private val context: Context) {
    private val audioManager: AudioManager = context.getSystemService(AudioManager::class.java)
        ?: throw PolicyException("NO_AUDIO_MANAGER", "AudioManager nulo")

    private var policy: Any? = null

    fun replace(specs: List<RouteSpec>): PolicyCall {
        val mixes = try {
            buildMixes(specs)
        } catch (error: PolicyException) {
            return PolicyCall.Failed(error.code, error.message)
        } catch (error: Throwable) {
            return PolicyCall.Failed("BUILD_FAILED", rootMessage(error))
        }
        val newPolicy = try {
            buildPolicy(mixes)
        } catch (error: PolicyException) {
            return PolicyCall.Failed(error.code, error.message)
        } catch (error: Throwable) {
            return PolicyCall.Failed("BUILD_FAILED", rootMessage(error))
        }
        try {
            val outcome = registerPolicy(newPolicy)
            if (!outcome.success) {
                return PolicyCall.Failed("REGISTRATION_REJECTED", outcome.detail)
            }
        } catch (error: Throwable) {
            val message = rootMessage(error)
            val code = if (looksLikePermissionDenial(message)) {
                "SHELL_LACKS_MODIFY_AUDIO_ROUTING"
            } else {
                "REGISTRATION_REJECTED"
            }
            return PolicyCall.Failed(code, message)
        }
        val previous = policy
        policy = newPolicy
        if (previous != null && previous !== newPolicy) {
            try {
                unregister(previous)
            } catch (_: Throwable) {
                // The new policy is the one that registered. The old callback may already be dead.
            }
        }
        return PolicyCall.Ok(specs.size)
    }

    /** @return null when nothing remains registered, or the error text when unregister throws. */
    fun clear(): String? {
        val current = policy ?: return null
        return try {
            unregister(current)
            policy = null
            null
        } catch (error: Throwable) {
            rootMessage(error)
        }
    }

    private fun buildMixes(specs: List<RouteSpec>): List<Any> {
        val resolved = specs.map { spec -> resolve(spec) }
        val conflicting = resolved.groupBy { it.uid }.values.firstOrNull { group ->
            val first = group.first()
            group.any { it.type != first.type || it.address != first.address }
        }
        if (conflicting != null) {
            throw PolicyException(
                "SHARED_UID",
                "uid=${conflicting.first().uid} " + conflicting.joinToString { it.packageName },
            )
        }
        return resolved.groupBy { it.uid }.values.map { group -> buildMix(group.first()) }
    }

    private fun resolve(spec: RouteSpec): ResolvedRoute {
        val uid = try {
            context.packageManager.getPackageUid(spec.packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            throw PolicyException("PACKAGE_NOT_FOUND", spec.packageName)
        }
        val device = findDevice(spec.type, spec.address, spec.id)
            ?: throw PolicyException(
                "DEVICE_NOT_FOUND",
                "${spec.packageName} type=${spec.type} address=${spec.address}",
            )
        return ResolvedRoute(spec.packageName, uid, device.type, device.address, device)
    }

    private fun findDevice(type: Int, address: String, id: Int): AudioDeviceInfo? {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        if (address.isNotEmpty()) {
            outputs.firstOrNull { it.type == type && it.address == address }?.let { return it }
        }
        outputs.firstOrNull { it.type == type && it.id == id }?.let { return it }
        if (address.isEmpty()) {
            val sameType = outputs.filter { it.type == type }
            if (sameType.size == 1) return sameType.first()
        }
        return null
    }

    private fun buildMix(route: ResolvedRoute): Any {
        val renderFlag = requiredFlag("android.media.audiopolicy.AudioMix", "ROUTE_FLAG_RENDER", 0x1)
        requiredFlag("android.media.audiopolicy.AudioMix", "ROUTE_FLAG_LOOP_BACK", 0x2)
        val uidRule = requiredFlag("android.media.audiopolicy.AudioMixingRule", "RULE_MATCH_UID", 0x4)

        val ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val ruleBuilder = ruleClass.getConstructor().newInstance()
        val setRole = ruleBuilder.javaClass.methods.firstOrNull {
            it.name == "setTargetMixRole" && it.parameterTypes.size == 1
        }
        if (setRole != null) {
            val role = readStaticIntOrNull(
                "android.media.audiopolicy.AudioMixingRule",
                "MIX_ROLE_PLAYERS",
            ) ?: 0
            invoke(ruleBuilder, setRole, role)
        }
        val addRule = ruleClass.getMethod(
            "addMixRule",
            Int::class.javaPrimitiveType,
            Any::class.java,
        )
        invoke(ruleBuilder, addRule, uidRule, Integer.valueOf(route.uid))
        val rule = invoke(ruleBuilder, ruleClass.getMethod("build"))
            ?: throw PolicyException("BUILD_FAILED", "AudioMixingRule.build devolveu null")

        val mixClass = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val mixBuilder = mixClass.getConstructor(rule.javaClass).newInstance(rule)
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(48_000)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        invoke(mixBuilder, mixClass.getMethod("setFormat", AudioFormat::class.java), format)
        invoke(
            mixBuilder,
            mixClass.getMethod("setRouteFlags", Int::class.javaPrimitiveType),
            renderFlag,
        )
        invoke(
            mixBuilder,
            mixClass.getMethod("setDevice", AudioDeviceInfo::class.java),
            route.device,
        )
        return invoke(mixBuilder, mixClass.getMethod("build"))
            ?: throw PolicyException("BUILD_FAILED", "AudioMix.build devolveu null")
    }

    private fun buildPolicy(mixes: List<Any>): Any {
        val builderClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val builder = builderClass.getConstructor(Context::class.java).newInstance(context)
        Looper.getMainLooper()?.let { looper ->
            invoke(builder, builderClass.getMethod("setLooper", Looper::class.java), looper)
        }
        for (mix in mixes) {
            val addMix = builderClass.methods.first { method ->
                method.name == "addMix" && method.parameterTypes.size == 1
            }
            invoke(builder, addMix, mix)
        }
        return invoke(builder, builderClass.getMethod("build"))
            ?: throw PolicyException("BUILD_FAILED", "AudioPolicy.build devolveu null")
    }

    private fun registerPolicy(policy: Any): RegisterOutcome {
        val method = audioManager.javaClass.methods.firstOrNull { candidate ->
            candidate.name == "registerAudioPolicy" &&
                candidate.parameterTypes.size == 1 &&
                candidate.parameterTypes[0].isAssignableFrom(policy.javaClass)
        } ?: return RegisterOutcome(
            false,
            "AudioManager.registerAudioPolicy não existe nesta imagem",
        )
        val result = invoke(audioManager, method, policy)
        val registration = try {
            policy.javaClass.getMethod("getRegistration").invoke(policy) as? String
        } catch (_: Throwable) {
            null
        }
        val status = try {
            policy.javaClass.getMethod("getStatus").invoke(policy) as? Int
        } catch (_: Throwable) {
            null
        }
        val registeredConst = readStaticIntOrNull(policy.javaClass.name, "POLICY_STATUS_REGISTERED")
        val codeOk = (result == null && method.returnType == Void.TYPE) || (result is Int && result == 0)
        val statusOk = when {
            registeredConst != null && status != null -> status == registeredConst
            !registration.isNullOrEmpty() -> true
            else -> false
        }
        if (codeOk && statusOk) return RegisterOutcome(true, registration ?: "ok")
        return RegisterOutcome(
            false,
            "registerAudioPolicy devolveu ${result ?: "null"}; status=$status; registration=$registration",
        )
    }

    private fun unregister(policy: Any) {
        val method = audioManager.javaClass.methods.firstOrNull { candidate ->
            candidate.name == "unregisterAudioPolicy" && candidate.parameterTypes.size == 1
        } ?: audioManager.javaClass.methods.firstOrNull { candidate ->
            candidate.name == "unregisterAudioPolicyAsync" && candidate.parameterTypes.size == 1
        } ?: throw IllegalStateException("AudioManager.unregisterAudioPolicy não existe")
        invoke(audioManager, method, policy)
    }

    private fun requiredFlag(className: String, field: String, expected: Int): Int {
        val value = readStaticIntOrNull(className, field)
            ?: throw PolicyException("BUILD_FAILED", "Campo ausente $className.$field")
        if (value != expected) {
            throw PolicyException(
                "BUILD_FAILED",
                "$field=$value, esperado $expected. O mix não foi montado.",
            )
        }
        return value
    }
}

private data class ResolvedRoute(
    val packageName: String,
    val uid: Int,
    val type: Int,
    val address: String,
    val device: AudioDeviceInfo,
)

private data class RegisterOutcome(val success: Boolean, val detail: String)

class PolicyException(val code: String, message: String) : Exception(message)

internal fun readStaticIntOrNull(className: String, field: String): Int? = try {
    val owner = Class.forName(className)
    val declared = try {
        owner.getField(field)
    } catch (_: NoSuchFieldException) {
        owner.getDeclaredField(field).apply { isAccessible = true }
    }
    declared.getInt(null)
} catch (_: Throwable) {
    null
}

internal fun invoke(target: Any, method: java.lang.reflect.Method, vararg args: Any?): Any? =
    try {
        method.invoke(target, *args)
    } catch (error: InvocationTargetException) {
        throw error.targetException ?: error
    }

internal fun rootMessage(error: Throwable): String {
    val cause = (error as? InvocationTargetException)?.targetException ?: error
    return "${cause.javaClass.simpleName}: ${cause.message}".take(300)
}

internal fun exemptHiddenApis() {
    try {
        val runtimeClass = Class.forName("dalvik.system.VMRuntime")
        val runtime = runtimeClass.getDeclaredMethod("getRuntime").invoke(null)
        runtimeClass.getDeclaredMethod(
            "setHiddenApiExemptions",
            Array<String>::class.java,
        ).invoke(runtime, arrayOf("L"))
    } catch (_: Throwable) {
        // The Shizuku user-service process is already exempt. A failure here is not success.
    }
}
