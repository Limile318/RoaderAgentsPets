package com.roaderagent.core.inbox;

import com.roaderagent.core.domain.ConnectionState;
import com.roaderagent.core.domain.EventRecord;
import com.roaderagent.core.domain.PendingRecord;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.util.ProjectKey;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Builds the inbox from committed local facts. Each pending request appears once even if the
 * source delivered duplicates; a matching historical event is folded into its pending item.
 */
public final class InboxModel
{
    /**
     * Builds all entries, newest first.
     *
     * @param snapshots session snapshots
     * @return entries
     */
    public List<InboxEntry> build(List<SessionSnapshot> snapshots)
    {
        List<InboxEntry> entries = new ArrayList<>();
        if (snapshots == null)
        {
            return entries;
        }
        Set<String> seenPending = new HashSet<>();
        Set<String> seenEvents = new HashSet<>();
        for (SessionSnapshot snapshot : snapshots)
        {
            for (PendingRecord pending : snapshot.pendings())
            {
                String id = "pending:" + pending.getRequestKey();
                if (!seenPending.add(id))
                {
                    continue;
                }
                if (pending.getRequestId() != null)
                {
                    seenEvents.add(snapshot.key().storageKey() + "\u001f"
                            + pending.getRequestId().toLowerCase(java.util.Locale.ROOT));
                }
                entries.add(new InboxEntry(id, snapshot.key().storageKey(), snapshot.key(),
                        snapshot.agentName(),
                        ProjectKey.label(snapshot.projectPath(), snapshot.projectName()),
                        ProjectKey.of(snapshot.projectPath(), snapshot.projectName()),
                        pending.getKind().displayName(), pending.getKind().name(),
                        pending.getStatus().displayName(), pending.getStatus().name(),
                        pending.getSummary(), pending.getUpdatedAt(),
                        pending.getRequestKey(), null, true, pending.isRead(),
                        snapshot.connection() == ConnectionState.CONNECTED));
            }
        }
        for (SessionSnapshot snapshot : snapshots)
        {
            for (EventRecord event : snapshot.recentEvents())
            {
                if (event.late() || !event.kind().isInteractionKind())
                {
                    continue;
                }
                String requestKey = event.requestId() == null ? null
                        : snapshot.key().storageKey() + "\u001f"
                        + event.requestId().toLowerCase(java.util.Locale.ROOT);
                if (requestKey != null && seenEvents.contains(requestKey))
                {
                    continue;
                }
                if (!seenEvents.add("event:" + event.eventKey()))
                {
                    continue;
                }
                entries.add(new InboxEntry("event:" + event.eventKey(),
                        snapshot.key().storageKey(), snapshot.key(), snapshot.agentName(),
                        ProjectKey.label(snapshot.projectPath(), snapshot.projectName()),
                        ProjectKey.of(snapshot.projectPath(), snapshot.projectName()),
                        event.kind().displayName(), event.kind().name(), "事件", "EVENT",
                        event.summary(), event.receivedAt(), null, event.eventKey(),
                        false, false, snapshot.connection() == ConnectionState.CONNECTED));
            }
        }
        entries.sort(Comparator.comparing(InboxEntry::time,
                Comparator.nullsLast(Comparator.reverseOrder())));
        return entries;
    }
}
