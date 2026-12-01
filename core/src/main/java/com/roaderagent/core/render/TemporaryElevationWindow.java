package com.roaderagent.core.render;

/**
 * One short temporary-elevation window shared by consecutive qualified reminders. The window
 * starts at the first visible commit and lasts at most eight seconds. A replacement reminder
 * inside the same window keeps the original deadline; duplicates, count updates, model
 * callbacks and diagnostics can never renew it. The user's continuous preference is evaluated
 * separately and is not modified here.
 */
public final class TemporaryElevationWindow
{
    /** Maximum temporary topmost duration after the first visible frame. */
    public static final long MAX_MILLIS = 8_000;

    private long deadlineMillis;
    private String eventKey;
    private long generation;

    /**
     * Starts a window or joins the existing one.
     *
     * @param key trusted event key
     * @param nowMillis current wall-clock time
     * @return a new visual generation for this commit
     */
    public synchronized long begin(String key, long nowMillis)
    {
        generation++;
        if (active(nowMillis))
        {
            return generation;
        }
        eventKey = key;
        deadlineMillis = nowMillis + MAX_MILLIS;
        return generation;
    }

    /**
     * Indicates whether the shared window is still open.
     *
     * @param nowMillis current wall-clock time
     * @return true when the temporary elevation is active
     */
    public synchronized boolean active(long nowMillis)
    {
        return deadlineMillis > nowMillis;
    }

    /**
     * Ends the window immediately, for example when the bubble hides, the pet is hidden, a
     * pending request resolves or the renderer disconnects.
     */
    public synchronized void end()
    {
        deadlineMillis = 0;
        eventKey = null;
    }

    public synchronized long deadlineMillis()
    {
        return deadlineMillis;
    }

    public synchronized String eventKey()
    {
        return eventKey;
    }

    public synchronized long generation()
    {
        return generation;
    }

    /**
     * Returns the effective native level for the avatar and counts.
     *
     * @param petVisible whether the pet is visible
     * @param continuousPreference saved always-on-top preference
     * @param nowMillis current wall-clock time
     * @return true when the pet must be topmost
     */
    public synchronized boolean effectiveTopmost(boolean petVisible, boolean continuousPreference,
            long nowMillis)
    {
        return petVisible && (continuousPreference || active(nowMillis));
    }
}
