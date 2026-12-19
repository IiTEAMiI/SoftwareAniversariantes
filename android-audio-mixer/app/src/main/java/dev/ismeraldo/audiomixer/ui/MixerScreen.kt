package dev.ismeraldo.audiomixer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.ismeraldo.audiomixer.data.AppCatalog
import dev.ismeraldo.audiomixer.data.LaunchableApp
import dev.ismeraldo.audiomixer.model.DeviceKey
import dev.ismeraldo.audiomixer.model.ShizukuGate
import dev.ismeraldo.audiomixer.model.ThemeMode
import dev.ismeraldo.audiomixer.routing.MixerUiState
import dev.ismeraldo.audiomixer.routing.RouteFailureCode
import dev.ismeraldo.audiomixer.routing.RoutingMessages
import dev.ismeraldo.audiomixer.routing.permissionCleanupLine
import dev.ismeraldo.audiomixer.routing.userVisibleFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MixerScreen(
    state: MixerUiState,
    onAddApp: (String) -> Unit,
    onRemoveApp: (String) -> Unit,
    onDevice: (String, DeviceKey?) -> Unit,
    onCycleTheme: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenShizuku: () -> Boolean,
    onRefresh: () -> Unit,
    onVolume: (Int) -> Unit,
    onMute: (Boolean) -> Unit,
    onStop: () -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(state.permissionGranted) {
        if (state.permissionGranted == true) {
            while (true) {
                onRefresh()
                delay(3_000)
            }
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Mixer de áudio") },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar")
                    }
                    IconButton(onClick = onCycleTheme) {
                        Icon(themeIcon(state.theme), contentDescription = "Alternar tema")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { StatusCard(state, onRequestShizuku, onOpenShizuku, onStop) }
            state.routeFailure?.let { failure ->
                item { FailureBanner(failure, state.routeFailureDetail) }
            }
            state.foregroundError?.let { message ->
                item { NoteCard(message) }
            }
            if (state.registered.isNotEmpty() && state.routeFailure == null) {
                item {
                    NoteCard(
                        "AudioPolicy registrada com ${state.registered.size} mix(es) ROUTE_FLAG_RENDER. " +
                            "O HAL pode recusar a saída física. Três dispositivos ao mesmo tempo não são garantidos.",
                    )
                }
            }
            item {
                Column {
                    Text("Aplicativos", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Não há volume nem mudo por aplicativo. A plataforma não oferece essa API para um UID. " +
                            "O seletor abaixo só tenta um AudioMix de roteamento.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            state.playbackNote?.let { note -> item { NoteCard(note) } }
            val rows = buildRows(state.saved, state.playing, state.registered)
            if (rows.isEmpty()) {
                item {
                    Text(
                        "Nenhum aplicativo na lista. Adicione um, ou espere um player aparecer quando o shell entregar o UID.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                items(rows, key = { it.packageName }) { row ->
                    AppRouteRow(
                        row = row,
                        devices = state.devices,
                        onDevice = { onDevice(row.packageName, it) },
                        onRemove = if (row.savedInStore) {
                            { onRemoveApp(row.packageName) }
                        } else {
                            null
                        },
                    )
                }
            }
            item {
                Button(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Adicionar aplicativo")
                }
            }
            item { VolumeCard(state, onVolume, onMute) }
            item {
                Text(
                    "Três saídas físicas ao mesmo tempo dependem do HAL e não são garantidas. " +
                        "Chamada de voz não segue este mix de mídia.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (picking) {
        AddAppDialog(
            onDismiss = { picking = false },
            onPick = {
                onAddApp(it)
                picking = false
            },
        )
    }
}

@Composable
private fun StatusCard(
    state: MixerUiState,
    onRequestShizuku: () -> Unit,
    onOpenShizuku: () -> Boolean,
    onStop: () -> Unit,
) {
    Card(colors = cardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Shizuku: ${gateLabel(state.gate)}", fontWeight = FontWeight.SemiBold)
            Text("Processo de roteamento: ${uidLabel(state.shellUid)}")
            Text("MODIFY_AUDIO_ROUTING no shell: ${permissionLabel(state.permissionGranted)}")
            if (state.applying) Text("Registrando AudioPolicy…")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.gate == ShizukuGate.NOT_AUTHORIZED || state.gate == ShizukuGate.READY) {
                    OutlinedButton(onClick = onRequestShizuku) { Text("Autorizar") }
                }
                if (state.gate != ShizukuGate.NOT_INSTALLED) {
                    OutlinedButton(onClick = { onOpenShizuku() }) { Text("Abrir Shizuku") }
                }
            }
            if (state.foregroundRunning || state.registered.isNotEmpty()) {
                TextButton(onClick = onStop) { Text("Encerrar serviço e tirar a política") }
            }
        }
    }
}

@Composable
private fun FailureBanner(failure: RouteFailureCode, detail: String?) {
    val text = if (failure == RouteFailureCode.SHELL_LACKS_MODIFY_AUDIO_ROUTING) {
        RoutingMessages.SHELL_LACKS_MODIFY_AUDIO_ROUTING
    } else {
        userVisibleFailure(failure, detail)
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SelectionContainer {
                Text(text, color = MaterialTheme.colorScheme.onErrorContainer)
            }
            if (failure == RouteFailureCode.SHELL_LACKS_MODIFY_AUDIO_ROUTING) {
                permissionCleanupLine(detail)?.let { extra ->
                    Text(extra, color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }
    }
}

@Composable
private fun NoteCard(text: String) {
    Card(colors = cardColors()) {
        Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun AppRouteRow(
    row: AppRowUi,
    devices: List<dev.ismeraldo.audiomixer.data.OutputDevice>,
    onDevice: (DeviceKey?) -> Unit,
    onRemove: (() -> Unit)?,
) {
    val context = LocalContext.current
    val label by produceState(row.label, row.packageName) {
        value = withContext(Dispatchers.IO) {
            val fromPackage = AppCatalog.labelOf(context.packageManager, row.packageName)
            if (fromPackage == row.packageName) row.label else fromPackage
        }
    }
    var menu by remember { mutableStateOf(false) }
    val selected = devices.firstOrNull { device ->
        row.saved?.sameEndpoint(device.key) == true
    }
    Card(colors = cardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(row.packageName)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(label, fontWeight = FontWeight.SemiBold)
                    Text(
                        row.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onRemove != null) {
                    IconButton(onClick = onRemove) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Remover")
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = {}, label = { Text(rowChip(row)) }, enabled = false)
                if (row.playing) {
                    AssistChip(onClick = {}, label = { Text("Tocando") }, enabled = false)
                }
            }
            Box {
                OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(selected?.label ?: "Saída do sistema (sem mix)")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Saída do sistema (sem mix)") },
                        onClick = {
                            menu = false
                            onDevice(null)
                        },
                    )
                    devices.forEach { device ->
                        val suffix = device.key.address.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                        DropdownMenuItem(
                            text = { Text(device.label + suffix) },
                            onClick = {
                                menu = false
                                onDevice(device.key)
                            },
                        )
                    }
                }
            }
            Text(
                rowStatus(row) { key ->
                    devices.firstOrNull { it.key.sameEndpoint(key) }?.label ?: "dispositivo ausente"
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun VolumeCard(
    state: MixerUiState,
    onVolume: (Int) -> Unit,
    onMute: (Boolean) -> Unit,
) {
    var position by remember { mutableStateOf(state.mediaVolume.toFloat()) }
    LaunchedEffect(state.mediaVolume) { position = state.mediaVolume.toFloat() }
    Card(colors = cardColors()) {
        Column(Modifier.padding(16.dp)) {
            Text("Volume de mídia do aparelho", style = MaterialTheme.typography.titleMedium)
            Text(
                "STREAM_MUSIC inteiro. Vale para todos os aplicativos. Não é volume por aplicativo.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
                value = position.coerceIn(0f, state.mediaVolumeMax.toFloat()),
                onValueChange = { position = it },
                onValueChangeFinished = { onVolume(position.toInt()) },
                valueRange = 0f..state.mediaVolumeMax.toFloat(),
                steps = (state.mediaVolumeMax - 1).coerceAtLeast(0),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Mudo do stream de mídia (todos os aplicativos)", Modifier.weight(1f))
                Switch(checked = state.mediaMuted, onCheckedChange = onMute)
            }
            state.volumeError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun AddAppDialog(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val apps by produceState(emptyList<LaunchableApp>()) {
        value = withContext(Dispatchers.IO) { AppCatalog.launchable(context) }
    }
    val filtered = apps.filter {
        it.label.contains(query, ignoreCase = true) || it.packageName.contains(query, ignoreCase = true)
    }
    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.fillMaxWidth().height(520.dp), colors = cardColors()) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Text("Adicionar aplicativo", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Incluir um aplicativo só grava a preferência. A rota só existe depois que a AudioPolicy registra.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Nome ou pacote") },
                    singleLine = true,
                )
                LazyColumn(Modifier.weight(1f).padding(top = 8.dp)) {
                    items(filtered, key = { it.packageName }) { app ->
                        TextButton(onClick = { onPick(app.packageName) }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(app.label)
                                Text(
                                    app.packageName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                TextButton(onClick = onDismiss) { Text("Fechar") }
            }
        }
    }
}

@Composable
private fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(packageName).toImageBitmap()
            } catch (_: Exception) {
                null
            }
        }
    }
    if (image != null) {
        Image(
            bitmap = image!!,
            contentDescription = null,
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)),
        )
    } else {
        Icon(Icons.Outlined.Apps, contentDescription = null, modifier = Modifier.size(40.dp))
    }
}

@Composable
private fun cardColors() = CardDefaults.cardColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
)

@Composable
private fun themeIcon(mode: ThemeMode) = when (mode) {
    ThemeMode.SYSTEM -> Icons.Outlined.BrightnessAuto
    ThemeMode.LIGHT -> Icons.Outlined.LightMode
    ThemeMode.DARK -> Icons.Outlined.DarkMode
}

private fun gateLabel(gate: ShizukuGate): String = when (gate) {
    ShizukuGate.UNKNOWN -> "ainda não verificado"
    ShizukuGate.NOT_INSTALLED -> "não instalado"
    ShizukuGate.NOT_RUNNING -> "não está em execução"
    ShizukuGate.NOT_AUTHORIZED -> "sem autorização"
    ShizukuGate.TOO_OLD -> "versão antiga demais"
    ShizukuGate.READY -> "autorizado"
}

private fun uidLabel(uid: Int?): String = when (uid) {
    null -> "desconhecido"
    2000 -> "UID 2000 (shell)"
    0 -> "UID 0 (root, recusado)"
    else -> "UID $uid"
}

private fun permissionLabel(granted: Boolean?): String = when (granted) {
    true -> "concedida"
    false -> "negada"
    null -> "não verificada"
}

private fun Drawable.toImageBitmap(): androidx.compose.ui.graphics.ImageBitmap {
    val width = if (intrinsicWidth > 0) intrinsicWidth.coerceAtMost(192) else 96
    val height = if (intrinsicHeight > 0) intrinsicHeight.coerceAtMost(192) else 96
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, canvas.width, canvas.height)
    draw(canvas)
    return bitmap.asImageBitmap()
}
