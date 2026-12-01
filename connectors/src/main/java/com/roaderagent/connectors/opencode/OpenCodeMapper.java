package com.roaderagent.connectors.opencode;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.QuotaWindow;
import com.roaderagent.core.domain.SessionActivity;
import com.roaderagent.core.domain.TaskOutcome;
import com.roaderagent.core.protocol.EnvelopeCodec;
import com.roaderagent.core.protocol.EventEnvelope;
import com.roaderagent.core.util.Ids;
import com.roaderagent.core.util.TextSanitizer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Maps the verified OpenCode 2.4.2 session, permission, form and event schemas into normalized
 * facts. Mapping is conservative: unknown event types are ignored and raw prompts, resources
 * and tool output never enter an envelope.
 */
public final class OpenCodeMapper
{
    public static final String SOURCE = "OpenCode 本机服务 API";

    /**
     * Maps one session from /api/session.
     *
     * @param node session info
     * @param active whether /api/session/active contains the id
     * @return view or null when the id is missing
     */
    public OpenCodeSessionView session(JsonNode node, boolean active)
    {
        if (node == null || !node.isObject())
        {
            return null;
        }
        String id = text(node, "id");
        if (id == null)
        {
            return null;
        }
        String directory = text(node.path("location"), "directory");
        if (directory == null)
        {
            directory = text(node, "directory");
        }
        String title = TextSanitizer.singleLine(text(node, "title"), 120);
        String model = null;
        JsonNode modelNode = node.get("model");
        if (modelNode != null && modelNode.isObject())
        {
            String modelId = text(modelNode, "id");
            String provider = text(modelNode, "providerID");
            model = provider == null ? modelId : (modelId == null ? provider : provider + " / " + modelId);
        }
        Instant updated = epochMillis(node.path("time").get("updated"));
        if (updated == null)
        {
            updated = epochMillis(node.get("updated"));
        }
        String outcomeText = text(node, "outcome");
        TaskOutcome outcome = switch (outcomeText == null ? "" : outcomeText)
        {
            case "succeeded" -> TaskOutcome.COMPLETED_BY_SOURCE;
            case "failed" -> TaskOutcome.FAILED_BY_SOURCE;
            case "interrupted" -> TaskOutcome.INTERRUPTED_BY_SOURCE;
            default -> null;
        };
        SessionActivity activity = active ? SessionActivity.RUNNING
                : (outcome == null ? SessionActivity.IDLE : SessionActivity.TURN_ENDED);
        ContextInfo context = context(node.get("tokens"), updated);
        List<QuotaWindow> quotas = cost(node.get("cost"), updated);
        return new OpenCodeSessionView(id, title, directory,
                projectName(directory), model, activity, outcome, context, quotas,
                updated == null ? Instant.now() : updated, active);
    }

    /**
     * Maps a session list.
     *
     * @param data array
     * @param active active-session map
     * @return views
     */
    public List<OpenCodeSessionView> sessions(JsonNode data, JsonNode active)
    {
        List<OpenCodeSessionView> views = new ArrayList<>();
        if (data == null || !data.isArray())
        {
            return views;
        }
        for (JsonNode node : data)
        {
            String id = text(node, "id");
            boolean isActive = id != null && active != null && active.has(id);
            OpenCodeSessionView view = session(node, isActive);
            if (view != null)
            {
                views.add(view);
            }
        }
        return views;
    }

    /**
     * Maps a pending permission list.
     *
     * @param data array
     * @return pending facts
     */
    public List<PendingView> permissions(JsonNode data)
    {
        List<PendingView> result = new ArrayList<>();
        if (data == null || !data.isArray())
        {
            return result;
        }
        for (JsonNode node : data)
        {
            String id = text(node, "id");
            String sessionId = text(node, "sessionID");
            if (id == null || sessionId == null)
            {
                continue;
            }
            String action = TextSanitizer.singleLine(text(node, "action"), 80);
            String message = TextSanitizer.singleLine(text(node, "message"), 160);
            String summary = "权限请求" + (action == null ? "" : "：" + action)
                    + (message == null ? "" : " · " + message);
            result.add(new PendingView(id, sessionId, EventKind.PERMISSION_REQUEST,
                    TextSanitizer.singleLine(summary, 160), "OpenCode 原生权限请求"));
        }
        return result;
    }

