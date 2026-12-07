package com.example.telepatologia.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.example.telepatologia.protocol.Annotation
import com.example.telepatologia.protocol.ConnState
import com.example.telepatologia.protocol.Peer
import com.example.telepatologia.protocol.Roles
import com.example.telepatologia.protocol.ServerConfigStore
import com.example.telepatologia.render.drawAnnotation
import com.example.telepatologia.render.parseColor
import com.example.telepatologia.render.toolLabel
import com.example.telepatologia.tv.Screen
import com.example.telepatologia.tv.TvViewModel

@Composable
fun TvApp(vm: TvViewModel) {
    Box(Modifier.fillMaxSize().background(TvColors.Bg)) {
        when (vm.screen) {
            Screen.Home -> HomeScreen(vm)
            Screen.Join -> JoinScreen(vm)
            Screen.Config -> ConfigScreen(vm)
            Screen.Room -> RoomScreen(vm)
        }
    }
}

// ---------------------------------------------------------------- Inicio
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HomeScreen(vm: TvViewModel) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() }
    Column(
        Modifier.fillMaxSize().padding(80.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Telepatología", fontSize = 64.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text("Microscopio con anotaciones en tiempo real", fontSize = 28.sp, color = TvColors.TextDim)
        Spacer(Modifier.height(48.dp))
        TvButton("Crear sala (mostrar código)", { vm.createRoom() }, Modifier.width(560.dp).focusRequester(first), primary = true, fontSize = 32)
        Spacer(Modifier.height(20.dp))
        TvButton("Unirme con un código", { vm.screen = Screen.Join }, Modifier.width(560.dp), fontSize = 32)
        Spacer(Modifier.height(20.dp))
        TvButton("Configurar servidor", { vm.screen = Screen.Config }, Modifier.width(560.dp), fontSize = 32)
        Spacer(Modifier.height(32.dp))
        Text("Servidor: ${vm.store.url()}", fontSize = 24.sp, color = TvColors.TextDim)
        vm.homeError?.let { Text(it, fontSize = 26.sp, color = TvColors.Bad, modifier = Modifier.padding(top = 12.dp)) }
    }
}

