package com.roaderagent.core.role;

import com.roaderagent.core.domain.EventKind;

/**
 * Local-only binding for one triggered event. The anchor is used to select the matching source
 * record and to reject a late callback; it never leaves the main process. Session, turn and
 * request identifiers are intentionally kept here instead of in {@link ReplyEventFacts}.
 *
 * @param connectorId authorized source instance
 * @param workspace trusted canonical workspace, may be null
 * @param nativeSessionId source session id
 * @param turnId source turn id, may be null
 * @param requestId verified request id, may be null
 * @param eventKey committed event key
 * @param kind event kind
 * @param agentDisplayName Agent display label
 * @param sourceGeneration authorized source generation, null when unknown
 */
public record ReplyEventAnchor(
        String connectorId,
        String workspace,
        String nativeSessionId,
        String turnId,
        String requestId,
        String eventKey,
        EventKind kind,
        String agentDisplayName,
        String sourceGeneration)
{
    /**
     * Indicates whether the anchor has a verified request or turn identity for single-record
     * extraction. A session-only anchor is enough for the default event-field path.
     *
     * @return true when a request or turn id is present
     */
    public boolean hasRecordIdentity()
    {
        return (requestId != null && !requestId.isBlank())
                || (turnId != null && !turnId.isBlank());
    }

    /**
     * Returns a redacted description for diagnostics. It never contains the raw identifiers.
     *
     * @return safe description
     */
    public String diagnosticLabel()
    {
        return (connectorId == null ? "无来源实例" : "来源实例已绑定")
                + "，会话 "
                + (nativeSessionId == null || nativeSessionId.isBlank() ? "未绑定" : "已绑定")
                + "，身份 " + (hasRecordIdentity() ? "已绑定" : "仅会话");
    }
}
