package dev.ismeraldo.audiomixer.routing

data class ServiceReply(
    val ok: Boolean,
    val code: String?,
    val detail: String?,
)

data class ProbeResult(
    val uid: Int,
    val permissionGranted: Boolean?,
)

fun okReply(extra: String = ""): String = if (extra.isBlank()) "OK" else "OK $extra"

fun failReply(code: String, detail: String? = null): String {
    val clean = detail?.trim().orEmpty().replace('\n', ' ')
    return if (clean.isEmpty()) "FAIL $code" else "FAIL $code $clean"
}

fun parseServiceReply(raw: String): ServiceReply {
    val line = raw.lineSequence().firstOrNull()?.trim().orEmpty()
    if (line == "OK" || line.startsWith("OK ")) {
        val extra = line.removePrefix("OK").trim()
        return ServiceReply(ok = true, code = null, detail = extra.ifEmpty { null })
    }
    if (line.startsWith("FAIL ")) {
        val rest = line.removePrefix("FAIL ").trim()
        val code = rest.substringBefore(' ').trim()
        val detail = rest.substringAfter(' ', "").trim().ifEmpty { null }
        if (code.isEmpty()) return ServiceReply(ok = false, code = "UNKNOWN", detail = raw.take(200))
        return ServiceReply(ok = false, code = code, detail = detail)
    }
    return ServiceReply(ok = false, code = "UNKNOWN", detail = raw.take(200))
}

fun parseProbe(raw: String): ProbeResult? {
    val reply = parseServiceReply(raw)
    if (!reply.ok) return null
    val fields = reply.detail.orEmpty().split(' ')
    val uid = fields.firstOrNull { it.startsWith("uid=") }
        ?.removePrefix("uid=")
        ?.toIntOrNull()
        ?: return null
    val permission = when (
        fields.firstOrNull { it.startsWith("permission=") }?.removePrefix("permission=")
    ) {
        "granted" -> true
        "denied" -> false
        else -> null
    }
    return ProbeResult(uid, permission)
}
