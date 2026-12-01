package com.roaderagent.core.info;

import com.roaderagent.core.domain.ConnectionState;
import com.roaderagent.core.domain.EventRecord;
import com.roaderagent.core.domain.PendingRecord;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.util.ProjectKey;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Selects the minimal, source-backed set the information window may show.
 *
 * <p>Only confirmed pending requests and trusted interaction events are eligible. Registration,
 * process discovery, usage snapshots, late deliveries and malformed titles stay in diagnostics.
 * The preferred session is kept while its target is still valid; otherwise the newest trusted
 * pending, then the newest trusted interaction reminder, is shown.</p>
 */
public final class InfoSelector
{
    private static final Duration DEFAULT_WINDOW = Duration.ofHours(24);

    private final Duration window;

    public InfoSelector()
    {
        this(DEFAULT_WINDOW);
    }

    public InfoSelector(Duration window)
    {
        this.window = window == null ? DEFAULT_WINDOW : window;
    }

    /**
     * Selects items in display order.
     *
     * @param snapshots all session snapshots
     * @param preferredStorageKey session the user last looked at, may be null
     * @param now current time
     * @return selection
     */
    public InfoSelection select(List<SessionSnapshot> snapshots, String preferredStorageKey, Instant now)
    {
        List<InfoItem> items = new ArrayList<>();
        if (snapshots == null)
        {
            return new InfoSelection(items, "暂无需要处理的会话");
        }
        Set<String> pendingRequestIds = new HashSet<>();
        Set<String> sessionsWithPending = new HashSet<>();
        List<InfoItem> pendingItems = new ArrayList<>();
        for (SessionSnapshot snapshot : snapshots)
        {
            for (PendingRecord pending : snapshot.pendings())
            {
                if (!pending.getStatus().isOpen() && !pending.getStatus().isUnverified())
                {
                    continue;
                }
                sessionsWithPending.add(snapshot.key().storageKey());
                pendingRequestIds.add(requestKey(snapshot, pending.getRequestId()));
                pendingItems.add(item(snapshot, pending, null, now));
            }
        }
        pendingItems.sort(Comparator.comparing(InfoItem::time,
                Comparator.nullsLast(Comparator.reverseOrder())));
        items.addAll(pendingItems);

        List<InfoItem> eventItems = new ArrayList<>();
        for (SessionSnapshot snapshot : snapshots)
        {
            if (sessionsWithPending.contains(snapshot.key().storageKey()))
            {
                continue;
            }
            EventRecord newest = snapshot.recentEvents().stream()
                    .filter(event -> !event.late())
                    .filter(event -> event.kind().isInteractionKind())
                    .filter(event -> event.receivedAt() != null
                            && !event.receivedAt().isBefore(now.minus(window)))
                    .filter(event -> !pendingRequestIds.contains(
                            requestKey(snapshot, event.requestId())))
                    .findFirst()
                    .orElse(null);
            if (newest != null)
            {
                eventItems.add(item(snapshot, null, newest, now));
            }
        }
        eventItems.sort(Comparator.comparing(InfoItem::time,
                Comparator.nullsLast(Comparator.reverseOrder())));
        items.addAll(eventItems);

        if (preferredStorageKey != null && !preferredStorageKey.isBlank())
        {
            for (int index = 0; index < items.size(); index++)
            {
                if (preferredStorageKey.equals(items.get(index).storageKey()))
                {
                    InfoItem preferred = items.remove(index);
                    items.add(0, preferred);
                    break;
                }
            }
        }
        return new InfoSelection(items, items.isEmpty() ? "暂无需要处理的会话" : null);
    }

    private InfoItem item(SessionSnapshot snapshot, PendingRecord pending, EventRecord event,
            Instant now)
    {
        String projectLabel = ProjectKey.label(snapshot.projectPath(), snapshot.projectName());
        String projectKey = ProjectKey.of(snapshot.projectPath(), snapshot.projectName());
        boolean trusted = snapshot.connection() == ConnectionState.CONNECTED
                && (event == null || !event.late());
        String status = pending != null
                ? pending.getStatus().displayName()
                : event.kind().displayName();
        String summary = pending != null ? pending.getSummary()
                : (event.summary() == null || event.summary().isBlank()
                ? event.kind().displayName() : event.summary());
        Instant time = pending != null ? pending.getUpdatedAt()
                : (event.receivedAt() == null ? now : event.receivedAt());
        String id = pending != null ? "pending:" + pending.getRequestKey()
                : "event:" + event.eventKey();
        String modelText = snapshot.model() == null || !snapshot.model().isPresent()
                ? "未提供" : snapshot.model().displayValue();
        String contextText = snapshot.context() == null
                ? "未提供" : snapshot.context().displayText();
        String quotaText = quotaText(snapshot);
        return new InfoItem(id, snapshot.key().storageKey(), snapshot.key(),
                snapshot.agentName(), projectLabel, projectKey, snapshot.projectPath(),
                status, summary, time,
                pending == null ? null : pending.getRequestKey(),
                event == null ? null : event.eventKey(),
                pending != null, trusted, modelText, contextText, quotaText);
    }

    private String quotaText(SessionSnapshot snapshot)
    {
        if (snapshot.quotas().isEmpty())
        {
            return "未提供";
        }
        return snapshot.quotas().stream()
                .map(quota -> quota.displayText())
                .limit(2)
                .reduce((first, second) -> first + "；" + second)
                .orElse("未提供");
    }

    private String requestKey(SessionSnapshot snapshot, String requestId)
    {
        if (requestId == null || requestId.isBlank())
        {
            return "";
        }
        return snapshot.key().storageKey() + "\u001f" + requestId.toLowerCase(Locale.ROOT);
    }

    /**
     * Result of a selection.
     *
     * @param items distinct trusted items in display order
     * @param emptyText fixed empty-state message, null when items exist
     */
    public record InfoSelection(List<InfoItem> items, String emptyText)
    {
        public InfoSelection
        {
            items = items == null ? List.of() : List.copyOf(items);
        }

        public boolean isEmpty()
        {
            return items.isEmpty();
        }
    }
}
