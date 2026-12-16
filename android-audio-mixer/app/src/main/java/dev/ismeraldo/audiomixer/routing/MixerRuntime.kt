package dev.ismeraldo.audiomixer.routing

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import dev.ismeraldo.audiomixer.BuildConfig
import dev.ismeraldo.audiomixer.IMixerUserService
import dev.ismeraldo.audiomixer.MainActivity
import dev.ismeraldo.audiomixer.R
import dev.ismeraldo.audiomixer.data.DeviceInventory
import dev.ismeraldo.audiomixer.data.OutputDevice
import dev.ismeraldo.audiomixer.data.RouteStore
import dev.ismeraldo.audiomixer.model.DeviceKey
import dev.ismeraldo.audiomixer.model.SavedRoute
import dev.ismeraldo.audiomixer.model.ShizukuGate
import dev.ismeraldo.audiomixer.model.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

data class MixerUiState(
    val gate: ShizukuGate = ShizukuGate.UNKNOWN,
    val shellUid: Int? = null,
    val permissionGranted: Boolean? = null,
    val routeFailure: RouteFailureCode? = null,
    val routeFailureDetail: String? = null,
    val devices: List<OutputDevice> = emptyList(),
    val saved: List<SavedRoute> = emptyList(),
    val playing: List<PlayingApp> = emptyList(),
    val playbackNote: String? = null,
    val registered: Map<String, DeviceKey> = emptyMap(),
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val mediaVolume: Int = 0,
    val mediaVolumeMax: Int = 1,
    val mediaMuted: Boolean = false,
    val volumeError: String? = null,
    val applying: Boolean = false,
    val foregroundRunning: Boolean = false,
    val foregroundError: String? = null,
)

