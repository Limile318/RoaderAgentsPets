package com.roaderagent.core;

import com.roaderagent.core.alert.AlertSettings;
import com.roaderagent.core.domain.AccessState;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.ConnectionState;
import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.DiscoveryInfo;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.Freshness;
import com.roaderagent.core.domain.ModelInfo;
import com.roaderagent.core.domain.ProcessState;
import com.roaderagent.core.domain.SessionActivity;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.domain.TaskOutcome;
import com.roaderagent.core.engine.EngineConfig;
import com.roaderagent.core.engine.IngestResult;
import com.roaderagent.core.engine.SessionEngine;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.render.AnimationSpec;
import com.roaderagent.core.render.RendererStateResolver;
import com.roaderagent.core.render.RendererVisualState;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.store.InMemoryStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Discovery-only registration, quiet snapshots, reconciliation and the animation boundary.
 */
class DiscoveryAndSnapshotTest
{
    private static final Instant BASE = Instant.parse("2026-11-30T08:00:00Z");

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

    private AlertSettings alertSettings()
    {
        AppSettings settings = AppSettings.defaults();
        settings.suppressInFullscreen = false;
        return AlertSettings.from(settings);
    }

    private SessionEngine engine(MutableClock clock)
    {
        InMemoryStore store = new InMemoryStore();
        store.initialize();
        return new SessionEngine(store, clock, new EngineConfig(50, 1000, 120, 15, 500));
    }

