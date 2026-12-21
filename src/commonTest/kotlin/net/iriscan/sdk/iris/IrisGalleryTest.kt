package net.iriscan.sdk.iris

import net.iriscan.sdk.iris.impl.IrisTemplate
import net.iriscan.sdk.iris.impl.identify
import net.iriscan.sdk.iris.impl.identifyInGallery
import net.iriscan.sdk.iris.impl.readGallery
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * A search in a gallery read once gives the same result as a search over the list it was read
 * from, for any number of threads.
 */
class IrisGalleryTest {
    private val match = IrisMatchProperties()

    private fun randomTemplate(rnd: Random): IrisTemplate {
        val words = 16 * 128 * 2 / 64
        return IrisTemplate(16, 128, LongArray(words) { rnd.nextLong() }, LongArray(words) { rnd.nextLong() or rnd.nextLong() })
    }

    /** [t] with [flips] random code bits inverted: the same eye captured again. */
    private fun noisy(t: IrisTemplate, flips: Int, rnd: Random): IrisTemplate {
        val code = t.code.copyOf()
        repeat(flips) { val b = rnd.nextInt(code.size * 64); code[b / 64] = code[b / 64] xor (1L shl (b % 64)) }
        return IrisTemplate(t.rows, t.cols, code, t.mask.copyOf())
    }

    private val rnd = Random(7)
    private val templates = (0 until 101).map { randomTemplate(rnd) }
    private val list = templates.map { it.toBytes() }

    @Test
    fun galleryFindsWhatTheListFinds() {
        val gallery = readGallery(list)
        assertEquals(list.size, gallery.size)
        for (target in listOf(0, 37, 50, 100)) {
            val probe = noisy(templates[target], 400, rnd).toBytes()
            val expected = identify(probe, list, match)
            for (threads in listOf(1, 2, 3, 8, 200)) {
                assertEquals(expected, identifyInGallery(probe, gallery, match, threads), "target $target, $threads threads")
            }
            assertEquals(target, expected?.first)
        }
    }

    @Test
    fun equalScoresGiveTheFirstIndex() {
        val same = list[3]
        val withCopies = list.toMutableList().apply { set(40, same); set(90, same) }
        val gallery = readGallery(withCopies)
        for (threads in listOf(1, 2, 4, 7)) assertEquals(3, identifyInGallery(same, gallery, match, threads)?.first)
    }

    @Test
    fun emptyGalleryFindsNothing() {
        assertNull(identifyInGallery(list[0], readGallery(emptyList()), match, 4))
    }

    @Test
    fun olderTemplatesAreSearchedAsInTheList() {
        val legacy = ByteArray(list[0].size) { (it * 31).toByte() }
        val mixed = listOf(list[1], legacy, list[2], legacy.copyOf().also { it[0] = 9 })
        val gallery = readGallery(mixed)
        for (probe in listOf(list[2], legacy)) {
            for (threads in listOf(1, 3)) assertEquals(identify(probe, mixed, match), identifyInGallery(probe, gallery, match, threads))
        }
    }

    @Test
    fun damagedTemplateIsRejectedWhenTheGalleryIsRead() {
        val truncated = list[5].copyOf(list[5].size - 1)
        assertFailsWith<IllegalArgumentException> { readGallery(listOf(list[0], truncated)) }
    }

    @Test
    fun threadsBelowOneAreRejected() {
        assertFailsWith<IllegalArgumentException> { identifyInGallery(list[0], readGallery(list), match, 0) }
    }
}