class MixerRuntime(private val app: Application) {
    private val store = RouteStore(app)
    private val audioManager = app.getSystemService(AudioManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val applyMutex = Mutex()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(MixerUiState())
    val state: StateFlow<MixerUiState> = _state

    private var userService: IMixerUserService? = null
    private var binding = false
    private var started = false
    private var foreground = false
    private var expectDisconnect = false
    private var rebindAttempts = 0

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(app.packageName, MixerUserService::class.java.name),
    )
        .daemon(false)
        .processNameSuffix("audio-policy")
        .debuggable(BuildConfig.DEBUG)
        .version(1)
        .tag("audiomixer-policy")

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            if (binder == null || !binder.pingBinder()) {
                onRouteFailure(RouteFailureCode.BIND_FAILED, "binder nulo", clearRegistered = true)
                return
            }
            rebindAttempts = 0
            val service = IMixerUserService.Stub.asInterface(binder)
            userService = service
            scope.launch { probeThenApply(service) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            binding = false
            userService = null
            if (expectDisconnect) {
                expectDisconnect = false
                _state.update { it.copy(registered = emptyMap()) }
                return
            }
            _state.update {
                it.copy(
                    registered = emptyMap(),
                    routeFailure = RouteFailureCode.SHELL_PROCESS_DIED,
                    routeFailureDetail = null,
                    playing = emptyList(),
                )
            }
            if (rebindAttempts < 2 && _state.value.gate == ShizukuGate.READY) {
                rebindAttempts += 1
                ensureBound()
            }
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            refreshDevices(reapply = false)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            refreshDevices(reapply = true)
        }
    }

    fun start() {
        if (started) return
        started = true
        createChannel()
        audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        scope.launch { store.routes.collect { routes -> _state.update { it.copy(saved = routes) } } }
        scope.launch { store.theme.collect { mode -> _state.update { it.copy(theme = mode) } } }
        scope.launch { state.collect { renderNotification() } }
        refreshVolume()
        refreshDevices(reapply = false)
        refreshGate()
    }

    fun refresh() {
        start()
        refreshVolume()
        refreshDevices(reapply = false)
        refreshGate()
        scope.launch { refreshPlayback() }
    }

    fun addApp(packageName: String) {
        scope.launch { store.upsert(SavedRoute(packageName, device = null)) }
    }

    fun removeApp(packageName: String) {
        scope.launch {
            store.remove(packageName)
            applySaved()
        }
    }

    fun setDevice(packageName: String, device: DeviceKey?) {
        scope.launch {
            store.upsert(SavedRoute(packageName, device))
            applySaved()
        }
    }

    fun cycleTheme() {
        scope.launch { store.setTheme(_state.value.theme.next()) }
    }

    fun requestShizukuPermission() {
        try {
            if (!Shizuku.pingBinder()) {
                refreshGate()
                return
            }
            Shizuku.requestPermission(REQUEST_PERMISSION)
        } catch (error: Throwable) {
            onRouteFailure(RouteFailureCode.BIND_FAILED, error.message, clearRegistered = false)
        }
    }

    fun openShizuku(): Boolean {
        val launch = app.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        app.startActivity(launch)
        return true
    }

    fun setMediaVolume(value: Int) {
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
            _state.update { it.copy(volumeError = null) }
        } catch (error: SecurityException) {
            _state.update { it.copy(volumeError = "O sistema recusou o volume de mídia: ${error.message}") }
        }
        refreshVolume()
    }

    fun setMediaMuted(muted: Boolean) {
        try {
            val direction = if (muted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
            _state.update { it.copy(volumeError = null) }
        } catch (error: SecurityException) {
            _state.update { it.copy(volumeError = "O sistema recusou o mudo de mídia: ${error.message}") }
        }
        refreshVolume()
    }

    fun stopRouting() {
        expectDisconnect = true
        scope.launch {
            val service = userService
            if (service != null) {
                withContext(Dispatchers.IO) {
                    try {
                        service.applyRoutes(emptyArray(), intArrayOf(), emptyArray(), intArrayOf())
                    } catch (_: Throwable) {
                        // Unbind still drops the process, and the policy dies with it.
                    }
                }
            }
            _state.update {
                it.copy(registered = emptyMap(), routeFailure = null, routeFailureDetail = null)
            }
            app.stopService(Intent(app, dev.ismeraldo.audiomixer.service.MixerForegroundService::class.java))
        }
    }

    fun onForegroundStarted() {
        foreground = true
        _state.update { it.copy(foregroundRunning = true, foregroundError = null) }
        renderNotification()
    }

    fun onForegroundFailed(error: Throwable) {
        foreground = false
        _state.update {
            it.copy(
                foregroundRunning = false,
                foregroundError = "O serviço em primeiro plano não iniciou: ${error.javaClass.simpleName}: ${error.message}",
            )
        }
    }

    fun onForegroundStopped() {
        foreground = false
        expectDisconnect = true
        unbind(remove = true)
        _state.update { it.copy(foregroundRunning = false, registered = emptyMap()) }
    }

    fun buildNotification(): Notification {
        val current = _state.value
        val text = statusNotification(
            current.routeFailure,
            current.routeFailureDetail,
            current.registered.size,
        )
        return NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mixer)
            .setContentTitle(app.getString(R.string.app_name))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openIntent)
            .build()
    }

    private suspend fun probeThenApply(service: IMixerUserService) {
        val probe = withContext(Dispatchers.IO) {
            try {
                parseProbe(service.probe())
            } catch (error: Throwable) {
                onRouteFailure(RouteFailureCode.BIND_FAILED, rootMessage(error), clearRegistered = true)
                null
            }
        } ?: return
        _state.update {
            it.copy(shellUid = probe.uid, permissionGranted = probe.permissionGranted, gate = ShizukuGate.READY)
        }
        when (classifyShell(probe.uid, probe.permissionGranted)) {
            ShellIdentity.GRANTED,
            ShellIdentity.LACKS_PERMISSION,
            -> applySaved()
            ShellIdentity.ROOT ->
                onRouteFailure(RouteFailureCode.ROOT_REFUSED, "uid=0", clearRegistered = true)
            ShellIdentity.NOT_SHELL ->
                onRouteFailure(RouteFailureCode.NOT_SHELL_UID, "uid=${probe.uid}", clearRegistered = true)
            ShellIdentity.UNVERIFIED ->
                onRouteFailure(RouteFailureCode.PERMISSION_UNVERIFIED, null, clearRegistered = false)
        }
        refreshPlayback()
    }

    private suspend fun applySaved() {
        val service = userService ?: return
        applyMutex.withLock {
            _state.update { it.copy(applying = true) }
            try {
                val withDevice = store.routes.first().filter { it.device != null }
                val present = withDevice.filter { route ->
                    _state.value.devices.any { it.key.sameEndpoint(route.device!!) }
                }
                val reply = withContext(Dispatchers.IO) {
                    service.applyRoutes(
                        present.map { it.packageName }.toTypedArray(),
                        present.map { it.device!!.type }.toIntArray(),
                        present.map { it.device!!.address }.toTypedArray(),
                        present.map { it.device!!.id }.toIntArray(),
                    )
                }
                handleApplyReply(reply, present)
            } catch (error: Throwable) {
                onRouteFailure(RouteFailureCode.BIND_FAILED, rootMessage(error), clearRegistered = false)
            } finally {
                _state.update { it.copy(applying = false) }
            }
        }
    }

    private fun handleApplyReply(raw: String, requested: List<SavedRoute>) {
        val reply = parseServiceReply(raw)
        if (reply.ok) {
            val registered = requested.mapNotNull { route ->
                route.device?.let { route.packageName to it }
            }.toMap()
            _state.update {
                it.copy(
                    routeFailure = null,
                    routeFailureDetail = null,
                    registered = registered,
                    permissionGranted = true,
                )
            }
            return
        }
        val code = routeFailureFromCode(reply.code)
        val stillThere = reply.detail?.contains("still-registered") == true
        val clear = when {
            code == RouteFailureCode.SHELL_LACKS_MODIFY_AUDIO_ROUTING && stillThere -> false
            code.keepsPreviousPolicy -> false
            else -> true
        }
        onRouteFailure(code, reply.detail, clear)
    }

    private suspend fun refreshPlayback() {
        val service = userService ?: return
        if (_state.value.permissionGranted != true) {
            _state.update { it.copy(playing = emptyList(), playbackNote = null) }
            return
        }
        val raw = try {
            withContext(Dispatchers.IO) { service.playbackSnapshot() }
        } catch (error: Throwable) {
            _state.update {
                it.copy(
                    playing = emptyList(),
                    playbackNote = "Não foi possível ler quem está tocando. Nenhum aplicativo foi associado.",
                )
            }
            return
        }
        val snapshot = parsePlayback(raw)
        if (snapshot.failureCode == RouteFailureCode.SHELL_LACKS_MODIFY_AUDIO_ROUTING.name) {
            onRouteFailure(
                RouteFailureCode.SHELL_LACKS_MODIFY_AUDIO_ROUTING,
                snapshot.failureCode,
                clearRegistered = true,
            )
            _state.update { it.copy(playing = emptyList(), playbackNote = null, permissionGranted = false) }
            return
        }
        val note = when {
            snapshot.anonymizedCount != null ->
                "Há ${snapshot.anonymizedCount} reproduções ativas, mas o callback não trouxe UID de aplicativo. Nenhum foi associado."
            snapshot.failureCode != null ->
                "Não foi possível ler quem está tocando (${snapshot.failureCode}). Nenhum aplicativo foi associado."
            else -> null
        }
        _state.update { it.copy(playing = snapshot.players, playbackNote = note) }
    }

    private fun refreshGate() {
        if (!shizukuInstalled()) {
            publishGate(ShizukuGate.NOT_INSTALLED)
            return
        }
        val alive = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        if (!alive) {
            publishGate(ShizukuGate.NOT_RUNNING)
            return
        }
        val tooOld = try {
            Shizuku.isPreV11() || Shizuku.getVersion() < 11
        } catch (_: Throwable) {
            true
        }
        if (tooOld) {
            publishGate(ShizukuGate.TOO_OLD)
            return
        }
        val authorized = try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
        if (!authorized) {
            publishGate(ShizukuGate.NOT_AUTHORIZED)
            return
        }
        publishGate(ShizukuGate.READY)
        ensureBound()
    }

    private fun publishGate(gate: ShizukuGate) {
        val failure = shizukuFailure(gate)
        _state.update { current ->
            if (failure == null) {
                val drop = current.routeFailure?.let { shizukuFailure(current.gate) == it } == true
                current.copy(
                    gate = gate,
                    routeFailure = if (drop) null else current.routeFailure,
                    routeFailureDetail = if (drop) null else current.routeFailureDetail,
                )
            } else {
                current.copy(
                    gate = gate,
                    routeFailure = failure,
                    routeFailureDetail = null,
                    registered = emptyMap(),
                    shellUid = null,
                    permissionGranted = null,
                    playing = emptyList(),
                    playbackNote = null,
                )
            }
        }
    }

    private fun ensureBound() {
        if (userService != null || binding) return
        binding = true
        try {
            Shizuku.bindUserService(userServiceArgs, connection)
        } catch (error: Throwable) {
            binding = false
            onRouteFailure(RouteFailureCode.BIND_FAILED, rootMessage(error), clearRegistered = true)
        }
    }

    private fun unbind(remove: Boolean) {
        if (userService == null && !binding) return
        userService = null
        binding = false
        try {
            Shizuku.unbindUserService(userServiceArgs, connection, remove)
        } catch (_: Throwable) {
            // The process may already be gone. Local state is cleared by the caller.
        }
    }

    private fun refreshDevices(reapply: Boolean) {
        val devices = DeviceInventory.list(audioManager)
        val lost = _state.value.registered.any { (_, key) ->
            devices.none { it.key.sameEndpoint(key) }
        }
        _state.update { it.copy(devices = devices) }
        if (reapply && lost && userService != null) {
            scope.launch { applySaved() }
        }
    }

    private fun refreshVolume() {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val muted = try {
            audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
        } catch (_: Throwable) {
            false
        }
        _state.update { it.copy(mediaVolume = volume, mediaVolumeMax = max, mediaMuted = muted) }
    }

    private fun onRouteFailure(code: RouteFailureCode, detail: String?, clearRegistered: Boolean) {
        _state.update {
            it.copy(
                routeFailure = code,
                routeFailureDetail = detail,
                registered = if (clearRegistered) emptyMap() else it.registered,
                permissionGranted = if (code == RouteFailureCode.SHELL_LACKS_MODIFY_AUDIO_ROUTING) {
                    false
                } else {
                    it.permissionGranted
                },
                playing = if (code == RouteFailureCode.SHELL_LACKS_MODIFY_AUDIO_ROUTING) {
                    emptyList()
                } else {
                    it.playing
                },
            )
        }
    }

    private fun shizukuInstalled(): Boolean = try {
        @Suppress("DEPRECATION")
        app.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = app.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            app.getString(R.string.channel_routing),
            NotificationManager.IMPORTANCE_LOW,
        )
        channel.description = app.getString(R.string.channel_routing_desc)
        manager.createNotificationChannel(channel)
    }

    private fun renderNotification() {
        if (!foreground) return
        app.getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification())
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener { refreshGate() }
    private val binderDead = Shizuku.OnBinderDeadListener {
        userService = null
        binding = false
        refreshGate()
    }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
        if (requestCode == REQUEST_PERMISSION) refreshGate()
    }

    private val openIntent: PendingIntent by lazy {
        PendingIntent.getActivity(
            app,
            0,
            Intent(app, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val NOTIFICATION_ID = 42
        const val CHANNEL_ID = "routing-state"
        private const val REQUEST_PERMISSION = 28
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    }
}