    /**
     * Maps a pending form list.
     *
     * @param data array
     * @return pending facts
     */
    public List<PendingView> forms(JsonNode data)
    {
        List<PendingView> result = new ArrayList<>();
        if (data == null || !data.isArray())
        {
            return result;
        }
        for (JsonNode node : data)
        {
            String id = text(node, "id");
            String sessionId = text(node, "sessionID");
            if (id == null || sessionId == null)
            {
                continue;
            }
            String title = TextSanitizer.singleLine(text(node, "title"), 120);
            String summary = "等待表单回答" + (title == null ? "" : "：" + title);
            result.add(new PendingView(id, sessionId, EventKind.USER_QUESTION,
                    TextSanitizer.singleLine(summary, 160), "OpenCode 原生表单"));
        }
        return result;
    }

    /**
     * Maps one server event.
     *
     * @param event event JSON
     * @param connectorId connector instance
     * @param projectName optional project label for alerts
     * @param projectPath optional project path for scope checks
     * @return envelope or empty
     */
    public Optional<EventEnvelope> event(
            JsonNode event,
            String connectorId,
            String projectName,
            String projectPath)
    {
        if (event == null || !event.isObject())
        {
            return Optional.empty();
        }
        String type = text(event, "type");
        String sessionId = sessionId(event);
        if (type == null || sessionId == null)
        {
            return Optional.empty();
        }
        String eventId = text(event, "id");
        Instant occurredAt = epochMillis(event.get("created"));
        JsonNode data = event.get("data");
        EventKind kind;
        String summary;
        String requestId = null;
        String outcome = null;
        String resolution = null;
        String actionCategory = null;
        String questionCategory = null;
        String stageCategory = null;
        switch (type)
        {
            case "session.execution.started" ->
            {
                kind = EventKind.EXECUTION_STARTED;
                summary = "执行开始";
                stageCategory = "PROGRESS";
            }
            case "session.execution.succeeded" ->
            {
                kind = EventKind.TASK_COMPLETED;
                summary = "来源标记本次执行成功";
                outcome = "succeeded";
                stageCategory = "COMPLETED";
            }
            case "session.execution.failed" ->
            {
                kind = EventKind.EXECUTION_FAILED;
                summary = "来源报告执行失败";
                outcome = "failed";
                stageCategory = "FAILED";
            }
            case "session.execution.interrupted" ->
            {
                kind = EventKind.TURN_STOPPED;
                summary = "本次执行被中断";
                outcome = "interrupted";
                stageCategory = "INTERRUPTED";
                String reason = text(data, "reason");
                if (reason != null)
                {
                    summary = summary + "（" + reason + "）";
                }
            }
            case "session.idle" ->
            {
                kind = EventKind.TURN_STOPPED;
                summary = "本轮结束（来源未在此事件给出终态）";
                stageCategory = "ENDED";
            }
            case "permission.asked" ->
            {
                kind = EventKind.PERMISSION_REQUEST;
                requestId = text(data, "id");
                String action = TextSanitizer.singleLine(text(data, "action"), 80);
                summary = "权限请求" + (action == null ? "" : "：" + action);
                actionCategory = com.roaderagent.core.role.ReplyEventFacts.Action.parse(action)
                        .map(Enum::name).orElse(null);
                stageCategory = "WAITING";
            }
            case "permission.replied" ->
            {
                kind = EventKind.REQUEST_RESOLVED;
                requestId = text(data, "requestID");
                resolution = text(data, "reply");
                summary = "权限请求已结束（" + (resolution == null ? "来源未说明" : resolution) + "）";
            }
            case "form.created" ->
            {
                kind = EventKind.USER_QUESTION;
                requestId = text(data.path("form"), "id");
                String title = TextSanitizer.singleLine(text(data.path("form"), "title"), 120);
                summary = "等待表单回答" + (title == null ? "" : "：" + title);
                questionCategory = questionCategory(data.path("form"));
                stageCategory = "WAITING";
            }
            case "form.replied" ->
            {
                kind = EventKind.REQUEST_RESOLVED;
                requestId = text(data, "id");
                resolution = "answered";
                summary = "表单已回答";
            }
            case "form.cancelled" ->
            {
                kind = EventKind.REQUEST_RESOLVED;
                requestId = text(data, "id");
                resolution = "withdrawn";
                summary = "表单已取消";
            }
            case "session.usage.updated" ->
            {
                kind = EventKind.USAGE_SNAPSHOT;
                summary = "用量更新";
            }
            case "session.model.selected" ->
            {
                kind = EventKind.USAGE_SNAPSHOT;
                summary = "模型更新";
            }
            case "session.created" ->
            {
                kind = EventKind.SESSION_STARTED;
                summary = "会话创建";
            }
            case "session.deleted" ->
            {
                kind = EventKind.CONNECTION_LOST;
                summary = "会话已删除";
            }
            default -> {
                return Optional.empty();
            }
        }
        String model = null;
        JsonNode modelNode = data == null ? null : data.get("model");
        if (modelNode != null && modelNode.isObject())
        {
            String modelId = text(modelNode, "id");
            String provider = text(modelNode, "providerID");
            model = provider == null ? modelId : (modelId == null ? provider : provider + " / " + modelId);
        }
        if (model == null && "session.model.selected".equals(type))
        {
            model = text(data, "model");
        }
        ContextInfo context = "session.usage.updated".equals(type)
                ? context(data == null ? null : data.get("tokens"), occurredAt) : null;
        List<QuotaWindow> quotas = "session.usage.updated".equals(type)
                ? cost(data == null ? null : data.get("cost"), occurredAt) : List.of();
        String safeEventId = eventId != null ? eventId
                : type + "|" + sessionId + "|" + (requestId == null ? "" : requestId)
                + "|" + (resolution == null ? "" : resolution);
        return Optional.of(new EventEnvelope(
                EnvelopeCodec.CURRENT_SCHEMA_VERSION,
                com.roaderagent.core.domain.AgentKind.OPENCODE.wireName(),
                connectorId,
                sessionId,
                kind.name(),
                TextSanitizer.singleLine(safeEventId, 200),
                requestId,
                Ids.random("oc"),
                occurredAt == null ? null : occurredAt.toString(),
                null,
                null,
                model,
                projectName,
                projectPath,
                TextSanitizer.singleLine(summary, TextSanitizer.SUMMARY_LIMIT),
                null,
                null,
                outcome,
                resolution,
                context,
                quotas,
                null,
                actionCategory,
                questionCategory,
                stageCategory));
    }

