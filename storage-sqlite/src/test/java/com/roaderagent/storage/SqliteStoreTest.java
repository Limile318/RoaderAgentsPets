package com.roaderagent.storage;

import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.EventRecord;
import com.roaderagent.core.domain.ModelInfo;
import com.roaderagent.core.domain.PendingRecord;
import com.roaderagent.core.domain.PendingStatus;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.domain.SessionRecord;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ConnectorConfig;
import com.roaderagent.core.store.IngestCommit;
import com.roaderagent.core.store.StoreSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SQLite is the main-process single writer; commits must survive close/reopen atomically.
 */
class SqliteStoreTest
{
    @TempDir
    Path temporary;

    private SessionKey key()
    {
        return new SessionKey(AgentKind.CLAUDE_CODE, "conn-1", "session-1");
    }

    private SessionRecord session(Instant now)
    {
        SessionRecord record = SessionRecord.create(key(), now);
        record.setProjectName("demo");
        record.setModel(new ModelInfo("claude", "test", now, null));
        return record;
    }

    @Test
    void ingestCommitSurvivesRestartWithDedupAndPending() throws Exception
    {
        Instant now = Instant.parse("2026-11-29T10:00:00Z");
        Path database = temporary.resolve("data.db");
        SqliteStore store = new SqliteStore(database);
        store.initialize();
        AppSettings settings = AppSettings.defaults();
        settings.activeRoleCardId = "neutral";
        ConnectorConfig connector = new ConnectorConfig();
        connector.connectorId = "conn-1";
        connector.agent = "claude";
        connector.hookEnabled = true;
        connector.token = "token";
        settings.connectors.add(connector);
        store.saveSettings(settings);

        PendingRecord pending = new PendingRecord("req-1", key(), EventKind.PERMISSION_REQUEST,
                "request-1", "工具权限请求：Bash", now, now, PendingStatus.ACTIVE,
                false, false, null, "evt-1");
        EventRecord event = new EventRecord("evt-1", key(), EventKind.PERMISSION_REQUEST, now, now,
                "工具权限请求：Bash", null, "Bash", null, "evt-1", "request-1", "dlv-1",
                false, 1L, "claude");
        store.applyIngest(new IngestCommit(event, session(now), List.of(pending), "evt-1", now));
        store.close();

        SqliteStore reopened = new SqliteStore(database);
        reopened.initialize();
        StoreSnapshot snapshot = reopened.loadSnapshot(50);
        assertEquals(1, snapshot.sessions().size());
        assertEquals(1, snapshot.pendings().size());
        assertEquals("工具权限请求：Bash", snapshot.pendings().get(0).getSummary());
        assertEquals("session-1", snapshot.pendings().get(0).getSessionKey().nativeSessionId());
        assertTrue(snapshot.dedupKeys().containsKey("evt-1"));
        assertEquals(1, snapshot.recentEvents().get(key().storageKey()).size());
        assertEquals("token", snapshot.settings().findConnector("conn-1").orElseThrow().token);
        assertTrue(reopened.isPersistent());
        reopened.close();
    }

    @Test
    void frameManifestRoundTripsThroughModelIndex() throws Exception
    {
        SqliteStore store = new SqliteStore(temporary.resolve("frame-index.db"));
        store.initialize();
        com.roaderagent.core.model.ModelEntry entry = new com.roaderagent.core.model.ModelEntry();
        entry.key = "C:/models/hero#default";
        entry.displayName = "Hero";
        entry.format = com.roaderagent.core.model.ModelEntry.FORMAT_FRAME_PNG;
        entry.capability = com.roaderagent.core.model.ModelEntry.CAPABILITY_ANIMATION;
        entry.loadable = true;
        com.roaderagent.core.model.FrameAction idle = new com.roaderagent.core.model.FrameAction(
                "idle", 6, true, 16, 32,
                List.of(new com.roaderagent.core.model.FrameRef("C:/models/idle.png", 0, 0, 32, 64)),
                null);
        entry.animation = new com.roaderagent.core.model.FrameModelManifest(1, "Hero", "原创",
                "default", "默认", "C:/models/roader-model.json", List.of(idle), List.of());
        store.saveModelEntries(List.of(entry));
        store.close();

        SqliteStore reopened = new SqliteStore(temporary.resolve("frame-index.db"));
        reopened.initialize();
        List<com.roaderagent.core.model.ModelEntry> entries = reopened.loadModelEntries();
        assertEquals(1, entries.size());
        assertTrue(entries.get(0).isAnimationCapable());
        assertEquals(32, entries.get(0).animation.actions().get(0).frames().get(0).width());
        reopened.close();
    }

    @Test
    void clearHistoryRetainsOpenPendingAndDedup() throws Exception
    {
        Instant now = Instant.parse("2026-11-29T10:00:00Z");
        SqliteStore store = new SqliteStore(temporary.resolve("clear.db"));
        store.initialize();
        PendingRecord open = new PendingRecord("req-open", key(), EventKind.PERMISSION_REQUEST,
                "request-open", "open", now, now, PendingStatus.ACTIVE, false, false, null, "e1");
        PendingRecord closed = new PendingRecord("req-closed", key(), EventKind.USER_QUESTION,
                "request-closed", "closed", now, now, PendingStatus.RESOLVED, false, false, null, "e2");
        EventRecord event = new EventRecord("e1", key(), EventKind.PERMISSION_REQUEST, now, now,
                "open", null, null, null, "e1", "request-open", "d1", false, 1L, null);
        store.applyIngest(new IngestCommit(event, session(now), List.of(open, closed), "e1", now));
        store.clearHistory(true);
        StoreSnapshot snapshot = store.loadSnapshot(50);
        assertTrue(snapshot.recentEvents().isEmpty());
        assertEquals(1, snapshot.pendings().size());
        assertEquals(PendingStatus.ACTIVE, snapshot.pendings().get(0).getStatus());
        assertTrue(snapshot.dedupKeys().containsKey("e1"),
                "clearing history must not allow old deliveries to re-alert");
        store.close();
    }

    @Test
    void modelIndexAndRoleCardsRoundTrip() throws Exception
    {
        SqliteStore store = new SqliteStore(temporary.resolve("index.db"));
        store.initialize();
        com.roaderagent.core.model.ModelEntry entry = new com.roaderagent.core.model.ModelEntry();
        entry.key = "hero#default";
        entry.displayName = "Hero";
        entry.group = "基建";
        entry.loadable = false;
        entry.validationNote = "缺少贴图";
        store.saveModelEntries(List.of(entry));
        com.roaderagent.core.role.RoleCard card = com.roaderagent.core.role.RoleCard.neutral();
        card.id = "custom";
        card.name = "Custom";
        store.saveRoleCard(card);

        List<com.roaderagent.core.model.ModelEntry> entries = store.loadModelEntries();
        assertEquals(1, entries.size());
        assertFalse(entries.get(0).loadable);
        assertEquals("缺少贴图", entries.get(0).validationNote);
        assertTrue(store.loadRoleCards().stream().anyMatch(loaded -> loaded.id.equals("custom")));
        store.close();
    }
}
