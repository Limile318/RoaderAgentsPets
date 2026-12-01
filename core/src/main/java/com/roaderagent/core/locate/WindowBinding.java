package com.roaderagent.core.locate;

import com.roaderagent.core.domain.SessionKey;

import java.time.Instant;

/**
 * A user-made binding between a session and a terminal window. Activation still requires
 * re-verification at click time; a stored handle alone is never trusted.
 *
 * @param sessionKey session identity
 * @param handle window handle at binding time
 * @param pid process id at binding time
 * @param processStart process creation time at binding time
 * @param boundAt binding time
 * @param note binding note
 */
public record WindowBinding(
        SessionKey sessionKey,
        long handle,
        long pid,
        Instant processStart,
        Instant boundAt,
        String note)
{
}
