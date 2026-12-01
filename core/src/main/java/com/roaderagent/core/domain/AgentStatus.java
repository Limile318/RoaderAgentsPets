package com.roaderagent.core.domain;

/**
 * Agent-level state derived from trusted evidence. It never implies that an individual session
 * is selected or that a task succeeded. The labels are shared by the panel, tray and alerts.
 */
public enum AgentStatus
{
    EXECUTING("执行中"),
    PENDING("待处理"),
    IDLE("后台空闲"),
    UNCONFIRMED("在后台 · 状态不可确认");

    private final String displayName;

    AgentStatus(String displayName)
    {
        this.displayName = displayName;
    }

    /**
     * Returns the user-facing status label.
     *
     * @return display label
     */
    public String displayName()
    {
        return displayName;
    }
}
