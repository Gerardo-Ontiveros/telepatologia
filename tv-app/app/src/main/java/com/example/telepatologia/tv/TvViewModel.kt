package com.example.telepatologia.tv

import android.app.Application
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.telepatologia.protocol.ClientMsg
import com.example.telepatologia.protocol.Frame
import com.example.telepatologia.protocol.FrameCodec
import com.example.telepatologia.protocol.Peer
import com.example.telepatologia.protocol.Annotation
import com.example.telepatologia.protocol.Roles
import com.example.telepatologia.protocol.ServerConfigStore
import com.example.telepatologia.protocol.ServerMsg
import com.example.telepatologia.protocol.WsClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Screen { Home, Join, Config, Room }

class TvViewModel(app: Application) : AndroidViewModel(app) {
    val store = ServerConfigStore(app)
    val client = WsClient(viewModelScope)

    var screen by mutableStateOf(Screen.Home)
    var roomCode by mutableStateOf<String?>(null)
    var joined by mutableStateOf(false)
    var myId by mutableStateOf("")
    val peers = mutableStateListOf<Peer>()
    val annotations = mutableStateListOf<Annotation>()

    var frame by mutableStateOf<ImageBitmap?>(null)
    var snapshot by mutableStateOf<ImageBitmap?>(null)
    var frozen by mutableStateOf(false)

    /** Indice de la nota resaltada (la que tiene el foco del D-pad en la lista). */
    var selected by mutableIntStateOf(0)

    var notice by mutableStateOf<String?>(null)
    var homeError by mutableStateOf<String?>(null)
    private var noticeJob: Job? = null

    /** Imagen que se muestra: el snapshot si esta congelado, si no el ultimo frame en vivo. */
    val shown: ImageBitmap? get() = if (frozen) (snapshot ?: frame) else frame

    private val name: String
        get() = store.deviceName.ifBlank { "TV-" + store.clientId.takeLast(3) }

    init {
        viewModelScope.launch { client.messages.collect(::onMessage) }
        // Decodificar JPEG fuera del hilo principal. Si decodificar tarda mas que la red, el SharedFlow
        // (buffer 1, DROP_OLDEST) descarta frames viejos: la imagen mostrada siempre es la mas reciente.
        viewModelScope.launch(Dispatchers.Default) { client.frames.collect(::onFrame) }
    }

    fun createRoom() = enter(code = null)
    fun joinRoom(code: String) = enter(code)

    private fun enter(code: String?) {
        resetRoomState()
        roomCode = code
        homeError = null
        screen = Screen.Room
        // El handshake se reevalua en cada (re)conexion: tras crear la sala, roomCode ya existe y se reingresa con join.
        client.connect(store.url()) {
            val room = roomCode
            if (room == null) ClientMsg.Create(store.clientId, name)
            else ClientMsg.Join(room, Roles.TV, store.clientId, name)
        }
    }

    fun leave() {
        client.close()
        resetRoomState()
        roomCode = null
        screen = Screen.Home
    }

    fun exportCase() { if (!client.send(ClientMsg.CaseExport)) showNotice("Sin conexión: no se pudo exportar") }

    private fun resetRoomState() {
        joined = false
        peers.clear(); annotations.clear()
        frame = null; snapshot = null; frozen = false; selected = 0
    }

    private fun showNotice(text: String) {
        notice = text
        noticeJob?.cancel()
        noticeJob = viewModelScope.launch { delay(5000); notice = null }
    }

    private fun onMessage(m: ServerMsg) {
        when (m) {
            is ServerMsg.RoomCreated -> roomCode = m.room
            is ServerMsg.Joined -> {
                // Estado completo para quien llega tarde (o reconecta): reemplaza lo local.
                joined = true
                roomCode = m.room
                myId = m.id
                frozen = m.frozen
                peers.clear(); peers.addAll(m.peers)
                annotations.clear(); annotations.addAll(m.annotations)
            }
            is ServerMsg.PeerJoin -> { peers.removeAll { it.id == m.peer.id }; peers.add(m.peer) }
            is ServerMsg.PeerLeave -> peers.removeAll { it.id == m.id }
            is ServerMsg.AnnAdd -> if (annotations.none { it.id == m.ann.id }) annotations.add(m.ann)
            is ServerMsg.AnnStroke -> {
                // Segmentos de un trazo libre: se anexan al trazo existente (o se crea al primer segmento).
                val i = annotations.indexOfFirst { it.id == m.id }
                if (i >= 0) annotations[i] = annotations[i].copy(pts = annotations[i].pts + m.pts)
                else annotations.add(Annotation(m.id, "stroke", m.pts, null, m.author, m.color))
            }
            is ServerMsg.AnnRemove -> annotations.removeAll { it.id == m.id }
            is ServerMsg.AnnCleared -> annotations.clear()
            is ServerMsg.FreezeOn -> frozen = true
            is ServerMsg.FreezeOff -> { frozen = false; snapshot = null }
            is ServerMsg.CaseExported -> showNotice("Caso guardado en el servidor: ${m.dir}")
            is ServerMsg.Error -> when (m.code) {
                "room_not_found" -> failToHome("La sala ya no existe o el código es incorrecto")
                "bad_url" -> failToHome(m.message)
                else -> showNotice("Servidor: ${m.message}")
            }
            is ServerMsg.FrameAck -> Unit
        }
        if (selected > annotations.lastIndex) selected = annotations.lastIndex.coerceAtLeast(0)
    }

    private fun failToHome(msg: String) {
        client.close()
        resetRoomState()
        roomCode = null
        screen = Screen.Home
        homeError = msg
    }

    private fun onFrame(f: Frame) {
        val bmp = BitmapFactory.decodeByteArray(f.jpeg, 0, f.jpeg.size)?.asImageBitmap() ?: return
        if (f.type == FrameCodec.TYPE_SNAPSHOT) snapshot = bmp
        else if (!frozen) frame = bmp // mientras esta congelado se ignora el vivo
    }

    override fun onCleared() { client.close() }
}
