package com.roaderagent.core;

import com.roaderagent.core.alert.ThresholdMonitor;
import com.roaderagent.core.alert.ThresholdSettings;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.ConnectionState;
import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.ModelInfo;
import com.roaderagent.core.domain.QuotaWindow;
import com.roaderagent.core.domain.SessionActivity;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.domain.TaskOutcome;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Threshold baseline, crossing, re-arm and dedup behavior for context and quota metrics.
 */
class ThresholdMonitorTest
{
    private static final Instant NOW = Instant.parse("2026-11-30T08:00:00Z");
    private static final ThresholdSettings SETTINGS = new ThresholdSettings(true, 80, true, 80);

    private SessionSnapshot snapshot(double contextPercent, QuotaWindow quota)
    {
        SessionKey key = new SessionKey(AgentKind.OPENCODE, "conn", "session");
        ContextInfo context = new ContextInfo(null, null, contextPercent, null, "%", "来源",
                NOW, null);
        return new SessionSnapshot(key, "demo", "C:\\work\\demo", SessionActivity.RUNNING,
                TaskOutcome.UNKNOWN, null, ConnectionState.CONNECTED, NOW, null, NOW, NOW,
                ModelInfo.unknown("x"), context, quota == null ? List.of() : List.of(quota),
                List.of(), List.of(), 0, 0, new com.roaderagent.core.domain.DiscoveryInfo());
    }

    private QuotaWindow quota(double used, Instant reset)
    {
        return new QuotaWindow("acct-1", "账户", "five-hour", "5 小时", used, 100.0, null,
                "%", reset, NOW, "来源", null, false);
    }

    @Test
    void contextFirstSnapshotOnlyEstablishesBaseline()
    {
        ThresholdMonitor monitor = new ThresholdMonitor();
        ThresholdMonitor.ThresholdReport report = monitor.evaluate(
                List.of(snapshot(90, null)), SETTINGS, NOW);
        assertTrue(report.hits().isEmpty(), "an already-high first value must not fire");
    }

    @Test
    void contextFiresOnCrossingAndRearmsBelowThreshold()
    {
        ThresholdMonitor monitor = new ThresholdMonitor();
        monitor.evaluate(List.of(snapshot(50, null)), SETTINGS, NOW);
        ThresholdMonitor.ThresholdReport hit = monitor.evaluate(
                List.of(snapshot(85, null)), SETTINGS, NOW.plusSeconds(5));
        assertEquals(1, hit.hits().size());
        assertTrue(hit.hits().get(0).context());
        assertTrue(hit.hits().get(0).summary().contains("80%"));

        ThresholdMonitor.ThresholdReport duplicate = monitor.evaluate(
                List.of(snapshot(86, null)), SETTINGS, NOW.plusSeconds(10));
        assertTrue(duplicate.hits().isEmpty(), "the same threshold must not repeat while above");

        monitor.evaluate(List.of(snapshot(40, null)), SETTINGS, NOW.plusSeconds(20));
        ThresholdMonitor.ThresholdReport again = monitor.evaluate(
                List.of(snapshot(81, null)), SETTINGS, NOW.plusSeconds(30));
        assertEquals(1, again.hits().size());
    }

    @Test
    void quotaFiresOncePerAccountWindowAndThreshold()
    {
        ThresholdMonitor monitor = new ThresholdMonitor();
        Instant reset = NOW.plusSeconds(3600);
        monitor.evaluate(List.of(snapshot(10, quota(50, reset))), SETTINGS, NOW);
        ThresholdMonitor.ThresholdReport hit = monitor.evaluate(
                List.of(snapshot(10, quota(85, reset))), SETTINGS, NOW.plusSeconds(5));
        assertEquals(1, hit.hits().size());
        assertFalse(hit.hits().get(0).context());
        ThresholdMonitor.ThresholdReport duplicate = monitor.evaluate(
                List.of(snapshot(10, quota(90, reset))), SETTINGS, NOW.plusSeconds(10));
        assertTrue(duplicate.hits().isEmpty(), "same account/window/threshold fires at most once");
    }

    @Test
    void quotaNeedsFirstBaselineAndMissingAccountIsExplained()
    {
        ThresholdMonitor monitor = new ThresholdMonitor();
        Instant reset = NOW.plusSeconds(3600);
        ThresholdMonitor.ThresholdReport first = monitor.evaluate(
                List.of(snapshot(10, quota(90, reset))), SETTINGS, NOW);
        assertTrue(first.hits().isEmpty(), "an already-high first quota snapshot is baseline only");

        QuotaWindow unknownAccount = new QuotaWindow(null, null, "five-hour", "5 小时",
                90.0, 100.0, null, "%", reset, NOW, "来源", null, false);
        ThresholdMonitor.ThresholdReport missing = monitor.evaluate(
                List.of(snapshot(10, unknownAccount)), SETTINGS, NOW.plusSeconds(5));
        assertTrue(missing.hits().isEmpty());
        assertTrue(missing.notes().stream().anyMatch(note -> note.contains("账户")));
    }

    @Test
    void persistedQuotaDedupSurvivesRestart()
    {
        Instant reset = NOW.plusSeconds(3600);
        ThresholdMonitor firstRun = new ThresholdMonitor();
        firstRun.evaluate(List.of(snapshot(10, quota(50, reset))), SETTINGS, NOW);
        assertEquals(1, firstRun.evaluate(
                List.of(snapshot(10, quota(90, reset))), SETTINGS, NOW.plusSeconds(5))
                .hits().size());
        List<String> persisted = firstRun.quotaFiredKeys();

        ThresholdMonitor restarted = new ThresholdMonitor();
        restarted.seedQuotaFired(persisted);
        restarted.evaluate(List.of(snapshot(10, quota(50, reset))), SETTINGS, NOW.plusSeconds(60));
        ThresholdMonitor.ThresholdReport afterRestart = restarted.evaluate(
                List.of(snapshot(10, quota(90, reset))), SETTINGS, NOW.plusSeconds(70));
        assertTrue(afterRestart.hits().isEmpty(), "persisted quota dedup must survive a restart");
    }

    @Test
    void unknownContextValueNeverFires()
    {
        ThresholdMonitor monitor = new ThresholdMonitor();
        SessionKey key = new SessionKey(AgentKind.OPENCODE, "conn", "session");
        SessionSnapshot unknown = new SessionSnapshot(key, "demo", "C:\\work\\demo",
                SessionActivity.RUNNING, TaskOutcome.UNKNOWN, null, ConnectionState.CONNECTED,
                NOW, null, NOW, NOW, ModelInfo.unknown("x"), ContextInfo.unknown("未提供"),
                List.of(), List.of(), List.of(), 0, 0,
                new com.roaderagent.core.domain.DiscoveryInfo());
        assertTrue(monitor.evaluate(List.of(unknown), SETTINGS, NOW).hits().isEmpty());
        assertTrue(monitor.evaluate(List.of(unknown), SETTINGS, NOW.plusSeconds(5))
                .hits().isEmpty());
    }
}
