package dev.ismeraldo.audiomixer.routing

data class PlayingApp(
    val uid: Int,
    val playing: Boolean,
    val usage: Int,
    val packageName: String,
    val label: String,
)

data class PlaybackSnapshot(
    val failureCode: String? = null,
    val anonymizedCount: Int? = null,
    val players: List<PlayingApp> = emptyList(),
)

fun parsePlayback(raw: String): PlaybackSnapshot {
    val lines = raw.lines().filter { it.isNotBlank() }
    if (lines.isEmpty()) return PlaybackSnapshot(failureCode = "UNKNOWN")
    val first = lines.first()
    if (first.startsWith("FAIL ")) {
        val code = first.removePrefix("FAIL ").substringBefore(' ').trim()
        return PlaybackSnapshot(failureCode = code.ifEmpty { "UNKNOWN" })
    }
    if (first.startsWith("OK ANONYMIZED")) {
        val count = first.removePrefix("OK ANONYMIZED").trim().toIntOrNull() ?: 0
        return PlaybackSnapshot(anonymizedCount = count)
    }
    if (first.startsWith("OK PRIVILEGED")) {
        val players = lines.drop(1).mapNotNull { line -> parsePlayer(line) }
        return PlaybackSnapshot(players = players)
    }
    return PlaybackSnapshot(failureCode = "UNKNOWN")
}

private fun parsePlayer(line: String): PlayingApp? {
    val parts = line.split('\t')
    if (parts.size < 5) return null
    val uid = parts[0].toIntOrNull() ?: return null
    if (uid < 10_000) return null
    val usage = parts[2].toIntOrNull() ?: -1
    return PlayingApp(
        uid = uid,
        playing = parts[1] == "1",
        usage = usage,
        packageName = parts[3],
        label = parts[4].ifBlank { parts[3].ifBlank { "UID $uid" } },
    )
}
