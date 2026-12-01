package com.roaderagent.core.settings;

/**
 * Persisted window binding. It is only a hint: every activation re-verifies the handle, pid,
 * process creation time and the session-id marker in the title.
 *
 * @param agent agent wire name
 * @param connectorId connector instance
 * @param nativeSessionId source session id
 * @param handle window handle
 * @param pid process id
 * @param processStart process creation time in ISO-8601
 * @param boundAt binding time in ISO-8601
 * @param note user note
 */
public record StoredWindowBinding(
        String agent,
        String connectorId,
        String nativeSessionId,
        long handle,
        long pid,
        String processStart,
        String boundAt,
        String note)
{
}
