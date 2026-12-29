package app.ioumarker.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.ioumarker.core.Action
import app.ioumarker.core.BadData
import app.ioumarker.core.Bytes
import app.ioumarker.core.Frames
import app.ioumarker.core.Ledger
import app.ioumarker.core.Packet
import app.ioumarker.core.Person
import app.ioumarker.core.Tampered
import app.ioumarker.core.TransferFrom
import app.ioumarker.core.TransferTo
import app.ioumarker.core.card
import app.ioumarker.core.packetFor
import app.ioumarker.core.receive
import app.ioumarker.core.syncPacket
import app.ioumarker.core.transferDone
import app.ioumarker.data.PhoneSigner
import app.ioumarker.data.Store
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Loading : Screen
    data object Welcome : Screen
    data object Home : Screen
    data object People : Screen
    data class PersonDetail(val id: Bytes) : Screen
    data class NewIou(val person: Bytes?) : Screen
    data class IouDetail(val id: Bytes) : Screen
    data class Scan(val hint: String) : Screen

    // Screens that show a code
    data object MyCard : Screen
    data class IouCode(val id: Bytes) : Screen
    data class SyncCode(val person: Bytes, val reply: Boolean) : Screen

    // Moving to a new phone
    data object MoveOutIntro : Screen
    data object MoveOutConfirm : Screen
    data object MoveOutData : Screen
    data object MovedAway : Screen
    data object MoveInHello : Screen
    data object MoveInReceipt : Screen
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val signer by lazy { PhoneSigner() }
    private val lock = Mutex()

    var ledger by mutableStateOf<Ledger?>(null)
        private set
    val stack = mutableStateListOf<Screen>(Screen.Loading)
    val screen get() = stack.last()
    var message by mutableStateOf<String?>(null)
    /** Frames read and expected while scanning a looping code. */
    var progress by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    private var collector = Frames.Collector()
    private var handling = false
    private var moveOut: TransferFrom? = null
    private var hello: Packet.TransferHello? = null
    private var moveIn: TransferTo? = null

    init {
        work {
            val saved = withContext(Dispatchers.IO) { store.load() }
            ledger = saved
            reset(when {
                saved == null -> if (withContext(Dispatchers.IO) { store.incoming } != null) Screen.MoveInReceipt else Screen.Welcome
                saved.movedAway -> Screen.MovedAway
                else -> Screen.Home
            })
        }
    }

    // ---- Navigation ----

    fun open(s: Screen) {
        if (s is Screen.Scan) { collector = Frames.Collector(); progress = null; handling = false }
        stack += s
    }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun reset(vararg s: Screen) { stack.clear(); s.forEach { open(it) } }

    // ---- Changes to the ledger: always saved before anything is shown ----

    /** Runs one job at a time and turns failures into a message. */
    private fun work(job: suspend () -> Unit) = viewModelScope.launch {
        lock.withLock {
            try {
                job()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Tampered) {
                ledger?.let { l -> l.person(e.person.id)?.let { save(l.update(it.copy(warning = e.message))) } }
                message = "Warning: ${e.message}"
            } catch (e: BadData) {
                message = e.message
            } catch (e: Exception) {
                message = "Something went wrong on this phone. Nothing was changed."
            }
        }
    }

    private suspend fun save(new: Ledger) {
        val old = ledger
        withContext(Dispatchers.IO) { store.save(old, new) }
        ledger = new
    }

    private suspend fun change(edit: (Ledger) -> Ledger): Ledger {
        val new = withContext(Dispatchers.Default) { edit(ledger!!) }
        save(new)
        return new
    }

    private fun now() = System.currentTimeMillis() / 1000

    fun start(name: String) = work {
        if (ledger != null) return@work
        save(withContext(Dispatchers.Default) { Ledger(name.trim(), listOf(signer.publicKey)) })
        reset(Screen.Home)
    }

    fun createOffer(person: Person, details: Action.Offer) = work {
        val id = change { it.offer(signer, person, details, now()) }.head!!.id
        reset(Screen.Home, Screen.IouDetail(id), Screen.IouCode(id))
    }

    fun signNext(id: Bytes) = work {
        change { it.signNext(signer, id, now()) }
        reset(Screen.Home, Screen.IouDetail(id), Screen.IouCode(id))
    }

    fun dismissWarning(p: Person) = work { change { l -> l.update(l.person(p.id)!!.copy(warning = null)) } }

    // ---- Showing codes ----

    suspend fun framesFor(s: Screen): List<String> = withContext(Dispatchers.Default) {
        val l = ledger
        val packet = when (s) {
            Screen.MyCard -> l!!.card(signer)
            is Screen.IouCode -> l!!.packetFor(l.iou(s.id)!!)
            is Screen.SyncCode -> l!!.syncPacket(l.person(s.person)!!)
            Screen.MoveOutData -> moveOut!!.data
            Screen.MovedAway -> l!!.transferDone()
            Screen.MoveInHello -> (moveIn ?: TransferTo(signer).also { moveIn = it }).hello
            Screen.MoveInReceipt -> TransferTo.receipt(signer, store.incoming!!)
            else -> error("Not a code screen")
        }
        Frames.split(packet.toBytes())
    }

    // ---- Scanning ----

    fun scanned(text: String) {
        if (handling || screen !is Screen.Scan) return
        val data = collector.add(text)
        progress = if (collector.total > 1) collector.received to collector.total else null
        if (data == null) return
        handling = true
        work {
            // Leave the camera first, so a failure doesn't scan the same code again and again.
            back()
            handle(withContext(Dispatchers.Default) { Packet.parse(data) })
        }
    }

    private suspend fun handle(p: Packet) {
        val l = ledger
        if (l == null) return handleOnNewPhone(p)
        if (l.movedAway) throw BadData("Your ledger moved to another phone. Use that one.")
        when (p) {
            is Packet.Card -> {
                val known = l.person(p.key) != null
                val person = change { it.receive(p) }.person(p.key)!!
                val theyScannedMe = Screen.MyCard in stack
                reset(Screen.Home, Screen.People, Screen.PersonDetail(person.id))
                if (!theyScannedMe) open(Screen.MyCard)
                message = when {
                    known -> "${person.name} is already in your neighbours."
                    theyScannedMe -> "${person.name} added."
                    else -> "${person.name} added. Now let them scan your code."
                }
            }
            is Packet.Entries -> {
                val new = change { it.receive(p) }
                val ids = p.entries.map { it.id }.toSet()
                val iou = new.ious.find { i -> i.history.any { it.id in ids } }
                reset(Screen.Home)
                if (iou != null) open(Screen.IouDetail(iou.id))
            }
            is Packet.Sync -> {
                val shown = stack.any { it is Screen.SyncCode }
                val person = change { it.receive(p) }.person(p.proof.startKey)!!
                reset(Screen.Home, Screen.People, Screen.PersonDetail(person.id))
                if (shown) message = "You and ${person.name} are in sync."
                else open(Screen.SyncCode(person.id, reply = true))
            }
            is Packet.TransferHello -> {
                hello = p
                reset(Screen.Home, Screen.MoveOutConfirm)
            }
            is Packet.TransferReceipt -> {
                val out = moveOut ?: throw BadData("Start the move again on both phones.")
                change { out.finish(signer, it, p, now()) }
                moveOut = null
                reset(Screen.MovedAway)
            }
            is Packet.TransferData, is Packet.TransferDone ->
                throw BadData("This phone already has a ledger. You can only move to a phone where the app is new.")
        }
    }

    // ---- Moving to a new phone ----

    fun startMoveOut() = work {
        val h = hello ?: return@work
        moveOut = withContext(Dispatchers.Default) { TransferFrom(ledger!!, h) }
        reset(Screen.Home, Screen.MoveOutData)
    }

    private suspend fun handleOnNewPhone(p: Packet) {
        when (p) {
            is Packet.TransferData -> {
                val to = moveIn ?: throw BadData("Start the move again on both phones.")
                withContext(Dispatchers.IO) { store.incoming = to.open(p) }
                reset(Screen.MoveInReceipt)
            }
            is Packet.TransferDone -> {
                val new = withContext(Dispatchers.IO) {
                    val snapshot = store.incoming ?: throw BadData("Scan the ledger from your old phone first.")
                    TransferTo.finish(signer, snapshot, p)
                }
                save(new) // also clears the waiting copy
                moveIn = null
                reset(Screen.Home)
                message = "Welcome back, ${new.name}. Your ledger is on this phone now."
            }
            else -> throw BadData("That isn't the code for moving your ledger.")
        }
    }

    fun abandonMoveIn() = work {
        withContext(Dispatchers.IO) { store.incoming = null }
        moveIn = null
        reset(Screen.Welcome)
    }
}
