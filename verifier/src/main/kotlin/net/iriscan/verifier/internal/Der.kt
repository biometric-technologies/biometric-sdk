package net.iriscan.verifier.internal

/** A minimal DER reader: one tag-length-value element at a time, definite lengths only. */
internal class Der(private val b: ByteArray, private var pos: Int = 0, private val end: Int = b.size) {
    class Element(val tag: Int, val content: ByteArray)

    val hasMore: Boolean get() = pos < end

    fun next(): Element {
        if (pos + 2 > end) throw IllegalArgumentException("DER ends early")
        val tag = b[pos++].toInt() and 0xFF
        if (tag and 0x1F == 0x1F) throw IllegalArgumentException("DER multi-byte tags not supported")
        var len = b[pos++].toInt() and 0xFF
        if (len and 0x80 != 0) {
            val n = len and 0x7F
            if (n == 0 || n > 3 || pos + n > end) throw IllegalArgumentException("DER length not supported")
            len = 0
            repeat(n) { len = (len shl 8) or (b[pos++].toInt() and 0xFF) }
        }
        if (len > end - pos) throw IllegalArgumentException("DER element longer than the data")
        val content = b.copyOfRange(pos, pos + len)
        pos += len
        return Element(tag, content)
    }

    companion object {
        /** The content of the single element in [bytes] with [tag]; anything else is an error. */
        fun only(bytes: ByteArray, tag: Int): ByteArray {
            val der = Der(bytes)
            val e = der.next()
            if (e.tag != tag || der.hasMore) throw IllegalArgumentException("DER: expected one element with tag $tag")
            return e.content
        }
    }
}
