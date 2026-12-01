package com.roaderagent.core.locate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Windows window operations behind a testable boundary.
 */
public interface WindowGateway
{
    /**
     * Returns a window snapshot.
     *
     * @param handle native handle
     * @return snapshot or empty when the window no longer exists
     */
    Optional<WindowSnapshot> findWindow(long handle);

    /**
     * Returns visible top-level windows for the binding picker.
     *
     * @return windows
     */
    List<WindowSnapshot> listWindows();

    /**
     * Attempts to bring a window to the foreground. Must not simulate keys or send commands.
     *
     * @param handle native handle
     * @return true when Windows accepted the activation
     */
    boolean activate(long handle);

    /**
     * Flashes the window taskbar button when foreground activation is denied.
     *
     * @param handle native handle
     */
    void flash(long handle);

    /**
     * Returns the current process start time for a pid.
     *
     * @param pid process id
     * @return start time or empty
     */
    Optional<Instant> processStart(long pid);
}
