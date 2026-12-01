package com.roaderagent.core.domain;

/**
 * Process evidence for a session. Process existence is independent from whether the source
 * exposes a trusted native session id, and it never makes a session active by itself.
 */
public enum ProcessState
{
    NOT_OBSERVED,
    CANDIDATE,
    VERIFIED,
    EXITED
}
