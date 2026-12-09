package au.datacube.app.audio

import android.content.Context
import au.datacube.app.work.AuBackgroundWork
import kotlinx.coroutines.*

/** Single user-selected audio task, independent of composition lifecycle.
 * A replacement waits for the old engine's cleanup rather than mixing voices.
 */
object AuAudioPlayback {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val playbackMutex = kotlinx.coroutines.sync.Mutex()
    private var current: Job? = null
    private val podcastGate = PodcastInterruptionGate()

    internal fun podcastTicket(): Any? = podcastGate.ticket()
    internal fun confirmPodcastPause(ticket: Any): Boolean = podcastGate.confirm(ticket)
    internal fun owns(job: Job?): Boolean = job != null && current === job && job.isActive

    fun launch(context: Context, label: String, onFinished: () -> Unit = {},
        onPodcastInterrupted: (() -> Unit)? = null, destination: String? = null,
        onSystemInterrupted: (() -> Unit)? = null, block: suspend () -> Unit): Job {
        // UI confirmation is not the only defense. Automatic fallbacks and
        // stale seek callbacks must not silently replace a podcast.
        if (onPodcastInterrupted == null && !podcastGate.canStartForeground()) {
            return Job().also { rejected ->
                rejected.cancel()
                scope.launch { onFinished() }
            }
        }
        stop()
        val app = context.applicationContext
        val job = scope.launch(start = CoroutineStart.LAZY) {
            // Let the caller publish its job handle before any immediate focus denial.
            yield()
            playbackMutex.lock()
            try {
                val owner = currentCoroutineContext().job
                fun interrupted() {
                    if (!owns(owner)) return
                    try { onSystemInterrupted?.invoke() }
                    finally { owner.cancel(CancellationException("Android audio focus interrupted")) }
                }
                val focus = NativeSpeechFocus(app, ::interrupted)
                try {
                    if (!focus.acquire()) {
                        interrupted()
                        return@launch
                    }
                    currentCoroutineContext().ensureActive()
                    block()
                } finally {
                    focus.close()
                }
            } finally { playbackMutex.unlock() }
        }
        current = job
        if (onPodcastInterrupted != null) podcastGate.install(job, onPodcastInterrupted)
        job.invokeOnCompletion { scope.launch {
            if (current === job) current = null
            podcastGate.clear(job)
            onFinished()
        } }
        job.start()
        AuBackgroundWork.track(app, job, label, destination)
        return job
    }

    fun stop() {
        val previous = current
        current = null
        if (previous != null) podcastGate.clear(previous)
        previous?.cancel()
    }
}
