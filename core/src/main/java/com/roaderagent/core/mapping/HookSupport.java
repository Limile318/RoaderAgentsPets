package com.roaderagent.core.mapping;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.QuotaWindow;
import com.roaderagent.core.protocol.EnvelopeCodec;
import com.roaderagent.core.protocol.EventEnvelope;
import com.roaderagent.core.util.TextSanitizer;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Shared, conservative payload helpers. Only fields with documented meaning are read; prompts,
 * commands, transcript paths and command output are never copied into an envelope.
 */
final class HookSupport
{
    private HookSupport()
    {
    }

    static String text(JsonNode node, String... fields)
    {
        if (node == null)
        {
            return null;
        }
        for (String field : fields)
        {
            JsonNode value = node.get(field);
            if (value != null && !value.isNull() && value.isValueNode())
            {
                String text = value.asText();
                if (!text.isBlank())
                {
                    return text;
                }
            }
        }
        return null;
    }

    static String projectName(String cwd)
    {
        if (cwd == null || cwd.isBlank())
        {
            return null;
        }
        try
        {
            Path path = Path.of(cwd);
            Path fileName = path.getFileName();
            return fileName == null ? null : fileName.toString();
        }
        catch (Exception exception)
        {
            return null;
        }
    }

    static Instant occurredAt(JsonNode node, Instant fallback)
    {
        String value = text(node, "occurred_at", "timestamp", "time");
        if (value == null)
        {
            return fallback;
        }
        try
        {
            return Instant.parse(value);
        }
        catch (Exception exception)
        {
            return fallback;
        }
    }

    static EventEnvelope envelope(
            HookPayload payload,
            String nativeSessionId,
            EventKind kind,
            String sourceEventId,
            String requestId,
            String summary,
            String detail,
            String toolName,
            String outcome,
            String resolution,
            String model,
            String projectName,
            String projectPath,
            ContextInfo context,
            List<QuotaWindow> quotas)
    {
        return envelope(payload, nativeSessionId, kind, sourceEventId, requestId, summary, detail,
                toolName, outcome, resolution, model, projectName, projectPath, context, quotas,
                null, null, null);
    }

    static EventEnvelope envelope(
            HookPayload payload,
            String nativeSessionId,
            EventKind kind,
            String sourceEventId,
            String requestId,
            String summary,
            String detail,
            String toolName,
            String outcome,
            String resolution,
            String model,
            String projectName,
            String projectPath,
            ContextInfo context,
            List<QuotaWindow> quotas,
            String actionCategory,
            String questionCategory,
            String topicCategory)
    {
        String occurredAt = occurredAt(payload.json(), payload.now()).toString();
        return new EventEnvelope(
                EnvelopeCodec.CURRENT_SCHEMA_VERSION,
                payload.agent().wireName(),
                payload.connectorId(),
                nativeSessionId,
                kind.name(),
                sourceEventId,
                requestId,
                payload.deliveryId(),
                occurredAt,
                null,
                text(payload.json(), "turn_id", "turnId"),
                model,
                projectName,
                projectPath,
                summary,
                detail,
                toolName,
                outcome,
                resolution,
                context,
                quotas,
                null,
                actionCategory,
                questionCategory,
                topicCategory);
    }

    static boolean isFailure(JsonNode node)
    {
        if (node == null)
        {
            return false;
        }
        JsonNode error = node.get("error");
        if (error != null && !error.isNull() && !error.asText().isBlank())
        {
            return true;
        }
        JsonNode exitCode = node.get("exit_code");
        if (exitCode != null && exitCode.isNumber() && exitCode.asInt() != 0)
        {
            return true;
        }
        JsonNode success = node.get("success");
        if (success != null && success.isBoolean() && !success.asBoolean())
        {
            return true;
        }
        String status = text(node, "status", "result");
        if (status != null)
        {
            String normalized = status.toLowerCase(java.util.Locale.ROOT);
            return normalized.contains("fail") || normalized.contains("error")
                    || normalized.contains("timeout") || normalized.contains("denied");
        }
        return false;
    }

    static String errorType(JsonNode node)
    {
        String type = text(node, "error_type", "errorType", "type", "reason");
        if (type == null)
        {
            type = text(node, "error");
        }
        return type == null ? null : TextSanitizer.singleLine(type, 80);
    }

    static List<String> whitelistedTools()
    {
        return List.of("bash", "shell", "powershell", "apply_patch", "edit", "write", "monitor");
    }

    static boolean whitelistedTool(String toolName)
    {
        if (toolName == null)
        {
            return false;
        }
        return whitelistedTools().contains(toolName.toLowerCase(java.util.Locale.ROOT));
    }

    static String requestId(JsonNode node)
    {
        return text(node, "tool_use_id", "toolUseId", "call_id", "callId",
                "permission_request_id", "request_id", "requestId");
    }

    static String sourceEventId(JsonNode node)
    {
        return text(node, "hook_event_id", "event_id", "eventId");
    }

    static String model(JsonNode node)
    {
        JsonNode value = node.get("model");
        if (value == null || value.isNull())
        {
            return null;
        }
        if (value.isObject())
        {
            return text(value, "id", "display_name", "name");
        }
        String text = value.asText();
        return text.isBlank() ? null : text;
    }

    static Optional<EventEnvelope> ignore()
    {
        return Optional.empty();
    }

    static List<QuotaWindow> rateLimits(JsonNode root, Instant now)
    {
        List<QuotaWindow> quotas = new ArrayList<>();
        JsonNode limits = root.get("rate_limits");
        if (limits == null || !limits.isObject())
        {
            return quotas;
        }
        limits.fields().forEachRemaining(entry ->
        {
            JsonNode value = entry.getValue();
            if (value == null || !value.isObject())
            {
                return;
            }
            JsonNode usedNode = value.get("used_percentage");
            if (usedNode == null || !usedNode.isNumber())
            {
                return;
            }
            String windowId = entry.getKey();
            String label = switch (windowId)
            {
                case "five_hour" -> "5 小时窗口";
                case "seven_day" -> "7 天窗口";
                case "seven_day_opus" -> "7 天 Opus 窗口";
                default -> windowId;
            };
            Instant resetAt = null;
            String reset = text(value, "resets_at", "reset_at");
            if (reset != null)
            {
                try
                {
                    resetAt = Instant.parse(reset);
                }
                catch (Exception ignored)
                {
                    resetAt = null;
                }
            }
            quotas.add(new QuotaWindow(
                    null,
                    "Claude 账户（来源未提供账户 ID）",
                    windowId,
                    label,
                    usedNode.asDouble(),
                    100.0,
                    null,
                    "%",
                    resetAt,
                    now,
                    "Claude Code statusLine",
                    "来源未提供账户 ID，不能与其他账户合并",
                    false));
        });
        return quotas;
    }
}
