package com.roaderagent.core.domain;

/**
 * Pending request lifecycle. Read and bubble-collapsed are deliberately separate flags and
 * never resolve a request.
 */
public enum PendingStatus
{
    ACTIVE("待处理"),
    UNVERIFIED("待验证"),
    CONFIRMED("已由你确认处理"),
    RESOLVED("已处理"),
    WITHDRAWN("已撤回"),
    EXPIRED("已过期");

    private final String displayName;

    PendingStatus(String displayName)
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

    /**
     * Indicates whether the request still demands the user's attention from the source.
     *
     * @return true only for ACTIVE
     */
    public boolean isOpen()
    {
        return this == ACTIVE;
    }

    /**
     * Indicates whether the request is retained but cannot be confirmed.
     *
     * @return true for UNVERIFIED
     */
    public boolean isUnverified()
    {
        return this == UNVERIFIED;
    }
}
