package com.roaderagent.core.inbox;

import com.roaderagent.core.domain.SessionKey;

import java.time.Instant;

/**
 * One item in the searchable reminder inbox. Pending requests and historical interaction
 * reminders share this shape so filters and deduplication stay in one place.
 *
 * @param id unique item id
 * @param storageKey storage session key
 * @param sessionKey session identity
 * @param agentLabel agent display name
 * @param projectLabel trusted short project label or "项目未知"
 * @param projectKey normalized project key, empty when unknown
 * @param kindLabel event kind label
 * @param kindWire event kind wire name for filtering
 * @param statusLabel pending lifecycle label or "事件"
 * @param statusWire pending status wire name or "EVENT"
 * @param summary cropped source summary
 * @param time event receive or pending update time
 * @param pendingKey pending key, null for an event-only item
 * @param eventKey source event key, null for a pending-only item
 * @param pending true for a pending item
 * @param read read flag for pending items; false for events
 * @param trusted true when the item comes from a connected, non-late source
 */
public record InboxEntry(
        String id,
        String storageKey,
        SessionKey sessionKey,
        String agentLabel,
        String projectLabel,
        String projectKey,
        String kindLabel,
        String kindWire,
        String statusLabel,
        String statusWire,
        String summary,
        Instant time,
        String pendingKey,
        String eventKey,
        boolean pending,
        boolean read,
        boolean trusted)
{
    /**
     * Returns the compact list label.
     *
     * @return label
     */
    public String displayLabel()
    {
        return time == null ? "" : java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm")
                .withZone(java.time.ZoneId.systemDefault()).format(time);
    }
}
