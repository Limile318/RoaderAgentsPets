package com.roaderagent.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.mapping.ClaudeHookMapper;
import com.roaderagent.core.mapping.CodexHookMapper;
import com.roaderagent.core.mapping.HookPayload;
import com.roaderagent.core.mapping.StatusLineMapper;
import com.roaderagent.core.protocol.EventEnvelope;
import com.roaderagent.core.util.Json;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies both CLI mappings and the conservative Notification behavior.
 */
class HookMappingTest
{
    private JsonNode json(String text) throws Exception
    {
        return Json.mapper().readTree(text);
    }

    private HookPayload payload(AgentKind agent, String text) throws Exception
    {
        return new HookPayload(agent, "conn-1", "dlv-1", json(text),
                Instant.parse("2026-11-29T10:00:00Z"));
    }

    @Test
    void codexPermissionStopAndWhitelistMapping() throws Exception
    {
        CodexHookMapper mapper = new CodexHookMapper();
        EventEnvelope permission = mapper.map(payload(AgentKind.CODEX_CLI, """
                {"hook_event_name":"PermissionRequest","session_id":"s-1","cwd":"C:\\\\work\\\\demo",
                 "tool_name":"Bash","tool_use_id":"call-7","model":"gpt-5-codex",
                 "action":"network",
                 "tool_input":{"command":"rm -rf build"}}
                """)).orElseThrow();
        assertEquals("PERMISSION_REQUEST", permission.eventKind());
        assertEquals("NETWORK", permission.actionCategory());
        assertEquals("call-7", permission.requestId());
        assertEquals("Bash", permission.toolName());
        assertEquals("gpt-5-codex", permission.model());
        assertTrue(permission.summary().contains("Bash"));
        assertTrue(!permission.summary().contains("rm -rf"), "raw command must not be copied");

        EventEnvelope stop = mapper.map(payload(AgentKind.CODEX_CLI, """
                {"hook_event_name":"Stop","session_id":"s-1","cwd":"C:\\\\work\\\\demo",
                 "model":"gpt-5-codex","last_assistant_message":"单元测试通过，共 12 项"}
                """)).orElseThrow();
        assertEquals("TURN_STOPPED", stop.eventKind());
        assertEquals("TEST", stop.topicCategory());
        assertTrue(stop.summary().contains("本轮结束"));

        EventEnvelope failed = mapper.map(payload(AgentKind.CODEX_CLI, """
                {"hook_event_name":"PostToolUse","session_id":"s-1","cwd":"C:\\\\work\\\\demo",
                 "tool_name":"Bash","tool_response":{"exit_code":1}}
                """)).orElseThrow();
        assertEquals("ERROR", failed.eventKind());
        assertEquals("failed", failed.outcome());

        EventEnvelope progress = mapper.map(payload(AgentKind.CODEX_CLI, """
                {"hook_event_name":"PostToolUse","session_id":"s-1","cwd":"C:\\\\work\\\\demo",
                 "tool_name":"Edit","tool_response":{"success":true}}
                """)).orElseThrow();
        assertEquals("PROGRESS", progress.eventKind());

        Optional<EventEnvelope> ignored = mapper.map(payload(AgentKind.CODEX_CLI, """
                {"hook_event_name":"PostToolUse","session_id":"s-1","cwd":"C:\\\\work\\\\demo",
                 "tool_name":"mcp__memory__read","tool_response":{}}
                """));
        assertTrue(ignored.isEmpty(), "non-whitelisted tools must not become progress");
    }

