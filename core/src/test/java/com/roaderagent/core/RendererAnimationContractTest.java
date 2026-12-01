package com.roaderagent.core;

import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.ConnectionState;
import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.ModelInfo;
import com.roaderagent.core.domain.SessionActivity;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.domain.TaskOutcome;
import com.roaderagent.core.model.FrameAction;
import com.roaderagent.core.model.FrameModelManifest;
import com.roaderagent.core.model.FrameRef;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.render.AnimationSpec;
import com.roaderagent.core.render.PetActions;
import com.roaderagent.core.render.RenderTrigger;
import com.roaderagent.core.render.RendererStateResolver;
import com.roaderagent.core.render.RendererVisualState;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Animation contract: trusted reminders play one-shot actions, normal snapshots loop, missing
 * actions fall back to idle, and the built-in character is used when no model is bound.
 */
class RendererAnimationContractTest
{
    private static final Instant NOW = Instant.parse("2026-11-30T08:00:00Z");

    private SessionSnapshot snapshot(SessionActivity activity)
    {
        return new SessionSnapshot(new SessionKey(AgentKind.CODEX_CLI, "conn", "session"),
                "demo", "C:\\work\\demo", activity, TaskOutcome.UNKNOWN, null,
                ConnectionState.CONNECTED, NOW, null, NOW, NOW, ModelInfo.unknown("x"),
                ContextInfo.unknown("x"), List.of(), List.of(), List.of(), 0, 0,
                new com.roaderagent.core.domain.DiscoveryInfo());
    }

    private ModelEntry frameEntry() throws Exception
    {
        ModelEntry entry = new ModelEntry();
        entry.key = "frame:demo#default";
        entry.displayName = "逐帧角色";
        entry.skin = "default";
        entry.loadable = true;
        entry.format = ModelEntry.FORMAT_FRAME_PNG;
        entry.capability = ModelEntry.CAPABILITY_ANIMATION;
        FrameAction idle = new FrameAction("idle", 6, true, 8, 16,
                List.of(new FrameRef("C:\\frames\\idle.png", 0, 0, 16, 32)), null);
        FrameAction pending = new FrameAction("pending", 8, false, 8, 16,
                List.of(new FrameRef("C:\\frames\\pending.png", 0, 0, 16, 32)), null);
        FrameAction work = new FrameAction("work", 8, true, 8, 16,
                List.of(new FrameRef("C:\\frames\\work.png", 0, 0, 16, 32)), null);
        entry.animation = new FrameModelManifest(1, "逐帧角色", "原创", "default", "默认",
                "C:\\frames\\roader-model.json", List.of(idle, work, pending), List.of());
        return entry;
    }

    @Test
    void trustedReminderPlaysOneShotActionAndLoopsBackToWork() throws Exception
    {
        RendererStateResolver resolver = new RendererStateResolver();
        ModelEntry entry = frameEntry();
        RenderTrigger trigger = RenderTrigger.fromEvent("event-1", EventKind.PERMISSION_REQUEST,
                NOW.toEpochMilli());
        RendererVisualState state = resolver.resolve(List.of(snapshot(SessionActivity.RUNNING)),
                entry, true, NOW, trigger, 7, "event-1", NOW.toEpochMilli() + 6000);
        assertEquals(AnimationSpec.RUNTIME_JAVAFX, state.animation().runtime());
        assertEquals(PetActions.PENDING, state.animation().action());
        assertEquals("event-1", state.animation().oneShotEventId());
        assertEquals(5, state.animation().oneShotPriority());
        assertEquals(7, state.animation().generation());
        assertEquals("event-1", state.elevationEventId());
        assertTrue(state.elevatedUntilEpochMillis() > NOW.toEpochMilli());
    }

    @Test
    void normalSnapshotLoopsWorkWithoutReplayingReminder() throws Exception
    {
        RendererStateResolver resolver = new RendererStateResolver();
        RendererVisualState state = resolver.resolve(List.of(snapshot(SessionActivity.RUNNING)),
                frameEntry(), true, NOW);
        assertEquals(PetActions.WORK, state.animation().action());
        assertFalse(state.animation().isOneShot());
        assertNull(state.animation().oneShotEventId());
        assertNull(state.elevationEventId());
    }

