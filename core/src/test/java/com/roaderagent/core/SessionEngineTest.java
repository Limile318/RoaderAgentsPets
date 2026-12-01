package com.roaderagent.core;

import com.roaderagent.core.alert.AlertPriority;
import com.roaderagent.core.alert.AlertSettings;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.ConnectionState;
import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.domain.PendingRecord;
import com.roaderagent.core.domain.PendingStatus;
import com.roaderagent.core.domain.QuotaWindow;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.domain.TaskOutcome;
import com.roaderagent.core.engine.EngineConfig;
import com.roaderagent.core.engine.IngestResult;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Session semantics: isolation, dedup, pending lifecycle, late events, restart and metrics.
 */
class SessionEngineTest
{
    private static final Instant BASE = Instant.parse("2026-11-29T10:00:00Z");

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

    private AlertSettings settings(boolean dnd, boolean permissionInDnd)
    {
        AppSettings app = AppSettings.defaults();
        app.dndEnabled = dnd;
        app.allowPermissionInDnd = permissionInDnd;
        app.suppressInFullscreen = false;
        return AlertSettings.from(app);
    }

    @Test
    void parallelSessionsStayIsolatedEvenWithSameProjectName()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        InboundEvent alpha = TestFixtures.event(AgentKind.CLAUDE_CODE, "conn-a", "session-alpha",
                EventKind.PERMISSION_REQUEST, "req-a", "evt-a", "dlv-a", BASE, 1L, "claude-a",
                "same-project", "工具权限请求：Bash");
        InboundEvent beta = TestFixtures.event(AgentKind.CODEX_CLI, "conn-b", "session-beta",
                EventKind.PROGRESS, null, "evt-b", "dlv-b", BASE, 1L, "gpt-b",
                "same-project", "工具完成：Edit");
        engine.ingest(alpha, settings(false, false), false);
        engine.ingest(beta, settings(false, false), false);

