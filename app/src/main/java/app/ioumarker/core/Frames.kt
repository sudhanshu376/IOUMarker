package app.ioumarker.core

import java.io.ByteArrayOutputStream

/** Splits data into QR texts. One text when it fits, otherwise a set to show in a loop. */
object Frames {
    private const val PREFIX = "IOU1:"
    // Denser codes stop scanning reliably as soon as the picture is slightly blurred.
    private const val SINGLE_MAX = 600
    private const val LOOP_CHUNK = 400
    private const val HEADER = 8 + 4 + 4
    private const val MAX_FRAMES = 20_000

    fun split(data: ByteArray): List<String> {
        val tag = Crypto.sha256(data).copyOf(8)
        val chunk = if (data.size <= SINGLE_MAX) SINGLE_MAX else LOOP_CHUNK
        val total = maxOf(1, (data.size + chunk - 1) / chunk)
        return List(total) { i ->
            val part = data.copyOfRange(i * chunk, minOf(data.size, (i + 1) * chunk))
            PREFIX + Base45.encode(Writer().raw(tag).u32(i).u32(total).raw(part).bytes())
        }
    }

    /** Collects scanned frames in any order. */
    class Collector {
        private var tag: Bytes? = null
        private var parts = arrayOfNulls<ByteArray>(0)
        val total get() = parts.size
        val received get() = parts.count { it != null }
        /** Part numbers still to come, counting from 1. */
        val missing get() = parts.indices.filter { parts[it] == null }.map { it + 1 }

        /** Returns the whole data once every frame has been seen. Ignores QR codes from elsewhere. */
        fun add(text: String): ByteArray? {
            if (!text.startsWith(PREFIX)) return null
            val bytes = Base45.decode(text.substring(PREFIX.length)) ?: return null
            if (bytes.size < HEADER) return null
            val r = Reader(bytes)
            val t = Bytes(r.raw(8))
            val index = r.u32()
            val total = r.u32()
            if (total !in 1..MAX_FRAMES || index !in 0 until total) return null
            if (t != tag || total != parts.size) {
                tag = t
                parts = arrayOfNulls(total)
            }
            parts[index] = r.rest()
            if (parts.any { it == null }) return null
            val out = ByteArrayOutputStream()
            parts.forEach { out.write(it!!, 0, it.size) }
            val data = out.toByteArray()
            if (Bytes(Crypto.sha256(data).copyOf(8)) != t) {
                tag = null
                parts = arrayOfNulls(0)
                return null
            }
            return data
        }
    }
}

/** RFC 9285. Uses only characters that QR codes store compactly. */
object Base45 {
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ \$%*+-./:"

    fun encode(data: ByteArray) = buildString {
        for (i in data.indices step 2) {
            val a = data[i].toInt() and 0xff
            if (i + 1 < data.size) {
                val n = a * 256 + (data[i + 1].toInt() and 0xff)
                append(ALPHABET[n % 45]).append(ALPHABET[n / 45 % 45]).append(ALPHABET[n / 2025])
            } else {
                append(ALPHABET[a % 45]).append(ALPHABET[a / 45])
            }
        }
    }

    fun decode(text: String): ByteArray? {
        if (text.length % 3 == 1) return null
        val out = ByteArrayOutputStream()
        for (group in text.chunked(3)) {
            val d = group.map { ALPHABET.indexOf(it) }
            if (d.any { it < 0 }) return null
            val n = d[0] + d[1] * 45 + (d.getOrNull(2) ?: 0) * 2025
            if (n > (if (group.length == 3) 0xffff else 0xff)) return null
            if (group.length == 3) out.write(n shr 8)
            out.write(n)
        }
        return out.toByteArray()
    }
}
