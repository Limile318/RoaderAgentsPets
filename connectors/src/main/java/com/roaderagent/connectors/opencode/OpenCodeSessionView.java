package com.roaderagent.connectors.opencode;

import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.QuotaWindow;
import com.roaderagent.core.domain.SessionActivity;
import com.roaderagent.core.domain.TaskOutcome;

import java.time.Instant;
import java.util.List;

/**
 * Field-accurate view of one OpenCode session. Only fields verified against the 2.4.2 API are
 * read; prompts, messages and tool output are never copied.
 *
 * @param id native session id
 * @param title bounded session title
 * @param directory project directory
 * @param projectName display project name
 * @param model model identifier
 * @param activity source activity, null when the snapshot does not prove activity
 * @param outcome outcome reported by the source, null when unknown
 * @param context cumulative token usage, not context occupancy
 * @param quotas cost window
 * @param updatedAt last source update
 * @param activeSession true when present in /api/session/active
 */
public record OpenCodeSessionView(
        String id,
        String title,
        String directory,
        String projectName,
        String model,
        SessionActivity activity,
        TaskOutcome outcome,
        ContextInfo context,
        List<QuotaWindow> quotas,
        Instant updatedAt,
        boolean activeSession)
{
    public OpenCodeSessionView
    {
        quotas = quotas == null ? List.of() : List.copyOf(quotas);
    }
}
