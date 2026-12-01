package com.roaderagent.core.domain;

/**
 * Event freshness. Silence only lowers freshness; it never asserts that a task ended or that a
 * pending request was resolved.
 */
public enum Freshness
{
    UNKNOWN,
    FRESH,
    AGING,
    STALE;

    /**
     * Returns a short user-facing label.
     *
     * @return label
     */
    public String displayName()
    {
        return switch (this)
        {
            case UNKNOWN -> "等待首次更新";
            case FRESH -> "新鲜";
            case AGING -> "一段时间未更新";
            case STALE -> "较久未更新";
        };
    }
}
