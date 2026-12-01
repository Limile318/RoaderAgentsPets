package com.roaderagent.core.store;

import com.roaderagent.core.domain.EventRecord;
import com.roaderagent.core.domain.PendingRecord;
import com.roaderagent.core.domain.SessionRecord;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.role.RoleCard;
import com.roaderagent.core.settings.AppSettings;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bounded in-memory store. Used by unit tests and as the degraded mode when the SQLite file
 * cannot be written. It reports itself as non-persistent so the UI can say "未保存".
 */
public final class InMemoryStore implements RoaderStore
{
    private static final int MAX_EVENTS = 4000;

    private final Map<String, SessionRecord> sessions = new LinkedHashMap<>();
    private final List<EventRecord> events = new ArrayList<>();
    private final Map<String, PendingRecord> pendings = new LinkedHashMap<>();
    private final Map<String, Instant> dedup = new LinkedHashMap<>();
    private final Map<String, RoleCard> roleCards = new LinkedHashMap<>();
    private List<ModelEntry> modelEntries = new ArrayList<>();
    private AppSettings settings = AppSettings.defaults();
    private boolean closed;

    /**
     * Creates an empty store.
     */
    public InMemoryStore()
    {
        roleCards.put("neutral", RoleCard.neutral());
    }

    @Override
    public void initialize()
    {
    }

    @Override
    public boolean isPersistent()
    {
        return false;
    }

    @Override
    public synchronized StoreSnapshot loadSnapshot(int recentEventsPerSession)
    {
        List<EventRecord> copiedEvents = new ArrayList<>(events);
        Map<String, List<EventRecord>> recent = new HashMap<>();
        copiedEvents.sort(Comparator.comparing(EventRecord::receivedAt).reversed());
        for (EventRecord event : copiedEvents)
        {
            List<EventRecord> list = recent.computeIfAbsent(event.sessionKey().storageKey(), key -> new ArrayList<>());
            if (list.size() < recentEventsPerSession)
            {
                list.add(event);
            }
        }
        List<SessionRecord> copiedSessions = sessions.values().stream().map(SessionRecord::copy).toList();
        List<PendingRecord> copiedPendings = pendings.values().stream().map(PendingRecord::copy).toList();
        List<RoleCard> copiedCards = roleCards.values().stream().map(RoleCard::copy).toList();
        List<ModelEntry> copiedModels = modelEntries.stream().map(ModelEntry::copy).toList();
        return new StoreSnapshot(
                new ArrayList<>(copiedSessions),
                new ArrayList<>(copiedPendings),
                new LinkedHashMap<>(dedup),
                copySettings(settings),
                new ArrayList<>(copiedCards),
                new ArrayList<>(copiedModels),
                recent);
    }

    @Override
    public synchronized void applyIngest(IngestCommit commit)
    {
        events.add(commit.event());
        if (events.size() > MAX_EVENTS)
        {
            events.subList(0, events.size() - MAX_EVENTS).clear();
        }
        sessions.put(commit.session().getKey().storageKey(), commit.session().copy());
        for (PendingRecord pending : commit.pendings())
        {
            pendings.put(pending.getRequestKey(), pending.copy());
        }
        dedup.put(commit.dedupKey(), commit.receivedAt());
    }

    @Override
    public synchronized void saveSession(SessionRecord session)
    {
        sessions.put(session.getKey().storageKey(), session.copy());
    }

    @Override
    public synchronized void savePendings(List<PendingRecord> updated)
    {
        for (PendingRecord pending : updated)
        {
            pendings.put(pending.getRequestKey(), pending.copy());
        }
    }

    @Override
    public synchronized void saveSettings(AppSettings updated)
    {
        settings = copySettings(updated);
    }

    @Override
    public synchronized AppSettings loadSettings()
    {
        return copySettings(settings);
    }

    @Override
    public synchronized void saveRoleCard(RoleCard card)
    {
        roleCards.put(card.id, card.copy());
    }

    @Override
    public synchronized List<RoleCard> loadRoleCards()
    {
        return roleCards.values().stream().map(RoleCard::copy).toList();
    }

    @Override
    public synchronized void saveModelEntries(List<ModelEntry> entries)
    {
        modelEntries = entries.stream().map(ModelEntry::copy).toList();
    }

    @Override
    public synchronized List<ModelEntry> loadModelEntries()
    {
        return modelEntries.stream().map(ModelEntry::copy).toList();
    }

    @Override
    public synchronized void clearHistory(boolean keepOpenPendings)
    {
        events.clear();
        if (keepOpenPendings)
        {
            pendings.entrySet().removeIf(entry -> pendingIsTerminal(entry.getValue()));
        }
        else
        {
            pendings.clear();
        }
    }

    @Override
    public synchronized void trim(Instant before, int maxEvents)
    {
        events.removeIf(event -> event.receivedAt().isBefore(before));
        if (events.size() > maxEvents)
        {
            events.subList(0, events.size() - maxEvents).clear();
        }
        dedup.entrySet().removeIf(entry -> entry.getValue().isBefore(before));
    }

    @Override
    public synchronized Map<String, Instant> dedupKeys()
    {
        return new LinkedHashMap<>(dedup);
    }

    @Override
    public synchronized void close()
    {
        closed = true;
    }

    /**
     * Indicates whether the store was closed.
     *
     * @return true after close
     */
    public synchronized boolean isClosed()
    {
        return closed;
    }

    private boolean pendingIsTerminal(PendingRecord pending)
    {
        return !pending.getStatus().isOpen() && !pending.getStatus().isUnverified();
    }

    private AppSettings copySettings(AppSettings source)
    {
        try
        {
            byte[] bytes = com.roaderagent.core.util.Json.mapper().writeValueAsBytes(source);
            return com.roaderagent.core.util.Json.mapper().readValue(bytes, AppSettings.class);
        }
        catch (Exception exception)
        {
            return AppSettings.defaults();
        }
    }
}
