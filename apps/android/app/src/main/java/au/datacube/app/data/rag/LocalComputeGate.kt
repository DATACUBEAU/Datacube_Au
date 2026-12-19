package au.datacube.app.data.rag

import android.app.ActivityManager
import android.content.Context
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Process-wide admission control for heavyweight native model execution.
 * Playback of already rendered PCM and lexical search do not need this gate.
 * Callers must never acquire it recursively or hold it across unrelated I/O.
 */
internal object LocalComputeGate {
    val mutex = Mutex()
    private data class Demand(val foreground: Int = 0, val retainUntilNanos: Long? = null)
    private val demand = MutableStateFlow(Demand())

    /** Keep a recently used chat engine warm for follow-ups. Explicit foreground
     * requests are never delayed; background work resumes after a short grace period. */
    fun retainRecentChat() {
        demand.update { it.copy(retainUntilNanos = System.nanoTime() + 30_000_000_000L) }
    }

    private fun graceRemainingMs(state: Demand): Long {
        val deadline = state.retainUntilNanos ?: return 0L
        val remaining = (deadline - System.nanoTime()).coerceIn(0L, 30_000_000_000L)
        return (remaining + 999_999L) / 1_000_000L
    }

    // Wait for demand changes or the grace deadline instead of polling the mutex
    // several times per second per background worker.
    private suspend fun awaitBackgroundOpportunity() {
        while (true) {
            val snapshot = demand.value
            if (snapshot.foreground > 0) {
                demand.first { it.foreground == 0 }
            } else {
                val remaining = graceRemainingMs(snapshot)
                if (remaining == 0L) return
                withTimeoutOrNull(remaining) { demand.first { it != snapshot } }
            }
        }
    }

    suspend fun trimIdleModels() {
        if (demand.value.foreground != 0 || !mutex.tryLock()) return
        try {
            if (demand.value.foreground != 0) return
            demand.update { it.copy(retainUntilNanos = null) }
            LocalGenerativeEngine.releaseAdmitted()
            LocalEmbeddingRuntime.closeAdmitted()
        } finally { mutex.unlock() }
    }

    // An interactive reservation may be inherited by a nested suspend call.
    // Record depth so a shared study checkpoint lock can safely wait for a
    // background owner without keeping that owner blocked by our own demand.
    private class Reservation(val depth: Int) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Reservation>
    }

    /** Reserve interactive demand across retrieval, transcription and generation.
     * This is not a lock: nested interactive native admissions remain legal. */
    suspend fun <T> interactiveRequest(operation: suspend () -> T): T {
        val depth = currentCoroutineContext()[Reservation]?.depth ?: 0
        demand.update { it.copy(foreground = it.foreground + 1) }
        try { return withContext(Reservation(depth + 1)) { operation() } }
        finally { demand.update { it.copy(foreground = it.foreground - 1) } }
    }

    /**
     * Yield only this coroutine's reservation while waiting on a digest that
     * may currently be held by a background study task. Never call while
     * holding the native mutex, or from concurrent children of the reservation.
     */
    suspend fun <T> outsideInteractiveReservation(operation: suspend () -> T): T {
        val depth = currentCoroutineContext()[Reservation]?.depth ?: 0
        if (depth == 0) return operation()
        demand.update { it.copy(foreground = it.foreground - depth) }
        try { return withContext(Reservation(0)) { operation() } }
        finally { demand.update { it.copy(foreground = it.foreground + depth) } }
    }

    /** Interactive requests take precedence at native operation boundaries.
     * An already running operation is never interrupted or run concurrently. */
    suspend fun <T> admit(interactive: Boolean, operation: suspend () -> T): T {
        if (interactive) {
            return interactiveRequest { mutex.withLock { operation() } }
        }
        while (true) {
            awaitBackgroundOpportunity()
            mutex.lock()
            try {
                val snapshot = demand.value
                if (snapshot.foreground == 0 && graceRemainingMs(snapshot) == 0L) return operation()
            } finally { mutex.unlock() }
        }
    }

    enum class Engine { CHAT, EMBEDDING, SPEECH }

    fun interactivePending(): Boolean = demand.value.foreground > 0

    /** Conservative headroom heuristic, not a measurement of native allocations.
     * Keep small search and chat caches together only when the OS reports room.
     * Low-RAM/unknown-memory devices retain the prior one-heavy-engine policy. */
    internal fun canRetainCompeting(totalBytes: Long, availableBytes: Long, lowRam: Boolean,
        requested: Engine, alreadyResident: Boolean, allocationBytes: Long): Boolean {
        val gib = 1024L * 1024 * 1024
        if (lowRam || totalBytes < 6L * gib || availableBytes < 0 || requested == Engine.SPEECH) return false
        val reserve = when {
            alreadyResident -> 1536L * 1024 * 1024
            requested == Engine.EMBEDDING -> 2L * gib
            else -> maxOf(3L * gib, allocationBytes.coerceIn(0L, 8L * gib) * 5 / 4 + gib)
        }
        return availableBytes >= reserve
    }

    /** Called only while holding the gate. Close idle competing model caches
     * on constrained devices before allocating new weights. Never interrupt
     * a live generation or delete model files. */
    suspend fun prepare(context: Context, engine: Engine, alreadyResident: Boolean = false, allocationBytes: Long = 0L) {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (manager != null) {
            val memory = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
            val legacyKeep = AuEffort.MAXIMUM.forMemory(memory.totalMem, memory.availMem,
                manager.isLowRamDevice || memory.lowMemory) == AuEffort.MAXIMUM
            val keep = if (engine == Engine.SPEECH) legacyKeep else canRetainCompeting(
                memory.totalMem, memory.availMem, manager.isLowRamDevice || memory.lowMemory,
                engine, alreadyResident, allocationBytes)
            if (!keep) {
                if (engine != Engine.CHAT) LocalGenerativeEngine.releaseAdmitted()
                if (engine != Engine.EMBEDDING) LocalEmbeddingRuntime.closeAdmitted()
            }
            manager.getMemoryInfo(memory)
            if (memory.lowMemory) throw DeviceComputePressure("Device memory is critically low. Close other apps or select a smaller model.")
        }
    }
}

internal class DeviceComputePressure(message: String) : IllegalStateException(message)
