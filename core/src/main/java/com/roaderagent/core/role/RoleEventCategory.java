package com.roaderagent.core.role;

import com.roaderagent.core.domain.EventKind;

/**
 * The four fixed script categories used by the role card preview and bubble.
 */
public enum RoleEventCategory
{
    PERMISSION("申请权限"),
    TURN_END("本轮结束"),
    PROGRESS("关键进度"),
    FAILURE("失败");

    private final String displayName;

    RoleEventCategory(String displayName)
    {
        this.displayName = displayName;
    }

    /**
     * Returns the preview section name.
     *
     * @return display name
     */
    public String displayName()
    {
        return displayName;
    }

    /**
     * Maps an event kind to a script category without changing the event fact.
     *
     * @param kind event kind
     * @return category
     */
    public static RoleEventCategory fromEventKind(EventKind kind)
    {
        return switch (kind)
        {
            case PERMISSION_REQUEST, USER_QUESTION -> PERMISSION;
            case TURN_STOPPED, TASK_COMPLETED -> TURN_END;
            case ERROR, CONNECTION_LOST, EXECUTION_FAILED -> FAILURE;
            default -> PROGRESS;
        };
    }

    /**
     * Parses a category from Chinese or English labels.
     *
     * @param value incoming label
     * @return category or empty
     */
    public static java.util.Optional<RoleEventCategory> fromLabel(String value)
    {
        if (value == null)
        {
            return java.util.Optional.empty();
        }
        String normalized = value.strip();
        for (RoleEventCategory category : values())
        {
            if (category.displayName.equals(normalized) || category.name().equalsIgnoreCase(normalized))
            {
                return java.util.Optional.of(category);
            }
        }
        if (normalized.contains("权限") || normalized.contains("待答") || normalized.equalsIgnoreCase("permission"))
        {
            return java.util.Optional.of(PERMISSION);
        }
        if (normalized.contains("结束") || normalized.contains("完成") || normalized.equalsIgnoreCase("turn_end"))
        {
            return java.util.Optional.of(TURN_END);
        }
        if (normalized.contains("失败") || normalized.contains("错误") || normalized.equalsIgnoreCase("failure"))
        {
            return java.util.Optional.of(FAILURE);
        }
        if (normalized.contains("进度") || normalized.equalsIgnoreCase("progress"))
        {
            return java.util.Optional.of(PROGRESS);
        }
        return java.util.Optional.empty();
    }
}
