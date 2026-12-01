package com.roaderagent.app;

import com.roaderagent.core.alert.AlertPriority;

import java.time.Instant;
import java.util.List;

/**
 * Immutable content handed to the bubble. The role lines are already validated and wrapped;
 * the fact line comes from the committed event and never changes after the first frame. Only
 * the diagnostic text may be updated later with the same token.
 *
 * <p>The view action carries no target data itself. The main process keeps the local event
 * binding and uses only the display token from this content when the user clicks it.</p>
 *
 * @param token display token
 * @param eventKey source event key
 * @param priority alert priority
 * @param agentLabel Agent-level display name
 * @param roleLines validated logical wording lines
 * @param factLine committed factual summary
 * @param sourceLine safe source/time line, blank when not useful
 * @param diagnostic safe diagnostic text, blank when absent
 * @param createdAt event time
 * @param viewAvailable true when the local event binding has a specific session target
 */
public record ReplyDisplayContent(
        long token,
        String eventKey,
        AlertPriority priority,
        String agentLabel,
        List<String> roleLines,
        String factLine,
        String sourceLine,
        String diagnostic,
        Instant createdAt,
        boolean viewAvailable)
{
    public ReplyDisplayContent
    {
        roleLines = roleLines == null ? List.of() : List.copyOf(roleLines);
        priority = priority == null ? AlertPriority.NORMAL : priority;
    }

    /**
     * Compatibility constructor for callers written before the view action existed.
     *
     * @param token display token
     * @param eventKey source event key
     * @param priority alert priority
     * @param agentLabel Agent-level display name
     * @param roleLines validated logical wording lines
     * @param factLine committed factual summary
     * @param sourceLine safe source/time line
     * @param diagnostic safe diagnostic text
     * @param createdAt event time
     */
    public ReplyDisplayContent(long token, String eventKey, AlertPriority priority,
            String agentLabel, List<String> roleLines, String factLine, String sourceLine,
            String diagnostic, Instant createdAt)
    {
        this(token, eventKey, priority, agentLabel, roleLines, factLine, sourceLine, diagnostic,
                createdAt, false);
    }

    /**
     * Returns a copy with a different diagnostic area.
     *
     * @param text safe diagnostic text
     * @return copy
     */
    public ReplyDisplayContent withDiagnostic(String text)
    {
        return new ReplyDisplayContent(token, eventKey, priority, agentLabel, roleLines, factLine,
                sourceLine, text, createdAt, viewAvailable);
    }
}
