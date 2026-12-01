package com.roaderagent.core.domain;

import java.time.Instant;
import java.util.List;

/**
 * Immutable read model shared by the panel, the bubble and the pet renderer. All fields come
 * from the same committed session facts.
 *
 * @param key session identity
 * @param projectName display project name, already redacted when privacy mode is on
 * @param projectPath raw project path for copying, hidden by the UI in privacy mode
 * @param activity explicit source activity
 * @param outcome source evidence for the task outcome
 * @param outcomeNote explanation for the outcome
 * @param connection connection state
 * @param connectionUpdatedAt time of the last connection state change
 * @param connectionNote connection explanation
 * @param lastActivityAt last activity time
 * @param lastEventAt last event receive time
 * @param model model metric
 * @param context context metric
 * @param quotas quota windows, marked shared when applicable
 * @param pendings pending requests including read and collapsed flags
 * @param recentEvents recent events, newest first
 * @param activePendingCount number of confirmed active requests
 * @param unverifiedPendingCount number of requests that could not be re-confirmed
 * @param discovery independent process, access and freshness facts
 */
public record SessionSnapshot(
        SessionKey key,
        String projectName,
        String projectPath,
        SessionActivity activity,
        TaskOutcome outcome,
        String outcomeNote,
        ConnectionState connection,
        Instant connectionUpdatedAt,
        String connectionNote,
        Instant lastActivityAt,
        Instant lastEventAt,
        ModelInfo model,
        ContextInfo context,
        List<QuotaWindow> quotas,
        List<PendingRecord> pendings,
        List<EventRecord> recentEvents,
        int activePendingCount,
        int unverifiedPendingCount,
        DiscoveryInfo discovery)
{
    /**
     * Returns the agent display name.
     *
     * @return agent name
     */
    public String agentName()
    {
        return key.agent().displayName();
    }

    /**
     * Indicates whether any confirmed request needs the user.
     *
     * @return true when activePendingCount is positive
     */
    public boolean hasActivePending()
    {
        return activePendingCount > 0;
    }
}
