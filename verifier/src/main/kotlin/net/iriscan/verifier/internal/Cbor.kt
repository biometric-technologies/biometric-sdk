package net.iriscan.verifier.internal

/**
 * A minimal CBOR (RFC 8949) reader for App Attest objects: unsigned and negative integers, byte and text strings,
 * arrays and maps of definite length. Anything else (floats, tags, indefinite lengths) is rejected, as is data
 * left over after the top-level item.
 */
internal object Cbor {
    class Error(message: String) : Exception(message)

    fun decode(bytes: ByteArray): Any {
        val reader = Reader(bytes)
        val value = reader.item(0)
        if (reader.pos != bytes.size) throw Error("${bytes.size - reader.pos} bytes after the CBOR item")
        return value
    }

    private class Reader(val b: ByteArray) {
        var pos = 0

        fun byte(): Int {
            if (pos >= b.size) throw Error("CBOR ends early")
            return b[pos++].toInt() and 0xFF
        }

        fun length(info: Int): Long = when (info) {
            in 0..23 -> info.toLong()
            24 -> byte().toLong()
            25 -> (byte().toLong() shl 8) or byte().toLong()
            26 -> (0 until 4).fold(0L) { acc, _ -> (acc shl 8) or byte().toLong() }
            27 -> {
                val v = (0 until 8).fold(0L) { acc, _ -> (acc shl 8) or byte().toLong() }
                if (v < 0) throw Error("CBOR length too large")
                v
            }
            else -> throw Error("CBOR additional info $info not supported")
        }

        fun bytes(n: Long): ByteArray {
            if (n > b.size - pos) throw Error("CBOR string longer than the data")
            val out = b.copyOfRange(pos, pos + n.toInt())
            pos += n.toInt()
            return out
        }

        fun item(depth: Int): Any {
            if (depth > 16) throw Error("CBOR nested too deep")
            val head = byte()
            val major = head shr 5
            val info = head and 0x1F
            return when (major) {
                0 -> length(info)
                1 -> -1 - length(info)
                2 -> bytes(length(info))
                3 -> String(bytes(length(info)), Charsets.UTF_8)
                4 -> {
                    val n = length(info)
                    if (n > b.size) throw Error("CBOR array too long")
                    List(n.toInt()) { item(depth + 1) }
                }
                5 -> {
                    val n = length(info)
                    if (n > b.size) throw Error("CBOR map too long")
                    val map = LinkedHashMap<Any, Any>()
                    repeat(n.toInt()) {
                        val key = item(depth + 1)
                        if (key is ByteArray) throw Error("CBOR byte-string map keys not supported")
                        if (map.put(key, item(depth + 1)) != null) throw Error("CBOR duplicate map key $key")
                    }
                    map
                }
                else -> throw Error("CBOR major type $major not supported")
            }
        }
    }
}
