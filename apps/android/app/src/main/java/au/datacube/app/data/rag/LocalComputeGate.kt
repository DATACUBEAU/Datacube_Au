package au.datacube.app.data.rag

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Process-wide admission control for heavyweight native model execution.
 * Playback of already rendered PCM and lexical search do not need this gate.
 * Callers must never acquire it recursively or hold it across unrelated I/O.
 */
internal object LocalComputeGate {
    val mutex = Mutex()
    private val foreground = AtomicInteger(0)
    private val retainChatUntilNanos = AtomicLong(0)

    /** Keep a recently used chat engine warm for follow-ups. Explicit foreground
     * requests are never delayed; background work resumes after a short grace period. */
    fun retainRecentChat() {
        retainChatUntilNanos.set(System.nanoTime() + 30_000_000_000L)
    }

    private fun graceRemainingMs(): Long {
        val deadline = retainChatUntilNanos.get()
        if (deadline == 0L) return 0L
        return ((deadline - System.nanoTime()) / 1_000_000L).coerceIn(0L, 30_000L)
    }

    suspend fun trimIdleModels() {
        if (foreground.get() != 0 || !mutex.tryLock()) return
        try {
            if (foreground.get() != 0) return
            retainChatUntilNanos.set(0L)
            LocalGenerativeEngine.releaseAdmitted()
            LocalEmbeddingRuntime.closeAdmitted()
        } finally { mutex.unlock() }
    }

    /** Reserve interactive demand across retrieval, transcription and generation.
     * This is not a lock: nested interactive native admissions remain legal. */
    suspend fun <T> interactiveRequest(operation: suspend () -> T): T {
        foreground.incrementAndGet()
        try { return operation() }
        finally { foreground.decrementAndGet() }
    }

    /** Interactive requests take precedence at native operation boundaries.
     * An already running operation is never interrupted or run concurrently. */
    suspend fun <T> admit(interactive: Boolean, operation: suspend () -> T): T {
        if (interactive) {
            return interactiveRequest { mutex.withLock { operation() } }
        }
        while (true) {
            mutex.lock()
            try {
                if (foreground.get() == 0 && graceRemainingMs() == 0L) return operation()
            } finally { mutex.unlock() }
            delay(maxOf(40L, minOf(250L, graceRemainingMs())))
        }
    }

    enum class Engine { CHAT, EMBEDDING, SPEECH }

    fun interactivePending(): Boolean = foreground.get() > 0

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
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (Build.VERSION.SDK_INT >= 29 && power != null &&
            power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
            throw DeviceComputePressure("Device is too warm for local AI. Allow it to cool before retrying.")
        }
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
