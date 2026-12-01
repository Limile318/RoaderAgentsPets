package com.roaderagent.core.locate;

import java.util.List;

/**
 * Result of a locate request.
 *
 * @param status activation result
 * @param message user-facing explanation
 * @param copyableInfo project path and session identifiers safe to copy
 * @param window verified window when one was found
 */
public record LocateResult(Status status, String message, List<String> copyableInfo, WindowSnapshot window)
{
    /**
     * Locate status.
     */
    public enum Status
    {
        ACTIVATED,
        INFO_ONLY,
        FAILED
    }

    /**
     * Creates an information-only result that does not touch the current foreground window.
     *
     * @param message explanation
     * @param info copyable lines
     * @param window optional window
     * @return result
     */
    public static LocateResult infoOnly(String message, List<String> info, WindowSnapshot window)
    {
        return new LocateResult(Status.INFO_ONLY, message, List.copyOf(info), window);
    }
}