// ---------------------------------------------------------------- Unirse con codigo
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun JoinScreen(vm: TvViewModel) {
    var code by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() }
    BackHandler { vm.screen = Screen.Home }
    Column(Modifier.fillMaxSize().padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("Código de la sala", fontSize = 36.sp, color = TvColors.TextDim)
        Text(
            (0 until 4).joinToString("  ") { code.getOrNull(it)?.toString() ?: "_" },
            fontSize = 96.sp, fontWeight = FontWeight.Bold, color = Color.White,
        )
        Spacer(Modifier.height(24.dp))
        // Teclado numerico propio: se maneja completo con el D-pad (sin teclado en pantalla).
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "Borrar", "0", "Unirme")
        for (r in 0 until 4) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                for (c in 0 until 3) {
                    val k = keys[r * 3 + c]
                    val mod = Modifier.width(220.dp).let { if (k == "1") it.focusRequester(first) else it }
                    TvButton(
                        k, modifier = mod, primary = k == "Unirme", fontSize = 32,
                        onClick = {
                            when (k) {
                                "Borrar" -> code = code.dropLast(1)
                                "Unirme" -> if (code.length == 4) vm.joinRoom(code)
                                else -> if (code.length < 4) code += k
                            }
                        },
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Configuracion
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ConfigScreen(vm: TvViewModel) {
    var host by remember { mutableStateOf(vm.store.host) }
    var port by remember { mutableStateOf(vm.store.port.toString()) }
    var name by remember { mutableStateOf(vm.store.deviceName) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() }
    BackHandler { vm.screen = Screen.Home }
    Column(Modifier.fillMaxSize().padding(80.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text("Servidor", fontSize = 48.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text("Se conectará a ${ServerConfigStore.buildUrl(host, port.toIntOrNull() ?: ServerConfigStore.DEFAULT_PORT)}", fontSize = 26.sp, color = TvColors.TextDim)
        TvTextField("IP o host del servidor (emulador: 10.0.2.2)", host, { host = it }, Modifier.width(800.dp).focusRequester(first))
        TvTextField("Puerto", port, { port = it.filter(Char::isDigit).take(5) }, Modifier.width(300.dp), numeric = true)
        TvTextField("Nombre de esta TV (opcional)", name, { name = it }, Modifier.width(800.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            TvButton("Guardar", {
                vm.store.host = host.ifBlank { ServerConfigStore.DEFAULT_HOST }
                vm.store.port = port.toIntOrNull() ?: ServerConfigStore.DEFAULT_PORT
                vm.store.deviceName = name
                vm.screen = Screen.Home
            }, primary = true)
            TvButton("Valores por defecto", { host = ServerConfigStore.DEFAULT_HOST; port = ServerConfigStore.DEFAULT_PORT.toString() })
            TvButton("Cancelar", { vm.screen = Screen.Home })
        }
    }
}

// ---------------------------------------------------------------- Sala
private fun roleLabel(role: String) = when (role) {
    Roles.TV -> "TV"
    Roles.MICROSCOPE -> "Microscopio"
    Roles.ANNOTATOR -> "Anotador"
    else -> role
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RoomScreen(vm: TvViewModel) {
    BackHandler { vm.leave() }
    val conn by vm.client.state.collectAsState()
    val attempt by vm.client.attempt.collectAsState()
    val exportFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { exportFocus.requestFocus() }

    Row(Modifier.fillMaxSize().padding(24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        // ---- Stream + overlay de anotaciones
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            StreamView(vm)
            Row(Modifier.align(Alignment.TopStart), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ConnBadge(conn, attempt, vm.joined)
                if (vm.frozen) Badge("❄ IMAGEN CONGELADA", TvColors.Bad)
                else if (vm.shown != null) Badge("● EN VIVO", TvColors.Ok)
            }
            vm.notice?.let {
                Text(
                    it, fontSize = 26.sp, color = Color.Black,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)
                        .background(TvColors.Warn, RoundedCornerShape(12.dp)).padding(horizontal = 24.dp, vertical = 12.dp),
                )
            }
        }
        // ---- Panel derecho
        Column(
            Modifier.width(460.dp).fillMaxHeight().background(TvColors.Panel, RoundedCornerShape(20.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("SALA", fontSize = 24.sp, color = TvColors.TextDim)
            Text(vm.roomCode ?: "····", fontSize = 84.sp, fontWeight = FontWeight.Bold, color = Color.White, letterSpacing = 6.sp)
            PeerList(vm.peers, vm.myId)
            Text("Notas (${vm.annotations.size})  ▲▼", fontSize = 26.sp, color = TvColors.TextDim)
            NoteList(vm, Modifier.weight(1f).fillMaxWidth().heightIn(min = 140.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvButton("Exportar", { vm.exportCase() }, Modifier.weight(1f).focusRequester(exportFocus), primary = true, fontSize = 24)
                TvButton("Salir", { vm.leave() }, Modifier.weight(1f), fontSize = 24)
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun StreamView(vm: TvViewModel) {
    val img = vm.shown
    val ratio = img?.let { it.width.toFloat() / it.height } ?: (4f / 3f)
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(0f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "p")
    // El Box tiene EXACTAMENTE la proporcion de la imagen y el Canvas lo llena: asi las coordenadas
    // normalizadas (0..1) de las anotaciones coinciden con la imagen sin letterbox que corrija.
    Box(Modifier.padding(top = 64.dp).aspectRatio(ratio).background(Color.Black)) {
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        else Text("Esperando imagen del microscopio…", fontSize = 32.sp, color = TvColors.TextDim, modifier = Modifier.align(Alignment.Center))
        Canvas(Modifier.fillMaxSize()) {
            vm.annotations.forEachIndexed { i, a -> if (i != vm.selected) drawAnnotation(a, i + 1) }
            // La seleccionada se dibuja al final (encima) y con halo pulsante.
            vm.annotations.getOrNull(vm.selected)?.let { drawAnnotation(it, vm.selected + 1, highlighted = true, pulse = pulse) }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun NoteList(vm: TvViewModel, modifier: Modifier) {
    if (vm.annotations.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("Sin anotaciones todavía", fontSize = 24.sp, color = TvColors.TextDim)
        }
        return
    }
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(vm.annotations, key = { _, a -> a.id }) { i, a ->
            NoteRow(i, a, vm.peers.firstOrNull { it.id == a.author }?.name, selected = i == vm.selected, onFocus = { vm.selected = i })
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun NoteRow(index: Int, a: Annotation, author: String?, selected: Boolean, onFocus: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val title = if (a.tool == "marker" && !a.text.isNullOrBlank()) a.text else toolLabel(a.tool)
    Row(
        Modifier.fillMaxWidth()
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocus() }
            .background(if (focused) Color(0xFF3B4A5E) else TvColors.Button, shape)
            .border(if (focused) 5.dp else if (selected) 2.dp else 0.dp, if (focused) TvColors.FocusRing else parseColor(a.color), shape)
            .clickable { onFocus() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(28.dp).background(parseColor(a.color), CircleShape))
        Column {
            Text("#${index + 1}  $title", fontSize = 26.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${toolLabel(a.tool)} · ${author ?: "—"}", fontSize = 20.sp, color = TvColors.TextDim, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PeerList(peers: List<Peer>, myId: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Conectados (${peers.size})", fontSize = 24.sp, color = TvColors.TextDim)
        peers.take(5).forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(16.dp).background(parseColor(p.color), CircleShape))
                Text(
                    "${roleLabel(p.role)} · ${p.name.ifBlank { p.id }}" + if (p.id == myId) " (esta TV)" else "",
                    fontSize = 20.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Badge(text: String, color: Color) {
    Text(
        text, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.Black,
        modifier = Modifier.background(color, RoundedCornerShape(10.dp)).padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
private fun ConnBadge(conn: ConnState, attempt: Int, joined: Boolean) {
    when {
        conn == ConnState.Connected && joined -> Badge("Conectado", TvColors.Ok)
        conn == ConnState.Connected || conn == ConnState.Connecting -> Badge("Conectando…", TvColors.Warn)
        conn == ConnState.Reconnecting -> Badge("Reconectando… (intento $attempt)", TvColors.Warn)
        else -> Badge("Desconectado", TvColors.Bad)
    }
}
