package com.roaderagent.core.store;

import com.roaderagent.core.domain.EventRecord;
import com.roaderagent.core.domain.PendingRecord;
import com.roaderagent.core.domain.SessionRecord;

import java.util.List;

/**
 * One atomic ingest commit: the event, the session aggregate, every changed pending request
 * and the deduplication key are persisted together before the UI is notified.
 *
 * @param event event to append
 * @param session updated session
 * @param pendings new or changed pending requests
 * @param dedupKey deduplication key
 * @param receivedAt local receive time
 */
public record IngestCommit(
        EventRecord event,
        SessionRecord session,
        List<PendingRecord> pendings,
        String dedupKey,
        java.time.Instant receivedAt)
{
}
