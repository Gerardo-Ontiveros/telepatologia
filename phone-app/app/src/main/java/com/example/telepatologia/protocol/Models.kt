package com.example.telepatologia.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Modelos del protocolo JSON (ver PROTOCOL.md). Este paquete es IDENTICO en tv-app y phone-app.
 * El campo discriminador de cada mensaje se llama "t".
 */
object Roles {
    const val TV = "tv"
    const val MICROSCOPE = "microscope"
    const val ANNOTATOR = "annotator"
}

object Tools {
    const val STROKE = "stroke"   // pts: x0,y0,x1,y1,...
    const val ARROW = "arrow"     // pts: x1,y1 (cola), x2,y2 (punta)
    const val CIRCLE = "circle"   // pts: cx,cy, ex,ey (punto del borde)
    const val MARKER = "marker"   // pts: x,y  + text
}

@Serializable
data class Peer(val id: String, val role: String, val name: String = "", val color: String = "")

/** Coordenadas SIEMPRE normalizadas 0..1 respecto a la imagen (origen arriba-izquierda). */
@Serializable
data class Annotation(
    val id: String,
    val tool: String,
    val pts: List<Float>,
    val text: String? = null,
    val author: String = "",
    val color: String = "#FFFFFF",
    val ts: Long = 0,
)

/** Cliente -> servidor */
@Serializable
sealed interface ClientMsg {
    @Serializable @SerialName("create")
    data class Create(val clientId: String, val name: String, val role: String = Roles.TV) : ClientMsg

    @Serializable @SerialName("join")
    data class Join(val room: String, val role: String, val clientId: String, val name: String) : ClientMsg

    @Serializable @SerialName("ann:add")
    data class AnnAdd(val ann: Annotation) : ClientMsg

    @Serializable @SerialName("ann:stroke")
    data class AnnStroke(val id: String, val pts: List<Float>, val end: Boolean = false) : ClientMsg

    @Serializable @SerialName("ann:undo") data object AnnUndo : ClientMsg
    @Serializable @SerialName("ann:clear") data object AnnClear : ClientMsg
    @Serializable @SerialName("freeze") data object Freeze : ClientMsg
    @Serializable @SerialName("resume") data object Resume : ClientMsg
    @Serializable @SerialName("case:export") data object CaseExport : ClientMsg
}

/** Servidor -> cliente */
@Serializable
sealed interface ServerMsg {
    @Serializable @SerialName("room:created")
    data class RoomCreated(val room: String) : ServerMsg

    @Serializable @SerialName("joined")
    data class Joined(
        val room: String, val id: String, val role: String, val color: String,
        val peers: List<Peer> = emptyList(), val frozen: Boolean = false,
        val annotations: List<Annotation> = emptyList(),
    ) : ServerMsg

    @Serializable @SerialName("peer:join") data class PeerJoin(val peer: Peer) : ServerMsg
    @Serializable @SerialName("peer:leave") data class PeerLeave(val id: String) : ServerMsg
    @Serializable @SerialName("ann:add") data class AnnAdd(val ann: Annotation) : ServerMsg

    @Serializable @SerialName("ann:stroke")
    data class AnnStroke(
        val id: String, val pts: List<Float>, val end: Boolean = false,
        val color: String = "#FFFFFF", val author: String = "",
    ) : ServerMsg

    @Serializable @SerialName("ann:remove") data class AnnRemove(val id: String, val by: String = "") : ServerMsg
    @Serializable @SerialName("ann:cleared") data class AnnCleared(val by: String = "") : ServerMsg
    @Serializable @SerialName("freeze:on") data class FreezeOn(val by: String = "", val frameId: Long = 0) : ServerMsg
    @Serializable @SerialName("freeze:off") data class FreezeOff(val by: String = "") : ServerMsg
    @Serializable @SerialName("frame:ack") data class FrameAck(val id: Long) : ServerMsg

    @Serializable @SerialName("case:exported")
    data class CaseExported(val dir: String, val snapshot: Boolean = false, val annotations: Int = 0, val by: String = "") : ServerMsg

    @Serializable @SerialName("error") data class Error(val code: String, val message: String = "") : ServerMsg
}

object Wire {
    val json = Json {
        classDiscriminator = "t"
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    fun encode(msg: ClientMsg): String = json.encodeToString(ClientMsg.serializer(), msg)

    /** null si el mensaje es de un tipo desconocido o esta mal formado (se ignora, no se cae). */
    fun decode(text: String): ServerMsg? =
        try { json.decodeFromString(ServerMsg.serializer(), text) } catch (_: Exception) { null }
}
