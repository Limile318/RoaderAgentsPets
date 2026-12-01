package com.roaderagent.core.mapping;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds the Claude Code status line text. It only prints values the source supplied, and it
 * never writes approval JSON or control instructions.
 */
public final class StatusLineFormatter
{
    /**
     * Formats a status line.
     *
     * @param json status line input
     * @return one-line text
     */
    public String format(JsonNode json)
    {
        List<String> parts = new ArrayList<>();
        String model = HookSupport.model(json);
        if (model != null)
        {
            parts.add(model);
        }
        JsonNode window = json.get("context_window");
        if (window != null && window.isObject())
        {
            JsonNode percent = window.get("used_percentage");
            if (percent != null && percent.isNumber())
            {
                parts.add(String.format(java.util.Locale.ROOT, "上下文 %.0f%%", percent.asDouble()));
            }
        }
        JsonNode limits = json.get("rate_limits");
        if (limits != null && limits.isObject())
        {
            JsonNode fiveHour = limits.get("five_hour");
            if (fiveHour != null && fiveHour.isObject())
            {
                JsonNode used = fiveHour.get("used_percentage");
                if (used != null && used.isNumber())
                {
                    parts.add(String.format(java.util.Locale.ROOT, "5h %.0f%%", used.asDouble()));
                }
            }
            JsonNode sevenDay = limits.get("seven_day");
            if (sevenDay != null && sevenDay.isObject())
            {
                JsonNode used = sevenDay.get("used_percentage");
                if (used != null && used.isNumber())
                {
                    parts.add(String.format(java.util.Locale.ROOT, "7d %.0f%%", used.asDouble()));
                }
            }
        }
        if (parts.isEmpty())
        {
            return "Claude Code";
        }
        return String.join(" | ", parts);
    }
}
