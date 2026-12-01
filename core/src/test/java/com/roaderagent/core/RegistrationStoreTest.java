package com.roaderagent.core;

import com.roaderagent.core.discovery.RegistrationRecord;
import com.roaderagent.core.discovery.RegistrationStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bounded registration directory and PID-reuse-safe removal.
 */
class RegistrationStoreTest
{
    @TempDir
    Path temporary;

    private RegistrationRecord record(String session, long pid, Instant started)
    {
        RegistrationRecord record = new RegistrationRecord();
        record.agent = "codex";
        record.connectorId = "conn-1";
        record.nativeSessionId = session;
        record.projectName = "demo";
        record.projectPath = "C:\\work\\demo";
        record.pid = pid;
        record.processStartedAt = started.toString();
        record.executable = "C:\\Apps\\codex.exe";
        record.userName = "demo";
        record.registeredAt = Instant.parse("2026-11-30T08:00:00Z").toString();
        record.processVerified = true;
        return record;
    }

    @Test
    void writeIsAtomicReplaceAndReadable() throws Exception
    {
        RegistrationStore store = new RegistrationStore(temporary.resolve("registrations"));
        store.write(record("ses_1", 10L, Instant.parse("2026-11-30T07:00:00Z")));
        store.write(record("ses_1", 10L, Instant.parse("2026-11-30T07:00:00Z")));
        List<RegistrationRecord> records = store.list();
        assertEquals(1, records.size());
        assertEquals("ses_1", records.get(0).nativeSessionId);
        assertTrue(Files.list(store.root()).noneMatch(path ->
                path.getFileName().toString().startsWith(".tmp-")));
    }

    @Test
    void oldExitCannotRemoveNewRegistrationForReusedPid() throws Exception
    {
        RegistrationStore store = new RegistrationStore(temporary.resolve("registrations"));
        Instant oldStart = Instant.parse("2026-11-30T07:00:00Z");
        Instant newStart = Instant.parse("2026-11-30T08:00:00Z");
        store.write(record("ses_1", 42L, newStart));
        assertFalse(store.removeMatching("codex", "conn-1", "ses_1", 42L, oldStart));
        assertEquals(1, store.list().size());
        assertTrue(store.removeMatching("codex", "conn-1", "ses_1", 42L, newStart));
        assertEquals(0, store.list().size());
    }

    @Test
    void invalidAndOversizedFilesAreIgnored() throws Exception
    {
        RegistrationStore store = new RegistrationStore(temporary.resolve("registrations"));
        store.write(record("ses_1", 10L, Instant.parse("2026-11-30T07:00:00Z")));
        Files.writeString(store.root().resolve("broken.json"), "not-json");
        Files.writeString(store.root().resolve("large.json"), "x".repeat((int) RegistrationStore.MAX_FILE_BYTES + 1));
        assertEquals(1, store.list().size());
    }

    @Test
    void expiredRegistrationsAreDeleted() throws Exception
    {
        RegistrationStore store = new RegistrationStore(temporary.resolve("registrations"));
        store.write(record("ses_1", 10L, Instant.parse("2026-11-30T07:00:00Z")));
        assertEquals(1, store.deleteExpired(Instant.parse("2026-11-30T09:00:00Z")));
        assertEquals(0, store.list().size());
    }
}
