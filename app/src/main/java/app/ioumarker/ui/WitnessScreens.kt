package app.ioumarker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.ioumarker.core.Action
import app.ioumarker.core.Bytes
import app.ioumarker.core.Entry
import app.ioumarker.core.Witnessed

@Composable
fun WitnessReviewScreen(m: AppViewModel, confirm: Confirm) {
    val ledger = m.ledger ?: return
    val r = m.witnessing ?: return
    val writer = ledger.person(r.offer.author) ?: return
    val accepter = ledger.person(r.accept.author) ?: return
    val details = r.offer.action as Action.Offer
    val (debtor, creditor) = if (details.authorOwes) writer to accepter else accepter to writer
    Page("Be a witness?", m::declineWitness) { padding ->
        Body(padding) {
            Details("${debtor.name} owes ${creditor.name}", details)
            Signatures(listOf(Triple(writer.name, "wrote and signed this", r.offer), Triple(accepter.name, "signed", r.accept)), null)
            Text("Sign only if you saw ${writer.name} and ${accepter.name} both agree to this.")
            Hint("Your phone keeps a copy. You're not responsible for the debt.")
            BigButton("Sign as witness") { confirm("Sign as witness") { m.signAsWitness() } }
            SecondButton("Not now", m::declineWitness)
        }
    }
}

@Composable
fun WitnessedScreen(m: AppViewModel, id: Bytes) {
    val ledger = m.ledger ?: return
    val w = ledger.witnessed.find { it.id == id } ?: return
    Page("Witnessed by you", m::back) { padding ->
        Body(padding) {
            Details("${w.debtor.name} owed ${w.creditor.name}", w.details)
            Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)) {
                Text("This proves they agreed to the IOU. It doesn't show whether it's still owed: they may have settled it since.", Modifier.padding(16.dp))
            }
            Signatures(
                listOf(Triple(w.writer.name, "wrote and signed this", w.offer), Triple(w.accepter.name, "signed", w.accept)),
                ledger.name to w.statement,
            )
            if (!ledger.movedAway) SecondButton("Show code to ${w.writer.name} and ${w.accepter.name}") { m.open(Screen.WitnessCode(id)) }
        }
    }
}

@Composable
private fun Details(sentence: String, d: Action.Offer) {
    Text(sentence, style = MaterialTheme.typography.titleMedium)
    Text(d.summary(), style = MaterialTheme.typography.headlineMedium)
    d.dueDay?.let { Text("Due ${dayText(it)}") }
    if (d.note.isNotBlank()) Text(d.note)
}

@Composable
private fun Signatures(people: List<Triple<String, String, Entry>>, me: Pair<String, Entry>?) =
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(14.dp)) {
            for ((name, did, entry) in people) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Seal(name, true, SealRed, 32.dp)
                Column { Text("$name $did"); Hint(timeText(entry.time)) }
            }
            if (me != null) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Seal(me.first, true, WitnessGreen, 32.dp)
                Column { Text("You witnessed that they both agreed"); Hint(timeText(me.second.time)) }
            }
        }
    }

@Composable
fun WitnessedCard(w: Witnessed, myName: String, onClick: () -> Unit) = Card(
    Modifier.fillMaxWidth().clickable(onClick = onClick),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
) {
    Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(w.details.summary(), style = MaterialTheme.typography.titleLarge)
            Text("${w.debtor.name} owed ${w.creditor.name}")
            Hint("May be settled since")
        }
        Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
            Seal(w.writer.name, true, SealRed, 36.dp)
            Seal(w.accepter.name, true, SealRed, 36.dp)
            Seal(myName, true, WitnessGreen, 36.dp)
        }
    }
}
