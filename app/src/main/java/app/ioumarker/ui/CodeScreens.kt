package app.ioumarker.ui

import android.Manifest
import android.content.ClipData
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
import androidx.core.content.FileProvider
import app.ioumarker.core.MoveFile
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
                m.progress?.let { p ->
                    LinearProgressIndicator({ p.received.toFloat() / p.total }, Modifier.fillMaxWidth())
                    Text("${p.received} of ${p.total} parts. Still need ${p.missing.inWords()}.")
                    Hint("Stuck? Tap Pause on the other phone, then Next until you've shown the missing parts.")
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

private fun List<Int>.inWords(): String = when {
    size == 1 -> "part ${first()}"
    size <= 5 -> "parts ${dropLast(1).joinToString(", ")} and ${last()}"
    else -> "parts ${take(4).joinToString(", ")} and ${size - 4} more"
}

@Composable
fun MoveOutSendScreen(m: AppViewModel) {
    val context = LocalContext.current
    Page("Send to your new phone", m::back) { padding ->
        Body(padding) {
            Text("1. Turn on Bluetooth on both phones.\n2. Tap the button below, choose Bluetooth or Quick Share, and pick your new phone.\n3. On the new phone, accept the file, then open it in IOUMarker.")
            BigButton("Send by Bluetooth") {
                m.shareMoveFile { file ->
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri(null, uri)
                    context.startActivity(Intent.createChooser(send, "Send with Bluetooth or Quick Share"))
                }
            }
            Hint("The file is locked. Only the phone you scanned can open it.")
            Text("When the new phone says your ledger arrived, scan its code.")
            SecondButton("Scan the new phone") { m.open(Screen.Scan("Point at the code on your new phone")) }
            TextButton({ m.open(Screen.MoveOutCode) }) { Text("No Bluetooth? Use moving codes") }
            TextButton(m::cancelMoveOut) { Text("Cancel the move") }
        }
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
        is Screen.WitnessAsk -> m.ledger?.iou(s.iou)?.person?.name
        is Screen.SyncCode -> m.ledger?.person(s.person)?.name
        else -> null
    } ?: "your neighbour"
    val scan = { hint: String -> m.open(Screen.Scan(hint)) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) m.openMoveFile(it) }
    var abandoning by remember { mutableStateOf(false) }

    val title = when (s) {
        Screen.MyCard -> "Your code"
        is Screen.IouCode -> "Show this to $them"
        is Screen.SyncCode -> "Sync with $them"
        is Screen.WitnessAsk -> "Add a witness"
        is Screen.WitnessCode -> "Show this to both"
        Screen.MoveOutCode -> "Moving codes"
        Screen.MovedAway -> "This ledger has moved"
        else -> "Move from your old phone"
    }
    Page(title, if (m.stack.size > 1) m::back else null) { padding ->
        Body(padding) {
            when (s) {
                Screen.MyCard -> Text("Let your neighbour scan this, then scan theirs.")
                is Screen.IouCode -> Text("$them taps Scan and points at this code.")
                is Screen.WitnessAsk -> Text("Let your witness scan this. They'll see the details and both signatures. They need you and $them in their neighbours first.")
                is Screen.WitnessCode -> Text(m.ledger?.witnessed?.find { it.id == s.iou }?.let { "${it.writer.name} and ${it.accepter.name} each tap Scan and point at this code." }.orEmpty())
                is Screen.SyncCode -> Text(if (s.reply) "Got it. Now let $them scan your code." else "Let $them scan this first, then scan theirs.")
                Screen.MoveOutCode -> Text("On the new phone, tap “Scan moving codes” and hold it over this. If it gets stuck, tap Pause here and show the missing parts one at a time.")
                Screen.MovedAway -> Text("Last step: scan this with your new phone. This phone can no longer sign. Keep it until the new phone shows your IOUs.")
                Screen.MoveInHello -> Text("On your old phone, open Neighbours, tap “Move to a new phone”, and scan this. It then sends you a file.")
                else -> Text("Your ledger arrived and every signature checks out. Scan this with your old phone, then scan its last code.")
            }
            QrFrames(frames.orEmpty())
            if ((s is Screen.SyncCode || s is Screen.IouCode || s is Screen.WitnessAsk || s is Screen.WitnessCode) && (frames?.size ?: 0) > 1) Hint("There is a lot to send, so this code has several parts. If scanning gets stuck, tap Pause and show the missing parts one at a time.")
            when (s) {
                Screen.MyCard -> BigButton("Scan their code") { scan("Point at your neighbour's code") }
                is Screen.IouCode -> {
                    BigButton("Scan $them's reply") { scan("Point at $them's code") }
                    SecondButton("Done") { m.reset(Screen.Home) }
                }
                is Screen.WitnessAsk -> BigButton("Scan the witness's code") { scan("Point at your witness's code") }
                is Screen.WitnessCode -> {
                    BigButton("Done") { m.reset(Screen.Home) }
                    Hint("If one of them isn't here, Sync now passes it on when you next meet.")
                }
                is Screen.SyncCode -> if (s.reply) BigButton("Done") { m.reset(Screen.Home) } else BigButton("Scan $them's code") { scan("Point at $them's code") }
                Screen.MoveOutCode -> BigButton("New phone says it arrived") { scan("Point at the code on your new phone") }
                Screen.MovedAway -> SecondButton("Look at my IOUs") { m.reset(Screen.Home) }
                Screen.MoveInHello -> {
                    BigButton("Open the received file") { pickFile.launch(arrayOf("*/*")) }
                    Hint("Pick ${MoveFile.NAME}. It's usually in Downloads, or in a Bluetooth folder.")
                    TextButton({ scan("Point at the moving codes on your old phone") }) { Text("Scan moving codes instead") }
                }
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
