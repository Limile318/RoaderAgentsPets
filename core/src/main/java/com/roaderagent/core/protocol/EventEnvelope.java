package com.roaderagent.core.protocol;

import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.QuotaWindow;

import java.util.List;

/**
 * Wire envelope produced by the read-only hook bridge. The main process assigns receive time
 * and never trusts a bridge-provided receive time.
 *
 * @param schemaVersion protocol major version
 * @param agent agent wire name
 * @param connectorId authorized connector instance
 * @param nativeSessionId source session id
 * @param eventKind normalized event kind
 * @param sourceEventId stable source event id
 * @param requestId stable source request id
 * @param deliveryId bridge delivery id
 * @param occurredAt source event time in ISO-8601
 * @param sequence source sequence number
 * @param turnId source turn id
 * @param model model identifier
 * @param projectName display project name
 * @param projectPath project path
 * @param summary cropped summary
 * @param detail cropped detail
 * @param toolName tool name
 * @param outcome source outcome
 * @param resolution request resolution
 * @param context context metric snapshot
 * @param quotas quota snapshots
 * @param token connector authorization token
 * @param actionCategory optional verified permission action label
 * @param questionCategory optional verified question category label
 * @param topicCategory optional verified current-turn topic or stage label
 */
public record EventEnvelope(
        Integer schemaVersion,
        String agent,
        String connectorId,
        String nativeSessionId,
        String eventKind,
        String sourceEventId,
        String requestId,
        String deliveryId,
        String occurredAt,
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
        List<QuotaWindow> quotas,
        String token,
        String actionCategory,
        String questionCategory,
        String topicCategory)
{
    /**
     * Compatibility constructor for payload producers that do not project optional categories.
     *
     * @param schemaVersion protocol version
     * @param agent agent wire name
     * @param connectorId connector instance
     * @param nativeSessionId source session id
     * @param eventKind event kind
     * @param sourceEventId source event id
     * @param requestId request id
     * @param deliveryId delivery id
     * @param occurredAt source time
     * @param sequence source sequence
     * @param turnId turn id
     * @param model model
     * @param projectName project name
     * @param projectPath project path
     * @param summary summary
     * @param detail detail
     * @param toolName tool name
     * @param outcome outcome
     * @param resolution resolution
     * @param context context
     * @param quotas quotas
     * @param token connector token
     */
    public EventEnvelope(Integer schemaVersion, String agent, String connectorId,
            String nativeSessionId, String eventKind, String sourceEventId, String requestId,
            String deliveryId, String occurredAt, Long sequence, String turnId, String model,
            String projectName, String projectPath, String summary, String detail, String toolName,
            String outcome, String resolution, ContextInfo context, List<QuotaWindow> quotas,
            String token)
    {
        this(schemaVersion, agent, connectorId, nativeSessionId, eventKind, sourceEventId,
                requestId, deliveryId, occurredAt, sequence, turnId, model, projectName,
                projectPath, summary, detail, toolName, outcome, resolution, context, quotas,
                token, null, null, null);
    }
}
