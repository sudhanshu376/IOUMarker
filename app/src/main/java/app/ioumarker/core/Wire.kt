package app.ioumarker.core

import java.io.ByteArrayOutputStream

/** Something scanned or loaded is not valid. The message is shown to the user. */
open class BadData(message: String) : Exception(message)

/** Compact, fixed-order binary format. Signed bytes always come from here. */
class Writer {
    private val out = ByteArrayOutputStream()
    fun u8(v: Int) = apply { out.write(v) }
    fun bool(v: Boolean) = u8(if (v) 1 else 0)
    fun u32(v: Int) = apply { for (s in intArrayOf(24, 16, 8, 0)) out.write(v ushr s) }
    fun i64(v: Long) = apply { u32((v ushr 32).toInt()); u32(v.toInt()) }
    fun raw(v: ByteArray) = apply { out.write(v, 0, v.size) }
    fun blob(v: ByteArray) = apply { u32(v.size); raw(v) }
    fun text(v: String) = blob(v.toByteArray(Charsets.UTF_8))
    fun <T> list(items: Collection<T>, write: Writer.(T) -> Unit) = apply {
        u32(items.size)
        items.forEach { write(it) }
    }
    fun bytes(): ByteArray = out.toByteArray()
}

class Reader(private val data: ByteArray) {
    private var pos = 0

    fun raw(n: Int): ByteArray {
        if (n < 0 || n > data.size - pos) throw BadData("This code is incomplete or damaged.")
        pos += n
        return data.copyOfRange(pos - n, pos)
    }
    fun u8(): Int = raw(1)[0].toInt() and 0xff
    fun bool(): Boolean = when (u8()) { 0 -> false; 1 -> true; else -> throw BadData("This code is damaged.") }
    fun u32(): Int = raw(4).fold(0) { a, b -> (a shl 8) or (b.toInt() and 0xff) }
    fun i64(): Long = (u32().toLong() shl 32) or (u32().toLong() and 0xffffffffL)
    fun blob(): ByteArray = raw(u32())
    fun text(): String = String(blob(), Charsets.UTF_8)
    fun <T> list(read: Reader.() -> T): List<T> {
        val n = u32()
        // Every item takes at least one byte, so a larger count is nonsense.
        if (n < 0 || n > data.size - pos) throw BadData("This code is damaged.")
        return List(n) { read() }
    }
    fun rest(): ByteArray = raw(data.size - pos)
    fun end() { if (pos != data.size) throw BadData("This code has unexpected extra data.") }
}

/** Byte array that compares by content, so it can be a map key or a data class field. */
class Bytes(val raw: ByteArray) {
    override fun equals(other: Any?) = other is Bytes && raw.contentEquals(other.raw)
    override fun hashCode() = raw.contentHashCode()
    override fun toString() = raw.joinToString("") { "%02x".format(it) }

    companion object {
        fun fromHex(s: String) = Bytes(ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
    }
}

fun Writer.put(v: Bytes) = raw(v.raw)
fun Reader.hash() = Bytes(raw(32))
fun Reader.key() = Bytes(raw(Crypto.KEY_SIZE))
