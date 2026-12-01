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
 * Storage boundary. The desktop main process is the only writer; the hook bridge and renderer
 * never open this store.
 */
public interface RoaderStore extends AutoCloseable
{
    /**
     * Creates schema or prepares memory state.
     */
    void initialize();

    /**
     * Indicates whether changes survive a restart.
     *
     * @return true for persistent stores
     */
    boolean isPersistent();

    /**
     * Loads everything needed at startup.
     *
     * @param recentEventsPerSession maximum recent events per session
     * @return snapshot
     */
    StoreSnapshot loadSnapshot(int recentEventsPerSession);

    /**
     * Commits one ingest atomically.
     *
     * @param commit commit record
     */
    void applyIngest(IngestCommit commit);

    /**
     * Stores a session aggregate.
     *
     * @param session session
     */
    void saveSession(SessionRecord session);

    /**
     * Stores pending requests.
     *
     * @param pendings pending requests
     */
    void savePendings(List<PendingRecord> pendings);

    /**
     * Saves settings.
     *
     * @param settings settings
     */
    void saveSettings(AppSettings settings);

    /**
     * Loads settings.
     *
     * @return settings, never null
     */
    AppSettings loadSettings();

    /**
     * Saves or replaces a role card.
     *
     * @param card role card
     */
    void saveRoleCard(RoleCard card);

    /**
     * Loads all role cards.
     *
     * @return role cards
     */
    List<RoleCard> loadRoleCards();

    /**
     * Saves the complete model index.
     *
     * @param entries model entries
     */
    void saveModelEntries(List<ModelEntry> entries);

    /**
     * Loads the model index.
     *
     * @return model entries
     */
    List<ModelEntry> loadModelEntries();

    /**
     * Removes recent history. Open or unverified pending requests are retained.
     *
     * @param keepOpenPendings true to keep open and unverified requests
     */
    void clearHistory(boolean keepOpenPendings);

    /**
     * Trims old events and deduplication keys.
     *
     * @param before cutoff time
     * @param maxEvents maximum retained events
     */
    void trim(Instant before, int maxEvents);

    /**
     * Returns the deduplication key map for diagnostics and tests.
     *
     * @return key map
     */
    Map<String, Instant> dedupKeys();

    @Override
    void close();
}
