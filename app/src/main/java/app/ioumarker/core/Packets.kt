package app.ioumarker.core

/** What a QR code (or a looping set of them) carries. */
sealed interface Packet {
    /** Contact card. [moves] ties the current key to any earlier phones. */
    data class Card(val name: String, val key: Bytes, val seq: Int, val head: Bytes, val moves: List<Entry>, val signature: Bytes) : Packet
    data class Entries(val moves: List<Entry>, val entries: List<Entry>) : Packet
    data class Sync(val seenOfYou: Int, val proof: ChainProof, val entries: List<Entry>) : Packet
    /** A signed IOU shown to a witness. The names only help explain who is missing from their contacts. */
    data class WitnessRequest(val writerName: String, val accepterName: String, val moves: List<Entry>, val offer: Entry, val accept: Entry) : Packet
    data class TransferHello(val newKey: Bytes, val exchangeKey: Bytes) : Packet
    data class TransferData(val exchangeKey: Bytes, val sealed: Bytes) : Packet
    data class TransferReceipt(val snapshotHash: Bytes, val consent: Bytes) : Packet
    data class TransferDone(val move: Entry) : Packet

    fun toBytes(): ByteArray = Writer().apply {
        when (this@Packet) {
            is Card -> u8(1).text(name).put(key).u32(seq).put(head).putEntries(moves).blob(signature.raw)
            is Entries -> u8(2).putEntries(moves).putEntries(entries)
            is Sync -> { u8(3).u32(seenOfYou); proof.write(this); putEntries(entries) }
            is TransferHello -> u8(4).put(newKey).put(exchangeKey)
            is TransferData -> u8(5).put(exchangeKey).raw(sealed.raw)
            is TransferReceipt -> u8(6).put(snapshotHash).blob(consent.raw)
            is TransferDone -> { u8(7); move.write(this) }
            is WitnessRequest -> {
                val w = Writer().text(writerName).text(accepterName).putEntries(moves)
                offer.write(w)
                accept.write(w)
                u8(8).raw(deflate(w.bytes())) // the same keys repeat, so this often saves a second QR code
            }
        }
    }.bytes()

    companion object {
        fun parse(data: ByteArray): Packet = Reader(data).run {
            val p = when (u8()) {
                1 -> Card(text(), key(), u32(), hash(), entries(), Bytes(blob()))
                2 -> Entries(entries(), entries())
                3 -> Sync(u32(), ChainProof.read(this), entries())
                4 -> TransferHello(key(), key())
                5 -> TransferData(key(), Bytes(rest()))
                6 -> TransferReceipt(hash(), Bytes(blob()))
                7 -> TransferDone(Entry.read(this))
                8 -> Reader(inflate(rest())).run {
                    WitnessRequest(text().take(40), text().take(40), entries(), Entry.read(this), Entry.read(this)).also { end() }
                }
                else -> throw BadData("This code was made by a newer version of the app.")
            }
            end()
            p
        }
    }
}

private fun Writer.putEntries(v: List<Entry>) = list(v) { it.write(this) }
private fun Reader.entries() = list { Entry.read(this) }

/**
 * Shows that a chain is unbroken from [startSeq] to its signed head. Entries appear only as hashes,
 * except phone moves, which the reader needs in order to follow the key change.
 */
class ChainProof(val startSeq: Int, val startPrev: Bytes, val startKey: Bytes, val steps: List<Step>, val headSignature: Bytes) {
    class Step(val bodyHash: Bytes, val move: Entry?)

    fun write(w: Writer) {
        w.u32(startSeq).put(startPrev).put(startKey)
        w.list(steps) { s ->
            bool(s.move != null)
            if (s.move != null) s.move.write(this) else put(s.bodyHash)
        }
        w.blob(headSignature.raw)
    }

    companion object {
        fun read(r: Reader) = ChainProof(
            r.u32(), r.hash(), r.key(),
            r.list { if (bool()) Entry.read(this).let { Step(it.bodyHash, it) } else Step(hash(), null) },
            Bytes(r.blob()),
        )
    }
}

// ---- Contact cards ----

private val CARD = "ioumarker card 1".toByteArray()
private fun cardBytes(name: String, key: Bytes, seq: Int, head: Bytes) =
    Writer().raw(CARD).text(name).put(key).u32(seq).put(head).bytes()

private val Ledger.myMoves get() = mine.filter { it.action is Action.Moved }

fun Ledger.card(signer: Signer): Packet.Card {
    if (movedAway) throw BadData("Your ledger moved to another phone. Use that one.")
    val seq = head?.seq ?: 0
    val id = head?.id ?: Entry.NO_HASH
    return Packet.Card(name, myKey, seq, id, myMoves, Bytes(signer.sign(cardBytes(name, myKey, seq, id))))
}

fun Ledger.receive(card: Packet.Card): Ledger {
    if (isMe(card.key)) throw BadData("This is your own code. Ask your neighbour to show theirs.")
    if (card.name.isBlank() || card.name.length > 40) throw BadData("This contact code is damaged.")
    if (!Crypto.verify(card.key, cardBytes(card.name, card.key, card.seq, card.head), card.signature.raw))
        throw BadData("This contact code's signature does not match.")
    person(card.key)?.let { return this }

    // Someone we know may have changed phone since we last met.
    val known = card.moves.firstOrNull { person(it.author) != null }
    if (known != null) {
        val updated = card.moves.dropWhile { it !== known }.fold(this) { l, m -> l.receive(m) }
        if (updated.person(card.key) == null) throw BadData("This contact code is damaged.")
        return updated
    }

    val keys = mutableListOf<KeyUse>()
    card.moves.forEachIndexed { i, m ->
        val next = card.moves.getOrNull(i + 1)?.author ?: card.key
        val move = m.action as? Action.Moved
        if (move == null || m.other != next || m.seq <= (keys.lastOrNull()?.movedAt ?: 0)) throw BadData("This contact code is damaged.")
        Ledger.checkConsent(m.author, m.other, move.consent)
        keys += KeyUse(m.author, m.seq)
    }
    keys += KeyUse(card.key)
    val links = if (card.seq > 0) mapOf(card.seq to card.head) else emptyMap()
    return copy(people = people + Person(card.name, keys, links))
}

