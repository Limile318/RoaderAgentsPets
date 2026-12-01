package com.roaderagent.core.domain;

/**
 * Installation and authorization state of a source. It is independent from process liveness,
 * event freshness and session activity.
 */
public enum AccessState
{
    NOT_CONFIGURED,
    AWAITING_NATIVE_TRUST,
    NEEDS_RESTART,
    AWAITING_VERIFICATION,
    ACTIVE,
    SOURCE_UNAVAILABLE,
    DISABLED;

    /**
     * Returns a short user-facing label.
     *
     * @return label
     */
    public String displayName()
    {
        return switch (this)
        {
            case NOT_CONFIGURED -> "未配置";
            case AWAITING_NATIVE_TRUST -> "等待原生信任";
            case NEEDS_RESTART -> "需重开原工具";
            case AWAITING_VERIFICATION -> "等待验证";
            case ACTIVE -> "已生效";
            case SOURCE_UNAVAILABLE -> "来源暂不可用";
            case DISABLED -> "已停用";
        };
    }
}
