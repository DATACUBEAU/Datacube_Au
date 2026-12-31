package au.datacube.app.monetization

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.OffsetDateTime

/** Owned by one signed-in workspace. Nothing persists to disk or grants offline access. */
internal class MembershipCache(private val now: () -> Long) {
    private val lock = Mutex()
    private var generation = 0L
    private var saved: Entry? = null

    data class Entry(val status: LocalMembershipStatus, val deadline: Long)

    @Synchronized fun invalidate() {
        generation++
        saved = null
    }

    fun remaining(entry: Entry) = (entry.deadline - now()).coerceAtLeast(0L)

    suspend fun read(fetch: suspend () -> LocalMembershipStatus): Entry = lock.withLock {
        val version = synchronized(this) {
            saved?.let { if (remaining(it) > 0L) return@withLock it }
            saved = null
            generation
        }
        val status = fetch()
        val ttl = status.endsAt?.let {
            Duration.between(OffsetDateTime.parse(status.checkedAt), OffsetDateTime.parse(it)).toMillis()
                .coerceIn(0L, MAX_AGE)
        } ?: MAX_AGE
        val entry = Entry(status, now() + ttl)
        synchronized(this) {
            // A response started before opening billing must not survive the return.
            if (generation == version) saved = entry
        }
        entry
    }

    private companion object { const val MAX_AGE = 300_000L }
}