// ---- Handing over one IOU ----

/** My signatures on this IOU, plus news of my phone move if they may not have it yet. */
fun Ledger.packetFor(iou: Iou) = Packet.Entries(
    myMoves.filter { it.seq > iou.person.peerSeen },
    iou.history.filter { isMe(it.author) }.sortedBy { it.seq },
)

/** Asks a third neighbour to witness an IOU both of us have signed. */
fun Ledger.witnessRequest(iou: Iou): Packet.WitnessRequest {
    val offer = iou.history.first { it.action is Action.Offer }
    val accept = iou.history.first { it.action is Action.Accept }
    val byMe = isMe(offer.author)
    return Packet.WitnessRequest(if (byMe) name else iou.person.name, if (byMe) iou.person.name else name, myMoves, offer, accept)
}

/** Learns of the asker's new phone, if any. The IOU itself is only kept once I sign. */
fun Ledger.receiveMoves(r: Packet.WitnessRequest): Ledger =
    r.moves.dropWhile { person(it.author) == null }.fold(this) { l, m -> if (m.action is Action.Moved) l.receive(m) else l }

/** My witness statement, for both people. The acceptance comes along in case its reader missed it. */
fun Ledger.packetFor(w: Witnessed) = Packet.Entries(
    myMoves.filter { it.seq > minOf(w.writer.peerSeen, w.accepter.peerSeen) }, listOf(w.accept, w.statement),
)

fun Ledger.receive(p: Packet.Entries): Ledger = (p.moves + p.entries).fold(this) { l, e -> l.receive(e) }

// ---- Sync when two phones meet ----

fun Ledger.syncPacket(person: Person): Packet.Sync {
    // Always include at least the current head, so a shortened history shows up.
    val start = person.peerSeen.coerceIn(1, maxOf(1, head?.seq ?: 0))
    val part = mine.filter { it.seq >= start }
    val proof = ChainProof(
        start, part.firstOrNull()?.prev ?: Entry.NO_HASH, part.firstOrNull()?.author ?: myKey,
        part.map { ChainProof.Step(it.bodyHash, it.takeIf { e -> e.action is Action.Moved }) },
        Bytes(head?.signature ?: ByteArray(0)),
    )
    val statements = witnessed.filter { it.involves(person) }.associateBy { it.statement.id }
    val forThem = mine.filter { it.seq > person.peerSeen }.flatMap { e ->
        when (e.action) {
            is Action.Moved -> emptyList()
            is Action.Witness -> statements[e.id]?.let { listOf(it.accept, e) }.orEmpty()
            else -> if (person.owns(e.other)) listOf(e) else emptyList()
        }
    }
    return Packet.Sync(person.syncedSeq, proof, forThem)
}

fun Ledger.receive(sync: Packet.Sync): Ledger {
    val proof = sync.proof
    if (isMe(proof.startKey)) throw BadData("This is your own code. Ask your neighbour to show theirs.")
    var ledger = this
    fun from() = ledger.person(proof.startKey) ?: throw BadData("You don't know who this is. Add them as a neighbour first.")
    var p = from()

    // Walk the chain, rebuilding each entry's hash from the one before.
    var key = proof.startKey
    var prev = proof.startPrev
    val walked = HashMap<Int, Bytes>()
    if (proof.startSeq > 1) walked[proof.startSeq - 1] = prev
    var seq = proof.startSeq - 1
    proof.steps.forEachIndexed { i, step ->
        seq++
        val id = Entry.id(key, seq, prev, step.bodyHash)
        if (i == proof.steps.lastIndex && !Entry.verifyHead(key, seq, prev, step.bodyHash, proof.headSignature.raw))
            throw BadData("The signature on this history does not match.")
        walked[seq] = id
        step.move?.let {
            if (it.id != id) throw BadData("This history is damaged.")
            ledger = ledger.receive(it)
            key = it.other
        }
        prev = id
    }
    p = from()
    if (key != p.key) throw BadData("This history comes from a phone ${p.name} no longer uses.")
    if (seq < p.knownHead) throw Tampered(p, "${p.name}'s history is shorter than before. Entries are missing.")
    if (proof.startSeq > p.syncedSeq + 1) throw BadData("Ask ${p.name} to scan your code first, then try again.")
    for ((s, id) in walked) {
        val known = p.links[s]
        if (known != null && known != id)
            throw Tampered(p, "${p.name}'s history was changed: entry $s is different from the one you saw before.")
    }
    ledger = ledger.update(p.copy(links = p.links + walked, syncedSeq = seq, peerSeen = sync.seenOfYou.coerceIn(0, head?.seq ?: 0)))
    return sync.entries.fold(ledger) { l, e ->
        try {
            l.receive(e)
        } catch (t: Tampered) {
            throw t
        } catch (b: BadData) {
            // A witness statement also depends on the third person. If something of theirs is
            // missing here, that must not block everything else this neighbour has for us.
            if (e.action is Action.Witness || l.person(e.author)?.id != p.id) l else throw b
        }
    }
}
