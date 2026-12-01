package com.roaderagent.core.engine;

import com.roaderagent.core.alert.Alert;
import com.roaderagent.core.domain.EventRecord;
import com.roaderagent.core.domain.PendingRecord;
import com.roaderagent.core.domain.SessionSnapshot;

/**
 * Outcome of one ingest.
 *
 * @param status accepted, duplicate or late
 * @param event stored event, null for duplicates
 * @param snapshot current session snapshot
 * @param alert alert to present, null when none
 * @param pending new or changed pending request, null when none
 * @param diagnostic safe diagnostic text
 */
public record IngestResult(
        Status status,
        EventRecord event,
        SessionSnapshot snapshot,
        Alert alert,
        PendingRecord pending,
        String diagnostic)
{
    /**
     * Ingest status.
     */
    public enum Status
    {
        ACCEPTED,
        DUPLICATE,
        LATE
    }

    /**
     * Indicates whether state changed.
     *
     * @return true for accepted or late events
     */
    public boolean stored()
    {
        return status != Status.DUPLICATE;
    }
}
