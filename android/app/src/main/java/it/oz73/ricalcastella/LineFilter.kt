package it.oz73.ricalcastella

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Tiene solo i contorni (in blu, su sfondo trasparente): confronta ogni punto con la media dei vicini. */
fun extractLines(source: Bitmap, detail: Int): Bitmap {
    val w = source.width
    val h = source.height
    val pixels = IntArray(w * h)
    source.getPixels(pixels, 0, w, 0, 0, w, h)
    val gray = FloatArray(w * h)
    val sum = DoubleArray((w + 1) * (h + 1))
    for (y in 0 until h) {
        var row = 0.0
        for (x in 0 until w) {
            val c = pixels[y * w + x]
            val v = 0.299f * (c shr 16 and 255) + 0.587f * (c shr 8 and 255) + 0.114f * (c and 255)
            gray[y * w + x] = v
            row += v
            sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row
        }
    }
    val r = max(4, (max(w, h) / 100f).roundToInt())
    val gain = 1 + detail / 8f
    for (y in 0 until h) {
        val y0 = max(0, y - r)
        val y1 = min(h, y + r + 1)
        for (x in 0 until w) {
            val x0 = max(0, x - r)
            val x1 = min(w, x + r + 1)
            val i = y * w + x
            val mean = ((sum[y1 * (w + 1) + x1] - sum[y0 * (w + 1) + x1] -
                sum[y1 * (w + 1) + x0] + sum[y0 * (w + 1) + x0]) / ((x1 - x0) * (y1 - y0))).toFloat()
            val edge = max(0f, (mean - gray[i]) / max(mean, 1f) - 0.03f)
            val dark = max(0f, (80 - gray[i]) / 80) // mantiene pieni i tratti neri spessi
            val alpha = min(255f, 255 * max(edge * gain, dark)).toInt()
            pixels[i] = (alpha shl 24) or 0x005AFF
        }
    }
    return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
}
