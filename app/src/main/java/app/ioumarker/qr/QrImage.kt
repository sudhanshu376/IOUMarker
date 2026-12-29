package app.ioumarker.qr

import android.app.Activity
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val FRAME_MS = 180L

fun qrBitmap(text: String): Bitmap {
    val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 0)
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
    val pixels = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) 0xff000000.toInt() else 0xffffffff.toInt() }
    return Bitmap.createBitmap(pixels, m.width, m.height, Bitmap.Config.ARGB_8888)
}

/** Shows one QR code, or loops through several. Turns the screen up so it scans easily. */
@Composable
fun QrFrames(frames: List<String>, modifier: Modifier = Modifier) {
    var image by remember(frames) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(frames) {
        var i = 0
        while (frames.isNotEmpty()) {
            image = withContext(Dispatchers.Default) { qrBitmap(frames[i]).asImageBitmap() }
            if (frames.size == 1) break
            i = (i + 1) % frames.size
            delay(FRAME_MS)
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
}
