package dev.ismeraldo.audiomixer.routing

import dev.ismeraldo.audiomixer.model.ShizukuGate

object RoutingMessages {
    /**
     * Exact sentence shown on the banner and in the persistent notification when the
     * shell UID does not hold MODIFY_AUDIO_ROUTING. Do not append detail to it.
     */
    const val SHELL_LACKS_MODIFY_AUDIO_ROUTING =
        "Falha: o shell (UID 2000, pacote com.android.shell) não tem android.permission.MODIFY_AUDIO_ROUTING. A imagem deste aparelho não concede essa permissão ao shell. Nenhuma rota foi registrada."
}

enum class RouteFailureCode {
    SHIZUKU_NOT_INSTALLED,
    SHIZUKU_NOT_RUNNING,
    SHIZUKU_NOT_AUTHORIZED,
    SHIZUKU_TOO_OLD,
    SHIZUKU_UNKNOWN,
    ROOT_REFUSED,
    NOT_SHELL_UID,
    SHELL_LACKS_MODIFY_AUDIO_ROUTING,
    PERMISSION_UNVERIFIED,
    REGISTRATION_REJECTED,
    DEVICE_NOT_FOUND,
    PACKAGE_NOT_FOUND,
    SHARED_UID,
    BUILD_FAILED,
    NO_CONTEXT,
    NO_AUDIO_MANAGER,
    SHELL_PROCESS_DIED,
    BIND_FAILED,
    UNKNOWN,
    ;

    val keepsPreviousPolicy: Boolean
        get() = this == REGISTRATION_REJECTED ||
            this == DEVICE_NOT_FOUND ||
            this == PACKAGE_NOT_FOUND ||
            this == SHARED_UID ||
            this == BUILD_FAILED ||
            this == PERMISSION_UNVERIFIED ||
            this == UNKNOWN
}

fun routeFailureFromCode(code: String?): RouteFailureCode =
    RouteFailureCode.entries.firstOrNull { it.name == code } ?: RouteFailureCode.UNKNOWN

fun shizukuFailure(gate: ShizukuGate): RouteFailureCode? = when (gate) {
    ShizukuGate.NOT_INSTALLED -> RouteFailureCode.SHIZUKU_NOT_INSTALLED
    ShizukuGate.NOT_RUNNING -> RouteFailureCode.SHIZUKU_NOT_RUNNING
    ShizukuGate.NOT_AUTHORIZED -> RouteFailureCode.SHIZUKU_NOT_AUTHORIZED
    ShizukuGate.TOO_OLD -> RouteFailureCode.SHIZUKU_TOO_OLD
    ShizukuGate.UNKNOWN -> RouteFailureCode.SHIZUKU_UNKNOWN
    ShizukuGate.READY -> null
}