    /**
     * Maps a snapshot pending fact into a quiet-able envelope.
     *
     * @param pending pending fact
     * @param connectorId connector
     * @param projectName project label
     * @param projectPath project path
     * @param snapshotToken connection generation token, so a fresh snapshot can re-confirm an
     *                      unverified request without re-alerting it
     * @return envelope
     */
    public EventEnvelope pendingEnvelope(
            PendingView pending,
            String connectorId,
            String projectName,
            String projectPath,
            String snapshotToken)
    {
        return new EventEnvelope(
                EnvelopeCodec.CURRENT_SCHEMA_VERSION,
                com.roaderagent.core.domain.AgentKind.OPENCODE.wireName(),
                connectorId,
                pending.sessionId(),
                pending.kind().name(),
                "snapshot|" + pending.requestId() + "|" + pending.kind().name()
                        + "|" + (snapshotToken == null ? "" : snapshotToken),
                pending.requestId(),
                Ids.random("ocs"),
                Instant.now().toString(),
                null,
                null,
                null,
                projectName,
                projectPath,
                pending.summary(),
                pending.detail(),
                null,
                null,
                null,
                null,
                List.of(),
                null);
    }

    private String questionCategory(JsonNode form)
    {
        if (form == null || !form.isObject())
        {
            return null;
        }
        for (String field : List.of("controls", "fields", "questions", "options"))
        {
            JsonNode array = form.get(field);
            if (array == null || !array.isArray())
            {
                continue;
            }
            for (JsonNode control : array)
            {
                String type = text(control, "type");
                java.util.Optional<com.roaderagent.core.role.ReplyEventFacts.Question> category =
                        com.roaderagent.core.role.ReplyEventFacts.Question.parse(type);
                if (category.isPresent())
                {
                    return category.get().name();
                }
            }
        }
        return null;
    }

