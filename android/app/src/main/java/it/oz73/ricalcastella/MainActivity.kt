package it.oz73.ricalcastella

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import org.opencv.android.OpenCVLoader
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    private lateinit var preview: PreviewView
    private lateinit var drawing: OverlayView
    private lateinit var panel: LinearLayout
    private lateinit var status: TextView
    private lateinit var info: TextView
    private lateinit var unlock: Button
    private lateinit var zoomSlider: SeekBar
    private lateinit var detailRow: View
    private lateinit var torchButton: Button
    private val imageButtons = ArrayList<Button>()

    private var camera: Camera? = null
    private var minZoom = 1f
    private var maxZoom = 1f
    private var torchOn = false

    private var original: Bitmap? = null
    private var linesOn = false
    private var detail = 50
    private var renderRequest = 0

    private val analysisThread = Executors.newSingleThreadExecutor()
    private val imageThread = Executors.newSingleThreadExecutor()
    private var tracker: SheetTracker? = null

    @Volatile
    private var anchored = false
    private var smooth: FloatArray? = null
    private var lastSeen = 0L

    private val permission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) startCamera() else info.text = "Serve il permesso per la fotocamera"
        }

    private val picker =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) load(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (OpenCVLoader.initLocal()) tracker = SheetTracker()
        buildScreen()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) startCamera() else permission.launch(Manifest.permission.CAMERA)
    }

    override fun onDestroy() {
        super.onDestroy()
        analysisThread.shutdown()
        imageThread.shutdown()
    }

    /* ---------- Schermata ---------- */

    private fun buildScreen() {
        // COMPATIBLE: l'anteprima è una vista normale, il disegno le sta sopra senza sorprese
        preview = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        drawing = OverlayView(this)
        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(PANEL_COLOR)
            setPadding(24, 16, 24, 16)
            visibility = View.GONE
        }
        unlock = Button(this).apply {
            text = "🔒 Tieni premuto"
            alpha = 0.75f
            visibility = View.GONE
            setOnLongClickListener {
                setLocked(false)
                true
            }
        }
        val stage = FrameLayout(this).apply {
            clipChildren = true
            addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(drawing, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(status, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START))
            addView(unlock, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END))
        }

        info = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            textSize = 12f
            gravity = Gravity.CENTER
            text = version()
        }
        zoomSlider = slider(STEPS, 0) { value ->
            // scala logaritmica: più precisione ai valori bassi
            setZoom(minZoom * (maxZoom / minZoom).pow(value / STEPS.toFloat()))
        }
        val visibilitySlider = slider(100, 50) { drawing.visibility01 = max(5, it) / 100f }
        val detailSlider = slider(100, detail) {
            detail = it
            render(false)
        }
        detailRow = row("Dettaglio linee", detailSlider).apply { visibility = View.GONE }

        val pick = button("Disegno") { picker.launch("image/*") }
        val lines = button("Linee") {
            linesOn = !linesOn
            mark(it, linesOn)
            detailRow.visibility = if (linesOn) View.VISIBLE else View.GONE
            render(false)
        }
        val mirror = button("Specchia") { mark(it, drawing.toggleMirror()) }
        val center = button("Centra") { drawing.center() }
        val anchor = button("Aggancia") { toggleAnchor(it) }
        torchButton = button("Luce") {
            torchOn = !torchOn
            camera?.cameraControl?.enableTorch(torchOn)
            mark(it, torchOn)
        }.apply { isEnabled = false }
        val sheet = button("Foglio") { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SHEET_URL))) }
        val lock = button("Blocca") { setLocked(true) }
        val widest = button("Minimo") { jumpTo(minZoom) }
        val normal = button("1×") { jumpTo(1f) }
        imageButtons.addAll(listOf(lines, mirror, center, lock))
        imageButtons.forEach { it.isEnabled = false }

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(PANEL_COLOR)
            setPadding(16, 8, 16, 8)
            addView(row("Visibilità", visibilitySlider))
            addView(detailRow)
            addView(row("Zoom", zoomSlider))
            addView(buttonRow(widest, normal, torchButton))
            addView(buttonRow(pick, lines, mirror, center))
            addView(buttonRow(anchor, sheet, lock))
            addView(info)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(panel, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        // lascia libero lo spazio delle barre di sistema
        root.setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            view.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            insets
        }
        setContentView(root)
    }

    private fun slider(maximum: Int, start: Int, changed: (Int) -> Unit) = SeekBar(this).apply {
        max = maximum
        progress = start
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) changed(value)
            }

            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {}
        })
    }

    private fun row(label: String, bar: SeekBar) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
        })
        addView(bar, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }

    private fun button(label: String, action: (Button) -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action(this) }
    }

    private fun buttonRow(vararg buttons: Button) = LinearLayout(this).apply {
        buttons.forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
    }

    /** Evidenzia i pulsanti attivi. */
    private fun mark(button: Button, on: Boolean) {
        button.setTextColor(if (on) Color.rgb(255, 176, 0) else Color.WHITE)
    }

    private fun setLocked(locked: Boolean) {
        drawing.locked = locked
        panel.visibility = if (locked) View.GONE else View.VISIBLE
        unlock.visibility = if (locked) View.VISIBLE else View.GONE
    }

    private fun version(): String {
        val p = packageManager.getPackageInfo(packageName, 0)
        return "Versione ${p.versionName}"
    }

    /* ---------- Fotocamera ---------- */

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                // stesso formato 4:3 per anteprima e analisi: inquadrano la stessa area
                val shown = Preview.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                            .build()
                    )
                    .build()
                shown.surfaceProvider = preview.surfaceProvider
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(1280, 960),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                )
                            )
                            .build()
                    )
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(analysisThread, ::analyze)
                provider.unbindAll()
                val bound = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, shown, analysis)
                camera = bound
                torchButton.isEnabled = bound.cameraInfo.hasFlashUnit()
                bound.cameraInfo.zoomState.observe(this) { state ->
                    minZoom = state.minZoomRatio
                    maxZoom = state.maxZoomRatio.coerceAtMost(10f)
                    showSlider(state.zoomRatio)
                    info.text = "%s · zoom %.2f× (%.2f–%.1f×)".format(
                        version(), state.zoomRatio, state.minZoomRatio, state.maxZoomRatio
                    )
                }
            } catch (e: Exception) {
                info.text = "${version()} · errore fotocamera: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun setZoom(ratio: Float) {
        camera?.cameraControl?.setZoomRatio(ratio.coerceIn(minZoom, maxZoom))
    }

    private fun jumpTo(ratio: Float) = setZoom(ratio.coerceIn(minZoom, maxZoom))

    private fun showSlider(ratio: Float) {
        if (maxZoom > minZoom && !zoomSlider.isPressed) {
            zoomSlider.progress = (STEPS * ln(ratio / minZoom) / ln(maxZoom / minZoom)).roundToInt()
        }
    }

    /* ---------- Aggancio al foglio ---------- */

    private fun toggleAnchor(button: Button) {
        if (tracker == null) {
            Toast.makeText(this, "Riconoscimento del foglio non disponibile", Toast.LENGTH_LONG).show()
            return
        }
        anchored = !anchored
        smooth = null
        lastSeen = 0
        drawing.sheetMatrix = null
        drawing.anchored = anchored
        mark(button, anchored)
        status.text = SEARCHING
        status.visibility = if (anchored) View.VISIBLE else View.GONE
    }

    /** Eseguito nel thread di analisi, un fotogramma alla volta. */
    private fun analyze(image: ImageProxy) {
        var result: SheetTracker.Result? = null
        val rotation = image.imageInfo.rotationDegrees
        val turned = rotation == 90 || rotation == 270
        val width = if (turned) image.height else image.width
        val height = if (turned) image.width else image.height
        val searched = anchored
        try {
            if (searched) {
                // il primo piano del fotogramma è l'immagine in bianco e nero
                val plane = image.planes[0]
                val raw = Mat(image.height, image.width, CvType.CV_8UC1, plane.buffer, plane.rowStride.toLong())
                val upright = Mat()
                when (rotation) {
                    90 -> Core.rotate(raw, upright, Core.ROTATE_90_CLOCKWISE)
                    180 -> Core.rotate(raw, upright, Core.ROTATE_180)
                    270 -> Core.rotate(raw, upright, Core.ROTATE_90_COUNTERCLOCKWISE)
                    else -> raw.copyTo(upright)
                }
                result = tracker?.find(upright)
                raw.release()
                upright.release()
            }
        } finally {
            image.close()
        }
        runOnUiThread { show(result, width, height, searched) }
    }

    private fun show(result: SheetTracker.Result?, width: Int, height: Int, searched: Boolean) {
        drawing.frameRatio = width / height.toFloat()
        if (!anchored || !searched) return
        val now = SystemClock.elapsedRealtime()
        if (result == null) {
            if (now - lastSeen > 500) status.text = SEARCHING
            return
        }
        // dal fotogramma alla vista
        val rect = drawing.videoRect()
        val scale = rect[2] / width
        val points = FloatArray(8) { result.points[it] * scale + rect[it % 2] }
        val previous = smooth
        val next = if (previous != null && now - lastSeen < 600) {
            // smorza il tremolio ma segue subito i movimenti ampi
            var move = 0f
            for (i in 0 until 4) {
                move = max(move, hypot(points[i * 2] - previous[i * 2], points[i * 2 + 1] - previous[i * 2 + 1]))
            }
            val a = (move / (25 * resources.displayMetrics.density)).coerceIn(0.25f, 1f)
            FloatArray(8) { previous[it] + (points[it] - previous[it]) * a }
        } else points
        smooth = next
        lastSeen = now
        val matrix = Matrix()
        if (matrix.setPolyToPoly(SheetTracker.REFERENCE, 0, next, 0, 4)) drawing.sheetMatrix = matrix
        status.text = "⚓ Foglio agganciato (${result.markers} quadrati)"
    }

    /* ---------- Modello ---------- */

    private fun load(uri: Uri) {
        imageThread.execute {
            try {
                // ImageDecoder rispetta anche l'orientamento delle foto
                val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                    val size = info.size
                    val k = minOf(1f, 1400f / max(size.width, size.height))
                    d.setTargetSize(max(1, (size.width * k).toInt()), max(1, (size.height * k).toInt()))
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                runOnUiThread {
                    original = bitmap
                    imageButtons.forEach { it.isEnabled = true }
                    render(true)
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "Immagine non leggibile", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun render(recenter: Boolean) {
        val source = original ?: return
        val request = ++renderRequest
        val lines = linesOn
        val level = detail
        if (recenter) drawing.setImage(source, true)
        imageThread.execute {
            val result = if (lines) extractLines(source, level) else source
            // vale solo l'ultima richiesta
            runOnUiThread { if (request == renderRequest) drawing.setImage(result, false) }
        }
    }

    private companion object {
        const val STEPS = 1000
        const val SEARCHING = "🔎 Cerco i quadrati del foglio…"
        const val SHEET_URL = "https://oz-73.github.io/RicalcaStella/foglio.pdf"
        val PANEL_COLOR = Color.rgb(27, 27, 47)
    }
}
