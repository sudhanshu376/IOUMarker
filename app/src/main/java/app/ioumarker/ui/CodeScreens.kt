package app.ioumarker.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.ioumarker.qr.QrFrames
import app.ioumarker.qr.Scanner
import kotlinx.coroutines.CancellationException

@Composable
fun ScanScreen(m: AppViewModel, hint: String) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; refused = !it }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }

    Page("Scan", m::back) { padding ->
        Body(padding) {
            Text(hint, style = MaterialTheme.typography.titleMedium)
            if (allowed) {
                Scanner(
                    m::scanned,
                    { m.back(); m.message = "The camera isn't available. Close other apps that use it and try again." },
                    Modifier.fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(16.dp)),
                )
                m.progress?.let { (got, all) ->
                    LinearProgressIndicator({ got.toFloat() / all }, Modifier.fillMaxWidth())
                    Text("$got of $all parts. Hold steady until it finishes.")
                }
            } else if (refused) {
                Text("IOUMarker needs the camera to read codes. Pictures are never saved.")
                BigButton("Open settings") {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    m.back()
                }
            }
        }
    }
}

@Composable
fun MoveOutIntroScreen(m: AppViewModel) = Page("Move to a new phone", m::back) { padding ->
    Body(padding) {
        Text("Everything moves: your neighbours, your IOUs and your identity. Your neighbours don't need to do anything.")
        Text("1. Install IOUMarker on the new phone.\n2. There, tap “Move from my old phone”.\n3. Scan the code it shows.")
        Text("When the move is done, this phone becomes read-only.")
        BigButton("Scan the new phone") { m.open(Screen.Scan("Point at the code on your new phone")) }
    }
}

@Composable
fun MoveOutConfirmScreen(m: AppViewModel, confirm: Confirm) = Page("Move to this phone?", m::back) { padding ->
    Body(padding) {
        Text("The phone you scanned will get your whole ledger and sign as you from now on.", style = MaterialTheme.typography.titleMedium)
        Text("Only continue if that phone is yours and in front of you.")
        BigButton("Move my ledger") { confirm("Move your ledger to a new phone") { m.startMoveOut() } }
        SecondButton("Cancel", m::back)
    }
}

/** Every screen that shows a code for another phone to scan. */
@Composable
fun CodeScreen(m: AppViewModel, s: Screen) {
    val frames by produceState<List<String>?>(null, s, m.ledger) {
        value = try {
            m.framesFor(s)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            m.message = "This code couldn't be made. Go back and try again."
            emptyList()
        }
    }
    val them = when (s) {
        is Screen.IouCode -> m.ledger?.iou(s.id)?.person?.name
        is Screen.SyncCode -> m.ledger?.person(s.person)?.name
        else -> null
    } ?: "your neighbour"
    val scan = { hint: String -> m.open(Screen.Scan(hint)) }
    var abandoning by remember { mutableStateOf(false) }

    val title = when (s) {
        Screen.MyCard -> "Your code"
        is Screen.IouCode -> "Show this to $them"
        is Screen.SyncCode -> "Sync with $them"
        Screen.MoveOutData -> "Moving your ledger"
        Screen.MovedAway -> "This ledger has moved"
        else -> "Move from your old phone"
    }
    Page(title, if (m.stack.size > 1) m::back else null) { padding ->
        Body(padding) {
            when (s) {
                Screen.MyCard -> Text("Let your neighbour scan this, then scan theirs.")
                is Screen.IouCode -> Text("$them taps Scan and points at this code.")
                is Screen.SyncCode -> Text(if (s.reply) "Got it. Now let $them scan your code." else "Let $them scan this first, then scan theirs.")
                Screen.MoveOutData -> Text("On the new phone, tap “Scan old phone” and hold it over this moving code until it finishes.")
                Screen.MovedAway -> Text("Last step: scan this with your new phone. This phone can no longer sign. Keep it until the new phone shows your IOUs.")
                Screen.MoveInHello -> Text("On your old phone, open Neighbours, tap “Move to a new phone”, and scan this.")
                else -> Text("Your ledger arrived and every signature checks out. Scan this with your old phone, then scan its last code.")
            }
            QrFrames(frames.orEmpty())
            if ((frames?.size ?: 0) > 1) Hint("This code moves because there is a lot to send.")
            when (s) {
                Screen.MyCard -> BigButton("Scan their code") { scan("Point at your neighbour's code") }
                is Screen.IouCode -> {
                    BigButton("Scan $them's reply") { scan("Point at $them's code") }
                    SecondButton("Done") { m.reset(Screen.Home) }
                }
                is Screen.SyncCode -> if (s.reply) BigButton("Done") { m.reset(Screen.Home) } else BigButton("Scan $them's code") { scan("Point at $them's code") }
                Screen.MoveOutData -> {
                    BigButton("New phone says it arrived") { scan("Point at the code on your new phone") }
                    SecondButton("Cancel the move") { m.reset(Screen.Home) }
                }
                Screen.MovedAway -> SecondButton("Look at my IOUs") { m.reset(Screen.Home) }
                Screen.MoveInHello -> BigButton("Scan old phone") { scan("Point at the moving code on your old phone") }
                Screen.MoveInReceipt -> {
                    BigButton("Scan the last code") { scan("Point at the last code on your old phone") }
                    SecondButton("Start over") { abandoning = true }
                }
                else -> Unit
            }
        }
    }
    if (abandoning) AlertDialog(
        onDismissRequest = { abandoning = false },
        title = { Text("Start over?") },
        text = { Text("If your old phone says “This ledger has moved”, don't start over: scan its code instead. Starting over then would lose your ledger.") },
        confirmButton = { TextButton({ abandoning = false }) { Text("Keep going") } },
        dismissButton = { TextButton({ abandoning = false; m.abandonMoveIn() }) { Text("Start over") } },
    )
}
