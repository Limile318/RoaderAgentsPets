package com.roaderagent.core.domain;

/**
 * Outcome evidence for the current task. TURN_ENDED never means success; only a source
 * explicitly marking a task completed or failed changes these values.
 */
public enum TaskOutcome
{
    UNKNOWN("结果未知"),
    TURN_ENDED("本轮已结束，整体结果未知"),
    COMPLETED_BY_SOURCE("来源标记任务完成"),
    FAILED_BY_SOURCE("来源标记失败"),
    INTERRUPTED_BY_SOURCE("来源标记中断");

    private final String displayName;

    TaskOutcome(String displayName)
    {
        this.displayName = displayName;
    }

    /**
     * Returns the panel label.
     *
     * @return display label
     */
    public String displayName()
    {
        return displayName;
    }
}
