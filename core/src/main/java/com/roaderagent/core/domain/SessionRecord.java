package com.roaderagent.core.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Mutable persisted aggregate for one session. The session engine is the only writer.
 */
public final class SessionRecord
{
    private SessionKey key;
    private String projectName;
    private String projectPath;
    private Instant firstSeenAt;
    private Instant lastActivityAt;
    private Instant lastEventAt;
    private Instant lastConnectedAt;
    private Instant lastEventOccurredAt;
    private ModelInfo model = ModelInfo.unknown("等待首次更新");
    private ContextInfo context = ContextInfo.unknown("等待首次更新");
    private List<QuotaWindow> quotas = new ArrayList<>();
    private ConnectionState connectionState = ConnectionState.AWAITING_FIRST_EVENT;
    private Instant connectionUpdatedAt;
    private String connectionNote;
    private SessionActivity activity = SessionActivity.UNKNOWN;
    private TaskOutcome outcome = TaskOutcome.UNKNOWN;
    private String outcomeNote;
    private Instant outcomeUpdatedAt;
    private long lastSequence;
    private long lateCount;
    private Instant lastTurnEndedAt;
    private String lastErrorSummary;
    private Instant lastErrorAt;
    private DiscoveryInfo discovery = new DiscoveryInfo();
    // Transient evidence only. It is deliberately not persisted: a restart may restore history
    // and deduplication but must never restore execution counts.
    private boolean executionTrusted;
    private Instant executionEvidenceAt;
    private String executionGeneration;

    public SessionRecord()
    {
    }

    /**
     * Creates a new session aggregate.
     *
     * @param key identity key
     * @param now first observation time
     * @return aggregate ready for persistence
     */
    public static SessionRecord create(SessionKey key, Instant now)
    {
        SessionRecord record = new SessionRecord();
        record.key = key;
        record.firstSeenAt = now;
        record.lastActivityAt = now;
        record.connectionUpdatedAt = now;
        record.model = ModelInfo.unknown("等待首次更新");
        record.context = ContextInfo.unknown("等待首次更新");
        return record;
    }

    /**
     * Returns a deep copy for transactional updates.
     *
     * @return independent copy
     */
    public SessionRecord copy()
    {
        SessionRecord copy = new SessionRecord();
        copy.key = key;
        copy.projectName = projectName;
        copy.projectPath = projectPath;
        copy.firstSeenAt = firstSeenAt;
        copy.lastActivityAt = lastActivityAt;
        copy.lastEventAt = lastEventAt;
        copy.lastConnectedAt = lastConnectedAt;
        copy.lastEventOccurredAt = lastEventOccurredAt;
        copy.model = model;
        copy.context = context;
        copy.quotas = new ArrayList<>(quotas);
        copy.connectionState = connectionState;
        copy.connectionUpdatedAt = connectionUpdatedAt;
        copy.connectionNote = connectionNote;
        copy.activity = activity;
        copy.outcome = outcome;
        copy.outcomeNote = outcomeNote;
        copy.outcomeUpdatedAt = outcomeUpdatedAt;
        copy.lastSequence = lastSequence;
        copy.lateCount = lateCount;
        copy.lastTurnEndedAt = lastTurnEndedAt;
        copy.lastErrorSummary = lastErrorSummary;
        copy.lastErrorAt = lastErrorAt;
        copy.discovery = discovery == null ? new DiscoveryInfo() : discovery.copy();
        copy.executionTrusted = executionTrusted;
        copy.executionEvidenceAt = executionEvidenceAt;
        copy.executionGeneration = executionGeneration;
        return copy;
    }

    public SessionKey getKey()
    {
        return key;
    }

    public void setKey(SessionKey key)
    {
        this.key = key;
    }

    public String getProjectName()
    {
        return projectName;
    }

    public void setProjectName(String projectName)
    {
        this.projectName = projectName;
    }

    public String getProjectPath()
    {
        return projectPath;
    }

    public void setProjectPath(String projectPath)
    {
        this.projectPath = projectPath;
    }

    public Instant getFirstSeenAt()
    {
        return firstSeenAt;
    }

    public void setFirstSeenAt(Instant firstSeenAt)
    {
        this.firstSeenAt = firstSeenAt;
    }

    public Instant getLastActivityAt()
    {
        return lastActivityAt;
    }

    public void setLastActivityAt(Instant lastActivityAt)
    {
        this.lastActivityAt = lastActivityAt;
    }

