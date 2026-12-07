package com.example.telepatologia.phone.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.telepatologia.phone.PScreen
import com.example.telepatologia.phone.PhoneViewModel
import com.example.telepatologia.protocol.ConnState
import com.example.telepatologia.protocol.Roles
import com.example.telepatologia.protocol.ServerConfigStore
import com.example.telepatologia.protocol.Tools
import com.example.telepatologia.render.drawAnnotation
import com.example.telepatologia.render.parseColor

@Composable
fun PhoneApp(vm: PhoneViewModel) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        when (vm.screen) {
            PScreen.Home -> HomeScreen(vm)
            PScreen.Config -> ConfigScreen(vm)
            PScreen.Session -> SessionScreen(vm)
        }
    }
}

// ---------------------------------------------------------------- Inicio
@Composable
private fun HomeScreen(vm: PhoneViewModel) {
    val ctx = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.enter() else vm.homeError = "Sin permiso de cámara no se puede usar el modo Microscopio"
    }
    fun go() {
        if (vm.role == Roles.MICROSCOPE &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        ) permission.launch(Manifest.permission.CAMERA) // permiso de camara en tiempo de ejecucion
        else vm.enter()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Telepatología", fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text("Elige tu rol en la sesión:")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(vm.role == Roles.MICROSCOPE, { vm.role = Roles.MICROSCOPE }, { Text("Microscopio (cámara)") })
            FilterChip(vm.role == Roles.ANNOTATOR, { vm.role = Roles.ANNOTATOR }, { Text("Anotador") })
        }
        OutlinedTextField(
            vm.roomInput, { vm.roomInput = it.filter(Char::isDigit).take(4) },
            label = { Text("Código de sala (4 dígitos, lo muestra la TV)") },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = ::go, enabled = vm.roomInput.length == 4, modifier = Modifier.fillMaxWidth()) { Text("Entrar a la sala") }
        vm.homeError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(8.dp))
        Text("Servidor: ${vm.store.url()}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { vm.screen = PScreen.Config }, modifier = Modifier.fillMaxWidth()) { Text("Configurar servidor") }
    }
}

// ---------------------------------------------------------------- Configuracion
@Composable
private fun ConfigScreen(vm: PhoneViewModel) {
    var host by remember { mutableStateOf(vm.store.host) }
    var port by remember { mutableStateOf(vm.store.port.toString()) }
    var name by remember { mutableStateOf(vm.store.deviceName) }
    BackHandler { vm.screen = PScreen.Home }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Servidor", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Se conectará a ${ServerConfigStore.buildUrl(host, port.toIntOrNull() ?: ServerConfigStore.DEFAULT_PORT)}")
        OutlinedTextField(host, { host = it }, label = { Text("IP o host (emulador: 10.0.2.2)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("Puerto") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(name, { name = it }, label = { Text("Tu nombre (opcional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            vm.store.host = host.ifBlank { ServerConfigStore.DEFAULT_HOST }
            vm.store.port = port.toIntOrNull() ?: ServerConfigStore.DEFAULT_PORT
            vm.store.deviceName = name
            vm.screen = PScreen.Home
        }, modifier = Modifier.fillMaxWidth()) { Text("Guardar") }
        OutlinedButton(onClick = { host = ServerConfigStore.DEFAULT_HOST; port = ServerConfigStore.DEFAULT_PORT.toString() }, modifier = Modifier.fillMaxWidth()) {
            Text("Valores por defecto (ws://10.0.2.2:8080)")
        }
        TextButton(onClick = { vm.screen = PScreen.Home }) { Text("Cancelar") }
    }
}

