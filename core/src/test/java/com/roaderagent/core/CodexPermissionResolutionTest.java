package com.roaderagent.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.alert.AlertSettings;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.engine.EngineConfig;
import com.roaderagent.core.engine.SessionEngine;
import com.roaderagent.core.mapping.CodexHookMapper;
import com.roaderagent.core.mapping.HookPayload;
import com.roaderagent.core.protocol.EnvelopeValidator;
import com.roaderagent.core.protocol.EventEnvelope;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.store.InMemoryStore;
import com.roaderagent.core.util.Json;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Codex PermissionRequest has no tool_use_id. Correlation by turn_id + tool_name must allow a
 * later PostToolUse to resolve the pending request as source-confirmed evidence.
 */
class CodexPermissionResolutionTest
{
    private int sequence;

    private HookPayload payload(String text) throws Exception
    {
        JsonNode json = Json.mapper().readTree(text);
        return new HookPayload(AgentKind.CODEX_CLI, "conn-1", "dlv-" + (++sequence), json,
                Instant.parse("2026-11-30T05:00:00Z"));
    }

    private InboundEvent event(HookPayload payload) throws Exception
    {
        EventEnvelope envelope = new CodexHookMapper().map(payload).orElseThrow();
        return EnvelopeValidator.validate(envelope);
    }

    @Test
    void postToolUseResolvesMatchingPermissionWithoutToolUseId() throws Exception
    {
        InMemoryStore store = new InMemoryStore();
        store.initialize();
        SessionEngine engine = new SessionEngine(store, java.time.Clock.systemUTC(),
                EngineConfig.defaults());
        AppSettings settings = AppSettings.defaults();
        settings.suppressInFullscreen = false;
        AlertSettings alerts = AlertSettings.from(settings);

        InboundEvent permission = event(payload("""
                {"hook_event_name":"PermissionRequest","session_id":"s-1",
                 "cwd":"C:\\\\work\\\\demo","turn_id":"turn-1","tool_name":"Bash",
                 "tool_input":{"command":"echo hi"},"model":"gpt-5-codex"}
                """));
        assertEquals("codex|turn-1|Bash", permission.requestId());
        engine.ingest(permission, alerts, false);
        SessionKey key = new SessionKey(AgentKind.CODEX_CLI, "conn-1", "s-1");
        assertEquals(1, engine.snapshot(key).activePendingCount());

        InboundEvent completed = event(payload("""
                {"hook_event_name":"PostToolUse","session_id":"s-1",
                 "cwd":"C:\\\\work\\\\demo","turn_id":"turn-1","tool_name":"Bash",
                 "tool_use_id":"call-1","tool_response":{"exit_code":0}}
                """));
        assertEquals("codex|turn-1|Bash", completed.requestId());
        engine.ingest(completed, alerts, false);
        assertEquals(0, engine.snapshot(key).activePendingCount());
        assertEquals(1, engine.snapshot(key).pendings().stream()
                .filter(pending -> pending.getStatus()
                        == com.roaderagent.core.domain.PendingStatus.RESOLVED)
                .count());
    }

    @Test
    void deniedPermissionIsMarkedUnknownWhenTurnEndsWithoutPostToolUse() throws Exception
    {
        InMemoryStore store = new InMemoryStore();
        store.initialize();
        SessionEngine engine = new SessionEngine(store, java.time.Clock.systemUTC(),
                EngineConfig.defaults());
        AppSettings settings = AppSettings.defaults();
        settings.suppressInFullscreen = false;
        AlertSettings alerts = AlertSettings.from(settings);

        InboundEvent permission = event(payload("""
                {"hook_event_name":"PermissionRequest","session_id":"s-2",
                 "cwd":"C:\\\\work\\\\demo","turn_id":"turn-2","tool_name":"Bash",
                 "tool_input":{"command":"echo hi"},"model":"gpt-5-codex"}
                """));
        engine.ingest(permission, alerts, false);
        SessionKey key = new SessionKey(AgentKind.CODEX_CLI, "conn-1", "s-2");
        assertEquals(1, engine.snapshot(key).activePendingCount());

        // User denied the request: the tool never ran, so no PostToolUse arrives.
        InboundEvent stop = event(payload("""
                {"hook_event_name":"Stop","session_id":"s-2",
                 "cwd":"C:\\\\work\\\\demo","turn_id":"turn-2","model":"gpt-5-codex"}
                """));
        engine.ingest(stop, alerts, false);
        assertEquals(0, engine.snapshot(key).activePendingCount());
        assertEquals(1, engine.snapshot(key).unverifiedPendingCount());
        assertTrue(engine.snapshot(key).pendings().get(0).getResolutionNote().contains("未知"));
    }

    @Test
    void userConfirmationClearsPendingWithoutClaimingSourceApproval() throws Exception
    {
        InMemoryStore store = new InMemoryStore();
        store.initialize();
        SessionEngine engine = new SessionEngine(store, java.time.Clock.systemUTC(),
                EngineConfig.defaults());
        AppSettings settings = AppSettings.defaults();
        settings.suppressInFullscreen = false;
        AlertSettings alerts = AlertSettings.from(settings);
        InboundEvent permission = event(payload("""
                {"hook_event_name":"PermissionRequest","session_id":"s-3",
                 "cwd":"C:\\\\work\\\\demo","turn_id":"turn-3","tool_name":"Bash",
                 "tool_input":{"command":"echo hi"},"model":"gpt-5-codex"}
                """));
        engine.ingest(permission, alerts, false);
        SessionKey key = new SessionKey(AgentKind.CODEX_CLI, "conn-1", "s-3");
        String requestKey = "req|" + key.storageKey() + "|" + permission.requestId();
        var confirmed = engine.confirmHandled(requestKey);
        assertEquals(com.roaderagent.core.domain.PendingStatus.CONFIRMED,
                confirmed.getStatus());
        assertTrue(confirmed.getResolutionNote().contains("本地确认"));
        assertEquals(0, engine.snapshot(key).activePendingCount());
        assertEquals(0, engine.snapshot(key).unverifiedPendingCount());
    }
}
