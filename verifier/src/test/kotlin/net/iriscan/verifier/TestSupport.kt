package net.iriscan.verifier

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.Properties

/** A clock the test moves by hand. */
internal class TestClock(var now: Instant = Instant.parse("2026-12-11T09:00:00Z")) : Clock() {
    override fun getZone() = ZoneOffset.UTC
    override fun withZone(zone: java.time.ZoneId?) = this
    override fun instant(): Instant = now
}

/** A challenge store that knows a fixed set of challenges, each usable once. */
internal class FixedChallenges(vararg values: String) : ChallengeStore {
    private val open = values.toMutableSet()
    override fun issue(): String = throw UnsupportedOperationException()
    override fun consume(challenge: String): Boolean = open.remove(challenge)
}

internal fun summaryLine(
    challenge: String = "c1",
    state: String = "PASSED",
    steps: String = "1,3,2",
    parallax: String = "-5.5,-6.25",
    light: String = "0.41",
    signals: String = "",
): String = "iriscan-head-turn-v1;challenge=$challenge;session=0123456789abcdef0123456789abcdef;state=$state;" +
    "steps=$steps;parallax=$parallax;light=$light;signals=$signals"

internal object AppAttestFixtures {
    private val p = Properties().apply {
        AppAttestFixtures::class.java.getResourceAsStream("/appattest.properties")!!.use { load(it) }
    }

    operator fun get(key: String): String = p.getProperty(key)!!

    fun bytes(key: String): ByteArray = Base64.getDecoder().decode(get(key))
}
