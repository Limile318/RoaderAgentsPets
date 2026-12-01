package com.roaderagent.core.render;

/**
 * One safe count row sent to the renderer. It carries only the product agent type, its display
 * name and positive session counts; no session id, project or event detail is available.
 *
 * <p>The two numbers describe the same set of sessions: a session that has a verified open
 * permission request is counted only in {@code permissionPendingCount}, never in
 * {@code count}. A row is sent only when at least one of them is positive.</p>
 *
 * @param agentWire stable agent wire name
 * @param displayName product display name
 * @param count positive distinct executing session count
 * @param permissionPendingCount positive distinct permission-pending session count
 */
public record AgentCountRow(String agentWire, String displayName, int count,
        int permissionPendingCount)
{
    public AgentCountRow
    {
        count = Math.max(0, count);
        permissionPendingCount = Math.max(0, permissionPendingCount);
    }

    /**
     * Compatibility constructor for payloads written before permission counts existed.
     *
     * @param agentWire stable agent wire name
     * @param displayName product display name
     * @param count positive distinct session count
     */
    public AgentCountRow(String agentWire, String displayName, int count)
    {
        this(agentWire, displayName, count, 0);
    }

    /**
     * Returns the full text drawn below the avatar.
     *
     * @return count text
     */
    public String text()
    {
        if (count <= 0 && permissionPendingCount <= 0)
        {
            return displayName + " 执行中 0";
        }
        StringBuilder builder = new StringBuilder(displayName).append(' ');
        if (count > 0)
        {
            builder.append("执行中 ").append(count);
        }
        if (permissionPendingCount > 0)
        {
            if (count > 0)
            {
                builder.append(" · ");
            }
            builder.append("权限待审批 ").append(permissionPendingCount);
        }
        return builder.toString();
    }
}
