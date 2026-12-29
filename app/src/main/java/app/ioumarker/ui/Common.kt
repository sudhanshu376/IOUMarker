package app.ioumarker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ioumarker.core.Action
import app.ioumarker.core.Bytes
import app.ioumarker.core.Iou
import app.ioumarker.core.Status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    fab: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) = Scaffold(
    topBar = {
        TopAppBar(
            title = { Text(title) },
            navigationIcon = {
                if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            },
            actions = actions,
        )
    },
    bottomBar = bottomBar,
    floatingActionButton = fab,
    content = content,
)

/** A scrolling column with the standard margins. */
@Composable
fun Body(padding: PaddingValues, content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    content = content,
)

@Composable
fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled) { Text(text, fontSize = 16.sp) }

@Composable
fun SecondButton(text: String, onClick: () -> Unit) =
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(text, fontSize = 16.sp) }

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

/** One person's wax seal: filled once they have signed. */
@Composable
fun Seal(name: String, signed: Boolean, color: Color, size: Dp = 44.dp) {
    val shape = if (signed) Modifier.background(color, CircleShape) else Modifier.border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape)
    Box(Modifier.size(size).then(shape), Alignment.Center) {
        Text(
            name.trim().take(1).uppercase(),
            color = when {
                !signed -> MaterialTheme.colorScheme.outline
                color == Brass -> Color(0xFF2C1E02)
                else -> Color.White
            },
            fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.42f).sp,
        )
    }
}

fun Action.Offer.amount() = listOf(quantity, unit).filter { it.isNotBlank() }.joinToString(" ")
fun Action.Offer.summary() = listOf(amount(), what).filter { it.isNotBlank() }.joinToString(" · ")

fun Iou.sentence() = when {
    status == Status.SETTLED -> if (iOwe) "You owed ${person.name}" else "${person.name} owed you"
    iOwe -> "You owe ${person.name}"
    else -> "${person.name} owes you"
}

fun Iou.statusText() = when (status) {
    Status.WAITING_FOR_THEM -> "Waiting for ${person.name} to sign"
    Status.WAITING_FOR_ME -> "Needs your signature"
    Status.OPEN -> "Signed by both"
    Status.SETTLE_WAITING_FOR_THEM -> "Waiting for ${person.name} to confirm it's settled"
    Status.SETTLE_WAITING_FOR_ME -> "${person.name} says it's settled. Confirm?"
    Status.SETTLED -> "Settled"
}

private val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
fun dayText(epochDay: Long): String = try { LocalDate.ofEpochDay(epochDay).format(dateFormat) } catch (e: Exception) { "?" }
fun timeText(seconds: Long): String =
    try { Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).format(dateFormat) } catch (e: Exception) { "?" }

/** A short code two people can compare by eye. */
fun Bytes.fingerprint() = Bytes(app.ioumarker.core.Crypto.sha256(raw).copyOf(6)).toString().uppercase().chunked(4).joinToString(" ")
