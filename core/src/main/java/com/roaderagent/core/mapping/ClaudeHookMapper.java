package com.roaderagent.core.mapping;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.protocol.EventEnvelope;

import java.util.Locale;
import java.util.Optional;

/**
 * Maps Claude Code hooks. Notification is not treated as a pending request by default; only
 * recognized "needs your input" types become pending, and permission_prompt is ignored because
 * PermissionRequest already carries that evidence without requiring inference.
 */
public final class ClaudeHookMapper implements HookEventMapper
{
    @Override
    public Optional<EventEnvelope> map(HookPayload payload) throws MappingException
    {
        JsonNode json = payload.json();
        String eventName = HookSupport.text(json, "hook_event_name", "hookEventName", "event");
        String sessionId = HookSupport.text(json, "session_id", "sessionId");
        if (sessionId == null)
        {
            throw new MappingException("Claude Code hook payload missing session_id");
        }
        if (eventName == null)
        {
            throw new MappingException("Claude Code hook payload missing hook_event_name");
        }
        String cwd = HookSupport.text(json, "cwd", "working_directory", "workingDirectory");
        String projectName = HookSupport.projectName(cwd);
        String model = HookSupport.model(json);
        String toolName = HookSupport.text(json, "tool_name", "toolName");
        String requestId = HookSupport.requestId(json);
        String sourceEventId = HookSupport.sourceEventId(json);
        String normalized = eventName.toLowerCase(Locale.ROOT).replace("_", "");

        return switch (normalized)
        {
            case "permissionrequest" -> Optional.of(HookSupport.envelope(payload, sessionId,
                    EventKind.PERMISSION_REQUEST, sourceEventId, requestId,
                    toolName == null ? "Claude Code 权限请求" : "工具权限请求：" + toolName,
                    null, toolName, null, null, model, projectName, cwd, null, null));
            case "stop" -> Optional.of(HookSupport.envelope(payload, sessionId,
                    EventKind.TURN_STOPPED, sourceEventId, null,
                    "本轮结束（不代表整体任务成功）",
                    null, null, null, null, model, projectName, cwd, null, null));
            case "stopfailure" ->
            {
                String errorType = HookSupport.errorType(json);
                yield Optional.of(HookSupport.envelope(payload, sessionId,
                        EventKind.ERROR, sourceEventId, null,
                        "本轮因来源错误结束" + (errorType == null ? "" : "：" + errorType),
                        null, null, "turn_failed", null, model, projectName, cwd, null, null));
            }
            case "taskcompleted" ->
            {
                String taskId = HookSupport.text(json, "task_id", "taskId");
                String stableId = taskId == null ? sourceEventId : "task:" + taskId;
                yield Optional.of(HookSupport.envelope(payload, sessionId,
                        EventKind.TASK_COMPLETED, stableId, null,
                        "来源标记任务完成" + (taskId == null ? "" : "：" + taskId),
                        null, null, "completed", null, model, projectName, cwd, null, null));
            }
            case "notification" -> mapNotification(payload, sessionId, cwd, projectName, model,
                    sourceEventId);
            case "sessionstart" -> Optional.of(HookSupport.envelope(payload, sessionId,
                    EventKind.SESSION_STARTED, sourceEventId, null,
                    "会话开始", null, null, null, null, model, projectName, cwd, null, null));
            case "sessionend" -> Optional.of(HookSupport.envelope(payload, sessionId,
                    EventKind.CONNECTION_LOST, sourceEventId, null,
                    "Claude Code 会话结束或连接断开", null, null, null, null,
                    model, projectName, cwd, null, null));
            case "posttoolusefailure" ->
            {
                if (!HookSupport.whitelistedTool(toolName))
                {
                    yield HookSupport.ignore();
                }
                yield Optional.of(HookSupport.envelope(payload, sessionId,
                        EventKind.ERROR, sourceEventId, null,
                        "工具失败：" + (toolName == null ? "未知工具" : toolName),
                        null, toolName, "failed", null, model, projectName, cwd, null, null));
            }
            case "posttooluse" ->
            {
                if (!HookSupport.whitelistedTool(toolName))
                {
                    yield HookSupport.ignore();
                }
                boolean failed = HookSupport.isFailure(json.get("tool_response")) || HookSupport.isFailure(json);
                yield Optional.of(HookSupport.envelope(payload, sessionId,
                        failed ? EventKind.ERROR : EventKind.PROGRESS,
                        sourceEventId, null,
                        (failed ? "工具失败：" : "工具完成：") + (toolName == null ? "未知工具" : toolName),
                        null, toolName, failed ? "failed" : "completed", null,
                        model, projectName, cwd, null, null));
            }
            case "postcompact" -> Optional.of(HookSupport.envelope(payload, sessionId,
                    EventKind.PROGRESS, sourceEventId, null,
                    "上下文压缩完成", null, null, null, null,
                    model, projectName, cwd, null, null));
            default -> HookSupport.ignore();
        };
    }

    private Optional<EventEnvelope> mapNotification(
            HookPayload payload,
            String sessionId,
            String cwd,
            String projectName,
            String model,
            String sourceEventId)
    {
        String type = HookSupport.text(payload.json(), "notification_type", "notificationType");
        if (type == null)
        {
            return HookSupport.ignore();
        }
        String normalized = type.toLowerCase(Locale.ROOT);
        return switch (normalized)
        {
            case "idle_prompt", "agent_needs_input", "elicitation_dialog", "elicitation_url_dialog" ->
                    Optional.of(HookSupport.envelope(payload, sessionId,
                            EventKind.USER_QUESTION, sourceEventId, HookSupport.requestId(payload.json()),
                            "等待你的回答或选择", null, null, null, null,
                            model, projectName, cwd, null, null));
            case "agent_completed" -> Optional.of(HookSupport.envelope(payload, sessionId,
                    EventKind.TURN_STOPPED, sourceEventId, null,
                    "来源通知本轮已结束", null, null, null, null,
                    model, projectName, cwd, null, null));
            default -> HookSupport.ignore();
        };
    }
}
