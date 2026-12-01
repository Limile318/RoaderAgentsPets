package com.roaderagent.core;

import com.roaderagent.core.alert.AlertSettings;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.AgentSnapshot;
import com.roaderagent.core.domain.AgentStatus;
import com.roaderagent.core.domain.ConnectionState;
import com.roaderagent.core.domain.DiscoveryInfo;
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
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v3.0 P0-01/P0-03: Agent-level aggregation, trusted execution counts, waiting exclusion,
 * source-scoped revocation and restart behavior.
 */
class AgentAggregationTest
{
    private static final Instant BASE = Instant.parse("2026-11-30T10:00:00Z");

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

    private InboundEvent execution(AgentKind agent, String connector, String session, long sequence)
    {
        return TestFixtures.event(agent, connector, session, EventKind.EXECUTION_STARTED, null,
                "exec-" + connector + "-" + session + "-" + sequence, "d-" + sequence,
                BASE.plusSeconds(sequence), sequence, "model", "project", "执行开始");
    }

    private AgentSnapshot agent(SessionEngine engine, AgentKind kind)
    {
        return engine.agentSnapshots().stream()
                .filter(agent -> agent.agent() == kind)
                .findFirst().orElse(null);
    }

    @Test
    void parallelAgentsProduceOneRowPerTypeWithDistinctSessionCounts()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        engine.ingest(execution(AgentKind.CODEX_CLI, "codex-1", "a", 1), alerts(), false);
        engine.ingest(execution(AgentKind.CODEX_CLI, "codex-1", "b", 2), alerts(), false);
        engine.ingest(execution(AgentKind.OPENCODE, "oc-1", "c", 3), alerts(), false);

