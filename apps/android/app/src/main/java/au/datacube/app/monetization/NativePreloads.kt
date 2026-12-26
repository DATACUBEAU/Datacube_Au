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

    suspend fun warm(session: NativeAdSession) = coroutineScope {
        slots.forEachIndexed { index, slot ->
            launch {
                delay(500L + index * 750L)
                var backoff = 60_000L
                while (!closed && slot !in requested) {
                    locks.getValue(slot).withLock {
                        if (closed || slot in requested) return@launch
                        var pending: NativeAdRequestResult.Loaded? = null
                        try {
                            val completed = withTimeoutOrNull(25_000L) {
                                pending = session.router.request(session.configuration, slot, session.eligibility)
                                    as? NativeAdRequestResult.Loaded
                                true
                            }
                            val loaded = pending
                            if (completed == true && loaded != null && !closed) {
                                cache[slot] = Entry(loaded, SystemClock.elapsedRealtime())
                                pending = null
                            }
                        } finally { pending?.creative?.close() }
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
        requested.add(slot)
        return lock.withLock {
            if (closed) return@withLock NativeAdRequestResult.DISABLED
            val saved = cache.remove(slot)
            if (saved != null) {
                if (SystemClock.elapsedRealtime() - saved.at in 0L until MAX_AGE) return@withLock saved.result
                saved.result.creative.close()
            }
            session.router.request(session.configuration, slot, session.eligibility)
        }
    }

    fun close() {
        closed = true
        cache.values.forEach { it.result.creative.close() }
        cache.clear()
    }
    private companion object { const val MAX_AGE = 30 * 60_000L }
}
