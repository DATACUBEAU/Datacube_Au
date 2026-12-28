package au.datacube.app.monetization

import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Foreground session owns unbound creatives. A slot takes exclusive ownership at display. */
internal class NativePreloads {
    private val slots = listOf(NativeAdPlacement.HOME, NativeAdPlacement.DOCUMENT_OVERVIEW,
        NativeAdPlacement.SETTINGS)
    private val locks = slots.associateWith { Mutex() }
    private class Entry(val result: NativeAdRequestResult.Loaded, val at: Long)
    private val cache = mutableMapOf<NativeAdPlacement, Entry>()
    private val requested = mutableSetOf<NativeAdPlacement>()
    private var closed = false

    // Count only the SDK request against its deadline, not time queued behind a
    // preload. Keep ownership here until withTimeoutOrNull hands the result back.
    private suspend fun load(session: NativeAdSession, slot: NativeAdPlacement): NativeAdRequestResult {
        var pending: NativeAdRequestResult? = null
        try {
            val returned = withTimeoutOrNull(30_000L) {
                pending = session.router.request(session.configuration, slot, session.eligibility)
                true
            }
            if (returned == null) AdStage.REQUEST_TIMEOUT.record(slot)
            if (closed || returned == null) return NativeAdRequestResult.UNAVAILABLE
            return checkNotNull(pending).also { pending = null }
        } finally {
            (pending as? NativeAdRequestResult.Loaded)?.creative?.close()
        }
    }

    suspend fun warm(session: NativeAdSession) = coroutineScope {
        slots.forEachIndexed { index, slot ->
            launch {
                delay(500L + index * 750L)
                var backoff = 60_000L
                while (!closed && slot !in requested) {
                    locks.getValue(slot).withLock {
                        if (closed || slot in requested) return@launch
                        val loaded = load(session, slot) as? NativeAdRequestResult.Loaded
                        if (loaded != null) cache[slot] = Entry(loaded, SystemClock.elapsedRealtime())
                    }
                    val entry = cache[slot]
                    if (entry == null) {
                        delay(backoff)
                        backoff = (2 * backoff).coerceAtMost(300_000L)
                    } else {
                        delay(MAX_AGE)
                        if (cache[slot] === entry) cache.remove(slot)?.result?.creative?.close()
                    }
                }
            }
        }
    }

    suspend fun take(session: NativeAdSession, slot: NativeAdPlacement): NativeAdRequestResult {
        val lock = locks[slot] ?: return NativeAdRequestResult.DISABLED
        // A foreground observer should share a pending request's failure too.
        // Do not fire a second SDK request immediately after a timeout or no-fill.
        val joiningPreload = requested.add(slot) && lock.isLocked
        return lock.withLock {
            if (closed) return@withLock NativeAdRequestResult.DISABLED
            val saved = cache.remove(slot)
            if (saved != null) {
                if (SystemClock.elapsedRealtime() - saved.at in 0L until MAX_AGE) return@withLock saved.result
                saved.result.creative.close()
            }
            if (joiningPreload) return@withLock NativeAdRequestResult.UNAVAILABLE
            load(session, slot)
        }
    }

    fun close() {
        closed = true
        cache.values.forEach { it.result.creative.close() }
        cache.clear()
    }
    private companion object { const val MAX_AGE = 30 * 60_000L }
}
