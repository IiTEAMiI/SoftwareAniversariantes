package dev.ismeraldo.audiomixer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ismeraldo.audiomixer.service.MixerForegroundService
import dev.ismeraldo.audiomixer.ui.MixerScreen
import dev.ismeraldo.audiomixer.ui.theme.MixerTheme

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        startMixerService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runtime = (application as MixerApp).runtime
        runtime.start()
        setContent {
            val state by runtime.state.collectAsStateWithLifecycle()
            MixerTheme(mode = state.theme) {
                MixerScreen(
                    state = state,
                    onAddApp = runtime::addApp,
                    onRemoveApp = runtime::removeApp,
                    onDevice = runtime::setDevice,
                    onCycleTheme = runtime::cycleTheme,
                    onRequestShizuku = runtime::requestShizukuPermission,
                    onOpenShizuku = runtime::openShizuku,
                    onRefresh = runtime::refresh,
                    onVolume = runtime::setMediaVolume,
                    onMute = runtime::setMediaMuted,
                    onStop = runtime::stopRouting,
                )
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startMixerService()
        }
    }

    override fun onResume() {
        super.onResume()
        (application as MixerApp).runtime.refresh()
    }

    private fun startMixerService() {
        val intent = Intent(this, MixerForegroundService::class.java)
        ContextCompat.startForegroundService(this, intent)
    }
}
