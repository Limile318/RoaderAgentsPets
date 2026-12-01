package com.roaderagent.app;

import com.roaderagent.core.alert.AlertSettings;
import com.roaderagent.core.domain.AgentKind;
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
import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v0.4.0 P0: the view action only succeeds with a verified native entry. Without one it keeps
 * the current foreground application and reports the short failure; stale targets and adapter
 * failures never fall back to a guessed window.
 */
class OriginalConversationNavigatorTest
{
    private static final Instant BASE = Instant.parse("2026-12-01T10:00:00Z");

    private static final class FixedClock extends Clock
    {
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
            return BASE;
        }
    }

    private SessionEngine engineWithPermission()
    {
        AppSettings settings = AppSettings.defaults();
        settings.suppressInFullscreen = false;
        SessionEngine engine = new SessionEngine(new InMemoryStore(), new FixedClock(),
                EngineConfig.defaults());
        InboundEvent event = new InboundEvent(1, AgentKind.CODEX_CLI, "codex-1", "session-a",
                EventKind.PERMISSION_REQUEST, "src-1", "req-1", "dlv-1", BASE, 1L, "turn-1",
                "model", "project", "C:\\work\\project", "权限请求", null, "Bash", null, null,
                null, java.util.List.of(), "WRITE", null, null);
        engine.ingest(event, AlertSettings.from(settings), false);
        return engine;
    }

    private OriginalConversationNavigator.Target target(String requestId)
    {
        return new OriginalConversationNavigator.Target(
                new SessionKey(AgentKind.CODEX_CLI, "codex-1", "session-a"),
                "C:\\work\\project", "turn-1", requestId, "event-1",
                EventKind.PERMISSION_REQUEST);
    }

    @Test
    void productionHasNoVerifiedEntryForCodexOrOpenCode()
    {
        SessionEngine engine = engineWithPermission();
        OriginalConversationNavigator navigator = OriginalConversationNavigator.production(engine);
        OriginalConversationNavigator.Result result = navigator.open(target("req-1"));
        assertEquals(OriginalConversationNavigator.Status.NOT_VERIFIABLE, result.status());
        assertEquals("暂时无法打开原对话", result.message());
        assertFalse(result.isOpened());
    }

    @Test
    void verifiedAdapterOpensOnlyItsExactTarget()
    {
        SessionEngine engine = engineWithPermission();
        Map<AgentKind, OriginalConversationNavigator.Opener> openers =
                new EnumMap<>(AgentKind.class);
        openers.put(AgentKind.CODEX_CLI, target ->
                "req-1".equals(target.requestId())
                        ? OriginalConversationNavigator.Result.opened()
                        : OriginalConversationNavigator.Result.failed(
                        OriginalConversationNavigator.Status.NOT_VERIFIABLE));
        OriginalConversationNavigator navigator =
                new OriginalConversationNavigator(engine, openers);
        assertTrue(navigator.open(target("req-1")).isOpened());
        assertEquals("暂时无法打开原对话", navigator.open(target("req-other")).message());
    }

    @Test
    void resolvedRequestOrClosedSourceIsStaleAndNeverOpened()
    {
        SessionEngine engine = engineWithPermission();
        Map<AgentKind, OriginalConversationNavigator.Opener> openers =
                new EnumMap<>(AgentKind.class);
        openers.put(AgentKind.CODEX_CLI,
                target -> OriginalConversationNavigator.Result.opened());
        OriginalConversationNavigator navigator =
                new OriginalConversationNavigator(engine, openers);

        engine.markSourceUnavailable("codex-1", "来源断开", BASE.plusSeconds(5));
        OriginalConversationNavigator.Result result = navigator.open(target("req-1"));
        assertEquals(OriginalConversationNavigator.Status.STALE, result.status());
        assertFalse(result.isOpened());
    }

    @Test
    void adapterFailureNeverFallsBackToAnotherConversation()
    {
        SessionEngine engine = engineWithPermission();
        Map<AgentKind, OriginalConversationNavigator.Opener> openers =
                new EnumMap<>(AgentKind.class);
        openers.put(AgentKind.CODEX_CLI, target ->
        {
            throw new IllegalStateException("native rejection");
        });
        OriginalConversationNavigator result =
                new OriginalConversationNavigator(engine, openers);
        OriginalConversationNavigator.Result outcome = result.open(target("req-1"));
        assertEquals(OriginalConversationNavigator.Status.REJECTED, outcome.status());
        assertEquals("暂时无法打开原对话", outcome.message());
    }

    @Test
    void unknownSessionIsStaleWithoutCallingTheAdapter()
    {
        SessionEngine engine = engineWithPermission();
        Map<AgentKind, OriginalConversationNavigator.Opener> openers =
                new EnumMap<>(AgentKind.class);
        openers.put(AgentKind.CODEX_CLI, target ->
        {
            throw new AssertionError("adapter must not be called for a stale target");
        });
        OriginalConversationNavigator navigator =
                new OriginalConversationNavigator(engine, openers);
        OriginalConversationNavigator.Target other = new OriginalConversationNavigator.Target(
                new SessionKey(AgentKind.CODEX_CLI, "codex-1", "missing"),
                "C:\\work", null, null, "event", EventKind.TURN_STOPPED);
        assertEquals(OriginalConversationNavigator.Status.STALE,
                navigator.open(other).status());
    }
}
