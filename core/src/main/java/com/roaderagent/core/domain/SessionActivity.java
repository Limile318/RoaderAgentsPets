package com.roaderagent.core.domain;

/**
 * Activity inferred only from explicit source events. It is not a health check and does not
 * assert that a task succeeded.
 */
public enum SessionActivity
{
    UNKNOWN("状态未知"),
    RUNNING("运行中"),
    WAITING_FOR_USER("待处理"),
    TURN_ENDED("本轮结束"),
    IDLE("空闲");

    private final String displayName;

    SessionActivity(String displayName)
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
