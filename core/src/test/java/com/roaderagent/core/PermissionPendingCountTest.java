package com.roaderagent.core;

import com.roaderagent.core.alert.AlertSettings;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.AgentSnapshot;
import com.roaderagent.core.domain.AgentStatus;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.engine.EngineConfig;
import com.roaderagent.core.engine.SessionEngine;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.store.InMemoryStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v0.4.0 P0: per-Agent execution and permission-pending session counts. A session contributes
 * to at most one of the two numbers, duplicates never add, and presentation actions never
 * change either count.
 */
class PermissionPendingCountTest
{
    private static final Instant BASE = Instant.parse("2026-12-01T10:00:00Z");

    private static final class MutableClock extends Clock
    {
        private Instant instant = BASE;

        @Override
        public ZoneOffset getZone()
        {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone)
        {
            return this;
        }

        @Override
        public Instant instant()
        {
            return instant;
        }

        void advanceSeconds(long seconds)
        {
            instant = instant.plusSeconds(seconds);
        }
    }

    private AlertSettings alerts()
    {
        AppSettings app = AppSettings.defaults();
        app.suppressInFullscreen = false;
        return AlertSettings.from(app);
    }

    private InboundEvent event(String connector, String session, EventKind kind, String requestId,
            String sourceEventId, long sequence)
    {
        return TestFixtures.event(AgentKind.CODEX_CLI, connector, session, kind, requestId,
                sourceEventId, "d-" + sourceEventId, BASE.plusSeconds(sequence), sequence,
                "model", "project", kind.name());
    }

    private AgentSnapshot agent(SessionEngine engine, AgentKind kind)
    {
        return engine.agentSnapshots().stream()
                .filter(snapshot -> snapshot.agent() == kind)
                .findFirst().orElse(null);
    }

