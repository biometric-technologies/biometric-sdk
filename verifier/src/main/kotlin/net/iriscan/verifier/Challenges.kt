package net.iriscan.verifier

import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Server challenges for liveness checks: [issue] one before every check and pass it to the app, which passes it to
 * `HeadTurnLiveness.start(serverChallenge)`; [consume] accepts each challenge once, before it expires. This is what
 * stops a recorded result, with its attestation, from being sent again.
 *
 * Implementations must be safe to call from several threads. Behind several server instances, back it with a shared
 * store (a database row or a cache entry with a time to live, deleted atomically on use).
 */
public interface ChallengeStore {
    /** A new challenge: at most 256 characters, without ';'. */
    public fun issue(): String

    /** True the first time [challenge] is presented before it expires; false after that and for unknown values. */
    public fun consume(challenge: String): Boolean
}

/**
 * A [ChallengeStore] in this process's memory, for a single server instance: 32 random bytes, base64url, valid for
 * [ttl]. Expired challenges are dropped as new ones are issued; at most [maxOutstanding] are kept.
 */
public class InMemoryChallengeStore @JvmOverloads constructor(
    private val ttl: Duration = Duration.ofMinutes(5),
    private val maxOutstanding: Int = 100_000,
    private val clock: Clock = Clock.systemUTC(),
) : ChallengeStore {
    private val random = SecureRandom()
    private val outstanding = ConcurrentHashMap<String, Instant>()

    init {
        require(!ttl.isNegative && !ttl.isZero) { "ttl must be positive" }
        require(maxOutstanding > 0) { "maxOutstanding must be positive" }
    }

    override fun issue(): String {
        val now = clock.instant()
        if (outstanding.size >= maxOutstanding) {
            outstanding.entries.removeIf { !it.value.isAfter(now) }
            check(outstanding.size < maxOutstanding) { "$maxOutstanding challenges outstanding" }
        }
        val bytes = ByteArray(32).also { random.nextBytes(it) }
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        outstanding[challenge] = now.plus(ttl)
        return challenge
    }

    override fun consume(challenge: String): Boolean {
        val expires = outstanding.remove(challenge) ?: return false
        return clock.instant().isBefore(expires)
    }
}
