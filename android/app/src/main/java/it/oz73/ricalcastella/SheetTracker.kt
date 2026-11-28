package it.oz73.ricalcastella

import org.opencv.calib3d.Calib3d
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.DetectorParameters
import org.opencv.objdetect.Objdetect

/**
 * Cerca i quadrati dei fogli stampati (A4) e calcola dove si trovano, nel fotogramma,
 * quattro punti di riferimento del foglio. Coordinate foglio in mm con origine al centro.
 */
class SheetTracker {

    class Result(val points: FloatArray, val markers: Int)

    private val detector = ArucoDetector(
        Objdetect.getPredefinedDictionary(Objdetect.DICT_ARUCO_MIP_36h12),
        DetectorParameters().apply { set_cornerRefinementMethod(Objdetect.CORNER_REFINE_SUBPIX) }
    )

    fun find(gray: Mat): Result? {
        val corners = ArrayList<Mat>()
        val ids = Mat()
        detector.detectMarkers(gray, corners, ids)
        val found = (0 until corners.size)
            .map { ids.get(it, 0)[0].toInt() to corners[it] }
            .filter { it.first in MARKS.indices }
        // se si vede il foglio nuovo, ignora eventuali riconoscimenti del vecchio
        val recent = found.any { it.first >= 4 }
        val onSheet = ArrayList<Point>()
        val onFrame = ArrayList<Point>()
        val seen = HashSet<Int>()
        for ((id, quad) in found) {
            if ((recent && id < 4) || !seen.add(id)) continue
            for (i in 0 until 4) {
                onSheet.add(MARKS[id][i])
                val c = quad.get(0, i)
                onFrame.add(Point(c[0], c[1]))
            }
        }
        corners.forEach { it.release() }
        ids.release()
        if (seen.isEmpty()) return null

        val source = MatOfPoint2f(*onSheet.toTypedArray())
        val target = MatOfPoint2f(*onFrame.toTypedArray())
        val h = Calib3d.findHomography(source, target)
        source.release()
        target.release()
        if (h.empty()) return null
        val m = DoubleArray(9).also { h.get(0, 0, it) }
        h.release()
        val points = FloatArray(8)
        for (i in 0 until 4) {
            val x = REFERENCE[i * 2].toDouble()
            val y = REFERENCE[i * 2 + 1].toDouble()
            val w = m[6] * x + m[7] * y + m[8]
            points[i * 2] = ((m[0] * x + m[1] * y + m[2]) / w).toFloat()
            points[i * 2 + 1] = ((m[3] * x + m[4] * y + m[5]) / w).toFloat()
        }
        return Result(points, seen.size)
    }

    companion object {
        val REFERENCE = floatArrayOf(-95f, -138.5f, 95f, -138.5f, 95f, 138.5f, -95f, 138.5f)

        /** Angoli di ogni quadrato nero, nello stesso ordine dei fogli stampati. */
        private val MARKS: List<List<Point>> = buildList {
            // sinistra, alto, lato comprensivo del bordo bianco (mm)
            // 0-3: primo foglio
            listOf(10.0 to 10.0, 170.0 to 10.0, 170.0 to 257.0, 10.0 to 257.0)
                .forEach { add(square(it.first, it.second, 30.0)) }
            // 4-13: foglio 2
            for (y in listOf(10.0, 95.67, 181.33, 267.0)) {
                add(square(10.0, y, 20.0))
                add(square(180.0, y, 20.0))
            }
            add(square(95.0, 10.0, 20.0))
            add(square(95.0, 267.0, 20.0))
        }

        private fun square(left: Double, top: Double, side: Double): List<Point> {
            // il quadrato nero è rientrato di un decimo per lato
            val x = left + side / 10 - 105
            val y = top + side / 10 - 148.5
            val s = side * 0.8
            return listOf(Point(x, y), Point(x + s, y), Point(x + s, y + s), Point(x, y + s))
        }
    }
}
