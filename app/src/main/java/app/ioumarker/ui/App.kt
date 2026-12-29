package app.ioumarker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/** Asks the phone's owner to confirm, then runs the action. */
typealias Confirm = (title: String, action: () -> Unit) -> Unit

@Composable
fun App(m: AppViewModel, confirm: Confirm) = AppTheme {
    Surface(Modifier.fillMaxSize()) {
        BackHandler(m.stack.size > 1) { m.back() }
        when (val s = m.screen) {
            Screen.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            Screen.Welcome -> WelcomeScreen(m)
            Screen.Home -> HomeScreen(m)
            Screen.People -> PeopleScreen(m)
            is Screen.PersonDetail -> PersonScreen(m, s.id)
            is Screen.NewIou -> NewIouScreen(m, s.person, confirm)
            is Screen.IouDetail -> IouScreen(m, s.id, confirm)
            Screen.WitnessReview -> WitnessReviewScreen(m, confirm)
            is Screen.WitnessedDetail -> WitnessedScreen(m, s.iou)
            is Screen.Scan -> ScanScreen(m, s.hint)
            Screen.MoveOutIntro -> MoveOutIntroScreen(m)
            Screen.MoveOutSend -> MoveOutSendScreen(m)
            Screen.MoveOutConfirm -> MoveOutConfirmScreen(m, confirm)
            else -> CodeScreen(m, s)
        }
    }
    m.message?.let {
        AlertDialog(
            onDismissRequest = { m.message = null },
            text = { Text(it) },
            confirmButton = { TextButton({ m.message = null }) { Text("OK") } },
        )
    }
}
