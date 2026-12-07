package com.example.telepatologia.protocol

import android.content.Context
import java.util.UUID

/**
 * Configuracion persistente (SharedPreferences). La URL del servidor NUNCA va fija en el codigo:
 * se pide en la pantalla de configuracion. Por defecto ws://10.0.2.2:8080 (host del emulador).
 */
class ServerConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("telepatologia", Context.MODE_PRIVATE)

    var host: String
        get() = prefs.getString("host", DEFAULT_HOST) ?: DEFAULT_HOST
        set(v) = prefs.edit().putString("host", v.trim()).apply()

    var port: Int
        get() = prefs.getInt("port", DEFAULT_PORT)
        set(v) = prefs.edit().putInt("port", v).apply()

    var deviceName: String
        get() = prefs.getString("name", "") ?: ""
        set(v) = prefs.edit().putString("name", v.trim()).apply()

    var fps: Int
        get() = prefs.getInt("fps", 10)
        set(v) = prefs.edit().putInt("fps", v.coerceIn(8, 15)).apply()

    /** Id estable de esta instalacion: permite reconectar conservando rol y color en la sala. */
    val clientId: String
        get() = prefs.getString("clientId", null) ?: ("c-" + UUID.randomUUID().toString().take(12))
            .also { prefs.edit().putString("clientId", it).apply() }

    /** ws://host:puerto. Acepta que el usuario escriba "ws://", "http://" o una barra final en el host. */
    fun url(): String = buildUrl(host, port)

    companion object {
        const val DEFAULT_HOST = "10.0.2.2"
        const val DEFAULT_PORT = 8080

        fun buildUrl(host: String, port: Int): String {
            val h = host.trim().removePrefix("ws://").removePrefix("wss://")
                .removePrefix("http://").removePrefix("https://").trimEnd('/')
            return "ws://$h:$port"
        }
    }
}