        List<AgentSnapshot> agents = engine.agentSnapshots();
        assertEquals(2, agents.size());
        assertEquals(AgentKind.CODEX_CLI, agents.get(0).agent());
        assertEquals(2, agents.get(0).runningCount());
        assertEquals("Codex 执行中 2", agents.get(0).countText());
        assertEquals(AgentKind.OPENCODE, agents.get(1).agent());
        assertEquals(1, agents.get(1).runningCount());
        assertEquals("OpenCode 执行中 1", agents.get(1).countText());
    }

    @Test
    void duplicateDeliveryDiscoveryAndProgressDoNotAddCounts()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        InboundEvent first = execution(AgentKind.CODEX_CLI, "codex-1", "a", 1);
        engine.ingest(first, alerts(), false);
        engine.ingest(first, alerts(), false);
        engine.ingest(TestFixtures.event(AgentKind.CODEX_CLI, "codex-1", "a",
                EventKind.PROGRESS, null, "p-1", "p-d", BASE.plusSeconds(2), 2L,
                "model", "project", "工具完成"), alerts(), false);
        engine.ingest(TestFixtures.event(AgentKind.CODEX_CLI, "codex-1", "a",
                EventKind.SESSION_STARTED, null, "s-1", "s-d", BASE.plusSeconds(3), 3L,
                "model", "project", "会话开始"), alerts(), false);

        assertEquals(1, agent(engine, AgentKind.CODEX_CLI).runningCount());
        assertEquals(1, engine.agentSnapshots().size());
    }

    @Test
    void sameNativeIdFromIndependentSourcesIsNotMerged()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        engine.ingest(execution(AgentKind.CODEX_CLI, "codex-a", "same-id", 1), alerts(), false);
        engine.ingest(execution(AgentKind.CODEX_CLI, "codex-b", "same-id", 2), alerts(), false);
        assertEquals(2, agent(engine, AgentKind.CODEX_CLI).runningCount());
    }

    @Test
    void waitingRemovesOnlyThatSessionAndResolutionDoesNotRestoreIt()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        engine.ingest(execution(AgentKind.CODEX_CLI, "codex-1", "a", 1), alerts(), false);
        engine.ingest(execution(AgentKind.CODEX_CLI, "codex-1", "b", 2), alerts(), false);
        engine.ingest(TestFixtures.event(AgentKind.CODEX_CLI, "codex-1", "a",
                EventKind.PERMISSION_REQUEST, "req-1", "perm-1", "perm-d", BASE.plusSeconds(3),
                3L, "model", "project", "工具权限请求：Bash"), alerts(), false);

        AgentSnapshot waiting = agent(engine, AgentKind.CODEX_CLI);
        assertEquals(1, waiting.runningCount());
        assertTrue(waiting.hasPending());
        assertEquals(AgentStatus.EXECUTING, waiting.status());

        String requestKey = engine.snapshot(new SessionKey(AgentKind.CODEX_CLI, "codex-1", "a"))
                .pendings().get(0).getRequestKey();
        engine.markRead(requestKey);
        engine.setBubbleCollapsed(requestKey, true);
        assertEquals(1, agent(engine, AgentKind.CODEX_CLI).runningCount(),
                "read/collapse must not remove the waiting exclusion");

        engine.ingest(TestFixtures.event(AgentKind.CODEX_CLI, "codex-1", "a",
                EventKind.REQUEST_RESOLVED, "req-1", "resolve-1", "resolve-d",
                BASE.plusSeconds(4), 4L, "model", "project", "请求已结束"), alerts(), false);
        assertEquals(1, agent(engine, AgentKind.CODEX_CLI).runningCount(),
                "resolution alone is not execution evidence");

        engine.ingest(execution(AgentKind.CODEX_CLI, "codex-1", "a", 5), alerts(), false);
        assertEquals(2, agent(engine, AgentKind.CODEX_CLI).runningCount(),
                "only a trusted resume signal restores the count");
    }

    @Test
    void turnEndAndTerminalFailureOnlyRemoveThatSession()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        engine.ingest(execution(AgentKind.OPENCODE, "oc-1", "a", 1), alerts(), false);
        engine.ingest(execution(AgentKind.OPENCODE, "oc-1", "b", 2), alerts(), false);
        engine.ingest(TestFixtures.event(AgentKind.OPENCODE, "oc-1", "a",
                EventKind.TURN_STOPPED, null, "stop-1", "stop-d", BASE.plusSeconds(3), 3L,
                "model", "project", "本轮结束"), alerts(), false);
        assertEquals(1, agent(engine, AgentKind.OPENCODE).runningCount());

        engine.ingest(TestFixtures.event(AgentKind.OPENCODE, "oc-1", "b",
                EventKind.EXECUTION_FAILED, null, "fail-1", "fail-d", BASE.plusSeconds(4), 4L,
                "model", "project", "执行失败"), alerts(), false);
        assertEquals(0, agent(engine, AgentKind.OPENCODE).runningCount());
        assertFalse(agent(engine, AgentKind.OPENCODE).counted());
        assertTrue(agent(engine, AgentKind.OPENCODE).countText() == null);
    }

    @Test
    void disconnectRevokesOnlyItsOwnContributionAndReconnectDoesNotRestoreHistory()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        engine.ingest(execution(AgentKind.CODEX_CLI, "source-a", "a", 1), alerts(), false);
        engine.ingest(execution(AgentKind.CODEX_CLI, "source-b", "b", 2), alerts(), false);
        assertEquals(2, agent(engine, AgentKind.CODEX_CLI).runningCount());

        engine.markSourceUnavailable("source-a", "来源断开", BASE.plusSeconds(5));
        assertEquals(1, agent(engine, AgentKind.CODEX_CLI).runningCount(),
                "an independent source keeps its own count");
        engine.recordSourcePresence(AgentKind.CODEX_CLI, BASE.plusSeconds(6));
        assertEquals(1, agent(engine, AgentKind.CODEX_CLI).runningCount(),
                "reconnect presence must not restore the revoked execution count");
    }

    @Test
    void restartRestoresHistoryButNotExecutionCounts()
    {
        MutableClock clock = new MutableClock();
        InMemoryStore store = new InMemoryStore();
        SessionEngine first = new SessionEngine(store, clock, EngineConfig.defaults());
        first.ingest(execution(AgentKind.CODEX_CLI, "codex-1", "a", 1), alerts(), false);
        assertEquals(1, agent(first, AgentKind.CODEX_CLI).runningCount());

        SessionEngine second = new SessionEngine(store, clock, EngineConfig.defaults());
        assertEquals(0, second.agentSnapshots().size(),
                "a restart leaves history, not a live Agent row");
        second.recordProcessPresence(Set.of(AgentKind.CODEX_CLI), clock.instant());
        AgentSnapshot restored = agent(second, AgentKind.CODEX_CLI);
        assertEquals(AgentStatus.UNCONFIRMED, restored.status());
        assertEquals(0, restored.runningCount(),
                "a verified process restores presence only, never the old execution count");
    }

    @Test
    void processOnlyPresenceIsUnconfirmedAndHistoryAloneIsAbsent()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        engine.recordProcessPresence(Set.of(AgentKind.OPENCODE), BASE);
        AgentSnapshot processOnly = agent(engine, AgentKind.OPENCODE);
        assertEquals(AgentStatus.UNCONFIRMED, processOnly.status());
        assertEquals(0, processOnly.runningCount());

        engine.recordProcessPresence(Set.of(), BASE.plusSeconds(1));
        clock.advanceSeconds(60);
        assertTrue(engine.agentSnapshots().isEmpty());
    }

    @Test
    void onlineSourceWithoutExecutionIsUnconfirmedAndPendingAloneIsNotACount()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        engine.recordSourcePresence(AgentKind.OPENCODE, BASE);
        assertEquals(AgentStatus.UNCONFIRMED, agent(engine, AgentKind.OPENCODE).status());
        assertEquals(0, agent(engine, AgentKind.OPENCODE).runningCount());

        engine.ingest(TestFixtures.event(AgentKind.OPENCODE, "oc-1", "s",
                EventKind.USER_QUESTION, "q-1", "q-1", "q-d", BASE.plusSeconds(1), 1L,
                "model", "project", "等待回答"), alerts(), false);
        AgentSnapshot pending = agent(engine, AgentKind.OPENCODE);
        assertEquals(AgentStatus.PENDING, pending.status());
        assertTrue(pending.hasPending());
        assertEquals(0, pending.runningCount());
        assertTrue(pending.countText() == null);
    }

    @Test
    void repeatedPermissionAfterResolutionAlertsAgain()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        String requestId = "codex|turn-1|Bash";
        InboundEvent first = TestFixtures.event(AgentKind.CODEX_CLI, "codex-1", "a",
                EventKind.PERMISSION_REQUEST, requestId, null, "perm-1", BASE, 1L,
                "model", "project", "工具权限请求：Bash");
        var firstResult = engine.ingest(first, alerts(), false);
        assertTrue(firstResult.alert() != null);
        assertTrue(firstResult.alert().bubbleAllowed());

        engine.ingest(TestFixtures.event(AgentKind.CODEX_CLI, "codex-1", "a",
                EventKind.REQUEST_RESOLVED, requestId, "resolved-1", "res-d", BASE.plusSeconds(2),
                2L, "model", "project", "请求已结束"), alerts(), false);

        clock.advanceSeconds(3);
        InboundEvent second = TestFixtures.event(AgentKind.CODEX_CLI, "codex-1", "a",
                EventKind.PERMISSION_REQUEST, requestId, null, "perm-2", BASE.plusSeconds(5), 3L,
                "model", "project", "工具权限请求：Bash");
        var secondResult = engine.ingest(second, alerts(), false);
        assertTrue(secondResult.alert() != null,
                "the same turn/tool asking again after resolution must alert again");
        assertTrue(secondResult.alert().bubbleAllowed());
        AgentSnapshot pending = agent(engine, AgentKind.CODEX_CLI);
        assertEquals(AgentStatus.PENDING, pending.status());
        assertTrue(pending.hasPending());
    }

    @Test
    void authoritativeIdleSourceWithNoSessionsIsIdleNotUnconfirmed()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        engine.recordSourcePresence(AgentKind.OPENCODE, BASE);
        engine.recordSourceIdle(AgentKind.OPENCODE, true);
        AgentSnapshot idle = agent(engine, AgentKind.OPENCODE);
        assertEquals(AgentStatus.IDLE, idle.status());
        assertEquals(0, idle.runningCount());

        engine.recordSourceIdle(AgentKind.OPENCODE, false);
        assertEquals(AgentStatus.UNCONFIRMED, agent(engine, AgentKind.OPENCODE).status());
    }

    @Test
    void authoritativeSnapshotWithoutExecutionSemanticsDoesNotCount()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        DiscoveryInfo info = new DiscoveryInfo();
        engine.applySourceSnapshot(new SessionKey(AgentKind.OPENCODE, "oc-1", "s"),
                "project", "C:\\work", null, null, List.of(), null, null, null, info, BASE);
        AgentSnapshot snapshot = agent(engine, AgentKind.OPENCODE);
        assertEquals(AgentStatus.UNCONFIRMED, snapshot.status());
        assertEquals(0, snapshot.runningCount());
        assertEquals(ConnectionState.CONNECTED,
                engine.snapshot(new SessionKey(AgentKind.OPENCODE, "oc-1", "s")).connection());
    }
}