    @Test
    void codexSamplingRequestIsExecutionEvidenceButPromptsAndSubagentsAreNot() throws Exception
    {
        CodexHookMapper mapper = new CodexHookMapper();
        EventEnvelope sampling = mapper.map(payload(AgentKind.CODEX_CLI, """
                {"hook_event_name":"PreModelRequest","session_id":"s-1","thread_id":"s-1",
                 "kind":"sampling","turn_id":"t-1","cwd":"C:\\\\work\\\\demo",
                 "model":"gpt-5-codex"}
                """)).orElseThrow();
        assertEquals("EXECUTION_STARTED", sampling.eventKind());
        assertEquals("t-1", sampling.turnId());

        assertTrue(mapper.map(payload(AgentKind.CODEX_CLI, """
                {"hook_event_name":"PreModelRequest","session_id":"s-1","thread_id":"child-2",
                 "kind":"sampling","turn_id":"t-1","cwd":"C:\\\\work\\\\demo"}
                """)).isEmpty(), "subagent threads must not add counts");

        assertTrue(mapper.map(payload(AgentKind.CODEX_CLI, """
                {"hook_event_name":"PreModelRequest","session_id":"s-1","thread_id":"s-1",
                 "kind":"compaction","turn_id":"t-1","cwd":"C:\\\\work\\\\demo"}
                """)).isEmpty(), "background compaction is not execution evidence");

        assertTrue(mapper.map(payload(AgentKind.CODEX_CLI, """
                {"hook_event_name":"UserPromptSubmit","session_id":"s-1",
                 "cwd":"C:\\\\work\\\\demo"}
                """)).isEmpty(), "prompt submission alone does not prove execution");
    }

    @Test
    void claudeNotificationIsNotAlwaysPending() throws Exception
    {
        ClaudeHookMapper mapper = new ClaudeHookMapper();
        Optional<EventEnvelope> permissionPrompt = mapper.map(payload(AgentKind.CLAUDE_CODE, """
                {"hook_event_name":"Notification","session_id":"c-1","cwd":"C:\\\\work\\\\demo",
                 "notification_type":"permission_prompt","message":"needs permission"}
                """));
        assertTrue(permissionPrompt.isEmpty(),
                "PermissionRequest carries this evidence; avoid duplicate pending");

        EventEnvelope idle = mapper.map(payload(AgentKind.CLAUDE_CODE, """
                {"hook_event_name":"Notification","session_id":"c-1","cwd":"C:\\\\work\\\\demo",
                 "notification_type":"idle_prompt"}
                """)).orElseThrow();
        assertEquals("USER_QUESTION", idle.eventKind());

        EventEnvelope stop = mapper.map(payload(AgentKind.CLAUDE_CODE, """
                {"hook_event_name":"Stop","session_id":"c-1","cwd":"C:\\\\work\\\\demo"}
                """)).orElseThrow();
        assertEquals("TURN_STOPPED", stop.eventKind());

        EventEnvelope completed = mapper.map(payload(AgentKind.CLAUDE_CODE, """
                {"hook_event_name":"TaskCompleted","session_id":"c-1","cwd":"C:\\\\work\\\\demo",
                 "task_id":"task-9"}
                """)).orElseThrow();
        assertEquals("TASK_COMPLETED", completed.eventKind());
        assertEquals("task:task-9", completed.sourceEventId());

        EventEnvelope ended = mapper.map(payload(AgentKind.CLAUDE_CODE, """
                {"hook_event_name":"SessionEnd","session_id":"c-1","cwd":"C:\\\\work\\\\demo"}
                """)).orElseThrow();
        assertEquals("CONNECTION_LOST", ended.eventKind());
    }

    @Test
    void statusLineKeepsNativePercentAndSeparatesCumulativeTokens() throws Exception
    {
        StatusLineMapper mapper = new StatusLineMapper();
        EventEnvelope usage = mapper.map(new HookPayload(AgentKind.CLAUDE_CODE, "conn-1", "dlv-2",
                json("""
                        {"session_id":"c-1","cwd":"C:\\\\work\\\\demo",
                         "model":{"id":"claude-opus-4","display_name":"Opus"},
                         "context_window":{"used_percentage":42.5,"context_window_size":200000,
                            "total_input_tokens":1200,"total_output_tokens":300},
                         "rate_limits":{"five_hour":{"used_percentage":31,"resets_at":"2026-11-29T15:00:00Z"}}}
                        """), Instant.parse("2026-11-29T10:00:00Z"))).orElseThrow();
        assertEquals("USAGE_SNAPSHOT", usage.eventKind());
        assertEquals("claude-opus-4", usage.model());
        assertEquals(42.5, usage.context().nativePercent(), 0.001);
        assertEquals(200000, usage.context().capacityTokens());
        assertEquals(null, usage.context().usedTokens());
        assertEquals(1, usage.quotas().size());
        assertEquals("%", usage.quotas().get(0).unit());
        assertNotNull(usage.quotas().get(0).resetAt());
    }
}
