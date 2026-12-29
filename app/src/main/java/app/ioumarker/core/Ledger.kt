package app.ioumarker.core

/** A neighbour's history contradicts what this phone saw before. */
class Tampered(val person: Person, message: String) : BadData(message)

/** One key a person has used. [movedAt] is the chain position where they moved to the next key. */
data class KeyUse(val key: Bytes, val movedAt: Int? = null)

data class Person(
    val name: String,
    val keys: List<KeyUse>,
    /** Their chain as far as we know it: position to entry hash. */
    val links: Map<Int, Bytes> = emptyMap(),
    /** We have checked their chain, and hold all their entries for us, up to here. */
    val syncedSeq: Int = 0,
    /** They told us they have the same for our chain up to here. */
    val peerSeen: Int = 0,
    val warning: String? = null,
) {
    val id get() = keys.first().key
    val key get() = keys.last().key
    val knownHead get() = links.keys.maxOrNull() ?: 0
    fun owns(k: Bytes) = keys.any { it.key == k }
}

enum class Status { WAITING_FOR_THEM, WAITING_FOR_ME, OPEN, SETTLE_WAITING_FOR_THEM, SETTLE_WAITING_FOR_ME, SETTLED }

data class Iou(
    val id: Bytes,
    val person: Person,
    val iOwe: Boolean,
    val details: Action.Offer,
    val status: Status,
    val created: Long,
    val history: List<Entry>,
) {
    val witnesses get() = history.filter { it.action is Action.Witness }
}

/** An IOU between two neighbours that I signed as a witness. */
data class Witnessed(val offer: Entry, val accept: Entry, val statement: Entry, val writer: Person, val accepter: Person) {
    val id get() = offer.id
    val details get() = offer.action as Action.Offer
    val debtor get() = if (details.authorOwes) writer else accepter
    val creditor get() = if (details.authorOwes) accepter else writer
    fun involves(p: Person) = p.id == writer.id || p.id == accepter.id
}

