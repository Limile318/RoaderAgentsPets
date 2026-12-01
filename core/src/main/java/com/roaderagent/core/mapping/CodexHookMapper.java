package com.roaderagent.core.mapping;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.protocol.EventEnvelope;
import com.roaderagent.core.util.TextSanitizer;

import java.util.Locale;
import java.util.Optional;

/**
 * Maps Codex CLI hook payloads. PermissionRequest observations never return a decision, and
 * Stop is only mapped to "this turn ended".
 */
public final class CodexHookMapper implements HookEventMapper
{
    @Override
    public Optional<EventEnvelope> map(HookPayload payload) throws MappingException
    {
        JsonNode json = payload.json();
        String eventName = HookSupport.text(json, "hook_event_name", "hookEventName", "event");
        String sessionId = HookSupport.text(json, "session_id", "sessionId");
        if (sessionId == null)
        {
            throw new MappingException("Codex hook payload missing session_id");
        }
        if (eventName == null)
        {
            throw new MappingException("Codex hook payload missing hook_event_name");
        }
        String cwd = HookSupport.text(json, "cwd", "working_directory", "workingDirectory");
        String projectName = HookSupport.projectName(cwd);
        String model = HookSupport.model(json);
        String toolName = HookSupport.text(json, "tool_name", "toolName");
        String requestId = HookSupport.requestId(json);
        String correlationId = correlationId(json, toolName);
        String sourceEventId = HookSupport.sourceEventId(json);
        String normalized = eventName.toLowerCase(Locale.ROOT).replace("_", "");

        return switch (normalized)
        {
            case "permissionrequest" -> Optional.of(HookSupport.envelope(payload, sessionId,
                    EventKind.PERMISSION_REQUEST, sourceEventId,
                    requestId == null ? correlationId : requestId,
                    toolName == null ? "Codex 权限请求" : "工具权限请求：" + toolName,
                    null, toolName, null, null, model, projectName, cwd, null, null,
                    actionCategory(json), null, null));
            case "stop" -> Optional.of(HookSupport.envelope(payload, sessionId,
                    EventKind.TURN_STOPPED, sourceEventId, null,
                    "本轮结束（不代表整体任务成功）",
                    null, null, null, null, model, projectName, cwd, null, null,
                    null, null, topicCategory(json)));
            case "sessionstart" -> Optional.of(HookSupport.envelope(payload, sessionId,
                    EventKind.SESSION_STARTED, sourceEventId, null,
                    "会话开始", null, null, null, null, model, projectName, cwd, null, null));
            case "sessionend" -> Optional.of(HookSupport.envelope(payload, sessionId,
                    EventKind.CONNECTION_LOST, sourceEventId, null,
                    "Codex 会话结束或连接断开", null, null, null, null,
                    model, projectName, cwd, null, null));
            case "premodelrequest" ->
            {
                // Codex 0.172.0 exposes a model-request observation. Only the main thread's
                // sampling request is trusted current-generation execution evidence. Retries,
                // background compaction and sub-agents must not create counts.
                String requestKind = HookSupport.text(json, "kind", "request_kind");
                String threadId = HookSupport.text(json, "thread_id", "threadId");
                boolean sampling = requestKind == null
                        || "sampling".equalsIgnoreCase(requestKind);
                boolean subagent = json.path("subagent").asBoolean(false)
                        || "subagent".equalsIgnoreCase(threadId)
                        || (threadId != null && !threadId.equals(sessionId));
                if (!sampling || subagent)
                {
                    yield HookSupport.ignore();
                }
                yield Optional.of(HookSupport.envelope(payload, sessionId,
                        EventKind.EXECUTION_STARTED, sourceEventId, null,
                        "模型采样开始", null, null, null, null,
                        model, projectName, cwd, null, null));
            }
            case "userpromptsubmit" ->
                    // Submission observation only: it does not prove the model is running and
                    // must not start an execution count.
                    HookSupport.ignore();
            case "posttooluse" ->
            {
                if (!HookSupport.whitelistedTool(toolName))
                {
                    yield HookSupport.ignore();
                }
                JsonNode response = json.get("tool_response");
                boolean failed = HookSupport.isFailure(response) || HookSupport.isFailure(json);
                yield Optional.of(HookSupport.envelope(payload, sessionId,
                        failed ? EventKind.ERROR : EventKind.PROGRESS,
                        sourceEventId, correlationId,
                        (failed ? "工具失败：" : "工具完成：") + (toolName == null ? "未知工具" : toolName),
                        null, toolName, failed ? "failed" : "completed", null,
                        model, projectName, cwd, null, null));
            }
            default -> HookSupport.ignore();
        };
    }

    /**
     * Reads only an explicit structured action field. A bare tool name never proves a network,
     * read or write action, so unknown values are omitted.
     *
     * @param json hook payload
     * @return fixed action label or null
     */
    private String actionCategory(JsonNode json)
    {
        String value = HookSupport.text(json, "action", "permission_action", "permissionAction",
                "operation");
        return com.roaderagent.core.role.ReplyEventFacts.Action.parse(value)
                .map(Enum::name).orElse(null);
    }

    /**
     * Maps the verified current-turn assistant text to a fixed topic label. The raw message is
     * used only in-memory and never enters the envelope.
     *
     * @param json hook payload
     * @return fixed topic label or null
     */
    private String topicCategory(JsonNode json)
    {
        String explicit = HookSupport.text(json, "topic", "topic_category");
        java.util.Optional<com.roaderagent.core.role.ReplyEventFacts.Topic> topic =
                com.roaderagent.core.role.ReplyEventFacts.Topic.parse(explicit);
        if (topic.isEmpty())
        {
            topic = com.roaderagent.core.role.ReplyTopicExtractor.extract(
                    HookSupport.text(json, "last_assistant_message", "lastAssistantMessage"));
        }
        return topic.map(Enum::name).orElse(null);
    }

    /**
     * PermissionRequest does not expose tool_use_id, while PostToolUse does. Codex does provide
     * turn_id and tool_name on both, so they form the most reliable native correlation key for
     * resolving a permission request when the approved tool actually runs.
     *
     * @param json hook payload
     * @param toolName canonical tool name
     * @return stable correlation id or null
     */
    private String correlationId(JsonNode json, String toolName)
    {
        String turnId = HookSupport.text(json, "turn_id", "turnId");
        if (turnId == null || toolName == null)
        {
            return null;
        }
        return TextSanitizer.singleLine("codex|" + turnId + "|" + toolName, 200);
    }

    /**
     * Sanitizes a short display tool name.
     *
     * @param toolName raw tool name
     * @return bounded name
     */
    public static String safeTool(String toolName)
    {
        return toolName == null ? null : TextSanitizer.singleLine(toolName, 80);
    }
}