    @Test
    void sessionStartedIsRegistrationOnlyNotRunning()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = engine(clock);
        engine.ingest(TestFixtures.event(AgentKind.CODEX_CLI, "conn", "session",
                EventKind.SESSION_STARTED, null, "e1", "d1", null, null, "gpt-5",
                "demo", "会话开始"), alertSettings(), false);
        SessionSnapshot snapshot = engine.snapshot(
                new SessionKey(AgentKind.CODEX_CLI, "conn", "session"));
        assertEquals(SessionActivity.UNKNOWN, snapshot.activity());
        assertEquals(ConnectionState.CONNECTED, snapshot.connection());
        assertEquals(AccessState.ACTIVE, snapshot.discovery().accessState);
        assertEquals(Freshness.FRESH, snapshot.discovery().freshness);
    }

    @Test
    void restoredRegistrationKeepsActivityUnknownAndFreshnessCanAge()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = engine(clock);
        SessionKey key = new SessionKey(AgentKind.CODEX_CLI, "conn", "session");
        DiscoveryInfo info = new DiscoveryInfo();
        info.processState = ProcessState.VERIFIED;
        info.accessState = AccessState.ACTIVE;
        info.pid = 4242L;
        info.processStartedAt = BASE;
        engine.registerDiscovered(key, "demo", "C:\\work\\demo", info, BASE);
        SessionSnapshot snapshot = engine.snapshot(key);
        assertEquals(SessionActivity.UNKNOWN, snapshot.activity());
        assertNull(snapshot.lastActivityAt());
        assertEquals(ProcessState.VERIFIED, snapshot.discovery().processState);
        clock.advanceSeconds(240);
        engine.refreshFreshness(clock.instant());
        assertEquals(Freshness.AGING, engine.snapshot(key).discovery().freshness);
        clock.advanceSeconds(3600);
        engine.refreshFreshness(clock.instant());
        assertEquals(Freshness.STALE, engine.snapshot(key).discovery().freshness);
        assertEquals(ConnectionState.STALE, engine.snapshot(key).connection());
    }

    @Test
    void quietSnapshotCreatesPendingWithoutBubble()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = engine(clock);
        IngestResult result = engine.ingest(TestFixtures.event(AgentKind.OPENCODE, "conn", "ses_1",
                EventKind.PERMISSION_REQUEST, "req_1", "snapshot|req_1|1", "d1", BASE, null,
                null, "demo", "权限请求"), alertSettings(), false, true);
        assertNull(result.alert());
        SessionSnapshot snapshot = engine.snapshot(new SessionKey(AgentKind.OPENCODE, "conn", "ses_1"));
        assertEquals(1, snapshot.activePendingCount());
    }

    @Test
    void completeSnapshotReconcilesOnlyRequestsWithNativeIds()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = engine(clock);
        SessionKey key = new SessionKey(AgentKind.OPENCODE, "conn", "ses_1");
        engine.ingest(TestFixtures.event(AgentKind.OPENCODE, "conn", "ses_1",
                EventKind.PERMISSION_REQUEST, "req_1", "e1", "d1", BASE, null, null, "demo",
                "权限请求"), alertSettings(), false, true);
        engine.ingest(TestFixtures.event(AgentKind.OPENCODE, "conn", "ses_1",
                EventKind.USER_QUESTION, null, "e2", "d2", BASE, null, null, "demo",
                "等待回答"), alertSettings(), false, true);
        int resolved = engine.reconcilePendings(key, Set.of(), clock.instant());
        assertEquals(1, resolved);
        SessionSnapshot snapshot = engine.snapshot(key);
        assertEquals(1, snapshot.activePendingCount());
        assertTrue(snapshot.pendings().stream().anyMatch(pending ->
                pending.getStatus() == com.roaderagent.core.domain.PendingStatus.RESOLVED
                        && "req_1".equals(pending.getRequestId())));
        assertTrue(snapshot.pendings().stream().anyMatch(pending ->
                pending.getStatus() == com.roaderagent.core.domain.PendingStatus.ACTIVE
                        && pending.getRequestId() == null));
    }

    @Test
    void sourceUnavailableKeepsLastTrustedTimeAndDowngradesRequests()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = engine(clock);
        engine.ingest(TestFixtures.event(AgentKind.OPENCODE, "conn", "ses_1",
                EventKind.PERMISSION_REQUEST, "req_1", "e1", "d1", BASE, null, null, "demo",
                "权限请求"), alertSettings(), false, true);
        clock.advanceSeconds(30);
        engine.markSourceUnavailable("conn", "来源断开", clock.instant());
        SessionSnapshot snapshot = engine.snapshot(new SessionKey(AgentKind.OPENCODE, "conn", "ses_1"));
        assertEquals(ConnectionState.DISCONNECTED, snapshot.connection());
        assertEquals(AccessState.SOURCE_UNAVAILABLE, snapshot.discovery().accessState);
        assertEquals(Freshness.STALE, snapshot.discovery().freshness);
        assertEquals(0, snapshot.activePendingCount());
        assertEquals(1, snapshot.unverifiedPendingCount());
        assertTrue(snapshot.discovery().lastTrustedAt.isBefore(clock.instant()));
    }

    @Test
    void authoritativeSnapshotUpdatesModelAndContextWithoutAlert()
    {
        MutableClock clock = new MutableClock();
        SessionEngine engine = engine(clock);
        SessionKey key = new SessionKey(AgentKind.OPENCODE, "conn", "ses_1");
        ContextInfo context = new ContextInfo(null, null, null, 1200L, "tokens",
                "OpenCode", BASE, "累计 token");
        engine.applySourceSnapshot(key, "demo", "C:\\work\\demo",
                new ModelInfo("provider/model", "OpenCode", BASE, "快照"), context,
                List.of(), SessionActivity.RUNNING, null, null, new DiscoveryInfo(), BASE);
        SessionSnapshot snapshot = engine.snapshot(key);
        assertEquals("provider/model", snapshot.model().modelId());
        assertEquals(1200L, snapshot.context().cumulativeTokens());
        assertEquals(SessionActivity.RUNNING, snapshot.activity());
        assertEquals(0, snapshot.activePendingCount());
    }

    @Test
    void staticPreviewNeverClaimsAnimationCapability() throws Exception
    {
        ModelEntry entry = new ModelEntry();
        entry.loadable = true;
        entry.skeletonFile = "C:\\models\\demo.skel";
        entry.atlasFiles = List.of("C:\\models\\demo.atlas");
        entry.previewImage = java.nio.file.Files.createTempFile("ark-preview", ".png").toString();
        RendererVisualState visual = new RendererStateResolver().resolve(
                List.of(), entry, true, BASE);
        AnimationSpec animation = visual.animation();
        assertTrue(animation != null);
        assertFalse(animation.runtimeAvailable());
        assertTrue(animation.note().contains("Spine 3.8"));
    }
}
