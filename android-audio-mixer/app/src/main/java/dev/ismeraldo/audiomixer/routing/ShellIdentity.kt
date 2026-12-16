package dev.ismeraldo.audiomixer.routing

const val SHELL_UID = 2000
const val ROOT_UID = 0

enum class ShellIdentity {
    GRANTED,
    LACKS_PERMISSION,
    ROOT,
    NOT_SHELL,
    UNVERIFIED,
}

/**
 * [selfPermissionGranted] is Context.checkPermission for this process UID.
 * Null means the check could not be completed. A null result never becomes granted.
 */
fun classifyShell(uid: Int, selfPermissionGranted: Boolean?): ShellIdentity = when {
    uid == ROOT_UID -> ShellIdentity.ROOT
    uid != SHELL_UID -> ShellIdentity.NOT_SHELL
    selfPermissionGranted == false -> ShellIdentity.LACKS_PERMISSION
    selfPermissionGranted == true -> ShellIdentity.GRANTED
    else -> ShellIdentity.UNVERIFIED
}

fun combinePermission(selfGranted: Boolean?, packageGranted: Boolean?): Boolean? {
    if (selfGranted != null) return selfGranted
    return packageGranted
}
