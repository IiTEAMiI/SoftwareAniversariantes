package dev.ismeraldo.audiomixer.model

object RouteCodec {
    private const val SEP = '\u001f'

    fun encode(route: SavedRoute): String {
        val device = route.device
        return listOf(
            route.packageName,
            device?.type?.toString().orEmpty(),
            device?.address.orEmpty(),
            device?.id?.toString().orEmpty(),
        ).joinToString(SEP.toString()) { escape(it) }
    }

    fun decode(raw: String): SavedRoute? {
        val parts = split(raw)
        if (parts.size != 4) return null
        val packageName = parts[0]
        if (packageName.isEmpty()) return null
        if (parts[1].isEmpty() && parts[2].isEmpty() && parts[3].isEmpty()) {
            return SavedRoute(packageName, null)
        }
        val type = parts[1].toIntOrNull() ?: return null
        val id = parts[3].toIntOrNull() ?: return null
        return SavedRoute(packageName, DeviceKey(type, parts[2], id))
    }

    private fun escape(value: String): String = buildString(value.length) {
        for (char in value) {
            when (char) {
                '\\' -> append("\\\\")
                SEP -> append("\\s")
                else -> append(char)
            }
        }
    }

    private fun split(raw: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var escaping = false
        for (char in raw) {
            if (escaping) {
                when (char) {
                    '\\' -> current.append('\\')
                    's' -> current.append(SEP)
                    else -> {
                        current.append('\\')
                        current.append(char)
                    }
                }
                escaping = false
            } else if (char == '\\') {
                escaping = true
            } else if (char == SEP) {
                parts.add(current.toString())
                current.clear()
            } else {
                current.append(char)
            }
        }
        if (escaping) current.append('\\')
        parts.add(current.toString())
        return parts
    }
}
