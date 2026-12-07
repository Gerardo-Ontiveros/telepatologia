package com.example.telepatologia.protocol

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.random.Random

enum class ConnState { Disconnected, Connecting, Connected, Reconnecting }

/**
 * Cliente WebSocket con reconexion automatica (backoff exponencial 1s, 2s, 4s... max 15s, con jitter).
 *
 * - [handshake] se evalua en CADA apertura del socket y debe devolver el mensaje create/join, de modo que
 *   tras una caida la app vuelve a entrar a la misma sala con el mismo clientId (conserva rol y color).
 * - [frames]: flujo de frames binarios con buffer de 1 y DROP_OLDEST. Si el consumidor (decodificar JPEG)
 *   va mas lento que la red, se pierden frames viejos en vez de acumularse => latencia constante.
 */
class WsClient(private val scope: CoroutineScope) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS) // detecta conexiones muertas (el servidor tambien hace ping)
        .build()

    private val _state = MutableStateFlow(ConnState.Disconnected)
    val state: StateFlow<ConnState> = _state.asStateFlow()

    /** Numero de intento de reconexion en curso (0 si esta conectado). */
    private val _attempt = MutableStateFlow(0)
    val attempt: StateFlow<Int> = _attempt.asStateFlow()

    private val _messages = MutableSharedFlow<ServerMsg>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val messages: SharedFlow<ServerMsg> = _messages.asSharedFlow()

    private val _frames = MutableSharedFlow<Frame>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val frames: SharedFlow<Frame> = _frames.asSharedFlow()

    private val lock = Any()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var wanted = false
    private var url = ""
    private var handshake: () -> ClientMsg? = { null }
    private var retryJob: Job? = null

    fun connect(url: String, handshake: () -> ClientMsg?) {
        close()
        this.url = url
        this.handshake = handshake
        wanted = true
        _attempt.value = 0
        open(first = true)
    }

    /** Cierre voluntario: no se reintenta. */
    fun close() {
        wanted = false
        retryJob?.cancel()
        synchronized(lock) {
            socket?.close(1000, "bye")
            socket = null
        }
        _state.value = ConnState.Disconnected
        _attempt.value = 0
    }

    fun send(msg: ClientMsg): Boolean = socket?.send(Wire.encode(msg)) ?: false

    /** Bytes pendientes de enviar en el socket: se usa para no encolar frames si la red va lenta. */
    fun queueSize(): Long = socket?.queueSize() ?: Long.MAX_VALUE

    fun sendFrame(bytes: ByteArray): Boolean = socket?.send(bytes.toByteString()) ?: false

    private fun open(first: Boolean) {
        if (!wanted) return
        _state.value = if (first) ConnState.Connecting else ConnState.Reconnecting
        val request = try { Request.Builder().url(url).build() } catch (_: IllegalArgumentException) {
            wanted = false
            _state.value = ConnState.Disconnected
            _messages.tryEmit(ServerMsg.Error("bad_url", "URL invalida: $url"))
            return
        }
        // El lock garantiza que `socket` ya apunta al nuevo WebSocket antes de que corra cualquier callback
        // (un rechazo de conexion inmediato podria disparar onFailure antes de la asignacion).
        synchronized(lock) {
            socket = http.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    synchronized(lock) { if (socket !== webSocket) return }
                    _attempt.value = 0
                    _state.value = ConnState.Connected
                    handshake()?.let { webSocket.send(Wire.encode(it)) }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    Wire.decode(text)?.let { _messages.tryEmit(it) }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    FrameCodec.decode(bytes.toByteArray())?.let { _frames.tryEmit(it) }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(webSocket)
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dropped(webSocket)
            })
        }
    }

    private fun dropped(ws: WebSocket) {
        synchronized(lock) {
            if (socket !== ws) return // socket viejo: ya fue reemplazado o cerrado a proposito
            socket = null
        }
        if (!wanted) { _state.value = ConnState.Disconnected; return }
        val n = _attempt.value + 1
        _attempt.value = n
        _state.value = ConnState.Reconnecting
        // Backoff exponencial: 1s * 2^(n-1), tope 15s, +- jitter para que varios clientes no reconecten a la vez.
        val base = min(15_000L, 1000L shl min(n - 1, 4))
        val wait = base + Random.nextLong(0, 400)
        retryJob = scope.launch {
            delay(wait)
            open(first = false)
        }
    }
}
