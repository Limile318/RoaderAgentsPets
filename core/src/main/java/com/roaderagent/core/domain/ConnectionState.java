package com.roaderagent.core.domain;

/**
 * Connection lifecycle shown to the user. A single hook invocation is not a long-lived
 * connection, so silence only lowers freshness and never proves a disconnect.
 */
public enum ConnectionState
{
    NEEDS_SETUP("待配置"),
    AWAITING_FIRST_EVENT("等待首条事件"),
    CONNECTED("已连接"),
    STALE("近期未收到"),
    DISCONNECTED("来源断开"),
    CAPABILITY_UNAVAILABLE("能力不可用");

    private final String displayName;

    ConnectionState(String displayName)
    {
        this.displayName = displayName;
    }

    /**
     * Returns the Chinese label used in the panel.
     *
     * @return display label
     */
    public String displayName()
    {
        return displayName;
    }
}
