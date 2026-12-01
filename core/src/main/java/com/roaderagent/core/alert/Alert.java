package com.roaderagent.core.alert;

import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.role.ReplyEventAnchor;
import com.roaderagent.core.role.ReplyEventFacts;

import java.time.Instant;

/**
 * A rendered alert. The role line is cosmetic; the fact line and identifiers always come from
 * the committed event. Alerts never contain approval or control actions.
 *
 * @param alertId local alert id
 * @param priority priority
 * @param sessionKey session identity
 * @param kind event kind
 * @param eventKey source event key
 * @param pendingKey related pending key, may be null
 * @param roleLine role card line
 * @param factLine factual summary from the source
 * @param agentLabel agent display name
 * @param projectLabel project display name
 * @param createdAt alert creation time
 * @param bubbleAllowed whether a bubble may be shown
 * @param suppressionReason why a bubble was suppressed, null when shown
 * @param sourceActionRequired true when the user must return to the source
 * @param facts whitelisted event facts for the model, never null
 * @param anchor local-only event binding, never null
 */
public record Alert(
        String alertId,
        AlertPriority priority,
        SessionKey sessionKey,
        EventKind kind,
        String eventKey,
        String pendingKey,
        String roleLine,
        String factLine,
        String agentLabel,
        String projectLabel,
        Instant createdAt,
        boolean bubbleAllowed,
        String suppressionReason,
        boolean sourceActionRequired,
        ReplyEventFacts facts,
        ReplyEventAnchor anchor)
{
    public Alert
    {
        facts = facts == null ? ReplyEventFacts.base(null, kind) : facts;
        anchor = anchor == null ? new ReplyEventAnchor(null, null,
                sessionKey == null ? null : sessionKey.nativeSessionId(), null, null, eventKey,
                kind, agentLabel, null) : anchor;
    }

    /**
     * Compatibility constructor for callers that only have the Agent-level alert.
     *
     * @param alertId local alert id
     * @param priority priority
     * @param sessionKey session identity
     * @param kind event kind
     * @param eventKey source event key
     * @param pendingKey related pending key
     * @param roleLine role card line
     * @param factLine factual summary
     * @param agentLabel agent display name
     * @param projectLabel project display name
     * @param createdAt alert creation time
     * @param bubbleAllowed whether a bubble may be shown
     * @param suppressionReason why a bubble was suppressed
     * @param sourceActionRequired true when the user must return to the source
     */
    public Alert(String alertId, AlertPriority priority, SessionKey sessionKey, EventKind kind,
            String eventKey, String pendingKey, String roleLine, String factLine,
            String agentLabel, String projectLabel, Instant createdAt, boolean bubbleAllowed,
            String suppressionReason, boolean sourceActionRequired)
    {
        this(alertId, priority, sessionKey, kind, eventKey, pendingKey, roleLine, factLine,
                agentLabel, projectLabel, createdAt, bubbleAllowed, suppressionReason,
                sourceActionRequired, ReplyEventFacts.base(
                        sessionKey == null ? null : sessionKey.agent(), kind),
                new ReplyEventAnchor(sessionKey == null ? null : sessionKey.connectorId(), null,
                        sessionKey == null ? null : sessionKey.nativeSessionId(), null, null,
                        eventKey, kind, agentLabel, null));
    }

    /**
     * Returns a copy with a different cosmetic role line. Facts, identifiers and the event key
     * stay untouched, so the bubble can defer its wording to the model without losing context.
     *
     * @param line replacement role line, may be blank while the model is generating
     * @return copy
     */
    public Alert withRoleLine(String line)
    {
        return new Alert(alertId, priority, sessionKey, kind, eventKey, pendingKey, line,
                factLine, agentLabel, projectLabel, createdAt, bubbleAllowed, suppressionReason,
                sourceActionRequired, facts, anchor);
    }
}
