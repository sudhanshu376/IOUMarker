package app.ioumarker.core

/** What an entry says. Everything here is covered by the signature. */
sealed interface Action {
    /** "I owe you" when [authorOwes], otherwise "you owe me". */
    data class Offer(
        val authorOwes: Boolean,
        val what: String,
        val quantity: String,
        val unit: String,
        val dueDay: Long?, // days since 1970-01-01
        val note: String,
        /** Both people agree that one neighbour may see this IOU and sign as a witness. */
        val allowWitness: Boolean = false,
    ) : Action
    data class Accept(val offer: Bytes) : Action
    data class Settle(val offer: Bytes) : Action
    data class ConfirmSettled(val settle: Bytes) : Action
    /** "I saw both of them agree to this." Naming the acceptance covers the whole IOU. */
    data class Witness(val accept: Bytes) : Action
    /** The author's identity continues under the key in [Entry.other], which signed [consent]. */
    data class Moved(val consent: Bytes) : Action
}

/**
 * One link in its author's hash chain. The chain only covers a hash of the details, so someone
 * can check that a chain is unbroken without seeing IOUs that involve other people.
 */
class Entry private constructor(
    val author: Bytes,
    val seq: Int,
    val prev: Bytes,
    private val body: ByteArray,
    val signature: ByteArray,
) {
    val other: Bytes
    val time: Long
    val action: Action
    val bodyHash = Bytes(Crypto.sha256(body))
    val id = id(author, seq, prev, bodyHash)

    init {
        if (seq < 1) throw BadData("This code is damaged.")
        val r = Reader(body)
        val type = r.u8()
        other = r.key()
        time = r.i64()
        r.raw(NONCE_SIZE)
        action = when (type) {
            1, 6 -> Action.Offer(
                r.bool(), r.short(MAX_WHAT), r.short(MAX_SMALL), r.short(MAX_SMALL),
                if (r.bool()) r.i64() else null, r.short(MAX_NOTE), allowWitness = type == 6,
            )
            2 -> Action.Accept(r.hash())
            3 -> Action.Settle(r.hash())
            4 -> Action.ConfirmSettled(r.hash())
            5 -> Action.Moved(Bytes(r.blob()))
            7 -> Action.Witness(r.hash())
            else -> throw BadData("This code was made by a newer version of the app.")
        }
        r.end()
    }

    fun check() {
        if (!Crypto.verify(author, signedBytes(author, seq, prev, bodyHash), signature))
            throw BadData("The signature does not match. This entry was changed or damaged.")
    }

    fun write(w: Writer) { w.put(author).u32(seq).put(prev).blob(body).blob(signature) }
    fun toBytes(): ByteArray = Writer().also { write(it) }.bytes()

    companion object {
        const val MAX_WHAT = 80
        const val MAX_SMALL = 20
        const val MAX_NOTE = 140
        private const val NONCE_SIZE = 16
        val NO_HASH = Bytes(ByteArray(32))
        private val DOMAIN = "ioumarker entry 1".toByteArray()

        private fun Reader.short(max: Int) = text().also { if (it.length > max) throw BadData("This code has text that is too long.") }

        private fun signedBytes(author: Bytes, seq: Int, prev: Bytes, bodyHash: Bytes) =
            Writer().raw(DOMAIN).put(author).u32(seq).put(prev).put(bodyHash).bytes()

        fun id(author: Bytes, seq: Int, prev: Bytes, bodyHash: Bytes) =
            Bytes(Crypto.sha256(signedBytes(author, seq, prev, bodyHash)))

        fun verifyHead(author: Bytes, seq: Int, prev: Bytes, bodyHash: Bytes, signature: ByteArray) =
            Crypto.verify(author, signedBytes(author, seq, prev, bodyHash), signature)

        fun create(signer: Signer, seq: Int, prev: Bytes, other: Bytes, time: Long, action: Action): Entry {
            val w = Writer()
            w.u8(when (action) {
                // 1.0 and 1.1 can still read IOUs that don't use a witness.
                is Action.Offer -> if (action.allowWitness) 6 else 1
                is Action.Accept -> 2
                is Action.Settle -> 3
                is Action.ConfirmSettled -> 4
                is Action.Moved -> 5
                is Action.Witness -> 7
            })
            // The random bytes stop anyone guessing hidden details from the hash.
            w.put(other).i64(time).raw(Crypto.randomBytes(NONCE_SIZE))
            when (action) {
                is Action.Offer -> {
                    w.bool(action.authorOwes).text(action.what).text(action.quantity).text(action.unit)
                    w.bool(action.dueDay != null)
                    action.dueDay?.let { w.i64(it) }
                    w.text(action.note)
                }
                is Action.Accept -> w.put(action.offer)
                is Action.Settle -> w.put(action.offer)
                is Action.ConfirmSettled -> w.put(action.settle)
                is Action.Moved -> w.blob(action.consent.raw)
                is Action.Witness -> w.put(action.accept)
            }
            val body = w.bytes()
            val signature = signer.sign(signedBytes(signer.publicKey, seq, prev, Bytes(Crypto.sha256(body))))
            return Entry(signer.publicKey, seq, prev, body, signature)
        }

        /** Reads and verifies the signature. */
        fun read(r: Reader) = readUnchecked(r).also { it.check() }
        fun fromBytes(data: ByteArray) = Reader(data).let { r -> readUnchecked(r).also { r.end() } }
        private fun readUnchecked(r: Reader) = Entry(r.key(), r.u32(), r.hash(), r.blob(), r.blob())
    }
}
