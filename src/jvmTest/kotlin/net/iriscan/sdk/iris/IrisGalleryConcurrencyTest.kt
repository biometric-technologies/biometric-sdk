package net.iriscan.sdk.iris

import net.iriscan.sdk.iris.impl.IrisTemplate
import net.iriscan.sdk.iris.impl.identify
import net.iriscan.sdk.iris.impl.identifyInGallery
import net.iriscan.sdk.iris.impl.readGallery
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * One gallery searched from several threads at once, each search itself split over threads:
 * every caller gets its own correct result, and a failed call does not block the next ones.
 * [searchSpeed] prints how long a search takes, with templates read once vs on every search.
 */
class IrisGalleryConcurrencyTest {
    private val match = IrisMatchProperties()
    private val words = 16 * 128 * 2 / 64

    private fun randomTemplate(rnd: Random) =
        IrisTemplate(16, 128, LongArray(words) { rnd.nextLong() }, LongArray(words) { rnd.nextLong() or rnd.nextLong() })

    @Test
    fun callersSearchingTheSameGalleryGetTheirOwnResults() {
        val rnd = Random(11)
        val templates = (0 until 2_000).map { randomTemplate(rnd) }
        val gallery = readGallery(templates.map { it.toBytes() })
        val targets = listOf(5, 400, 999, 1_500, 1_999, 77, 1_234, 1_800)
        val pool = Executors.newFixedThreadPool(targets.size)
        try {
            val results = pool.invokeAll(targets.map { t ->
                Callable { identifyInGallery(templates[t].toBytes(), gallery, match, 3)?.first }
            }).map { it.get() }
            assertEquals(targets, results)
        } finally {
            pool.shutdown()
        }
        // A rejected call leaves the gallery usable.
        assertFailsWith<IllegalArgumentException> { identifyInGallery(templates[0].toBytes(), gallery, match, 0) }
        assertEquals(42, identifyInGallery(templates[42].toBytes(), gallery, match, 4)?.first)
    }

    /**
     * Search time for a large gallery, printed, not asserted. Runs only when IRIS_SPEED_N is set
     * (for example 200000; give the test JVM about 1 GB of heap for that size).
     */
    @Test
    fun searchSpeed() {
        val n = System.getenv("IRIS_SPEED_N")?.toInt() ?: return
        val rnd = Random(3)
        val target = n / 2
        var probe = ByteArray(0)
        val list = List(n) { i -> randomTemplate(rnd).toBytes().also { if (i == target) probe = it } }
        val gallery = readGallery(list)
        fun seconds(block: () -> Unit): Double {
            val t0 = System.nanoTime(); block(); return (System.nanoTime() - t0) / 1e9
        }
        repeat(2) { identify(probe, list, match); identifyInGallery(probe, gallery, match, 2) } // warm-up
        val list1 = seconds { assertEquals(target, identify(probe, list, match)?.first) }
        val gallery1 = seconds { assertEquals(target, identifyInGallery(probe, gallery, match, 1)?.first) }
        val gallery2 = seconds { assertEquals(target, identifyInGallery(probe, gallery, match, 2)?.first) }
        println(
            "%,d templates on %d cores: list %.3f s, gallery 1 thread %.3f s, gallery 2 threads %.3f s"
                .format(n, Runtime.getRuntime().availableProcessors(), list1, gallery1, gallery2)
        )
    }
}
