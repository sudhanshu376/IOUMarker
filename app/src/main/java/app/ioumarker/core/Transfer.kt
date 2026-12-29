package app.ioumarker.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.security.interfaces.ECPublicKey
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/** The whole ledger as bytes. */
object Snapshot {
    private const val VERSION = 1

    fun write(l: Ledger): ByteArray = Writer().u8(VERSION).text(l.name)
        .list(l.myKeys) { put(it) }
        .list(l.people) { writePerson(it) }
        .list(l.entries.values) { it.write(this) }
        .bytes()

    /** Reads a ledger from another phone, checking every signature and my whole chain. */
    fun read(data: ByteArray): Ledger = Reader(data).run {
        if (u8() != VERSION) throw BadData("The other phone has a different app version. Update both.")
        val l = Ledger(text(), list { key() }, list { readPerson() }, list { Entry.read(this) }.associateBy { it.id })
        end()
        if (l.myKeys.isEmpty()) throw BadData("The transfer is damaged.")
        var prev = Entry.NO_HASH
        var keyIndex = 0
        l.mine.forEachIndexed { i, e ->
            if (e.seq != i + 1 || e.prev != prev || e.author != l.myKeys.getOrNull(keyIndex)) throw BadData("The transfer has gaps in it.")
            if (e.action is Action.Moved) keyIndex++
            prev = e.id
        }
        if (keyIndex != l.myKeys.lastIndex) throw BadData("The transfer is damaged.")
        l
    }

    fun Writer.writePerson(p: Person) {
        text(p.name)
        list(p.keys) { put(it.key).u32(it.movedAt ?: 0) }
        list(p.links.entries) { u32(it.key).put(it.value) }
        u32(p.syncedSeq).u32(p.peerSeen).text(p.warning ?: "")
    }

    fun Reader.readPerson() = Person(
        text(),
        list { KeyUse(key(), u32().takeIf { it > 0 }) }.ifEmpty { throw BadData("The transfer is damaged.") },
        list { u32() to hash() }.toMap(),
        u32(), u32(), text().ifEmpty { null },
    )
}

/**
 * Moving to a new phone. The signing key never leaves either phone: the old one signs a last entry
 * naming the new key, then stops signing.
 *
 * new shows hello -> old shows data -> new shows receipt -> old shows done
 */
class TransferFrom(private val ledger: Ledger, hello: Packet.TransferHello) {
    private val newKey = hello.newKey
    private val snapshot = Snapshot.write(ledger)
    val data: Packet.TransferData

    init {
        if (ledger.movedAway) throw BadData("Your ledger already moved to another phone.")
        if (ledger.isMe(newKey) || ledger.person(newKey) != null) throw BadData("That phone is already in use.")
        val pair = Crypto.newKeyPair()
        val mine = Crypto.compress(pair.public as ECPublicKey)
        val key = transferKey(pair, hello.exchangeKey, hello, mine)
        data = Packet.TransferData(mine, Bytes(Crypto.encrypt(key, deflate(snapshot), hello.toBytes())))
    }

    /** The point of no return: [current] must be saved with the returned value before showing "done". */
    fun finish(signer: Signer, current: Ledger, receipt: Packet.TransferReceipt, time: Long): Ledger {
        if (receipt.snapshotHash.raw.contentEquals(Crypto.sha256(snapshot)).not() || current != ledger)
            throw BadData("The new phone doesn't have your latest ledger. Start again on both phones.")
        return ledger.moveTo(signer, newKey, receipt.consent, time)
    }
}

/** The signed last entry, which a moved-away phone can show again at any time. */
fun Ledger.transferDone() = Packet.TransferDone(head!!.also { check(movedAway) })

class TransferTo(private val signer: Signer) {
    private val pair = Crypto.newKeyPair()
    val hello = Packet.TransferHello(signer.publicKey, Crypto.compress(pair.public as ECPublicKey))

    /** Returns the snapshot, which must be saved before showing the receipt. */
    fun open(data: Packet.TransferData): ByteArray {
        val key = transferKey(pair, data.exchangeKey, hello, data.exchangeKey)
        return inflate(Crypto.decrypt(key, data.sealed.raw, hello.toBytes())).also { Snapshot.read(it) }
    }

    companion object {
        fun receipt(signer: Signer, snapshot: ByteArray) = Packet.TransferReceipt(
            Bytes(Crypto.sha256(snapshot)), Ledger.consent(signer, Snapshot.read(snapshot).myKey),
        )

        fun finish(signer: Signer, snapshot: ByteArray, done: Packet.TransferDone): Ledger {
            val l = Snapshot.read(snapshot)
            val e = done.move
            val a = e.action
            if (a !is Action.Moved || e.other != signer.publicKey || e.author != l.myKey ||
                e.seq != (l.head?.seq ?: 0) + 1 || e.prev != (l.head?.id ?: Entry.NO_HASH)
            ) throw BadData("This code doesn't match the ledger on this phone.")
            Ledger.checkConsent(e.author, e.other, a.consent)
            return l.copy(myKeys = l.myKeys + signer.publicKey, entries = l.entries + (e.id to e))
        }
    }
}

private fun transferKey(mine: KeyPair, theirs: Bytes, hello: Packet.TransferHello, oldExchangeKey: Bytes) =
    Crypto.sha256("ioumarker transfer 1".toByteArray(), Crypto.sharedSecret(mine.private, theirs), hello.toBytes(), oldExchangeKey.raw)

private fun deflate(data: ByteArray): ByteArray =
    ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(data) } }.toByteArray()

private fun inflate(data: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    InflaterInputStream(ByteArrayInputStream(data)).use { input ->
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > 50_000_000) throw BadData("The transfer is too large.")
        }
    }
    return out.toByteArray()
}
