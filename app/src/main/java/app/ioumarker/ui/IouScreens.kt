package app.ioumarker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.ioumarker.core.Action
import app.ioumarker.core.Bytes
import app.ioumarker.core.Entry
import app.ioumarker.core.Iou
import app.ioumarker.core.Ledger
import app.ioumarker.core.Status

@Composable
fun Tabs(m: AppViewModel, people: Boolean) = NavigationBar {
    NavigationBarItem(!people, { m.reset(Screen.Home) }, { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("IOUs") })
    NavigationBarItem(people, { m.reset(Screen.Home, Screen.People) }, { Icon(Icons.Filled.Person, null) }, label = { Text("Neighbours") })
}

@Composable
fun HomeScreen(m: AppViewModel) {
    val ledger = m.ledger ?: return
    val groups = ledger.ious.groupBy {
        when (it.status) {
            Status.WAITING_FOR_ME, Status.SETTLE_WAITING_FOR_ME -> "Needs your signature"
            Status.WAITING_FOR_THEM -> "Waiting for their signature"
            Status.SETTLED -> "Settled"
            else -> if (it.iOwe) "You owe" else "Owed to you"
        }
    }
    Page(
        "IOUMarker",
        actions = { if (!ledger.movedAway) TextButton({ m.open(Screen.Scan("Point at your neighbour's code")) }) { Text("Scan") } },
        bottomBar = { Tabs(m, people = false) },
        fab = {
            if (ledger.people.isNotEmpty() && !ledger.movedAway) ExtendedFloatingActionButton(
                { Text("New IOU") }, { Icon(Icons.Filled.Add, null) }, { m.open(Screen.NewIou(null)) },
            )
        },
    ) { padding ->
        if (ledger.ious.isEmpty() && ledger.witnessed.isEmpty()) Body(padding) {
            if (ledger.movedAway) MovedNotice(m)
            Text("No IOUs yet", style = MaterialTheme.typography.headlineMedium)
            if (ledger.movedAway) Unit
            else if (ledger.people.isEmpty()) {
                Text("Add a neighbour first. You scan each other's code once, in person.")
                BigButton("Add a neighbour") { m.reset(Screen.Home, Screen.People, Screen.MyCard) }
            } else Text("Record something you owe, or something you're owed. Both of you sign it.")
        } else LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (ledger.movedAway) item("moved") { MovedNotice(m) }
            for (title in listOf("Needs your signature", "You owe", "Owed to you", "Waiting for their signature", "Settled"))
                group(title, groups[title].orEmpty(), m)
            if (ledger.witnessed.isNotEmpty()) {
                item("witnessed") { Text("Witnessed by you", Modifier.padding(top = 14.dp), style = MaterialTheme.typography.titleMedium) }
                items(ledger.witnessed, { "w" + it.id }) { WitnessedCard(it, ledger.name) { m.open(Screen.WitnessedDetail(it.id)) } }
            }
        }
    }
}

/** Shown on a phone whose ledger now lives on another one. */
@Composable
fun MovedNotice(m: AppViewModel) = Card(
    Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer),
) {
    Column(Modifier.padding(16.dp)) {
        Text("Moved to your new phone", style = MaterialTheme.typography.titleMedium)
        Text("You can look, but this phone can't sign any more.")
        TextButton({ m.open(Screen.MovedAway) }) { Text("Show the last code again") }
    }
}

private fun LazyListScope.group(title: String, ious: List<Iou>, m: AppViewModel) {
    if (ious.isEmpty()) return
    item(title) { Text(title, Modifier.padding(top = 14.dp), style = MaterialTheme.typography.titleMedium) }
    items(ious, { it.id.toString() }) { IouCard(it, m.ledger!!) { m.open(Screen.IouDetail(it.id)) } }
}

@Composable
fun IouCard(iou: Iou, ledger: Ledger, onClick: () -> Unit) = Card(
    Modifier.fillMaxWidth().clickable(onClick = onClick),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
) {
    Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(iou.details.summary(), style = MaterialTheme.typography.titleLarge)
            Text(iou.sentence())
            val due = iou.details.dueDay
            Hint(if (iou.status == Status.OPEN) due?.let { "Due ${dayText(it)}" } ?: timeText(iou.created) else iou.statusText())
        }
        Seals(iou, ledger)
    }
}

@Composable
private fun Seals(iou: Iou, ledger: Ledger) = Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
    Seal(ledger.name, iou.status != Status.WAITING_FOR_ME, Brass, 36.dp)
    Seal(iou.person.name, iou.status != Status.WAITING_FOR_THEM, SealRed, 36.dp)
    iou.witnesses.firstOrNull()?.let { Seal(ledger.person(it.author)?.name ?: "?", true, WitnessGreen, 36.dp) }
}

