package com.example.telepatologia.phone.camera

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream

/** JPEG ya codificado y sus dimensiones FINALES (despues de rotar a vertical/horizontal correcta). */
class EncodedFrame(val jpeg: ByteArray, val width: Int, val height: Int)

/**
 * Conversion YUV_420_888 (ImageAnalysis) -> NV21 -> (rotacion) -> JPEG.
 *
 * Por que NV21: YuvImage.compressToJpeg solo acepta NV21/YUY2, y es el codificador JPEG por hardware/NEON
 * del sistema, mucho mas rapido que pasar por Bitmap. La rotacion se hace SOBRE los bytes YUV (barato a
 * 640x480) para que el JPEG salga ya "derecho": los receptores usan BitmapFactory, que ignora el EXIF.
 */
object YuvJpeg {

    fun encode(image: ImageProxy, quality: Int): EncodedFrame {
        val w = image.width
        val h = image.height
        var data = toNv21(image)
        var ow = w
        var oh = h
        when (image.imageInfo.rotationDegrees) {
            90 -> { data = rotate90(data, w, h); ow = h; oh = w }
            180 -> data = rotate180(data, w, h)
            270 -> { data = rotate270(data, w, h); ow = h; oh = w }
        }
        val out = ByteArrayOutputStream(ow * oh / 8)
        YuvImage(data, ImageFormat.NV21, ow, oh, null).compressToJpeg(Rect(0, 0, ow, oh), quality, out)
        return EncodedFrame(out.toByteArray(), ow, oh)
    }

    /**
     * YUV_420_888 -> NV21 (plano Y completo + pares V,U intercalados).
     * Respeta rowStride y pixelStride de cada plano: en muchos telefonos las filas tienen relleno
     * y los planos U/V vienen intercalados (pixelStride = 2) o separados (pixelStride = 1).
     */
    fun toNv21(image: ImageProxy): ByteArray {
        val w = image.width
        val h = image.height
        val out = ByteArray(w * h * 3 / 2)
        val yP = image.planes[0]; val uP = image.planes[1]; val vP = image.planes[2]
        val yB = yP.buffer; val uB = uP.buffer; val vB = vP.buffer

        var pos = 0
        for (row in 0 until h) {
            yB.position(row * yP.rowStride)
            yB.get(out, pos, w)
            pos += w
        }
        val cw = w / 2
        val ch = h / 2
        for (row in 0 until ch) {
            for (col in 0 until cw) {
                out[pos++] = vB.get(row * vP.rowStride + col * vP.pixelStride) // NV21 = V primero
                out[pos++] = uB.get(row * uP.rowStride + col * uP.pixelStride)
            }
        }
        return out
    }

    // Rotaciones de NV21 (sentido horario). El plano Y se mueve pixel a pixel; el plano UV, par a par (2 bytes).
    fun rotate90(d: ByteArray, w: Int, h: Int): ByteArray {
        val o = ByteArray(d.size)
        for (i in 0 until h) for (j in 0 until w) o[j * h + (h - 1 - i)] = d[i * w + j]
        val fs = w * h; val hh = h / 2; val hw = w / 2
        for (i in 0 until hh) for (j in 0 until hw) {
            val s = fs + (i * hw + j) * 2
            val t = fs + (j * hh + (hh - 1 - i)) * 2
            o[t] = d[s]; o[t + 1] = d[s + 1]
        }
        return o
    }

    fun rotate270(d: ByteArray, w: Int, h: Int): ByteArray {
        val o = ByteArray(d.size)
        for (i in 0 until h) for (j in 0 until w) o[(w - 1 - j) * h + i] = d[i * w + j]
        val fs = w * h; val hh = h / 2; val hw = w / 2
        for (i in 0 until hh) for (j in 0 until hw) {
            val s = fs + (i * hw + j) * 2
            val t = fs + ((hw - 1 - j) * hh + i) * 2
            o[t] = d[s]; o[t + 1] = d[s + 1]
        }
        return o
    }

    fun rotate180(d: ByteArray, w: Int, h: Int): ByteArray {
        val o = ByteArray(d.size)
        val fs = w * h
        for (k in 0 until fs) o[fs - 1 - k] = d[k]
        val pairs = fs / 4
        for (p in 0 until pairs) {
            val s = fs + p * 2
            val t = fs + (pairs - 1 - p) * 2
            o[t] = d[s]; o[t + 1] = d[s + 1]
        }
        return o
    }
}