    @Test
    void oneExecutionAndOnePermissionShowBothPositiveNumbers()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock,
                EngineConfig.defaults());
        engine.ingest(event("codex-1", "a", EventKind.EXECUTION_STARTED, null, "exec-a", 1),
                alerts(), false);
        engine.ingest(event("codex-1", "b", EventKind.PERMISSION_REQUEST, "req-b", "perm-b", 2),
                alerts(), false);

        AgentSnapshot codex = agent(engine, AgentKind.CODEX_CLI);
        assertEquals(1, codex.runningCount());
        assertEquals(1, codex.permissionPendingCount());
        assertEquals(AgentStatus.EXECUTING, codex.status());
        assertEquals("Codex 执行中 1 · 权限待审批 1", codex.countText());
        assertEquals("执行中 1 · 权限待审批 1", codex.panelStatusText());
        assertTrue(codex.counted());
    }

    @Test
    void permissionOnlySessionCountsOnceAndShowsPermissionRow()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock,
                EngineConfig.defaults());
        engine.ingest(event("codex-1", "a", EventKind.PERMISSION_REQUEST, "req-a", "perm-a", 1),
                alerts(), false);

        AgentSnapshot codex = agent(engine, AgentKind.CODEX_CLI);
        assertEquals(0, codex.runningCount());
        assertEquals(1, codex.permissionPendingCount());
        assertEquals(AgentStatus.PENDING, codex.status());
        assertEquals("Codex 权限待审批 1", codex.countText());
        assertTrue(codex.counted());
    }

    @Test
    void manyRequestsInOneSessionStillCountOneSession()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock,
                EngineConfig.defaults());
        engine.ingest(event("codex-1", "a", EventKind.PERMISSION_REQUEST, "req-1", "perm-1", 1),
                alerts(), false);
        engine.ingest(event("codex-1", "a", EventKind.PERMISSION_REQUEST, "req-2", "perm-2", 2),
                alerts(), false);
        engine.ingest(event("codex-1", "a", EventKind.PERMISSION_REQUEST, "req-2", "perm-2", 2),
                alerts(), false);
        assertEquals(1, agent(engine, AgentKind.CODEX_CLI).permissionPendingCount());

        engine.ingest(event("codex-1", "a", EventKind.REQUEST_RESOLVED, "req-1", "res-1", 3),
                alerts(), false);
        assertEquals(1, agent(engine, AgentKind.CODEX_CLI).permissionPendingCount(),
                "another valid request keeps the session contribution");

        engine.ingest(event("codex-1", "a", EventKind.REQUEST_RESOLVED, "req-2", "res-2", 4),
                alerts(), false);
        AgentSnapshot cleared = agent(engine, AgentKind.CODEX_CLI);
        assertEquals(0, cleared.permissionPendingCount());
        assertEquals(0, cleared.runningCount());
        assertNull(cleared.countText(), "a zero/zero type row has no count text");
        assertFalse(cleared.counted());
    }

    @Test
    void questionIsNotAPermissionCount()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock,
                EngineConfig.defaults());
        engine.ingest(event("codex-1", "a", EventKind.USER_QUESTION, "q-1", "q-1", 1),
                alerts(), false);
        AgentSnapshot codex = agent(engine, AgentKind.CODEX_CLI);
        assertEquals(0, codex.permissionPendingCount());
        assertEquals(0, codex.runningCount());
        assertTrue(codex.hasPending());
        assertEquals(AgentStatus.PENDING, codex.status());
        assertNull(codex.countText());
    }

    @Test
    void executionAndPermissionFromIndependentSourcesBothCount()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock,
                EngineConfig.defaults());
        engine.ingest(event("codex-a", "same-id", EventKind.EXECUTION_STARTED, null, "exec", 1),
                alerts(), false);
        engine.ingest(event("codex-b", "same-id", EventKind.PERMISSION_REQUEST, "req", "perm", 2),
                alerts(), false);
        AgentSnapshot codex = agent(engine, AgentKind.CODEX_CLI);
        assertEquals(1, codex.runningCount());
        assertEquals(1, codex.permissionPendingCount());
    }

    @Test
    void permissionRequestImmediatelyExitsExecutionCount()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock,
                EngineConfig.defaults());
        engine.ingest(event("codex-1", "a", EventKind.EXECUTION_STARTED, null, "exec", 1),
                alerts(), false);
        assertEquals(1, agent(engine, AgentKind.CODEX_CLI).runningCount());

        engine.ingest(event("codex-1", "a", EventKind.PERMISSION_REQUEST, "req", "perm", 2),
                alerts(), false);
        AgentSnapshot waiting = agent(engine, AgentKind.CODEX_CLI);
        assertEquals(0, waiting.runningCount());
        assertEquals(1, waiting.permissionPendingCount());
    }

    @Test
    void readCollapseAndResolutionDoNotChangePermissionCount()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock,
                EngineConfig.defaults());
        engine.ingest(event("codex-1", "a", EventKind.PERMISSION_REQUEST, "req", "perm", 1),
                alerts(), false);
        SessionKey key = new SessionKey(AgentKind.CODEX_CLI, "codex-1", "a");
        String requestKey = engine.snapshot(key).pendings().get(0).getRequestKey();

        engine.markRead(requestKey);
        engine.setBubbleCollapsed(requestKey, true);
        AgentSnapshot codex = agent(engine, AgentKind.CODEX_CLI);
        assertEquals(1, codex.permissionPendingCount(),
                "read/collapse/view are presentation-only");
        assertEquals(0, codex.runningCount());

        engine.ingest(event("codex-1", "a", EventKind.REQUEST_RESOLVED, "req", "res", 2),
                alerts(), false);
        assertEquals(0, agent(engine, AgentKind.CODEX_CLI).permissionPendingCount());
    }

    @Test
    void permissionOnOneTypeLeavesOtherTypesExecuting()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock,
                EngineConfig.defaults());
        engine.ingest(event("codex-1", "a", EventKind.PERMISSION_REQUEST, "req", "perm", 1),
                alerts(), false);
        engine.ingest(TestFixtures.event(AgentKind.OPENCODE, "oc-1", "b",
                EventKind.EXECUTION_STARTED, null, "exec-oc", "d-oc", BASE.plusSeconds(2), 2L,
                "model", "project", "执行"), alerts(), false);

        AgentSnapshot openCode = agent(engine, AgentKind.OPENCODE);
        assertEquals(1, openCode.runningCount());
        assertEquals(0, openCode.permissionPendingCount());
        assertEquals("OpenCode 执行中 1", openCode.countText());
    }

    @Test
    void snapshotCarriesBothCountsIntoTheRendererRow()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock,
                EngineConfig.defaults());
        engine.ingest(event("codex-1", "a", EventKind.EXECUTION_STARTED, null, "exec", 1),
                alerts(), false);
        engine.ingest(event("codex-1", "b", EventKind.PERMISSION_REQUEST, "req", "perm", 2),
                alerts(), false);
        List<AgentSnapshot> agents = engine.agentSnapshots();
        assertEquals(1, agents.size());
        assertEquals(1, agents.get(0).runningCount());
        assertEquals(1, agents.get(0).permissionPendingCount());
    }
}