fun userVisibleFailure(code: RouteFailureCode, detail: String? = null): String = when (code) {
    RouteFailureCode.SHELL_LACKS_MODIFY_AUDIO_ROUTING ->
        RoutingMessages.SHELL_LACKS_MODIFY_AUDIO_ROUTING
    RouteFailureCode.SHIZUKU_NOT_INSTALLED ->
        "O Shizuku não está instalado. Sem ele não existe processo shell (UID 2000) para registrar AudioPolicy. Nenhuma rota foi aplicada."
    RouteFailureCode.SHIZUKU_NOT_RUNNING ->
        "O Shizuku não está em execução. Abra o Shizuku e inicie-o pela depuração sem fio ou pelo adb. Nenhuma rota foi aplicada."
    RouteFailureCode.SHIZUKU_NOT_AUTHORIZED ->
        "O Shizuku está em execução, mas este aplicativo não foi autorizado. Autorize o acesso. Nenhuma rota foi aplicada."
    RouteFailureCode.SHIZUKU_TOO_OLD ->
        "Esta versão do Shizuku não oferece user service (é preciso a API 11 ou mais nova). Nenhuma rota foi aplicada."
    RouteFailureCode.SHIZUKU_UNKNOWN ->
        "Ainda não foi possível falar com o Shizuku. Nenhuma rota foi aplicada."
    RouteFailureCode.ROOT_REFUSED ->
        "O processo do Shizuku está com UID 0 (root). Este aplicativo não usa root. Nenhuma rota foi registrada."
    RouteFailureCode.NOT_SHELL_UID ->
        "O processo privilegiado não é o shell (UID 2000). ${detail.orEmpty()} Nenhuma rota foi registrada."
    RouteFailureCode.PERMISSION_UNVERIFIED ->
        "Não foi possível verificar se o shell tem android.permission.MODIFY_AUDIO_ROUTING. Nenhuma rota foi registrada."
    RouteFailureCode.REGISTRATION_REJECTED ->
        appendDetail(
            "A AudioPolicy não foi registrada. O sistema recusou o mix. A rota não está ativa.",
            detail,
        )
    RouteFailureCode.DEVICE_NOT_FOUND ->
        appendDetail(
            "O dispositivo escolhido não está visível no processo shell. A rota não foi registrada.",
            detail,
        )
    RouteFailureCode.PACKAGE_NOT_FOUND ->
        appendDetail(
            "O processo shell não encontrou o pacote para obter o UID. A rota não foi registrada.",
            detail,
        )
    RouteFailureCode.SHARED_UID ->
        appendDetail(
            "Dois pacotes com o mesmo UID foram apontados para saídas diferentes. A AudioPolicy não foi alterada.",
            detail,
        )
    RouteFailureCode.BUILD_FAILED ->
        appendDetail(
            "Não foi possível montar o AudioMix. A rota não foi registrada.",
            detail,
        )
    RouteFailureCode.NO_CONTEXT ->
        "O processo shell não obteve um Context. A AudioPolicy não foi registrada."
    RouteFailureCode.NO_AUDIO_MANAGER ->
        "O processo shell não obteve o AudioManager. A AudioPolicy não foi registrada."
    RouteFailureCode.SHELL_PROCESS_DIED ->
        "O processo shell caiu. A AudioPolicy deixa de valer quando esse processo morre. Nenhuma rota permanece registrada."
    RouteFailureCode.BIND_FAILED ->
        appendDetail(
            "Não foi possível ligar o user service do Shizuku. Nenhuma rota foi registrada.",
            detail,
        )
    RouteFailureCode.UNKNOWN ->
        appendDetail(
            "Falha ao registrar a rota. Não houve confirmação de AudioPolicy. Nada foi marcado como registrado.",
            detail,
        )
}

fun permissionCleanupLine(detail: String?): String? {
    if (detail.isNullOrBlank() || !detail.contains("still-registered")) return null
    val rest = detail.substringAfter("still-registered").trim()
    return if (rest.isEmpty()) {
        "Uma AudioPolicy anterior pode continuar ativa."
    } else {
        "Uma AudioPolicy anterior pode continuar ativa: $rest"
    }
}

fun statusNotification(
    failure: RouteFailureCode?,
    failureDetail: String?,
    registeredCount: Int,
): String {
    if (failure == RouteFailureCode.SHELL_LACKS_MODIFY_AUDIO_ROUTING) {
        return RoutingMessages.SHELL_LACKS_MODIFY_AUDIO_ROUTING
    }
    if (failure != null && registeredCount > 0 && failure.keepsPreviousPolicy) {
        return "A última tentativa falhou. A política anterior continua registrada ($registeredCount)."
    }
    if (failure != null) return userVisibleFailure(failure, failureDetail)
    return when (registeredCount) {
        0 -> "Nenhuma rota registrada."
        1 -> "1 mix registrado na AudioPolicy (ROUTE_FLAG_RENDER)."
        else -> "$registeredCount mixes registrados na AudioPolicy (ROUTE_FLAG_RENDER)."
    }
}

fun looksLikePermissionDenial(detail: String?): Boolean {
    if (detail.isNullOrBlank()) return false
    val text = detail.lowercase()
    if ("modify_audio_routing" in text) return true
    if ("permission denied" in text || "permission_denied" in text) return true
    return Regex("""error:\s*-4\b""").containsMatchIn(text)
}

private fun appendDetail(base: String, detail: String?): String {
    val clean = detail?.trim().orEmpty()
    if (clean.isEmpty() || clean.startsWith("still-registered")) return base
    return "$base $clean"
}
