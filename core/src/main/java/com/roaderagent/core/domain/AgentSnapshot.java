package com.roaderagent.core.domain;

/**
 * Immutable Agent-level projection. It contains no session id, project, path, message or tool
 * detail, so it is safe for the panel, tray, renderer count rows and role-line model.
 *
 * <p>The execution count and the permission-pending count are mutually exclusive per session:
 * a session with a verified open permission request contributes only to the latter.</p>
 *
 * @param agent product agent type
 * @param status aggregated state
 * @param hasPending true when at least one trusted request still needs the user
 * @param runningCount number of distinct sessions with trusted current execution evidence
 * @param permissionPendingCount number of distinct sessions with a verified open permission
 *        request
 */
public record AgentSnapshot(
        AgentKind agent,
        AgentStatus status,
        boolean hasPending,
        int runningCount,
        int permissionPendingCount)
{
    public AgentSnapshot
    {
        if (agent == null || status == null)
        {
            throw new IllegalArgumentException("agent and status are required");
        }
        runningCount = Math.max(0, runningCount);
        permissionPendingCount = Math.max(0, permissionPendingCount);
    }

    /**
     * Compatibility constructor for callers written before permission counts existed.
     *
     * @param agent product agent type
     * @param status aggregated state
     * @param hasPending true when a request still needs the user
     * @param runningCount distinct executing sessions
     */
    public AgentSnapshot(AgentKind agent, AgentStatus status, boolean hasPending,
            int runningCount)
    {
        this(agent, status, hasPending, runningCount, 0);
    }

    /**
     * Returns the product display name.
     *
     * @return display name
     */
    public String displayName()
    {
        return agent.displayName();
    }

    /**
     * Returns the one-line panel row, for example {@code Codex — 执行中 · 待处理}.
     *
     * @return row text
     */
    public String rowText()
    {
        StringBuilder builder = new StringBuilder();
        builder.append(displayName()).append(" — ").append(panelStatusText());
        return builder.toString();
    }

    /**
     * Returns the status area of the panel row. Positive counts take precedence; otherwise the
     * confirmable state is used. The row never exposes session identities.
     *
     * @return status text for the Agent row
     */
    public String panelStatusText()
    {
        String counts = countsText();
        if (counts != null)
        {
            return counts;
        }
        if (hasPending && status != AgentStatus.PENDING)
        {
            return status.displayName() + " · 有待处理";
        }
        return status.displayName();
    }

    /**
     * Returns the count text without the Agent name, for example
     * {@code 执行中 1 · 权限待审批 1}.
     *
     * @return count text or null when both counts are zero
     */
    public String countsText()
    {
        if (runningCount <= 0 && permissionPendingCount <= 0)
        {
            return null;
        }
        StringBuilder builder = new StringBuilder();
        if (runningCount > 0)
        {
            builder.append("执行中 ").append(runningCount);
        }
        if (permissionPendingCount > 0)
        {
            if (builder.length() > 0)
            {
                builder.append(" · ");
            }
            builder.append("权限待审批 ").append(permissionPendingCount);
        }
        return builder.toString();
    }

    /**
     * Returns the avatar count row, for example {@code Codex 执行中 2} or
     * {@code Codex 执行中 1 · 权限待审批 1}.
     *
     * @return count text or null when this agent does not occupy a count row
     */
    public String countText()
    {
        String counts = countsText();
        return counts == null ? null : displayName() + " " + counts;
    }

    /**
     * Indicates whether this agent has a positive execution or permission-pending count.
     *
     * @return true when a count row must be shown
     */
    public boolean counted()
    {
        return runningCount > 0 || permissionPendingCount > 0;
    }
}
