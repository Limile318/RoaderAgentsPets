package com.roaderagent.core.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * A request that needs user attention in the original agent. Read and bubble-collapsed are
 * presentation flags; only a source conclusion or local expiry changes the status.
 */
public final class PendingRecord
{
    private String requestKey;
    private SessionKey sessionKey;
    private EventKind kind;
    private String requestId;
    private String summary;
    private Instant createdAt;
    private Instant updatedAt;
    private PendingStatus status;
    private boolean read;
    private boolean bubbleCollapsed;
    private String resolutionNote;
    private String sourceEventKey;

    public PendingRecord()
    {
    }

    public PendingRecord(
            String requestKey,
            SessionKey sessionKey,
            EventKind kind,
            String requestId,
            String summary,
            Instant createdAt,
            Instant updatedAt,
            PendingStatus status,
            boolean read,
            boolean bubbleCollapsed,
            String resolutionNote,
            String sourceEventKey)
    {
        this.requestKey = Objects.requireNonNull(requestKey, "requestKey");
        this.sessionKey = Objects.requireNonNull(sessionKey, "sessionKey");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.requestId = requestId;
        this.summary = summary;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        this.status = Objects.requireNonNull(status, "status");
        this.read = read;
        this.bubbleCollapsed = bubbleCollapsed;
        this.resolutionNote = resolutionNote;
        this.sourceEventKey = sourceEventKey;
    }

    /**
     * Returns a deep copy so the engine can commit transactionally.
     *
     * @return independent copy
     */
    public PendingRecord copy()
    {
        return new PendingRecord(requestKey, sessionKey, kind, requestId, summary, createdAt, updatedAt,
                status, read, bubbleCollapsed, resolutionNote, sourceEventKey);
    }

    public String getRequestKey()
    {
        return requestKey;
    }

    public void setRequestKey(String requestKey)
    {
        this.requestKey = requestKey;
    }

    public SessionKey getSessionKey()
    {
        return sessionKey;
    }

    public void setSessionKey(SessionKey sessionKey)
    {
        this.sessionKey = sessionKey;
    }

    public EventKind getKind()
    {
        return kind;
    }

    public void setKind(EventKind kind)
    {
        this.kind = kind;
    }

    public String getRequestId()
    {
        return requestId;
    }

    public void setRequestId(String requestId)
    {
        this.requestId = requestId;
    }

    public String getSummary()
    {
        return summary;
    }

    public void setSummary(String summary)
    {
        this.summary = summary;
    }

    public Instant getCreatedAt()
    {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt)
    {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt()
    {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt)
    {
        this.updatedAt = updatedAt;
    }

    public PendingStatus getStatus()
    {
        return status;
    }

    public void setStatus(PendingStatus status)
    {
        this.status = status;
    }

    public boolean isRead()
    {
        return read;
    }

    public void setRead(boolean read)
    {
        this.read = read;
    }

    public boolean isBubbleCollapsed()
    {
        return bubbleCollapsed;
    }

    public void setBubbleCollapsed(boolean bubbleCollapsed)
    {
        this.bubbleCollapsed = bubbleCollapsed;
    }

    public String getResolutionNote()
    {
        return resolutionNote;
    }

    public void setResolutionNote(String resolutionNote)
    {
        this.resolutionNote = resolutionNote;
    }

    public String getSourceEventKey()
    {
        return sourceEventKey;
    }

    public void setSourceEventKey(String sourceEventKey)
    {
        this.sourceEventKey = sourceEventKey;
    }
}
