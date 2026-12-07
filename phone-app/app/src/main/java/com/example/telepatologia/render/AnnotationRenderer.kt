package com.example.telepatologia.render

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.example.telepatologia.protocol.Annotation
import com.example.telepatologia.protocol.Tools
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Dibujo de anotaciones. Archivo IDENTICO en tv-app y phone-app.
 *
 * Sincronizacion: las anotaciones viajan en coordenadas normalizadas (0..1) respecto a la imagen, por eso
 * el mismo dato se ve en el mismo punto de la imagen sin importar la resolucion de cada pantalla.
 * Aqui se multiplican por el tamano del Canvas (que ocupa EXACTAMENTE el area de la imagen).
 */
fun parseColor(hex: String): Color = try {
    Color(android.graphics.Color.parseColor(hex))
} catch (_: IllegalArgumentException) {
    Color.White
}

fun DrawScope.drawAnnotation(
    a: Annotation,
    number: Int,
    highlighted: Boolean = false,
    pulse: Float = 1f,
    baseWidth: Float = (min(size.width, size.height) * 0.006f).coerceAtLeast(3f),
    showLabel: Boolean = true,
) {
    val color = parseColor(a.color)
    val w = size.width
    val h = size.height
    val p = a.pts
    val sw = if (highlighted) baseWidth * 1.8f else baseWidth
    fun pt(i: Int) = Offset(p[i * 2] * w, p[i * 2 + 1] * h)
    val halo = Color.White.copy(alpha = 0.55f + 0.45f * pulse)

    /** Contorno blanco debajo del trazo para la anotacion seleccionada (se ve a 3 metros). */
    fun withHalo(draw: (Color, Float) -> Unit) {
        if (highlighted) draw(halo, sw * 2.2f)
        draw(color, sw)
    }

    when (a.tool) {
        Tools.STROKE -> {
            if (p.size < 2) return
            if (p.size == 2) {
                withHalo { c, s -> drawCircle(c, s * 0.8f, pt(0)) }
            } else {
                val path = Path().apply {
                    moveTo(pt(0).x, pt(0).y)
                    for (i in 1 until p.size / 2) lineTo(pt(i).x, pt(i).y)
                }
                withHalo { c, s -> drawPath(path, c, style = Stroke(s, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
            }
        }
        Tools.ARROW -> if (p.size >= 4) {
            val from = pt(0); val to = pt(1)
            val ang = atan2(to.y - from.y, to.x - from.x)
            val head = min(w, h) * 0.05f
            val l = Offset(to.x - head * cos(ang - 0.45f), to.y - head * sin(ang - 0.45f))
            val r = Offset(to.x - head * cos(ang + 0.45f), to.y - head * sin(ang + 0.45f))
            withHalo { c, s ->
                drawLine(c, from, to, s, StrokeCap.Round)
                drawLine(c, to, l, s, StrokeCap.Round)
                drawLine(c, to, r, s, StrokeCap.Round)
            }
        }
        Tools.CIRCLE -> if (p.size >= 4) {
            val c0 = pt(0); val e = pt(1)
            val radius = hypot(e.x - c0.x, e.y - c0.y).coerceAtLeast(2f)
            withHalo { c, s -> drawCircle(c, radius, c0, style = Stroke(s)) }
        }
        Tools.MARKER -> if (p.size >= 2) {
            val at = pt(0)
            val r = min(w, h) * (if (highlighted) 0.032f else 0.026f)
            if (highlighted) drawCircle(halo, r * 1.35f, at)
            drawCircle(color, r, at)
            drawCircle(Color.Black.copy(alpha = 0.6f), r, at, style = Stroke(2f))
            drawLabel(number.toString(), at.x, at.y + r * 0.35f, r * 1.25f, Color.Black, centered = true)
        }
    }

    // Etiqueta con el numero de la nota junto a la anotacion (mismo numero que la lista de la TV).
    if (showLabel && a.tool != Tools.MARKER && p.size >= 2) {
        drawLabel("$number", pt(0).x + baseWidth * 2, pt(0).y - baseWidth * 2, min(w, h) * 0.035f, color, centered = false)
    }
    if (a.tool == Tools.MARKER && !a.text.isNullOrBlank() && showLabel) {
        val at = pt(0)
        val r = min(w, h) * 0.026f
        drawLabel(a.text, at.x + r * 1.6f, at.y + r * 0.4f, min(w, h) * 0.04f, Color.White, centered = false, shadow = true)
    }
}

private fun DrawScope.drawLabel(text: String, x: Float, y: Float, sizePx: Float, color: Color, centered: Boolean, shadow: Boolean = true) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toArgb()
        textSize = sizePx
        typeface = Typeface.DEFAULT_BOLD
        textAlign = if (centered) Paint.Align.CENTER else Paint.Align.LEFT
        if (shadow && !centered) setShadowLayer(sizePx * 0.15f, 0f, 0f, android.graphics.Color.BLACK)
    }
    drawIntoCanvas { it.nativeCanvas.drawText(text, x, y, paint) }
}

private fun Color.toArgb(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt(),
)

/** Nombre legible de una herramienta (para la lista de notas de la TV y la UI del telefono). */
fun toolLabel(tool: String): String = when (tool) {
    Tools.STROKE -> "Trazo"
    Tools.ARROW -> "Flecha"
    Tools.CIRCLE -> "Circulo"
    Tools.MARKER -> "Marcador"
    else -> tool
}
