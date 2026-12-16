package app.enduring

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

private const val SCANNED_CALENDAR_URL = "app.enduring.SCANNED_CALENDAR_URL"

internal class ScanCalendarQr : ActivityResultContract<Unit, CalendarQr?>() {
    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(context, CalendarQrScannerActivity::class.java)

    override fun parseResult(resultCode: Int, intent: Intent?): CalendarQr? {
        if (resultCode != Activity.RESULT_OK) return null
        return intent?.getStringExtra(SCANNED_CALENDAR_URL)?.let(::parseCalendarQr)
    }
}

class CalendarQrScannerActivity : ComponentActivity() {
    private val cameraThread = Executors.newSingleThreadExecutor()
    private var analysis: ImageAnalysis? = null
    private var cameraAllowed by mutableStateOf(false)
    private var cameraUnavailable by mutableStateOf(false)
    private var invalidCode by mutableStateOf(false)

    private val requestCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        cameraAllowed = it
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        cameraAllowed = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val preferences = EnduringPreferences(this)
        setContent {
            val theme = preferences.themeSelection.palette(isSystemInDarkTheme())
            SideEffect {
                window.applySystemBarIconAppearance(darkIcons = !theme.isDark)
            }
            EnduringTheme(theme) {
                CalendarQrScannerScreen(
                    cameraAllowed = cameraAllowed,
                    cameraUnavailable = cameraUnavailable,
                    invalidCode = invalidCode,
                    close = ::finish,
                    startPreview = ::startCamera,
                )
            }
        }
        if (!cameraAllowed && savedInstanceState == null) requestCamera.launch(Manifest.permission.CAMERA)
    }

    private fun startCamera(view: PreviewView) {
        val provider = ProcessCameraProvider.getInstance(this)
        provider.addListener({
            if (isFinishing || isDestroyed) return@addListener
            try {
                val cameraProvider = provider.get()
                val selector = if (cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                }
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                val frames = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis = frames
                scanFrames(frames)
                cameraProvider.bindToLifecycle(this, selector, preview, frames)
            } catch (_: Exception) {
                cameraUnavailable = true
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun scanFrames(frames: ImageAnalysis) {
        var accepted = false
        var rejected = false
        frames.setAnalyzer(cameraThread) { frame ->
            try {
                if (accepted) return@setAnalyzer
                val plane = frame.planes.firstOrNull() ?: return@setAnalyzer
                if (plane.pixelStride != 1) return@setAnalyzer
                val payload = decodeCalendarQr(plane.buffer, frame.width, frame.height, plane.rowStride)
                    ?: return@setAnalyzer
                val calendar = parseCalendarQr(payload)
                if (calendar == null) {
                    if (!rejected) {
                        rejected = true
                        runOnUiThread { invalidCode = true }
                    }
                } else {
                    accepted = true
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            setResult(RESULT_OK, Intent().putExtra(SCANNED_CALENDAR_URL, calendar.url))
                            finish()
                        }
                    }
                }
            } finally {
                frame.close()
            }
        }
    }

    override fun onDestroy() {
        analysis?.clearAnalyzer()
        cameraThread.shutdown()
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarQrScannerScreen(
    cameraAllowed: Boolean,
    cameraUnavailable: Boolean,
    invalidCode: Boolean,
    close: () -> Unit,
    startPreview: (PreviewView) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.scan_qr_code)) },
                navigationIcon = {
                    IconButton(onClick = close) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        bottomBar = {
            if (invalidCode && !cameraUnavailable) {
                Text("Scan a QR code containing an HTTP(S) calendar URL.", Modifier.padding(16.dp))
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            if (cameraAllowed && !cameraUnavailable) {
                AndroidView(
                    factory = { context ->
                        PreviewView(context).apply {
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            startPreview(this)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                val message = if (cameraUnavailable) {
                    "The camera is unavailable."
                } else {
                    "Allow camera access to scan a QR code."
                }
                Text(message, Modifier.padding(24.dp), textAlign = TextAlign.Center)
            }
        }
    }
}
