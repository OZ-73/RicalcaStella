package it.oz73.ricalcastella

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Versione di prova: solo fotocamera e zoom, per verificare il grandangolo. */
class MainActivity : ComponentActivity() {

    private lateinit var preview: PreviewView
    private lateinit var info: TextView
    private lateinit var slider: SeekBar
    private var camera: Camera? = null
    private var minZoom = 1f
    private var maxZoom = 1f

    private val permission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) startCamera() else info.text = "Serve il permesso per la fotocamera"
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildScreen()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) startCamera() else permission.launch(Manifest.permission.CAMERA)
    }

    private fun buildScreen() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        // mostra tutto il fotogramma, senza ritagliare i lati
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        info = TextView(this).apply {
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            text = version()
        }
        slider = SeekBar(this).apply {
            max = STEPS
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    // scala logaritmica: più precisione ai valori bassi
                    if (fromUser) setZoom(minZoom * (maxZoom / minZoom).pow(value / STEPS.toFloat()))
                }

                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        val buttons = LinearLayout(this).apply { gravity = Gravity.CENTER }
        listOf("Minimo" to 0f, "1×" to 1f, "2×" to 2f).forEach { (label, ratio) ->
            buttons.addView(Button(this).apply {
                text = label
                setOnClickListener {
                    val z = ratio.coerceIn(minZoom, maxZoom)
                    setZoom(z)
                    showSlider(z)
                }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(200, 27, 27, 47))
            setPadding(24, 24, 24, 24)
            addView(slider)
            addView(buttons)
            addView(info)
        }
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        // lascia libero lo spazio delle barre di sistema
        root.setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            view.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            insets
        }
        setContentView(root)
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val view = Preview.Builder().build()
                view.surfaceProvider = preview.surfaceProvider
                provider.unbindAll()
                val bound = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, view)
                camera = bound
                bound.cameraInfo.zoomState.observe(this) { state ->
                    minZoom = state.minZoomRatio
                    maxZoom = state.maxZoomRatio.coerceAtMost(10f)
                    info.text = "%s · zoom %.2f× (disponibile %.2f–%.1f×)".format(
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

    private fun showSlider(ratio: Float) {
        if (maxZoom > minZoom) {
            slider.progress = (STEPS * ln(ratio / minZoom) / ln(maxZoom / minZoom)).roundToInt()
        }
    }

    private fun version() = "Versione " + packageManager.getPackageInfo(packageName, 0).versionName

    private companion object {
        const val STEPS = 1000
    }
}
