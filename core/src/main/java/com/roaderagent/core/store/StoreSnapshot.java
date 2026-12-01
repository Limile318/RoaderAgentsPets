package com.roaderagent.core.store;

import com.roaderagent.core.domain.EventRecord;
import com.roaderagent.core.domain.PendingRecord;
import com.roaderagent.core.domain.SessionRecord;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.role.RoleCard;
import com.roaderagent.core.settings.AppSettings;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Snapshot loaded at startup. Deduplication keys are restored before any new event is
 * accepted so a replayed delivery cannot become a new alert.
 *
 * @param sessions persisted sessions
 * @param pendings persisted pending requests
 * @param dedupKeys deduplication keys and first observation times
 * @param settings application settings
 * @param roleCards role cards
 * @param modelEntries model index
 * @param recentEvents recent events per storage session key
 */
public record StoreSnapshot(
        List<SessionRecord> sessions,
        List<PendingRecord> pendings,
        Map<String, Instant> dedupKeys,
        AppSettings settings,
        List<RoleCard> roleCards,
        List<ModelEntry> modelEntries,
        Map<String, List<EventRecord>> recentEvents)
{
}
