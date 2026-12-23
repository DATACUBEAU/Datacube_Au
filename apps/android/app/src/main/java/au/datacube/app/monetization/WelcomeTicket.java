package au.datacube.app.monetization;

/** A single, short-lived creative. One show attempt and one terminal SDK result. */
final class WelcomeTicket<T> {
    static final long MAX_AGE_MS = 30 * 60_000L;
    private final long loadedAt;
    private T creative;
    private boolean taken;
    private boolean resolved;

    WelcomeTicket(T creative, long loadedAt) {
        this.creative = creative;
        this.loadedAt = loadedAt;
    }

    synchronized long remaining(long now) {
        if (taken || now < loadedAt || now - loadedAt >= MAX_AGE_MS) return 0;
        return MAX_AGE_MS - (now - loadedAt);
    }

    synchronized T take(long now) {
        if (remaining(now) == 0) return null;
        taken = true;
        T result = creative;
        creative = null;
        return result;
    }

    // A late or duplicate callback cannot complete a failed attempt.
    synchronized boolean resolve() {
        if (!taken || resolved) return false;
        resolved = true;
        return true;
    }
}
