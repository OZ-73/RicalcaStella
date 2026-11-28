package it.oz73.ricalcastella

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/** Disegna il modello sopra la fotocamera e gestisce spostamento, zoom e rotazione. */
class OverlayView(context: Context) : View(context) {

    /** Posizione del modello: in "larghezze del video" se libero, in millimetri sul foglio se agganciato. */
    class Pose {
        var x = 0f
        var y = 0f
        var scale = 1f
        var angle = 0f
    }

    private val free = Pose()
    private val sheet = Pose()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var image: Bitmap? = null
    private var mirrored = false

    /** Proporzione larghezza/altezza del fotogramma, nota dopo il primo. */
    var frameRatio = 0.75f
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var anchored = false
        set(value) {
            field = value
            invalidate()
        }

    /** Proiezione foglio -> vista; null finché il foglio non è stato trovato. */
    var sheetMatrix: Matrix? = null
        set(value) {
            field = value
            invalidate()
        }
    var locked = false

    var visibility01 = 0.5f
        set(value) {
            field = value
            paint.alpha = (value * 255).toInt()
            invalidate()
        }

    init {
        paint.alpha = 127
    }

    private val pose get() = if (anchored) sheet else free

    /** Rettangolo occupato dal video (centrato nella vista). */
    fun videoRect(): FloatArray {
        val w = min(width.toFloat(), height * frameRatio)
        val h = w / frameRatio
        return floatArrayOf((width - w) / 2, (height - h) / 2, w, h)
    }

    fun setImage(bitmap: Bitmap, recenter: Boolean) {
        image = bitmap
        if (recenter) {
            center(free, false)
            center(sheet, true)
        }
        invalidate()
    }

    fun center() {
        center(pose, anchored)
        invalidate()
    }

    private fun center(p: Pose, onSheet: Boolean) {
        val b = image ?: return
        p.x = 0f
        p.y = 0f
        p.angle = 0f
        p.scale = if (onSheet) min(AREA_W / b.width, AREA_H / b.height)
        else 0.9f * min(1f / b.width, 1f / (frameRatio * b.height))
    }

    fun toggleMirror(): Boolean {
        mirrored = !mirrored
        free.angle = -free.angle
        sheet.angle = -sheet.angle
        invalidate()
        return mirrored
    }

    /** Dallo spazio del modello alla vista. */
    private fun base(): Matrix? {
        if (anchored) return sheetMatrix
        val (left, top, w, h) = videoRect()
        return Matrix().apply {
            setScale(w, w)
            postTranslate(left + w / 2, top + h / 2)
        }
    }

    private operator fun FloatArray.component4() = this[3]

    override fun onDraw(canvas: Canvas) {
        val b = image ?: return
        val base = base() ?: return
        val p = pose
        val m = Matrix()
        m.postTranslate(-b.width / 2f, -b.height / 2f)
        m.postScale(if (mirrored) -p.scale else p.scale, p.scale)
        m.postRotate(Math.toDegrees(p.angle.toDouble()).toFloat())
        m.postTranslate(p.x, p.y)
        m.postConcat(base)
        canvas.drawBitmap(b, m, paint)
    }

    private val last = HashMap<Int, FloatArray>()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (locked || image == null) {
            last.clear()
            return true
        }
        if (event.actionMasked == MotionEvent.ACTION_MOVE) move(event)
        // dopo ogni evento memorizza dove sono le dita
        last.clear()
        val ending = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        if (!ending) {
            for (i in 0 until event.pointerCount) {
                if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && i == event.actionIndex) continue
                last[event.getPointerId(i)] = floatArrayOf(event.getX(i), event.getY(i))
            }
        }
        return true
    }

    private fun move(event: MotionEvent) {
        val inverse = Matrix()
        if (base()?.invert(inverse) != true) return
        val count = min(event.pointerCount, 2)
        val before = ArrayList<FloatArray>()
        val after = ArrayList<FloatArray>()
        for (i in 0 until count) {
            before.add(last[event.getPointerId(i)] ?: return)
            after.add(floatArrayOf(event.getX(i), event.getY(i)))
        }
        // il tocco viene portato nello spazio in cui si trova il modello
        val a = before.map { it.copyOf().also(inverse::mapPoints) }
        val b = after.map { it.copyOf().also(inverse::mapPoints) }
        val p = pose
        if (count == 1) {
            p.x += b[0][0] - a[0][0]
            p.y += b[0][1] - a[0][1]
        } else {
            if (distance(before[0], before[1]) < 20 || distance(after[0], after[1]) < 20) return
            val k = (distance(b[0], b[1]) / distance(a[0], a[1])).coerceIn(0.8f, 1.25f)
            val turn = angle(b) - angle(a)
            // il punto tra le dita resta fermo sul disegno
            val vx = p.x - (a[0][0] + a[1][0]) / 2
            val vy = p.y - (a[0][1] + a[1][1]) / 2
            val cos = kotlin.math.cos(turn)
            val sin = kotlin.math.sin(turn)
            p.x = (b[0][0] + b[1][0]) / 2 + k * (vx * cos - vy * sin)
            p.y = (b[0][1] + b[1][1]) / 2 + k * (vx * sin + vy * cos)
            p.scale *= k
            p.angle += turn
        }
        invalidate()
    }

    private fun distance(a: FloatArray, b: FloatArray) = hypot(a[0] - b[0], a[1] - b[1])
    private fun angle(p: List<FloatArray>) = atan2(p[1][1] - p[0][1], p[1][0] - p[0][0])

    private companion object {
        // zona libera tra i quadrati del foglio, in millimetri
        const val AREA_W = 140f
        const val AREA_H = 210f
    }
}
