package com.roaderagent.core.mapping;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.QuotaWindow;
import com.roaderagent.core.protocol.EventEnvelope;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Maps Claude Code statusLine snapshots. Percentages are kept as native percentages; no
 * percentage is derived from unrelated token counters.
 */
public final class StatusLineMapper
{
    /**
     * Maps a status line JSON payload to a usage snapshot.
     *
     * @param payload status line payload
     * @return envelope or empty when the payload has no session identity
     */
    public Optional<EventEnvelope> map(HookPayload payload)
    {
        JsonNode json = payload.json();
        String sessionId = HookSupport.text(json, "session_id", "sessionId");
        if (sessionId == null)
        {
            return Optional.empty();
        }
        String cwd = HookSupport.text(json, "cwd", "working_directory", "workingDirectory");
        String projectName = HookSupport.projectName(cwd);
        String model = HookSupport.model(json);
        ContextInfo context = context(json, payload.now());
        List<QuotaWindow> quotas = HookSupport.rateLimits(json, payload.now());
        return Optional.of(HookSupport.envelope(payload, sessionId,
                EventKind.USAGE_SNAPSHOT, null, null,
                "状态栏用量更新", null, null, null, null,
                model, projectName, cwd, context, quotas));
    }

    private ContextInfo context(JsonNode json, Instant now)
    {
        JsonNode window = json.get("context_window");
        if (window == null || !window.isObject())
        {
            return null;
        }
        Double percent = number(window, "used_percentage", "usedPercent");
        Long capacity = longValue(window, "context_window_size", "size", "capacity");
        if (percent == null && capacity == null)
        {
            return null;
        }
        String note = percent != null
                ? "来源原生上下文百分比；未提供同口径用量分子"
                : "来源提供容量，未提供上下文用量";
        return new ContextInfo(null, capacity, percent, null, "tokens",
                "Claude Code statusLine", now, note);
    }

    private Double number(JsonNode node, String... fields)
    {
        for (String field : fields)
        {
            JsonNode value = node.get(field);
            if (value != null && value.isNumber())
            {
                return value.asDouble();
            }
        }
        return null;
    }

    private Long longValue(JsonNode node, String... fields)
    {
        for (String field : fields)
        {
            JsonNode value = node.get(field);
            if (value != null && value.isNumber())
            {
                return value.asLong();
            }
        }
        return null;
    }
}
