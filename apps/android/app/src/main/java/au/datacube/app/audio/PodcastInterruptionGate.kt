package au.datacube.app.audio

/** Main-thread consent ticket. A stale dialog cannot interrupt a different
 * podcast; cancelling the dialog never calls confirm. */
internal class PodcastInterruptionGate {
    private var current: Any? = null
    private var pause: (() -> Unit)? = null
    fun install(ticket: Any, onPause: () -> Unit) {
        current = ticket
        pause = onPause
    }
    fun ticket(): Any? = current
    fun canStartForeground(): Boolean = current == null
    fun clear(ticket: Any) {
        if (current === ticket) {
            current = null
            pause = null
        }
    }
    fun confirm(ticket: Any): Boolean {
        if (current == null) return true
        if (current !== ticket) return false
        val action = pause
        clear(ticket)
        action?.invoke()
        return true
    }
}
