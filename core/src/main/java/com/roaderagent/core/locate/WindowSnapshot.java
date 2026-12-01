package com.roaderagent.core.locate;

import java.time.Instant;

/**
 * Minimal window facts used for verification. A title is evidence about the window, not proof
 * of a session unless it contains the native session id.
 *
 * @param handle native window handle
 * @param pid process id
 * @param processStart process creation time, null when unavailable
 * @param title window title
 * @param visible whether the window is visible
 * @param minimized whether the window is minimized
 * @param processName executable name
 */
public record WindowSnapshot(
        long handle,
        long pid,
        Instant processStart,
        String title,
        boolean visible,
        boolean minimized,
        String processName)
{
}
