package app.ioumarker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.ioumarker.core.Bytes
import app.ioumarker.core.Status

@Composable
fun WelcomeScreen(m: AppViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    Page("IOUMarker") { padding ->
        Body(padding) {
            Text("A debt sealed by both sides", style = MaterialTheme.typography.headlineMedium)
            Text("Record goods and favours you and your neighbours owe each other. You both sign, and neither can deny it later. No bank, no internet.")
            OutlinedTextField(
                name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Your name") }, singleLine = true,
                supportingText = { Text("Your neighbours will see this. You can't change it later.") },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words),
            )
            BigButton("Start", enabled = name.isNotBlank()) { m.start(name) }
            SecondButton("Move from my old phone") { m.open(Screen.MoveInHello) }
        }
    }
}

@Composable
fun PeopleScreen(m: AppViewModel) {
    val ledger = m.ledger ?: return
    Page("Neighbours", bottomBar = { Tabs(m, people = true) }) { padding ->
        Body(padding) {
            if (ledger.people.isEmpty()) Text("Nobody here yet. Meet in person and scan each other's code.")
            ledger.people.forEach { p ->
                val open = ledger.ious.count { it.person.id == p.id && it.status != Status.SETTLED }
                Row(
                    Modifier.fillMaxWidth().clickable { m.open(Screen.PersonDetail(p.id)) }.padding(vertical = 6.dp),
                    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                ) {
                    Seal(p.name, true, SealRed)
                    Column {
                        Text(p.name, style = MaterialTheme.typography.titleMedium)
                        if (p.warning != null) Text("History doesn't match", color = MaterialTheme.colorScheme.error)
                        else Hint(if (open == 1) "1 open IOU" else "$open open IOUs")
                    }
                }
            }
            if (ledger.movedAway) return@Body
            BigButton("Add a neighbour") { m.open(Screen.MyCard) }
            Text("Your phone", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
            Hint("${ledger.name} · ${ledger.myKey.fingerprint()}")
            SecondButton("Move to a new phone") { m.open(Screen.MoveOutIntro) }
        }
    }
}

@Composable
fun PersonScreen(m: AppViewModel, id: Bytes) {
    val ledger = m.ledger ?: return
    val p = ledger.person(id) ?: return
    Page(p.name, m::back) { padding ->
        Body(padding) {
            p.warning?.let {
                Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("History doesn't match", style = MaterialTheme.typography.titleMedium)
                        Text(it)
                        Text("Your own signed copies are safe.")
                        TextButton({ m.dismissWarning(p) }) { Text("Dismiss") }
                    }
                }
            }
            if (!ledger.movedAway) {
                BigButton("New IOU with ${p.name}") { m.open(Screen.NewIou(p.id)) }
                SecondButton("Sync now") { m.open(Screen.SyncCode(p.id, reply = false)) }
                Hint("Sync when you meet. It passes on anything you missed and checks that nobody's history has changed.")
            }
            ledger.ious.filter { it.person.id == p.id }.forEach { iou ->
                IouCard(iou, ledger.name) { m.open(Screen.IouDetail(iou.id)) }
            }
            Hint("Phone code ${p.key.fingerprint()}")
        }
    }
}
