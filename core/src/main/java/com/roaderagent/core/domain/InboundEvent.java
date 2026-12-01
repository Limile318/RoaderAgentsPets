package com.roaderagent.core.domain;

import java.time.Instant;

/**
 * Parsed and bounded inbound event ready for the session engine.
 *
 * @param schemaVersion protocol version
 * @param agent resolved agent
 * @param connectorId connector instance
 * @param nativeSessionId source session id
 * @param kind normalized kind
 * @param sourceEventId stable source event id
 * @param requestId stable request id
 * @param deliveryId bridge delivery id
 * @param occurredAt source time
 * @param sequence source sequence
 * @param turnId source turn id
 * @param model model value
 * @param projectName display project name
 * @param projectPath project path
 * @param summary safe summary
 * @param detail safe detail
 * @param toolName tool name
 * @param outcome source outcome
 * @param resolution source resolution
 * @param context context snapshot
 * @param quotas quota snapshots
 * @param actionCategory optional verified permission action label
 * @param questionCategory optional verified question category label
 * @param topicCategory optional verified current-turn topic or stage label
 */
public record InboundEvent(
        int schemaVersion,
        AgentKind agent,
        String connectorId,
        String nativeSessionId,
        EventKind kind,
        String sourceEventId,
        String requestId,
        String deliveryId,
        Instant occurredAt,
        Long sequence,
        String turnId,
        String model,
        String projectName,
        String projectPath,
        String summary,
        String detail,
        String toolName,
        String outcome,
        String resolution,
        ContextInfo context,
        java.util.List<QuotaWindow> quotas,
        String actionCategory,
        String questionCategory,
        String topicCategory)
{
    /**
     * Compatibility constructor for callers written before optional event categories existed.
     * Missing categories are omitted, never guessed.
     *
     * @param schemaVersion protocol version
     * @param agent resolved agent
     * @param connectorId connector instance
     * @param nativeSessionId source session id
     * @param kind normalized kind
     * @param sourceEventId stable source event id
     * @param requestId stable request id
     * @param deliveryId bridge delivery id
     * @param occurredAt source time
     * @param sequence source sequence
     * @param turnId source turn id
     * @param model model value
     * @param projectName display project name
     * @param projectPath project path
     * @param summary safe summary
     * @param detail safe detail
     * @param toolName tool name
     * @param outcome source outcome
     * @param resolution source resolution
     * @param context context snapshot
     * @param quotas quota snapshots
     */
    public InboundEvent(int schemaVersion, AgentKind agent, String connectorId,
            String nativeSessionId, EventKind kind, String sourceEventId, String requestId,
            String deliveryId, Instant occurredAt, Long sequence, String turnId, String model,
            String projectName, String projectPath, String summary, String detail, String toolName,
            String outcome, String resolution, ContextInfo context,
            java.util.List<QuotaWindow> quotas)
    {
        this(schemaVersion, agent, connectorId, nativeSessionId, kind, sourceEventId, requestId,
                deliveryId, occurredAt, sequence, turnId, model, projectName, projectPath, summary,
                detail, toolName, outcome, resolution, context, quotas, null, null, null);
    }
}
