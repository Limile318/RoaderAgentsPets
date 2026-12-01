package com.roaderagent.core;

import com.roaderagent.core.alert.LatencyRecorder;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.ConnectionState;
import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.ModelInfo;
import com.roaderagent.core.domain.SessionActivity;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.domain.TaskOutcome;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.render.RendererPetState;
import com.roaderagent.core.render.RendererStateResolver;
import com.roaderagent.core.render.RendererVisualState;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Renderer degradation and local reminder latency bookkeeping.
 */
class RendererFallbackTest
{
    private SessionSnapshot snapshot(SessionActivity activity, int pending)
    {
        SessionKey key = new SessionKey(AgentKind.CLAUDE_CODE, "conn", "session");
        return new SessionSnapshot(key, "demo", "C:\\demo", activity, TaskOutcome.UNKNOWN, null,
                ConnectionState.CONNECTED, Instant.now(), null, Instant.now(), Instant.now(),
                ModelInfo.unknown("x"), ContextInfo.unknown("x"), List.of(), List.of(), List.of(),
                pending, 0, new com.roaderagent.core.domain.DiscoveryInfo());
    }

    @Test
    void unavailableRendererFallsBackToIconOnly()
    {
        RendererVisualState state = new RendererStateResolver().resolve(
                List.of(snapshot(SessionActivity.WAITING_FOR_USER, 2)), null, false, Instant.now());
        assertEquals(RendererPetState.ICON_ONLY, state.state());
        assertTrue(state.fallbackNote().contains("渲染进程不可用"));
    }

    @Test
    void brokenModelFallsBackToVectorWithoutBlockingBadge()
    {
        ModelEntry broken = new ModelEntry();
        broken.key = "broken";
        broken.displayName = "Broken";
        broken.loadable = false;
        broken.validationNote = "缺少贴图";
        RendererVisualState state = new RendererStateResolver().resolve(
                List.of(snapshot(SessionActivity.WAITING_FOR_USER, 3)), broken, true, Instant.now());
        assertEquals(RendererPetState.PENDING, state.state());
        assertNull(state.modelImagePath());
        assertEquals("1", state.badgeText(), "badge counts agents with pending work, not sessions");
        assertTrue(state.fallbackNote().contains("模型不可加载"));
        assertTrue(state.fallbackNote().contains("缺少贴图"));
    }

    @Test
    void loadableModelWithMissingPreviewFileAlsoDegrades()
    {
        ModelEntry entry = new ModelEntry();
        entry.key = "missing-file";
        entry.displayName = "Missing";
        entry.loadable = true;
        entry.previewImage = Path.of(System.getProperty("java.io.tmpdir"), "does-not-exist.png").toString();
        RendererVisualState state = new RendererStateResolver().resolve(
                List.of(snapshot(SessionActivity.RUNNING, 0)), entry, true, Instant.now());
        assertNull(state.modelImagePath());
        assertTrue(state.fallbackNote().contains("贴图缺失"));
    }

    @Test
    void latencyReportComputesP95AndTracksLosses()
    {
        LatencyRecorder recorder = new LatencyRecorder();
        for (int index = 0; index < 30; index++)
        {
            long start = index * 1_000_000L;
            long durationNanos = (120L + index * 10L) * 1_000_000L;
            recorder.record(start, start + durationNanos);
        }
        recorder.recordLost();
        LatencyRecorder.LatencyReport report = recorder.report();
        assertEquals(30, report.samples());
        assertEquals(1, report.lostCount());
        assertTrue(report.p95Millis() <= 2000.0, "local P95 target in simulation");
        assertTrue(report.p95Millis() >= report.p50Millis());
        assertTrue(report.summary().contains("P95"));
    }

    @Test
    void justFinishedStateDoesNotImplyTaskSuccess()
    {
        RendererPetState state = RendererPetState.from(SessionActivity.TURN_ENDED, 0, true);
        assertEquals(RendererPetState.JUST_FINISHED, state);
        assertFalse(state == RendererPetState.PENDING);
    }
}
