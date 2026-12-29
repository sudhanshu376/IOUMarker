package app.ioumarker.qr

import android.util.Size
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors

/** Live camera view that reports every QR code it reads, on the main thread. */
@Composable
fun Scanner(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val window = LocalActivity.current?.window
    val report by rememberUpdatedState(onText)
    val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }

    DisposableEffect(owner) {
        val worker = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        var provider: ProcessCameraProvider? = null
        var closed = false
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (closed) return@addListener
            try {
                val camera = future.get().also { provider = it }
                val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
                val size = ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(size).build())
                    .build()
                val reader = QRCodeReader()
                analysis.setAnalyzer(worker) { image ->
                    val text = image.use { reader.read(it) }
                    if (text != null) main.execute { if (!closed) report(text) }
                }
                camera.unbindAll()
                camera.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                onUnavailable()
            }
        }, main)

        onDispose {
            closed = true
            provider?.unbindAll()
            worker.shutdown()
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    AndroidView({ view }, modifier)
}

private fun QRCodeReader.read(image: ImageProxy): String? {
    val plane = image.planes[0]
    val buffer = plane.buffer
    // The last row may be shorter than the stride, so pad it out.
    val data = ByteArray(plane.rowStride * image.height)
    buffer.get(data, 0, minOf(buffer.remaining(), data.size))
    val source = PlanarYUVLuminanceSource(data, plane.rowStride, image.height, 0, 0, image.width, image.height, false)
    return try {
        decode(BinaryBitmap(HybridBinarizer(source))).text
    } catch (e: Exception) {
        // Usually "no code here", but a blurred or half-changed code can break the decoder in other
        // ways. Either way, skip this picture and look at the next one.
        null
    } finally {
        reset()
    }
}