    private String sessionId(JsonNode event)
    {
        String direct = text(event, "sessionID");
        if (direct != null)
        {
            return direct;
        }
        JsonNode data = event.get("data");
        String fromData = text(data, "sessionID");
        if (fromData != null)
        {
            return fromData;
        }
        return text(data.path("form"), "sessionID");
    }

    private ContextInfo context(JsonNode tokens, Instant observedAt)
    {
        if (tokens == null || !tokens.isObject())
        {
            return ContextInfo.unknown("OpenCode 快照未提供 token 用量");
        }
        long cumulative = number(tokens, "input") + number(tokens, "output")
                + number(tokens, "reasoning");
        JsonNode cache = tokens.get("cache");
        if (cache != null && cache.isObject())
        {
            cumulative += number(cache, "read") + number(cache, "write");
        }
        if (cumulative <= 0 && !tokens.has("input"))
        {
            return ContextInfo.unknown("OpenCode 快照未提供 token 用量");
        }
        return new ContextInfo(null, null, null, cumulative, "tokens", SOURCE, observedAt,
                "OpenCode 会话累计 token，非上下文占用；来源未提供容量");
    }

    private List<QuotaWindow> cost(JsonNode costNode, Instant observedAt)
    {
        if (costNode == null || !costNode.isNumber() || costNode.asDouble() < 0)
        {
            return List.of();
        }
        return List.of(new QuotaWindow(
                null,
                "OpenCode 会话（来源未提供账户 ID）",
                "session-cost",
                "会话累计成本",
                costNode.asDouble(),
                null,
                null,
                "USD",
                null,
                observedAt == null ? Instant.now() : observedAt,
                SOURCE,
                "来源只提供估算成本，未提供账户额度或上限",
                false));
    }

    private long number(JsonNode node, String field)
    {
        JsonNode value = node.get(field);
        return value != null && value.isNumber() ? Math.max(0, value.asLong()) : 0;
    }

    private Instant epochMillis(JsonNode node)
    {
        if (node == null || !node.isNumber())
        {
            return null;
        }
        long value = node.asLong();
        return value <= 0 ? null : Instant.ofEpochMilli(value);
    }

    private String projectName(String directory)
    {
        if (directory == null || directory.isBlank())
        {
            return null;
        }
        try
        {
            java.nio.file.Path name = java.nio.file.Path.of(directory).getFileName();
            return name == null ? null : name.toString();
        }
        catch (Exception exception)
        {
            return null;
        }
    }

    private String text(JsonNode node, String field)
    {
        if (node == null)
        {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull() || !value.isValueNode())
        {
            return null;
        }
        String text = value.asText();
        return text.isBlank() ? null : TextSanitizer.singleLine(text, 300);
    }

    /**
     * One pending request fact from a snapshot.
     *
     * @param requestId native request id
     * @param sessionId native session id
     * @param kind event kind
     * @param summary safe summary
     * @param detail safe detail
     */
    public record PendingView(
            String requestId,
            String sessionId,
            EventKind kind,
            String summary,
            String detail)
    {
    }
}