/** Everything one phone knows. Immutable: each change returns a new ledger to be saved. */
data class Ledger(
    val name: String,
    val myKeys: List<Bytes>,
    val people: List<Person> = emptyList(),
    val entries: Map<Bytes, Entry> = emptyMap(),
) {
    val myKey get() = myKeys.last()
    fun isMe(key: Bytes) = key in myKeys
    fun person(key: Bytes) = people.find { it.owns(key) }

    val mine: List<Entry> by lazy { entries.values.filter { isMe(it.author) }.sortedBy { it.seq } }
    val head: Entry? get() = mine.lastOrNull()
    /** True once this phone has handed its identity to another one. It must not sign any more. */
    val movedAway: Boolean get() = head.let { it != null && it.action is Action.Moved && it.author == myKey }

    // ---- What the entries add up to ----

    val ious: List<Iou> by lazy {
        val byOffer = entries.values.groupBy { offerIdOf(it) }
        entries.values.filter { it.action is Action.Offer && (isMe(it.author) || isMe(it.other)) }.mapNotNull { offer ->
            val person = person(if (isMe(offer.author)) offer.other else offer.author) ?: return@mapNotNull null
            iou(offer, person, byOffer[offer.id].orEmpty())
        }.sortedByDescending { it.created }
    }

    fun iou(id: Bytes) = ious.find { it.id == id }

    /** IOUs between other people that I witnessed. */
    val witnessed: List<Witnessed> by lazy {
        mine.mapNotNull { e ->
            val accept = (e.action as? Action.Witness)?.let { entries[it.accept] } ?: return@mapNotNull null
            val offer = (accept.action as? Action.Accept)?.let { entries[it.offer] } ?: return@mapNotNull null
            Witnessed(offer, accept, e, person(offer.author) ?: return@mapNotNull null, person(accept.author) ?: return@mapNotNull null)
        }.sortedByDescending { it.statement.time }
    }

    private fun offerIdOf(e: Entry): Bytes? = when (val a = e.action) {
        is Action.Offer -> e.id
        is Action.Accept -> a.offer
        is Action.Settle -> a.offer
        is Action.ConfirmSettled -> (entries[a.settle]?.action as? Action.Settle)?.offer
        is Action.Witness -> (entries[a.accept]?.action as? Action.Accept)?.offer
        is Action.Moved -> null
    }

    private fun iou(offer: Entry, person: Person, related: List<Entry>): Iou {
        val details = offer.action as Action.Offer
        val byMe = isMe(offer.author)
        val settles = related.filter { it.action is Action.Settle }
        val iSettled = settles.any { isMe(it.author) }
        val theySettled = settles.any { !isMe(it.author) }
        val status = when {
            related.none { it.action is Action.Accept } -> if (byMe) Status.WAITING_FOR_THEM else Status.WAITING_FOR_ME
            // Two settle requests that crossed carry both signatures, which is all a confirmation adds.
            related.any { it.action is Action.ConfirmSettled } || (iSettled && theySettled) -> Status.SETTLED
            iSettled -> Status.SETTLE_WAITING_FOR_THEM
            theySettled -> Status.SETTLE_WAITING_FOR_ME
            else -> Status.OPEN
        }
        return Iou(offer.id, person, byMe == details.authorOwes, details, status, offer.time, related.sortedBy { it.step() })
    }

    /** Phone clocks can be wrong, so history follows the order things must have happened in. */
    private fun Entry.step() = when (action) {
        is Action.Offer -> 0
        is Action.Accept -> 1
        is Action.Witness -> 2
        is Action.Settle -> 3
        else -> 4
    }

    // ---- Things I sign ----

    private fun append(signer: Signer, other: Bytes, time: Long, action: Action): Ledger {
        if (movedAway) throw BadData("Your ledger moved to another phone. This one is read-only.")
        check(signer.publicKey == myKey)
        val e = Entry.create(signer, (head?.seq ?: 0) + 1, head?.id ?: Entry.NO_HASH, other, time, action)
        return copy(entries = entries + (e.id to e))
    }

    fun offer(signer: Signer, person: Person, details: Action.Offer, time: Long) = append(signer, person.key, time, details)

    /** Accepts an offer, asks to settle, or confirms a settlement: whichever comes next for this IOU. */
    fun signNext(signer: Signer, iouId: Bytes, time: Long): Ledger {
        val iou = iou(iouId) ?: throw BadData("This IOU is not on this phone.")
        val action = when (iou.status) {
            Status.WAITING_FOR_ME -> Action.Accept(iou.id)
            Status.OPEN -> Action.Settle(iou.id)
            Status.SETTLE_WAITING_FOR_ME ->
                Action.ConfirmSettled(iou.history.first { it.action is Action.Settle && !isMe(it.author) }.id)
            Status.SETTLED -> throw BadData("This IOU is already settled.")
            else -> throw BadData("Waiting for ${iou.person.name} to sign.")
        }
        return append(signer, iou.person.key, time, action)
    }

    /** Checks an IOU I'm asked to witness: both signatures, both people known to me, both agreed. */
    fun checkWitness(r: Packet.WitnessRequest): Pair<Person, Person> {
        val offer = r.offer.action as? Action.Offer
        if (offer == null || (r.accept.action as? Action.Accept)?.offer != r.offer.id) throw BadData("This IOU isn't signed by both people.")
        if (isMe(r.offer.author) || isMe(r.accept.author)) throw BadData("You're one of the two people in this IOU. Ask another neighbour to witness it.")
        if (!offer.allowWitness) throw BadData("They didn't agree to a witness for this IOU.")
        fun known(e: Entry, name: String) = person(e.author)
            ?: throw BadData("Scan $name's contact code first, so you know whose signature you're witnessing.")
        val writer = known(r.offer, r.writerName)
        val accepter = known(r.accept, r.accepterName)
        if (writer.id == accepter.id || !accepter.owns(r.offer.other) || !writer.owns(r.accept.other))
            throw BadData("This IOU isn't signed by both people.")
        return writer to accepter
    }

    /** Signs as a witness and keeps both people's entries as a spare copy. */
    fun witness(signer: Signer, r: Packet.WitnessRequest, time: Long): Ledger {
        val (writer, accepter) = checkWitness(r)
        if (witnessed.any { it.accept.id == r.accept.id }) return this
        return update(writer.linked(r.offer)).update(accepter.linked(r.accept))
            .let { it.copy(entries = it.entries + (r.offer.id to r.offer) + (r.accept.id to r.accept)) }
            .append(signer, r.offer.author, time, Action.Witness(r.accept.id))
    }

    fun moveTo(signer: Signer, newKey: Bytes, consent: Bytes, time: Long): Ledger {
        checkConsent(myKey, newKey, consent)
        return append(signer, newKey, time, Action.Moved(consent))
    }

    // ---- Things I receive ----

    fun update(p: Person) = copy(people = people.map { if (it.id == p.id) p else it })

    /** Remembers one position in a neighbour's chain, or reports that it changed. */
    private fun Person.link(seq: Int, id: Bytes): Person {
        val known = links[seq]
        if (known != null && known != id)
            throw Tampered(this, "$name's history was changed: entry $seq is different from the one you saw before.")
        return if (known != null) this else copy(links = links + (seq to id))
    }

    /** Fits one of their entries into what we know of their chain. */
    private fun Person.linked(e: Entry): Person {
        val i = keys.indexOfFirst { it.key == e.author }
        val lastAllowed = keys[i].movedAt ?: Int.MAX_VALUE
        val firstAllowed = if (i == 0) 0 else keys[i - 1].movedAt!!
        if (e.seq >= lastAllowed || e.seq <= firstAllowed)
            throw Tampered(this, "$name's old phone signed something after moving to a new one.")
        return link(e.seq, e.id).let { if (e.seq > 1) it.link(e.seq - 1, e.prev) else it }
    }

    /** Takes in an entry a neighbour signed. Seeing the same entry again changes nothing. */
    fun receive(e: Entry): Ledger {
        if (e.id in entries) return this
        if (isMe(e.author)) throw BadData("This is your own code. Ask your neighbour to show theirs.")
        val from = person(e.author) ?: throw BadData("You don't know who signed this. Add them as a neighbour first.")
        if (e.action is Action.Moved) return receiveMove(from, e)
        // A witness signs for two people, so their entry can only name one of them.
        if (!isMe(e.other) && e.action !is Action.Witness) throw BadData("This code is meant for someone else.")

        val linked = from.linked(e)
        when (val a = e.action) {
            is Action.Accept -> requireShared(a.offer, from, byMe = true) { it is Action.Offer }
            is Action.Settle -> {
                val iou = iou(a.offer)
                if (iou == null || iou.person.id != from.id || iou.status == Status.WAITING_FOR_ME || iou.status == Status.WAITING_FOR_THEM)
                    throw BadData("This settles an IOU you haven't both signed.")
            }
            is Action.Witness -> {
                val iou = (entries[a.accept]?.action as? Action.Accept)?.let { iou(it.offer) }
                    ?: throw BadData("${from.name} witnessed an IOU that is not on this phone.")
                if (iou.person.id == from.id || !iou.details.allowWitness) throw BadData("${from.name} can't be a witness for this IOU.")
            }
            is Action.ConfirmSettled -> requireShared(a.settle, from, byMe = true) { it is Action.Settle }
            else -> Unit
        }
        return update(linked).let { it.copy(entries = it.entries + (e.id to e)) }
    }

    private fun requireShared(id: Bytes, with: Person, byMe: Boolean, kind: (Action) -> Boolean) {
        val e = entries[id]
        if (e == null || !kind(e.action) || isMe(e.author) != byMe || !with.owns(e.other))
            throw BadData("This answers something that is not on this phone.")
    }

    private fun receiveMove(from: Person, e: Entry): Ledger {
        val i = from.keys.indexOfFirst { it.key == e.author }
        val use = from.keys[i]
        if (use.movedAt != null) {
            if (use.movedAt != e.seq || from.keys[i + 1].key != e.other)
                throw Tampered(from, "${from.name} moved to two different phones.")
            return this
        }
        checkConsent(e.author, e.other, (e.action as Action.Moved).consent)
        if (isMe(e.other) || person(e.other) != null) throw BadData("That new phone already belongs to someone else.")
        if (from.knownHead > e.seq) throw Tampered(from, "${from.name}'s history is shorter than before.")
        return update(
            from.link(e.seq, e.id).copy(keys = from.keys.dropLast(1) + use.copy(movedAt = e.seq) + KeyUse(e.other)),
        )
    }

    companion object {
        private val CONSENT = "ioumarker new phone 1".toByteArray()
        private fun consentBytes(old: Bytes, new: Bytes) = Writer().raw(CONSENT).put(old).put(new).bytes()

        /** The new phone's agreement to take over, so nobody can hand themselves to a stranger's key. */
        fun consent(newPhone: Signer, oldKey: Bytes) = Bytes(newPhone.sign(consentBytes(oldKey, newPhone.publicKey)))
        fun checkConsent(old: Bytes, new: Bytes, consent: Bytes) {
            if (!Crypto.verify(new, consentBytes(old, new), consent.raw)) throw BadData("The new phone's signature does not match.")
        }
    }
}
