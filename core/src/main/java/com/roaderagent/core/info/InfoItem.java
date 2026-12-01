package com.roaderagent.core.info;

import com.roaderagent.core.domain.SessionKey;

import java.time.Instant;

/**
 * One trusted interaction item for the information window or inbox.
 *
 * @param id local unique id
 * @param storageKey storage session key
 * @param sessionKey session identity
 * @param agentLabel agent display name
 * @param projectLabel trusted short project label or "项目未知"
 * @param projectKey normalized project key, empty when unknown
 * @param projectPath raw project path for copy actions, may be null
 * @param statusLabel source-reported status
 * @param summary cropped summary from the source
 * @param time event receive or pending update time
 * @param pendingKey pending key, null for a historical reminder
 * @param eventKey source event key, null for a pending-only item
 * @param pending true for an open or unverified request
 * @param trusted true when the item comes from a connected, non-late source event
 * @param modelText compact model text or "未提供"
 * @param contextText compact context text or "未提供"
 * @param quotaText compact quota text or "未提供"
 */
public record InfoItem(
        String id,
        String storageKey,
        SessionKey sessionKey,
        String agentLabel,
        String projectLabel,
        String projectKey,
        String projectPath,
        String statusLabel,
        String summary,
        Instant time,
        String pendingKey,
        String eventKey,
        boolean pending,
        boolean trusted,
        String modelText,
        String contextText,
        String quotaText)
{
    /**
     * Returns the short session id for display.
     *
     * @return short id
     */
    public String shortSessionId()
    {
        return sessionKey.shortSessionId();
    }

    /**
     * Returns a single-line label for lists.
     *
     * @return label
     */
    public String displayLabel()
    {
        return agentLabel + " · " + projectLabel + " · " + statusLabel;
    }
}
