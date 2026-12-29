package app.ioumarker.qr

import android.app.Activity
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val FRAME_MS = 700L
private const val SINGLE_MS = 2000L
private const val MASKS = 8

/** [mask] picks one of the eight ways QR can draw the same data. */
fun qrBitmap(text: String, mask: Int): Bitmap {
    val hints = mapOf(
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L,
        EncodeHintType.MARGIN to 0,
        EncodeHintType.QR_MASK_PATTERN to mask,
    )
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
    val pixels = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) 0xff000000.toInt() else 0xffffffff.toInt() }
    return Bitmap.createBitmap(pixels, m.width, m.height, Bitmap.Config.ARGB_8888)
}

/**
 * Shows one QR code, or steps through several. Pausing holds one part still, so a camera that can't
 * keep up with a changing code can still read every part. Turns the screen up so it scans easily.
 */
@Composable
fun QrFrames(frames: List<String>, modifier: Modifier = Modifier) {
    var image by remember(frames) { mutableStateOf<ImageBitmap?>(null) }
    var index by remember(frames) { mutableIntStateOf(0) }
    var pass by remember(frames) { mutableIntStateOf(0) }
    var playing by remember(frames) { mutableStateOf(frames.size > 1) }
    fun step(by: Int) { playing = false; index = (index + by + frames.size) % frames.size }

    // About 1 code in 200 confuses the scanner however long you hold still. Redrawing the
    // same data with another mask each time round means no code stays unreadable.
    LaunchedEffect(frames, index, pass) {
        val text = frames.getOrNull(index) ?: return@LaunchedEffect
        image = withContext(Dispatchers.Default) { qrBitmap(text, pass % MASKS).asImageBitmap() }
    }
    LaunchedEffect(frames, playing) {
        while (frames.isNotEmpty()) {
            delay(if (playing) FRAME_MS else SINGLE_MS)
            if (playing) index = (index + 1) % frames.size
            if (!playing || index == 0) pass++
        }
    }
    val window = (LocalContext.current as? Activity)?.window
    DisposableEffect(window) {
        fun set(level: Float) = window?.run { attributes = attributes.apply { screenBrightness = level } }
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        set(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            set(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }
    }
    // Always black on white: many scanners can't read inverted codes.
    Box(modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(18.dp)) {
        image?.let { Image(it, "QR code", Modifier.fillMaxSize(), filterQuality = FilterQuality.None) }
    }
    if (frames.size > 1) {
        Text("Part ${index + 1} of ${frames.size}", modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        Row(modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
            TextButton({ step(-1) }) { Text("Previous") }
            TextButton({ playing = !playing }) { Text(if (playing) "Pause" else "Play") }
            TextButton({ step(1) }) { Text("Next") }
        }
    }
}