        List<SessionSnapshot> snapshots = engine.snapshotAll();
        assertEquals(2, snapshots.size());
        SessionSnapshot alphaView = snapshots.stream()
                .filter(view -> view.key().nativeSessionId().equals("session-alpha")).findFirst().orElseThrow();
        SessionSnapshot betaView = snapshots.stream()
                .filter(view -> view.key().nativeSessionId().equals("session-beta")).findFirst().orElseThrow();
        assertEquals(1, alphaView.activePendingCount());
        assertEquals(0, betaView.activePendingCount());
        assertEquals("claude-a", alphaView.model().modelId());
        assertEquals("gpt-b", betaView.model().modelId());
        assertEquals(1, alphaView.recentEvents().size());
        assertEquals(1, betaView.recentEvents().size());
        assertTrue(alphaView.recentEvents().get(0).summary().contains("Bash"));
        assertFalse(betaView.recentEvents().get(0).summary().contains("Bash"));
    }

    @Test
    void duplicateDeliveryKeepsOneEventAndOnePending()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        InboundEvent permission = TestFixtures.event(AgentKind.CLAUDE_CODE, "conn", "session",
                EventKind.PERMISSION_REQUEST, "req-1", "evt-1", "dlv-1", BASE, 1L,
                "model", "project", "工具权限请求：Bash");
        IngestResult first = engine.ingest(permission, settings(false, false), false);
        IngestResult second = engine.ingest(permission, settings(false, false), false);
        assertEquals(IngestResult.Status.ACCEPTED, first.status());
        assertEquals(IngestResult.Status.DUPLICATE, second.status());
        assertNull(second.alert());
        SessionSnapshot snapshot = engine.snapshotAll().get(0);
        assertEquals(1, snapshot.recentEvents().size());
        assertEquals(1, snapshot.activePendingCount());
    }

    @Test
    void missingRequestIdDoesNotMergeSimilarRequestsButSameDeliveryRetryDoes()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        InboundEvent first = TestFixtures.event(AgentKind.CODEX_CLI, "conn", "session",
                EventKind.PERMISSION_REQUEST, null, null, "dlv-1", BASE, 1L,
                "model", "project", "工具权限请求：Bash");
        InboundEvent second = TestFixtures.event(AgentKind.CODEX_CLI, "conn", "session",
                EventKind.PERMISSION_REQUEST, null, null, "dlv-2", BASE.plusSeconds(1), 2L,
                "model", "project", "工具权限请求：Bash");
        engine.ingest(first, settings(false, false), false);
        engine.ingest(second, settings(false, false), false);
        IngestResult retry = engine.ingest(first, settings(false, false), false);
        assertEquals(IngestResult.Status.DUPLICATE, retry.status());
        assertEquals(2, engine.snapshotAll().get(0).activePendingCount());
    }

    @Test
    void stopDoesNotResolvePermissionOrClaimTaskSuccess()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        engine.ingest(TestFixtures.event(AgentKind.CLAUDE_CODE, "conn", "session",
                EventKind.PERMISSION_REQUEST, "req-1", "evt-1", "dlv-1", BASE, 1L,
                "model", "project", "工具权限请求：Bash"), settings(false, false), false);
        clock.advanceSeconds(2);
        IngestResult stop = engine.ingest(TestFixtures.event(AgentKind.CLAUDE_CODE, "conn", "session",
                EventKind.TURN_STOPPED, null, "evt-2", "dlv-2", BASE.plusSeconds(2), 2L,
                "model", "project", "本轮结束"), settings(false, false), false);
        assertEquals(IngestResult.Status.ACCEPTED, stop.status());
        SessionSnapshot snapshot = engine.snapshotAll().get(0);
        assertEquals(1, snapshot.activePendingCount(), "Stop must not resolve a permission request");
        assertEquals(PendingStatus.ACTIVE, snapshot.pendings().get(0).getStatus());
        assertEquals(TaskOutcome.TURN_ENDED, snapshot.outcome());
        assertFalse(snapshot.outcome() == TaskOutcome.COMPLETED_BY_SOURCE);
        assertNotNull(stop.alert());
    }

    @Test
    void sourceResolutionAndTaskCompletionRemainDistinct()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        engine.ingest(TestFixtures.event(AgentKind.CLAUDE_CODE, "conn", "session",
                EventKind.PERMISSION_REQUEST, "req-1", "evt-1", "dlv-1", BASE, 1L,
                "model", "project", "工具权限请求：Bash"), settings(false, false), false);
        InboundEvent resolved = new InboundEvent(1, AgentKind.CLAUDE_CODE, "conn", "session",
                EventKind.REQUEST_RESOLVED, "evt-2", "req-1", "dlv-2", BASE.plusSeconds(2), 2L,
                null, "model", "project", "C:\\work\\project", "来源已处理", null, null, null,
                "approved", null, List.of());
        engine.ingest(resolved, settings(false, false), false);
        SessionSnapshot afterResolve = engine.snapshotAll().get(0);
        assertEquals(PendingStatus.RESOLVED, afterResolve.pendings().get(0).getStatus());
        assertEquals(0, afterResolve.activePendingCount());

        engine.ingest(TestFixtures.event(AgentKind.CLAUDE_CODE, "conn", "session",
                EventKind.TASK_COMPLETED, null, "task:t1", "dlv-3", BASE.plusSeconds(3), 3L,
                "model", "project", "来源标记任务完成"), settings(false, false), false);
        SessionSnapshot completed = engine.snapshotAll().get(0);
        assertEquals(TaskOutcome.COMPLETED_BY_SOURCE, completed.outcome());
    }

    @Test
    void lateEventIsHistoryOnlyAndDoesNotResurrectClosedRequest()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        engine.ingest(TestFixtures.event(AgentKind.CODEX_CLI, "conn", "session",
                EventKind.PERMISSION_REQUEST, "req-1", "evt-1", "dlv-1", BASE.plusSeconds(10), 10L,
                "model-new", "project", "工具权限请求：Bash"), settings(false, false), false);
        InboundEvent resolved = new InboundEvent(1, AgentKind.CODEX_CLI, "conn", "session",
                EventKind.REQUEST_RESOLVED, "evt-2", "req-1", "dlv-2", BASE.plusSeconds(11), 11L,
                null, "model-new", "project", "C:\\work\\project", "来源已处理", null, null, null,
                "approved", null, List.of());
        engine.ingest(resolved, settings(false, false), false);

        InboundEvent late = TestFixtures.event(AgentKind.CODEX_CLI, "conn", "session",
                EventKind.PERMISSION_REQUEST, "req-1", "evt-late", "dlv-late", BASE.plusSeconds(1), 1L,
                "model-old", "project", "迟到的权限请求");
        IngestResult lateResult = engine.ingest(late, settings(false, false), false);
        assertEquals(IngestResult.Status.LATE, lateResult.status());
        SessionSnapshot snapshot = engine.snapshotAll().get(0);
        assertEquals(PendingStatus.RESOLVED, snapshot.pendings().get(0).getStatus());
        assertEquals("model-new", snapshot.model().modelId(), "late metric must not overwrite newer value");
        assertTrue(snapshot.recentEvents().stream().anyMatch(event -> event.late()));
    }

    @Test
    void restartDowngradesPendingAndDoesNotReplayItAsNew()
    {
        MutableClock clock = new MutableClock();
        InMemoryStore store = new InMemoryStore();
        SessionEngine first = new SessionEngine(store, clock, EngineConfig.defaults());
        InboundEvent permission = TestFixtures.event(AgentKind.CLAUDE_CODE, "conn", "session",
                EventKind.PERMISSION_REQUEST, null, "evt-1", "dlv-1", BASE, 1L,
                "model", "project", "工具权限请求：Bash");
        first.ingest(permission, settings(false, false), false);

        SessionEngine second = new SessionEngine(store, clock, EngineConfig.defaults());
        SessionSnapshot restored = second.snapshotAll().get(0);
        assertEquals(1, restored.pendings().size());
        assertEquals(PendingStatus.UNVERIFIED, restored.pendings().get(0).getStatus());
        assertEquals(0, restored.activePendingCount());
        assertEquals(1, restored.unverifiedPendingCount());
        assertEquals(ConnectionState.STALE, restored.connection());

        IngestResult replay = second.ingest(permission, settings(false, false), false);
        assertEquals(IngestResult.Status.DUPLICATE, replay.status());
        assertNull(replay.alert());
    }

    @Test
    void dndSuppressesBubblesButKeepsBadgeAndDoesNotReplayBacklog()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        IngestResult permission = engine.ingest(TestFixtures.event(AgentKind.CLAUDE_CODE, "conn", "session",
                EventKind.PERMISSION_REQUEST, "req-1", "evt-1", "dlv-1", BASE, 1L,
                "model", "project", "工具权限请求：Bash"), settings(true, false), false);
        assertTrue(permission.alert() != null);
        assertFalse(permission.alert().bubbleAllowed());
        assertEquals(1, engine.snapshotAll().get(0).activePendingCount());

        clock.advanceSeconds(1);
        IngestResult stop = engine.ingest(TestFixtures.event(AgentKind.CLAUDE_CODE, "conn", "session",
                EventKind.TURN_STOPPED, null, "evt-2", "dlv-2", BASE.plusSeconds(1), 2L,
                "model", "project", "本轮结束"), settings(true, false), false);
        assertFalse(stop.alert().bubbleAllowed());

        clock.advanceSeconds(1);
        IngestResult allowed = engine.ingest(TestFixtures.event(AgentKind.CLAUDE_CODE, "conn", "session",
                EventKind.PERMISSION_REQUEST, "req-2", "evt-3", "dlv-3", BASE.plusSeconds(2), 3L,
                "model", "project", "工具权限请求：Edit"), settings(true, true), false);
        assertTrue(allowed.alert().bubbleAllowed());
        assertEquals(AlertPriority.HIGH, allowed.alert().priority());
    }

    @Test
    void missingMetricsAreUnknownAndQuotaIsNotSummedAcrossSessions()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        InboundEvent modelOnly = TestFixtures.event(AgentKind.CODEX_CLI, "conn", "a",
                EventKind.SESSION_STARTED, null, "e-a", "d-a", BASE, 1L, "gpt-5",
                "project-a", "会话开始");
        engine.ingest(modelOnly, settings(false, false), false);
        SessionSnapshot view = engine.snapshotAll().stream()
                .filter(snapshot -> snapshot.key().nativeSessionId().equals("a"))
                .findFirst().orElseThrow();
        assertEquals("gpt-5", view.model().modelId());
        assertTrue(view.context().percentage().isEmpty());
        assertEquals("未提供", view.context().displayText());

        InboundEvent cumulative = TestFixtures.eventWithMetrics(AgentKind.CODEX_CLI, "conn", "a",
                EventKind.USAGE_SNAPSHOT, "d-a2", "gpt-5",
                new ContextInfo(null, null, null, 5000L, "tokens", "test", BASE, "累计值独立"),
                List.of());
        engine.ingest(cumulative, settings(false, false), false);
        SessionSnapshot cumulativeView = engine.snapshotAll().stream()
                .filter(snapshot -> snapshot.key().nativeSessionId().equals("a"))
                .findFirst().orElseThrow();
        assertTrue(cumulativeView.context().displayText().contains("累计"));
        assertTrue(cumulativeView.context().percentage().isEmpty());

        QuotaWindow shared = new QuotaWindow("acct-1", "account", "5h", "5 小时",
                10.0, 100.0, null, "%", null, BASE, "test", null, false);
        engine.ingest(TestFixtures.eventWithMetrics(AgentKind.CLAUDE_CODE, "conn", "b",
                EventKind.USAGE_SNAPSHOT, "d-b", "claude", null, List.of(shared)),
                settings(false, false), false);
        engine.ingest(TestFixtures.eventWithMetrics(AgentKind.CLAUDE_CODE, "conn", "c",
                EventKind.USAGE_SNAPSHOT, "d-c", "claude", null, List.of(shared)),
                settings(false, false), false);
        List<SessionSnapshot> snapshots = engine.snapshotAll();
        assertTrue(snapshots.stream().filter(view2 -> view2.key().nativeSessionId().equals("b"))
                .findFirst().orElseThrow().quotas().get(0).shared());
        assertTrue(snapshots.stream().filter(view2 -> view2.key().nativeSessionId().equals("c"))
                .findFirst().orElseThrow().quotas().get(0).shared());
        assertEquals(10.0, snapshots.stream().filter(view2 -> view2.key().nativeSessionId().equals("b"))
                .findFirst().orElseThrow().quotas().get(0).used());
    }

    @Test
    void explicitDisconnectDowngradesPendingWithoutClaimingOutcome()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        engine.ingest(TestFixtures.event(AgentKind.CODEX_CLI, "conn", "session",
                EventKind.PERMISSION_REQUEST, "req-1", "e1", "d1", BASE, 1L,
                "m", "p", "工具权限请求：Bash"), settings(false, false), false);
        engine.ingest(TestFixtures.event(AgentKind.CODEX_CLI, "conn", "session",
                EventKind.CONNECTION_LOST, null, "e2", "d2", BASE.plusSeconds(2), 2L,
                "m", "p", "来源断开"), settings(false, false), false);
        SessionSnapshot view = engine.snapshotAll().get(0);
        assertEquals(ConnectionState.DISCONNECTED, view.connection());
        assertEquals(PendingStatus.UNVERIFIED, view.pendings().get(0).getStatus());
        assertEquals(TaskOutcome.UNKNOWN, view.outcome());
        assertEquals(0, view.activePendingCount());
    }

    @Test
    void readAndCollapseDoNotResolveRequest()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = new SessionEngine(new InMemoryStore(), clock, EngineConfig.defaults());
        engine.ingest(TestFixtures.event(AgentKind.CLAUDE_CODE, "conn", "session",
                EventKind.PERMISSION_REQUEST, "req-1", "e1", "d1", BASE, 1L,
                "m", "p", "工具权限请求：Bash"), settings(false, false), false);
        String key = engine.snapshotAll().get(0).pendings().get(0).getRequestKey();
        engine.markRead(key);
        engine.setBubbleCollapsed(key, true);
        PendingRecord pending = engine.snapshotAll().get(0).pendings().get(0);
        assertTrue(pending.isRead());
        assertTrue(pending.isBubbleCollapsed());
        assertEquals(PendingStatus.ACTIVE, pending.getStatus());
        assertEquals(1, engine.snapshotAll().get(0).activePendingCount());
    }
}