@Composable
fun IouScreen(m: AppViewModel, id: Bytes, confirm: Confirm) {
    val ledger = m.ledger ?: return
    val iou = ledger.iou(id) ?: return
    val them = iou.person.name
    Page(iou.sentence(), m::back) { padding ->
        Body(padding) {
            Text(iou.details.summary(), style = MaterialTheme.typography.headlineMedium)
            iou.details.dueDay?.let { Text("Due ${dayText(it)}") }
            if (iou.details.note.isNotBlank()) Text(iou.details.note)

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(14.dp)) {
                    Text(iou.statusText(), style = MaterialTheme.typography.titleMedium)
                    for (e in iou.history) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val mine = ledger.isMe(e.author)
                        val who = if (mine) "You" else ledger.person(e.author)?.name ?: them
                        val color = if (mine) Brass else if (e.action is Action.Witness) WitnessGreen else SealRed
                        Seal(if (mine) ledger.name else who, true, color, 32.dp)
                        Column {
                            Text("$who ${e.verb()}")
                            Hint(timeText(e.time))
                        }
                    }
                }
            }

            if (ledger.movedAway) return@Body
            when (iou.status) {
                Status.WAITING_FOR_ME -> {
                    Text("Check the details. Once you sign, neither of you can deny this IOU.")
                    if (iou.details.allowWitness) Text("$them allows a witness. If you sign, you agree that one neighbour can see these details and sign too.")
                    BigButton("Sign this IOU") { confirm("Sign this IOU") { m.signNext(id) } }
                }
                Status.OPEN -> BigButton("Mark as settled") { confirm("Say this is settled") { m.signNext(id) } }
                Status.SETTLE_WAITING_FOR_ME -> {
                    if (!iou.iOwe) Text("Only confirm if you've received what you were owed.")
                    BigButton("Confirm it's settled") { confirm("Confirm it's settled") { m.signNext(id) } }
                }
                else -> Unit
            }
            if (iou.status == Status.OPEN && iou.details.allowWitness && iou.witnesses.isEmpty())
                SecondButton("Add a witness") { m.open(Screen.WitnessAsk(id)) }
            if (iou.history.any { ledger.isMe(it.author) }) SecondButton("Show code to $them") { m.open(Screen.IouCode(id)) }
            if (iou.status == Status.WAITING_FOR_THEM || iou.status == Status.SETTLE_WAITING_FOR_THEM)
                SecondButton("Scan $them's code") { m.open(Screen.Scan("Point at $them's code")) }
        }
    }
}

private fun Entry.verb() = when (action) {
    is Action.Offer -> "wrote and signed this"
    is Action.Accept -> "signed"
    is Action.Settle -> "marked it as settled"
    is Action.ConfirmSettled -> "confirmed it's settled"
    is Action.Moved -> "moved to a new phone"
    is Action.Witness -> "witnessed that you both agreed"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewIouScreen(m: AppViewModel, preset: Bytes?, confirm: Confirm) {
    val people = m.ledger?.people.orEmpty()
    var chosen by rememberSaveable { mutableStateOf((preset ?: people.singleOrNull()?.id)?.toString()) }
    var iOwe by rememberSaveable { mutableStateOf(true) }
    var what by rememberSaveable { mutableStateOf("") }
    var quantity by rememberSaveable { mutableStateOf("") }
    var unit by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var due by rememberSaveable { mutableStateOf<Long?>(null) }
    var allowWitness by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val person = people.find { it.id.toString() == chosen }
    val words = KeyboardOptions(KeyboardCapitalization.Sentences)

    Page("New IOU", m::back) { padding ->
        Body(padding) {
            Text("Who is it with?", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                people.forEach { p -> FilterChip(p.id.toString() == chosen, { chosen = p.id.toString() }, { Text(p.name) }) }
            }
            val name = person?.name ?: "They"
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(iOwe, { iOwe = true }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("I owe") }
                SegmentedButton(!iOwe, { iOwe = false }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(if (person == null) "They owe" else "$name owes", maxLines = 1) }
            }
            OutlinedTextField(
                what, { what = it.take(Entry.MAX_WHAT) }, Modifier.fillMaxWidth(),
                label = { Text("What for?") }, placeholder = { Text("Rice, or a day's help") }, keyboardOptions = words,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    quantity, { quantity = it.take(Entry.MAX_SMALL) }, Modifier.weight(1f), label = { Text("How much") },
                    placeholder = { Text("1") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                OutlinedTextField(
                    unit, { unit = it.take(Entry.MAX_SMALL) }, Modifier.weight(1f), label = { Text("Unit") },
                    placeholder = { Text("bag") }, singleLine = true,
                )
            }
            OutlinedTextField(note, { note = it.take(Entry.MAX_NOTE) }, Modifier.fillMaxWidth(), label = { Text("Note (optional)") }, keyboardOptions = words)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton({ picking = true }) { Text(due?.let { "Due ${dayText(it)}" } ?: "Add a due date") }
                if (due != null) TextButton({ due = null }) { Text("Remove") }
            }
            Row(
                Modifier.fillMaxWidth().toggleable(allowWitness, role = Role.Switch) { allowWitness = it },
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Allow a witness")
                    Hint("One neighbour can see this IOU and sign that you both agreed. You can't change this later.")
                }
                Switch(allowWitness, null)
            }
            BigButton("Sign and show code", enabled = person != null && what.isNotBlank()) {
                val details = Action.Offer(iOwe, what.trim(), quantity.trim(), unit.trim(), due, note.trim(), allowWitness)
                confirm("Sign this IOU") { m.createOffer(person!!, details) }
            }
            Hint("It counts once ${if (person == null) "your neighbour" else name} signs too.")
        }
    }
    if (picking) {
        val state = rememberDatePickerState(due?.let { it * DAY_MS })
        DatePickerDialog(
            { picking = false },
            { TextButton({ due = state.selectedDateMillis?.div(DAY_MS); picking = false }) { Text("Set date") } },
            dismissButton = { TextButton({ picking = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

private const val DAY_MS = 86_400_000L
