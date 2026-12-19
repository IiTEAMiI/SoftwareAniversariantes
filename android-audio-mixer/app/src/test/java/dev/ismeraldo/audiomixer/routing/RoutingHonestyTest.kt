package dev.ismeraldo.audiomixer.routing

import dev.ismeraldo.audiomixer.model.DeviceKey
import dev.ismeraldo.audiomixer.model.RouteCodec
import dev.ismeraldo.audiomixer.model.SavedRoute
import dev.ismeraldo.audiomixer.ui.buildRows
import dev.ismeraldo.audiomixer.ui.rowChip
import dev.ismeraldo.audiomixer.ui.rowStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingHonestyTest {
    @Test
    fun permissionFailureIsTheExactSentence() {
        val text = userVisibleFailure(
            RouteFailureCode.SHELL_LACKS_MODIFY_AUDIO_ROUTING,
            "still-registered SecurityException: MODIFY_AUDIO_ROUTING",
        )
        assertEquals(RoutingMessages.SHELL_LACKS_MODIFY_AUDIO_ROUTING, text)
        assertFalse(text.contains("still-registered"))
        assertFalse(text.contains("sucesso"))
    }

    @Test
    fun notificationUsesTheSamePermissionSentence() {
        val text = statusNotification(
            RouteFailureCode.SHELL_LACKS_MODIFY_AUDIO_ROUTING,
            "still-registered remote",
            registeredCount = 2,
        )
        assertEquals(RoutingMessages.SHELL_LACKS_MODIFY_AUDIO_ROUTING, text)
    }

    @Test
    fun savedPreferenceIsNotDescribedAsRegistered() {
        val row = buildRows(
            saved = listOf(SavedRoute("com.spotify.music", DeviceKey(8, "AA:BB", 4))),
            playing = emptyList(),
            registered = emptyMap(),
        ).single()
        assertEquals("Não registrada", rowChip(row))
        assertEquals(
            "Preferência salva. A AudioPolicy não registrou este mix.",
            rowStatus(row) { "Bluetooth" },
        )
    }

    @Test
    fun anonymizedPlaybackDoesNotInventPackages() {
        val snapshot = parsePlayback("OK ANONYMIZED 3")
        assertEquals(3, snapshot.anonymizedCount)
        assertTrue(snapshot.players.isEmpty())
    }

    @Test
    fun shellWithoutPermissionIsNotGranted() {
        assertEquals(ShellIdentity.LACKS_PERMISSION, classifyShell(SHELL_UID, false))
        assertEquals(ShellIdentity.ROOT, classifyShell(ROOT_UID, true))
        assertEquals(ShellIdentity.NOT_SHELL, classifyShell(10123, true))
        assertEquals(ShellIdentity.UNVERIFIED, classifyShell(SHELL_UID, null))
        assertEquals(ShellIdentity.GRANTED, classifyShell(SHELL_UID, true))
        assertEquals(false, combinePermission(selfGranted = false, packageGranted = true))
        assertNull(combinePermission(selfGranted = null, packageGranted = null))
    }

    @Test
    fun genericRegistrationErrorIsNotThePermissionSentence() {
        assertFalse(looksLikePermissionDenial("registerAudioPolicy devolveu -1"))
        assertTrue(looksLikePermissionDenial("Could not connect mix, error: -4"))
        val text = userVisibleFailure(RouteFailureCode.REGISTRATION_REJECTED, "registerAudioPolicy devolveu -1")
        assertFalse(text.contains("MODIFY_AUDIO_ROUTING"))
    }

    @Test
    fun routeCodecRoundTripKeepsAddress() {
        val route = SavedRoute("com.spotify.music", DeviceKey(8, "AA\\BB${'\u001f'}CC", 9))
        assertEquals(route, RouteCodec.decode(RouteCodec.encode(route)))
        val system = SavedRoute("com.whatsapp", null)
        assertEquals(system, RouteCodec.decode(RouteCodec.encode(system)))
    }
}
