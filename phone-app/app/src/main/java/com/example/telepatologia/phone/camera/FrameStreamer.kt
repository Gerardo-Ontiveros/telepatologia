package com.example.telepatologia.phone.camera

import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.example.telepatologia.protocol.FrameCodec
import com.example.telepatologia.protocol.WsClient
import java.util.concurrent.atomic.AtomicInteger

/**
 * Analizador de CameraX: convierte cada frame a JPEG y lo envia por el WebSocket.
 *
 * CONTROL DE FLUJO (la latencia nunca se acumula). Un frame se DESCARTA (no se encola) si:
 *   1. todavia no toca por el fps configurado (8-15 fps),
 *   2. ya hay [MAX_IN_FLIGHT] frames enviados sin `frame:ack` del servidor (la red/servidor va lento),
 *   3. el socket tiene mas de [MAX_QUEUE_BYTES] pendientes de salir (OkHttp encola en memoria).
 * Ademas ImageAnalysis usa STRATEGY_KEEP_ONLY_LATEST: si analyze() tarda, CameraX tira los frames viejos.
 * Si un ack se pierde, tras [ACK_TIMEOUT_MS] sin ningun ack se reinicia la ventana para no quedarse trabado.
 */
class FrameStreamer(
    private val client: WsClient,
    private val canSend: () -> Boolean,
    private val fps: () -> Int,
    private val onFrameSize: (Int, Int) -> Unit,
) : ImageAnalysis.Analyzer {

    private val inFlight = AtomicInteger(0)
    @Volatile private var lastAckAt = 0L
    @Volatile private var lastSentAt = 0L
    private var nextId = 1L

    fun onAck() {
        inFlight.updateAndGet { (it - 1).coerceAtLeast(0) }
        lastAckAt = SystemClock.elapsedRealtime()
    }

    /** Al reconectar, los acks pendientes se perdieron con el socket anterior. */
    fun reset() { inFlight.set(0) }

    override fun analyze(image: ImageProxy) {
        try {
            if (!canSend()) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastSentAt < 1000L / fps().coerceIn(8, 15)) return                // (1)
            if (inFlight.get() >= MAX_IN_FLIGHT) {                                       // (2)
                if (now - maxOf(lastAckAt, lastSentAt) < ACK_TIMEOUT_MS) return
                inFlight.set(0)
            }
            if (client.queueSize() > MAX_QUEUE_BYTES) return                             // (3)

            val enc = YuvJpeg.encode(image, JPEG_QUALITY)
            onFrameSize(enc.width, enc.height)
            val bytes = FrameCodec.encode(FrameCodec.TYPE_LIVE, nextId++, System.currentTimeMillis(), enc.jpeg)
            if (client.sendFrame(bytes)) {
                inFlight.incrementAndGet()
                lastSentAt = now
            }
        } finally {
            image.close() // siempre liberar el ImageProxy o CameraX deja de entregar frames
        }
    }

    companion object {
        const val JPEG_QUALITY = 65
        const val MAX_IN_FLIGHT = 2
        const val ACK_TIMEOUT_MS = 1000L
        const val MAX_QUEUE_BYTES = 256 * 1024L
    }
}
