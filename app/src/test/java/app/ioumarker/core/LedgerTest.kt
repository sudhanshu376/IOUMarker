package app.ioumarker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerTest {
    /** A phone: a key plus a ledger. Everything passes through real QR texts. */
    private class Phone(var signer: Signer, var ledger: Ledger) {
        constructor(name: String) : this(SoftwareSigner(), Ledger("", emptyList())) {
            ledger = Ledger(name, listOf(signer.publicKey))
        }
        fun knows(name: String) = ledger.people.single { it.name == name }
        fun scan(p: Packet) {
            ledger = when (val q = viaQr(p)) {
                is Packet.Card -> ledger.receive(q)
                is Packet.Entries -> ledger.receive(q)
                is Packet.Sync -> ledger.receive(q)
                else -> error("unexpected")
            }
        }
        fun offer(to: String, what: String): Bytes {
            ledger = ledger.offer(signer, knows(to), Action.Offer(true, what, "1", "bag", null, ""), 1)
            return ledger.head!!.id
        }
        fun signNext(id: Bytes) { ledger = ledger.signNext(signer, id, 2) }
        fun code(id: Bytes) = ledger.packetFor(ledger.iou(id)!!)
        fun status(id: Bytes) = ledger.iou(id)!!.status
        fun syncTo(p: Phone) = p.scan(ledger.syncPacket(knows(p.ledger.name)))
    }

    private companion object {
        fun viaQr(p: Packet): Packet {
            val c = Frames.Collector()
            return Packet.parse(Frames.split(p.toBytes()).shuffled().mapNotNull { c.add(it) }.single())
        }
    }

    private fun meet(a: Phone, b: Phone) {
        a.scan(b.ledger.card(b.signer))
        b.scan(a.ledger.card(a.signer))
    }

    private fun openIou(a: Phone, b: Phone, what: String): Bytes {
        val id = a.offer(b.ledger.name, what)
        b.scan(a.code(id)); b.signNext(id); a.scan(b.code(id))
        return id
    }

    private fun move(old: Phone): Phone {
        val signer = SoftwareSigner()
        val to = TransferTo.start(signer)
        val from = TransferFrom.start(old.ledger, viaQr(to.hello) as Packet.TransferHello)
        val snapshot = to.open(viaQr(from.data) as Packet.TransferData)
        val receipt = viaQr(TransferTo.receipt(signer, snapshot)) as Packet.TransferReceipt
        old.ledger = from.finish(old.signer, old.ledger, receipt, 5)
        return Phone(signer, TransferTo.finish(signer, snapshot, viaQr(old.ledger.transferDone()) as Packet.TransferDone))
    }

    @Test fun `create, accept and settle, with repeat scans changing nothing`() {
        val asha = Phone("Asha"); val ravi = Phone("Ravi"); meet(asha, ravi)
        val id = asha.offer("Ravi", "rice")
        assertEquals(Status.WAITING_FOR_THEM, asha.status(id))
        ravi.scan(asha.code(id))
        assertEquals(Status.WAITING_FOR_ME, ravi.status(id))
        ravi.signNext(id); asha.scan(ravi.code(id))
        assertEquals(Status.OPEN, asha.status(id)); assertEquals(Status.OPEN, ravi.status(id))
        assertTrue(asha.ledger.iou(id)!!.iOwe); assertTrue(!ravi.ledger.iou(id)!!.iOwe)

        asha.signNext(id); ravi.scan(asha.code(id)); ravi.signNext(id); asha.scan(ravi.code(id))
        assertEquals(Status.SETTLED, asha.status(id)); assertEquals(Status.SETTLED, ravi.status(id))
        val before = asha.ledger
        asha.scan(ravi.code(id))
        assertEquals(before, asha.ledger)
        assertThrows(BadData::class.java) { asha.signNext(id) }
    }

    @Test fun `an altered entry is rejected`() {
        val asha = Phone("Asha"); val ravi = Phone("Ravi"); meet(asha, ravi)
        val bytes = asha.code(asha.offer("Ravi", "rice")).toBytes()
        val at = String(bytes, Charsets.ISO_8859_1).indexOf("rice")
        bytes[at] = 'm'.code.toByte()
        assertThrows(BadData::class.java) { Packet.parse(bytes) }
    }

    @Test fun `sync delivers missed scans and hides other people's IOUs`() {
        val asha = Phone("Asha"); val ravi = Phone("Ravi"); val meena = Phone("Meena")
        meet(asha, ravi); meet(asha, meena)
        openIou(asha, meena, "secret saffron")
        val id = asha.offer("Ravi", "rice")
        ravi.scan(asha.code(id)); ravi.signNext(id) // Asha never scans the reply
        val packet = asha.ledger.syncPacket(asha.knows("Ravi"))
        assertTrue("saffron" !in String(packet.toBytes(), Charsets.ISO_8859_1))
        ravi.scan(packet); ravi.syncTo(asha)
        assertEquals(Status.OPEN, asha.status(id))
        // Later syncs only carry what is new.
        asha.syncTo(ravi)
        assertTrue(asha.ledger.syncPacket(asha.knows("Ravi")).entries.isEmpty())
    }

    @Test fun `rewritten or shortened history is detected`() {
        val asha = Phone("Asha"); val ravi = Phone("Ravi"); val meena = Phone("Meena")
        meet(asha, ravi); meet(asha, meena)
        val empty = asha.ledger
        openIou(asha, meena, "tea")
        openIou(asha, ravi, "rice")
        asha.syncTo(ravi)

        asha.ledger = empty
        assertThrows(Tampered::class.java) { asha.syncTo(ravi) }
        repeat(3) { asha.offer("Meena", "other $it") }
        assertThrows(Tampered::class.java) { asha.syncTo(ravi) }
    }

    @Test fun `moving to a new phone keeps the identity and retires the old one`() {
        val asha = Phone("Asha"); val ravi = Phone("Ravi"); val meena = Phone("Meena")
        meet(asha, ravi); meet(asha, meena)
        val id = openIou(asha, ravi, "rice")
        val stale = asha.ledger
        val atOldPhone = ravi.offer("Asha", "eggs") // addressed to the old key

        val new = move(asha)
        assertThrows(BadData::class.java) { asha.offer("Ravi", "x") }
        assertEquals(Status.OPEN, new.status(id))
        new.scan(ravi.code(atOldPhone)); new.signNext(atOldPhone); ravi.scan(new.code(atOldPhone))
        assertEquals(Status.OPEN, ravi.status(atOldPhone))
        assertEquals(1, ravi.ledger.people.size)
        new.signNext(id); ravi.scan(new.code(id))
        new.syncTo(ravi); ravi.syncTo(new)

        // A copy of the old phone that keeps signing is caught.
        asha.ledger = stale
        val forged = asha.offer("Ravi", "forged")
        assertThrows(Tampered::class.java) { ravi.scan(asha.code(forged)) }

        // Second move; Meena hears of both moves at once from the contact card, a stranger from sync.
        val newer = move(new)
        meena.scan(newer.ledger.card(newer.signer))
        assertEquals(1, meena.ledger.people.size)
        newer.syncTo(meena); newer.syncTo(ravi)
        val zoya = Phone("Zoya"); meet(newer, zoya); newer.syncTo(zoya)
        assertNotNull(zoya.knows("Asha"))
        openIou(zoya, newer, "salt")
    }

    @Test fun `a transfer is refused if the ledger changed meanwhile`() {
        val asha = Phone("Asha"); val ravi = Phone("Ravi"); meet(asha, ravi)
        val signer = SoftwareSigner(); val to = TransferTo.start(signer)
        val from = TransferFrom.start(asha.ledger, to.hello)
        val receipt = TransferTo.receipt(signer, to.open(from.data))
        asha.offer("Ravi", "rice")
        assertThrows(BadData::class.java) { from.finish(asha.signer, asha.ledger, receipt, 1) }
        asha.offer("Ravi", "still works")
    }

    @Test fun `a move by file survives both apps being closed`() {
        val asha = Phone("Asha"); val ravi = Phone("Ravi"); meet(asha, ravi)
        val id = openIou(asha, ravi, "rice")
        val signer = SoftwareSigner()
        val savedNew = TransferTo.start(signer).let { to -> to.save() to to.hello }
        val savedOld = TransferFrom.start(asha.ledger, savedNew.second).save()
        val file = MoveFile.write(TransferFrom.restore(savedOld).data)

        val snapshot = TransferTo.restore(signer, savedNew.first).open(MoveFile.read(file))
        val receipt = TransferTo.receipt(signer, snapshot)
        val reloaded = Snapshot.read(Snapshot.write(asha.ledger))
        val done = TransferFrom.restore(savedOld).finish(asha.signer, reloaded, receipt, 5)
        assertEquals(Status.OPEN, TransferTo.finish(signer, snapshot, done.transferDone()).iou(id)!!.status)

        asha.offer("Ravi", "changed after sending")
        assertThrows(BadData::class.java) { TransferFrom.restore(savedOld).finish(asha.signer, asha.ledger, receipt, 5) }
        assertThrows(BadData::class.java) { TransferTo.start(signer).open(MoveFile.read(file)) }
        assertThrows(BadData::class.java) { MoveFile.read(file.copyOf(file.size / 2)).let { TransferTo.restore(signer, savedNew.first).open(it) } }
        assertThrows(BadData::class.java) { MoveFile.read("hello".toByteArray()) }
    }

    @Test fun `a witness signs, keeps a copy, and reaches both people`() {
        val asha = Phone("Asha"); val ravi = Phone("Ravi"); val meena = Phone("Meena")
        meet(asha, ravi); meet(asha, meena)
        fun signed(allow: Boolean): Bytes {
            asha.ledger = asha.ledger.offer(asha.signer, asha.knows("Ravi"), Action.Offer(true, "rice", "1", "bag", null, "", allow), 1)
            val id = asha.ledger.head!!.id
            ravi.scan(asha.code(id)); ravi.signNext(id) // Asha misses Ravi's reply
            return id
        }
        fun ask(by: Phone, id: Bytes) = viaQr(by.ledger.witnessRequest(by.ledger.iou(id)!!)) as Packet.WitnessRequest
        val private = signed(false); val id = signed(true)
        val request = ask(ravi, id)
        assertThrows(BadData::class.java) { meena.ledger.checkWitness(request) } // doesn't know Ravi yet
        meet(ravi, meena)
        assertThrows(BadData::class.java) { meena.ledger.checkWitness(ask(ravi, private)) }
        assertThrows(BadData::class.java) { asha.ledger.checkWitness(request) }

        meena.ledger = meena.ledger.witness(meena.signer, request, 3)
        assertEquals(meena.ledger, meena.ledger.witness(meena.signer, request, 4)) // signs once
        assertTrue(meena.ledger.ious.isEmpty())
        assertEquals("Asha", meena.ledger.witnessed.single().debtor.name)

        // Ravi scans the witness's code. Asha gets it by sync, along with the reply she missed.
        ravi.scan(meena.ledger.packetFor(meena.ledger.witnessed.single()))
        meena.syncTo(asha)
        for (p in listOf(asha, ravi)) {
            assertEquals(Status.OPEN, p.status(id))
            assertEquals(meena.signer.publicKey, p.ledger.iou(id)!!.witnesses.single().author)
        }
        asha.signNext(id); ravi.scan(asha.code(id)); ravi.signNext(id); asha.scan(ravi.code(id))
        assertEquals(Status.SETTLED, asha.status(id))

        // The copy moves with her, and dropping it later shows up.
        val moved = move(meena)
        assertEquals(id, moved.ledger.witnessed.single().id)
        moved.syncTo(asha)
        moved.ledger = Ledger("Meena", listOf(meena.signer.publicKey), moved.ledger.people); moved.signer = meena.signer
        assertThrows(Tampered::class.java) { moved.syncTo(ravi) }
        println("SIZES request=${request.toBytes().size}")
    }
}
