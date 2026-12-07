package com.example.telepatologia.phone

import android.app.Application
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.camera.core.Camera
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.telepatologia.phone.camera.FrameStreamer
import com.example.telepatologia.protocol.Annotation
import com.example.telepatologia.protocol.ClientMsg
import com.example.telepatologia.protocol.ConnState
import com.example.telepatologia.protocol.Frame
import com.example.telepatologia.protocol.FrameCodec
import com.example.telepatologia.protocol.Peer
import com.example.telepatologia.protocol.Roles
import com.example.telepatologia.protocol.ServerConfigStore
import com.example.telepatologia.protocol.ServerMsg
import com.example.telepatologia.protocol.Tools
import com.example.telepatologia.protocol.WsClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.hypot

enum class PScreen { Home, Config, Session }

class PhoneViewModel(app: Application) : AndroidViewModel(app) {
    val store = ServerConfigStore(app)
    val client = WsClient(viewModelScope)

    var screen by mutableStateOf(PScreen.Home)
    var role by mutableStateOf(Roles.ANNOTATOR)
    var roomInput by mutableStateOf("")
    var homeError by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)
    private var noticeJob: Job? = null

    // ---- Estado de la sala
    private var roomCode: String? = null
    var joined by mutableStateOf(false)
    var myId by mutableStateOf("")
    var myColor by mutableStateOf("#FFFFFF")
    val peers = mutableStateListOf<Peer>()
    val annotations = mutableStateListOf<Annotation>()
    var frame by mutableStateOf<ImageBitmap?>(null)
    var snapshot by mutableStateOf<ImageBitmap?>(null)
    var frozen by mutableStateOf(false)
    val shown: ImageBitmap? get() = if (frozen) (snapshot ?: frame) else frame

    // ---- Dibujo
    var tool by mutableStateOf(Tools.STROKE)
    /** Anotacion en construccion (vista previa local mientras el dedo esta abajo). */
    var drawing by mutableStateOf<Annotation?>(null)
    /** Posicion normalizada de un marcador esperando su texto. */
    var pendingMarker by mutableStateOf<Offset?>(null)
    private var pendingPts = ArrayList<Float>()
    private var lastFlush = 0L
    private var dragStart: Offset? = null

    // ---- Microscopio
    var paused by mutableStateOf(false)
    var zoom by mutableFloatStateOf(0f)
    var torchOn by mutableStateOf(false)
    var hasTorch by mutableStateOf(false)
    var fps by mutableIntStateOf(store.fps)
    /** Proporcion ancho/alto de la imagen (tras rotar). El overlay usa esta misma proporcion. */
    var frameRatio by mutableFloatStateOf(3f / 4f)
    var camera: Camera? = null

    val streamer = FrameStreamer(
        client,
        canSend = { role == Roles.MICROSCOPE && joined && !paused && !frozen },
        fps = { fps },
        onFrameSize = { w, h -> val r = w.toFloat() / h; if (r != frameRatio) frameRatio = r },
    )

    private val name get() = store.deviceName.ifBlank { android.os.Build.MODEL ?: "Telefono" }

    init {
        viewModelScope.launch { client.messages.collect(::onMessage) }
        // Decodificacion fuera del hilo principal; el flow descarta frames viejos si va lento (ver WsClient).
        viewModelScope.launch(Dispatchers.Default) { client.frames.collect(::onFrame) }
        viewModelScope.launch { client.state.collect { if (it != ConnState.Connected) streamer.reset() } }
    }

    fun enter() {
        val code = roomInput.trim()
        if (code.length != 4) { homeError = "El código tiene 4 dígitos"; return }
        resetRoomState()
        homeError = null
        roomCode = code
        screen = PScreen.Session
        val r = role
        // El handshake se reevalua en cada reconexion: se vuelve a unir con el mismo clientId (mismo color/rol).
        client.connect(store.url()) { ClientMsg.Join(code, r, store.clientId, name) }
    }

    fun leave() {
        client.close()
        resetRoomState()
        screen = PScreen.Home
    }

    private fun resetRoomState() {
        joined = false; peers.clear(); annotations.clear()
        frame = null; snapshot = null; frozen = false
        drawing = null; pendingMarker = null; paused = false; torchOn = false
    }

    private fun showNotice(t: String) {
        notice = t
        noticeJob?.cancel()
        noticeJob = viewModelScope.launch { delay(4000); notice = null }
    }

    fun homeErrorFromCamera(msg: String) = showNotice(msg)

    private fun failToHome(msg: String) { leave(); homeError = msg }

    // ---------------------------------------------------------------- mensajes del servidor
    private fun onMessage(m: ServerMsg) {
        when (m) {
            is ServerMsg.Joined -> {
                joined = true
                myId = m.id; myColor = m.color; frozen = m.frozen
                peers.clear(); peers.addAll(m.peers)
                annotations.clear(); annotations.addAll(m.annotations) // estado completo (llegada tardia / reconexion)
            }
            is ServerMsg.PeerJoin -> { peers.removeAll { it.id == m.peer.id }; peers.add(m.peer) }
            is ServerMsg.PeerLeave -> peers.removeAll { it.id == m.id }
            is ServerMsg.AnnAdd -> if (annotations.none { it.id == m.ann.id }) annotations.add(m.ann)
            is ServerMsg.AnnStroke -> {
                val i = annotations.indexOfFirst { it.id == m.id }
                if (i >= 0) annotations[i] = annotations[i].copy(pts = annotations[i].pts + m.pts)
                else annotations.add(Annotation(m.id, Tools.STROKE, m.pts, null, m.author, m.color))
            }
            is ServerMsg.AnnRemove -> annotations.removeAll { it.id == m.id }
            is ServerMsg.AnnCleared -> annotations.clear()
            is ServerMsg.FreezeOn -> frozen = true
            is ServerMsg.FreezeOff -> { frozen = false; snapshot = null }
            is ServerMsg.FrameAck -> streamer.onAck()
            is ServerMsg.CaseExported -> showNotice("Caso guardado en el servidor: ${m.dir}")
            is ServerMsg.Error -> when (m.code) {
                "room_not_found" -> failToHome("La sala no existe (revisa el código)")
                "microscope_taken" -> failToHome("Ya hay un microscopio en esa sala")
                "bad_url" -> failToHome(m.message)
                else -> showNotice("Servidor: ${m.message}")
            }
            is ServerMsg.RoomCreated -> Unit
        }
    }

    private fun onFrame(f: Frame) {
        // El microscopio ve su propia camara en vivo; solo necesita el snapshot cuando se congela.
        if (f.type == FrameCodec.TYPE_LIVE && role == Roles.MICROSCOPE) return
        val bmp = BitmapFactory.decodeByteArray(f.jpeg, 0, f.jpeg.size) ?: return
        val img = bmp.asImageBitmap()
        if (f.type == FrameCodec.TYPE_SNAPSHOT) snapshot = img
        else if (!frozen) frame = img
        if (role != Roles.MICROSCOPE) frameRatio = bmp.width.toFloat() / bmp.height
    }

    // ---------------------------------------------------------------- acciones
    fun toggleFreeze() { client.send(if (frozen) ClientMsg.Resume else ClientMsg.Freeze) }
    fun undo() { client.send(ClientMsg.AnnUndo) }
    fun clearAll() { client.send(ClientMsg.AnnClear) }
    fun exportCase() { if (!client.send(ClientMsg.CaseExport)) showNotice("Sin conexión") }

    fun changeFps(v: Int) { fps = v.coerceIn(8, 15); store.fps = fps }

    fun applyZoom(v: Float) { zoom = v; camera?.cameraControl?.setLinearZoom(v) }
    fun applyTorch(on: Boolean) { torchOn = on; camera?.cameraControl?.enableTorch(on) }

    // ---------------------------------------------------------------- dibujo / sincronizacion
    // Cada gesto se dibuja local al instante (sin esperar al servidor) y se envia en paralelo.
    // El servidor no devuelve el eco al emisor; solo reenvia a los demas de la sala.
    fun beginDraw(p: Offset) {
        if (!joined) return
        val id = "a-" + UUID.randomUUID().toString().take(10)
        dragStart = p
        when (tool) {
            Tools.STROKE -> {
                drawing = Annotation(id, Tools.STROKE, listOf(p.x, p.y), author = myId, color = myColor)
                pendingPts = arrayListOf()
                lastFlush = SystemClock.uptimeMillis()
                // El primer punto se manda ya: los demas ven donde empieza el trazo sin esperar.
                client.send(ClientMsg.AnnStroke(id, listOf(p.x, p.y)))
            }
            Tools.ARROW, Tools.CIRCLE -> drawing = Annotation(id, tool, listOf(p.x, p.y, p.x, p.y), author = myId, color = myColor)
        }
    }

    fun dragTo(p: Offset) {
        val d = drawing ?: return
        val q = Offset(p.x.coerceIn(0f, 1f), p.y.coerceIn(0f, 1f))
        if (d.tool == Tools.STROKE) {
            drawing = d.copy(pts = d.pts + listOf(q.x, q.y))
            pendingPts.add(q.x); pendingPts.add(q.y)
            // Trazo por segmentos: se agrupan los puntos y se envian cada ~40 ms (25 msg/s max)
            // para ver el trazo crecer en las TVs sin saturar el servidor.
            val now = SystemClock.uptimeMillis()
            if (now - lastFlush >= 40) flushStroke(d.id, end = false, last = drawing!!.pts)
        } else {
            val s = dragStart ?: return
            drawing = d.copy(pts = listOf(s.x, s.y, q.x, q.y))
        }
    }

    fun endDraw() {
        val d = drawing ?: return
        drawing = null
        dragStart = null
        if (d.tool == Tools.STROKE) {
            flushStroke(d.id, end = true, last = d.pts)
            annotations.add(d)
        } else {
            val moved = hypot(d.pts[2] - d.pts[0], d.pts[3] - d.pts[1])
            if (moved > 0.01f) { // un toque sin arrastre no crea flechas/circulos
                annotations.add(d)
                client.send(ClientMsg.AnnAdd(d))
            }
        }
    }

    /** Envia los puntos acumulados. Con end=true siempre se envia (aunque no queden puntos) para cerrar el trazo. */
    private fun flushStroke(id: String, end: Boolean, last: List<Float>) {
        if (pendingPts.isEmpty() && !end) return
        // ann:stroke exige al menos un punto: si no quedaba ninguno pendiente se repite el ultimo.
        val pts = if (pendingPts.isEmpty()) last.takeLast(2) else pendingPts.toList()
        client.send(ClientMsg.AnnStroke(id, pts, end))
        pendingPts = arrayListOf()
        lastFlush = SystemClock.uptimeMillis()
    }

    fun tapAt(p: Offset) {
        if (tool == Tools.MARKER && joined) pendingMarker = p
    }

    fun confirmMarker(text: String) {
        val p = pendingMarker ?: return
        pendingMarker = null
        val a = Annotation("a-" + UUID.randomUUID().toString().take(10), Tools.MARKER, listOf(p.x, p.y), text.trim(), myId, myColor)
        annotations.add(a)
        client.send(ClientMsg.AnnAdd(a))
    }

    override fun onCleared() { client.close() }
}