    @Test
    void missingActionFallsBackToIdleWithSpecificReason() throws Exception
    {
        RendererStateResolver resolver = new RendererStateResolver();
        RenderTrigger trigger = RenderTrigger.fromEvent("event-2", EventKind.ERROR,
                NOW.toEpochMilli());
        RendererVisualState state = resolver.resolve(List.of(snapshot(SessionActivity.RUNNING)),
                frameEntry(), true, NOW, trigger, 1, null, 0);
        // error is not declared by this skin, so the verified idle action is selected.
        assertEquals(PetActions.IDLE, state.animation().action());
        assertTrue(state.animation().note().contains("error")
                || state.animation().note().contains("缺少动作"));
    }

    @Test
    void builtinCharacterIsUsedWhenNoModelIsBound()
    {
        RendererStateResolver resolver = new RendererStateResolver();
        RendererVisualState state = resolver.resolve(List.of(snapshot(SessionActivity.IDLE)),
                null, true, NOW);
        assertEquals(AnimationSpec.RUNTIME_BUILTIN, state.animation().runtime());
        assertTrue(state.animation().runtimeAvailable());
        assertEquals(PetActions.IDLE, state.animation().action());
        assertEquals("内置像素头像", state.modelLabel());
    }

    @Test
    void rendererStateCarriesOnlyAgentCountsAndNoSessionIdentity()
    {
        RendererVisualState state = new RendererStateResolver().resolveAgents(
                List.of(new com.roaderagent.core.domain.AgentSnapshot(AgentKind.CODEX_CLI,
                                com.roaderagent.core.domain.AgentStatus.EXECUTING, false, 2),
                        new com.roaderagent.core.domain.AgentSnapshot(AgentKind.OPENCODE,
                                com.roaderagent.core.domain.AgentStatus.IDLE, false, 0)),
                null, true, NOW, null, 0, null, 0, false);
        assertEquals(1, state.agentCounts().size());
        assertEquals("Codex", state.agentCounts().get(0).displayName());
        assertEquals(2, state.agentCounts().get(0).count());
        assertFalse(state.agentCounts().get(0).text().contains("session"));
        assertFalse(state.agentCounts().get(0).text().contains("demo"));
    }

    @Test
    void userCanKeepPetAboveNormalWindows() throws Exception
    {
        RendererVisualState state = new RendererStateResolver().resolve(
                List.of(snapshot(SessionActivity.IDLE)), null, true, NOW,
                null, 0, null, 0, false, true);
        assertTrue(state.petAlwaysOnTop());
        assertTrue(state.animation().runtimeAvailable());
    }

    @Test
    void discreteAvatarSizesIncludeSeventyTwoDip()
    {
        assertEquals(40, RendererVisualState.normalizeSize(40));
        assertEquals(48, RendererVisualState.normalizeSize(48));
        assertEquals(56, RendererVisualState.normalizeSize(56));
        assertEquals(72, RendererVisualState.normalizeSize(72));
        assertEquals(48, RendererVisualState.normalizeSize(64));
    }

    @Test
    void staticArkPetsEntryNeverClaimsAnimation() throws Exception
    {
        Path preview = Files.createTempFile("ark-preview", ".png");
        ModelEntry entry = new ModelEntry();
        entry.key = "ark";
        entry.loadable = true;
        entry.skeletonFile = "C:\\models\\demo.skel";
        entry.atlasFiles = List.of("C:\\models\\demo.atlas");
        entry.previewImage = preview.toString();
        RendererVisualState state = new RendererStateResolver().resolve(
                List.of(snapshot(SessionActivity.IDLE)), entry, true, NOW);
        assertNotNull(state.animation());
        assertFalse(state.animation().runtimeAvailable());
        assertTrue(state.animation().note().contains("Spine 3.8"));
    }
}