// ---------------------------------------------------------------- Sesion
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionScreen(vm: PhoneViewModel) {
    BackHandler { vm.leave() }
    val conn by vm.client.state.collectAsState()
    val attempt by vm.client.attempt.collectAsState()
    val micro = vm.role == Roles.MICROSCOPE

    Column(Modifier.fillMaxSize()) {
        // ---- Barra superior: estado de conexion
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            val (txt, col) = when {
                conn == ConnState.Connected && vm.joined -> "Conectado" to Color(0xFF2E7D32)
                conn == ConnState.Reconnecting -> "Reconectando… ($attempt)" to Color(0xFFF9A825)
                conn == ConnState.Disconnected -> "Desconectado" to Color(0xFFC62828)
                else -> "Conectando…" to Color(0xFFF9A825)
            }
            Box(Modifier.size(12.dp).background(col, CircleShape))
            Text(" $txt", fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text(if (micro) "Microscopio" else "Anotador", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("  ·  Sala ${vm.roomInput}", fontWeight = FontWeight.Bold)
            TextButton(onClick = { vm.leave() }) { Text("Salir") }
        }

        // ---- Imagen + overlay
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
            Stage(vm, micro)
            if (vm.frozen) Tag("❄ CONGELADO", Color(0xFFFF5252), Modifier.align(Alignment.TopStart))
            else if (micro && vm.paused) Tag("⏸ PAUSADO", Color(0xFFFFD740), Modifier.align(Alignment.TopStart))
            else if (!micro && vm.shown == null) Text("Esperando imagen del microscopio…", color = Color.White)
            vm.notice?.let {
                Text(it, color = Color.Black, modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp)
                    .background(Color(0xFFFFD740), RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }

        // ---- Controles
        Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToolChip(vm, Tools.STROKE, "Trazo"); ToolChip(vm, Tools.ARROW, "Flecha")
                ToolChip(vm, Tools.CIRCLE, "Círculo"); ToolChip(vm, Tools.MARKER, "Nota")
                Box(Modifier.align(Alignment.CenterVertically).size(24.dp).background(parseColor(vm.myColor), CircleShape))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ vm.undo() }) { Text("Deshacer") }
                OutlinedButton({ vm.clearAll() }) { Text("Limpiar todo") }
                Button({ vm.toggleFreeze() }) { Text(if (vm.frozen) "Reanudar vivo" else "Congelar") }
                OutlinedButton({ vm.exportCase() }) { Text("Exportar caso") }
            }
            if (micro) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Zoom")
                    Slider(vm.zoom, { vm.applyZoom(it) }, Modifier.weight(1f).padding(horizontal = 8.dp))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
                    if (vm.hasTorch) FilterChip(vm.torchOn, { vm.applyTorch(!vm.torchOn) }, { Text("Linterna") })
                    FilterChip(vm.paused, { vm.paused = !vm.paused }, { Text(if (vm.paused) "Pausado" else "Pausa") })
                    OutlinedButton({ vm.changeFps(vm.fps - 1) }, enabled = vm.fps > 8) { Text("−") }
                    Text("${vm.fps} fps", Modifier.align(Alignment.CenterVertically))
                    OutlinedButton({ vm.changeFps(vm.fps + 1) }, enabled = vm.fps < 15) { Text("+") }
                }
            }
        }
    }

    vm.pendingMarker?.let { MarkerDialog({ vm.pendingMarker = null }, vm::confirmMarker) }
}

@Composable
private fun Tag(text: String, color: Color, modifier: Modifier) {
    Text(text, color = Color.Black, fontWeight = FontWeight.Bold,
        modifier = modifier.padding(8.dp).background(color, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp))
}

@Composable
private fun ToolChip(vm: PhoneViewModel, tool: String, label: String) {
    FilterChip(vm.tool == tool, { vm.tool = tool }, { Text(label) })
}

/**
 * Imagen (camara en vivo o frame recibido) con el overlay de anotaciones encima.
 * El Box tiene exactamente la proporcion de la imagen, asi (x,y) normalizados == punto de la imagen.
 */
@Composable
private fun Stage(vm: PhoneViewModel, micro: Boolean) {
    Box(Modifier.aspectRatio(vm.frameRatio).fillMaxSize()) {
        if (micro) CameraPreview(vm)
        // Congelado: el snapshot tapa la camara. Anotador: siempre se muestra el frame recibido.
        val img = if (micro) (if (vm.frozen) vm.shown else null) else vm.shown
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)

        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(vm.tool) {
                    detectDragGestures(
                        onDragStart = { o -> vm.beginDraw(Offset(o.x / size.width, o.y / size.height)) },
                        onDrag = { change, _ -> change.consume(); vm.dragTo(Offset(change.position.x / size.width, change.position.y / size.height)) },
                        onDragEnd = { vm.endDraw() },
                        onDragCancel = { vm.endDraw() },
                    )
                }
                .pointerInput(vm.tool) {
                    detectTapGestures(onTap = { o -> vm.tapAt(Offset(o.x / size.width, o.y / size.height)) })
                },
        ) {
            vm.annotations.forEachIndexed { i, a -> drawAnnotation(a, i + 1, showLabel = a.tool == Tools.MARKER) }
            vm.drawing?.let { drawAnnotation(it, 0, showLabel = false) }
        }
    }
}

@Composable
private fun MarkerDialog(onCancel: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Nota del marcador") },
        text = { OutlinedTextField(text, { text = it.take(120) }, singleLine = true, label = { Text("Texto") }) },
        confirmButton = { TextButton({ onOk(text) }) { Text("Agregar") } },
        dismissButton = { TextButton(onCancel) { Text("Cancelar") } },
    )
}
