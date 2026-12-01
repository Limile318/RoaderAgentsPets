package com.roaderagent.core.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * A normalized event retained in the local history.
 *
 * @param eventKey stable deduplication key
 * @param sessionKey owning session key
 * @param kind normalized event kind
 * @param occurredAt source time, may be null when the source omits it
 * @param receivedAt main-process receive time, always assigned locally
 * @param summary cropped single-line summary from the source
 * @param detail optional cropped detail
 * @param toolName whitelisted tool name, may be null
 * @param outcome source-reported outcome, may be null
 * @param sourceEventId stable source event id, may be null
 * @param requestId stable source request id, may be null
 * @param deliveryId bridge delivery id, always present for bridge deliveries
 * @param late true when the event arrived after newer state and was kept as history only
 * @param sequence source sequence number, null when unavailable
 * @param model model observed with this event, may be null
 */
public record EventRecord(
        String eventKey,
        SessionKey sessionKey,
        EventKind kind,
        Instant occurredAt,
        Instant receivedAt,
        String summary,
        String detail,
        String toolName,
        String outcome,
        String sourceEventId,
        String requestId,
        String deliveryId,
        boolean late,
        Long sequence,
        String model)
{
    public EventRecord
    {
        Objects.requireNonNull(eventKey, "eventKey");
        Objects.requireNonNull(sessionKey, "sessionKey");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(receivedAt, "receivedAt");
    }
}
