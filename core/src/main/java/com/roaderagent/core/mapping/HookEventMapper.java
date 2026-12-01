package com.roaderagent.core.mapping;

import com.roaderagent.core.protocol.EventEnvelope;

import java.util.Optional;

/**
 * Connector-specific mapper.
 */
public interface HookEventMapper
{
    /**
     * Maps a payload. Empty means the event is intentionally ignored and produces no alert.
     *
     * @param payload hook payload
     * @return envelope or empty
     * @throws MappingException when a required identity field is missing
     */
    Optional<EventEnvelope> map(HookPayload payload) throws MappingException;
}