    public Instant getLastEventAt()
    {
        return lastEventAt;
    }

    public void setLastEventAt(Instant lastEventAt)
    {
        this.lastEventAt = lastEventAt;
    }

    public Instant getLastConnectedAt()
    {
        return lastConnectedAt;
    }

    public void setLastConnectedAt(Instant lastConnectedAt)
    {
        this.lastConnectedAt = lastConnectedAt;
    }

    public Instant getLastEventOccurredAt()
    {
        return lastEventOccurredAt;
    }

    public void setLastEventOccurredAt(Instant lastEventOccurredAt)
    {
        this.lastEventOccurredAt = lastEventOccurredAt;
    }

    public ModelInfo getModel()
    {
        return model;
    }

    public void setModel(ModelInfo model)
    {
        this.model = model;
    }

    public ContextInfo getContext()
    {
        return context;
    }

    public void setContext(ContextInfo context)
    {
        this.context = context;
    }

    public List<QuotaWindow> getQuotas()
    {
        return quotas;
    }

    public void setQuotas(List<QuotaWindow> quotas)
    {
        this.quotas = quotas == null ? new ArrayList<>() : new ArrayList<>(quotas);
    }

    public ConnectionState getConnectionState()
    {
        return connectionState;
    }

    public void setConnectionState(ConnectionState connectionState)
    {
        this.connectionState = connectionState;
    }

    public Instant getConnectionUpdatedAt()
    {
        return connectionUpdatedAt;
    }

    public void setConnectionUpdatedAt(Instant connectionUpdatedAt)
    {
        this.connectionUpdatedAt = connectionUpdatedAt;
    }

    public String getConnectionNote()
    {
        return connectionNote;
    }

    public void setConnectionNote(String connectionNote)
    {
        this.connectionNote = connectionNote;
    }

    public SessionActivity getActivity()
    {
        return activity;
    }

    public void setActivity(SessionActivity activity)
    {
        this.activity = activity;
    }

    public TaskOutcome getOutcome()
    {
        return outcome;
    }

    public void setOutcome(TaskOutcome outcome)
    {
        this.outcome = outcome;
    }

    public String getOutcomeNote()
    {
        return outcomeNote;
    }

    public void setOutcomeNote(String outcomeNote)
    {
        this.outcomeNote = outcomeNote;
    }

    public Instant getOutcomeUpdatedAt()
    {
        return outcomeUpdatedAt;
    }

    public void setOutcomeUpdatedAt(Instant outcomeUpdatedAt)
    {
        this.outcomeUpdatedAt = outcomeUpdatedAt;
    }

    public long getLastSequence()
    {
        return lastSequence;
    }

    public void setLastSequence(long lastSequence)
    {
        this.lastSequence = lastSequence;
    }

    public long getLateCount()
    {
        return lateCount;
    }

    public void setLateCount(long lateCount)
    {
        this.lateCount = lateCount;
    }

    public Instant getLastTurnEndedAt()
    {
        return lastTurnEndedAt;
    }

    public void setLastTurnEndedAt(Instant lastTurnEndedAt)
    {
        this.lastTurnEndedAt = lastTurnEndedAt;
    }

    public String getLastErrorSummary()
    {
        return lastErrorSummary;
    }

    public void setLastErrorSummary(String lastErrorSummary)
    {
        this.lastErrorSummary = lastErrorSummary;
    }

    public Instant getLastErrorAt()
    {
        return lastErrorAt;
    }

    public void setLastErrorAt(Instant lastErrorAt)
    {
        this.lastErrorAt = lastErrorAt;
    }

    public DiscoveryInfo getDiscovery()
    {
        return discovery;
    }

    public void setDiscovery(DiscoveryInfo discovery)
    {
        this.discovery = discovery == null ? new DiscoveryInfo() : discovery;
    }

    public boolean isExecutionTrusted()
    {
        return executionTrusted;
    }

    public void setExecutionTrusted(boolean executionTrusted)
    {
        this.executionTrusted = executionTrusted;
    }

    public Instant getExecutionEvidenceAt()
    {
        return executionEvidenceAt;
    }

    public void setExecutionEvidenceAt(Instant executionEvidenceAt)
    {
        this.executionEvidenceAt = executionEvidenceAt;
    }

    public String getExecutionGeneration()
    {
        return executionGeneration;
    }

    public void setExecutionGeneration(String executionGeneration)
    {
        this.executionGeneration = executionGeneration;
    }
}
