package com.roaderagent.core.mapping;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.domain.AgentKind;

import java.time.Instant;

/**
 * Parsed hook input plus local routing metadata.
 *
 * @param agent agent kind
 * @param connectorId authorized connector instance
 * @param deliveryId unique id for this bridge invocation
 * @param json stdin payload
 * @param now local time used when the source omits timestamps
 */
public record HookPayload(
        AgentKind agent,
        String connectorId,
        String deliveryId,
        JsonNode json,
        Instant now)
{
}
