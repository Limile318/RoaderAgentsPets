package com.roaderagent.core.role;

/**
 * Safe processing status shown in test mode and in the settings diagnostic area. Only fixed
 * categories are exposed; candidate text, prompts, response bodies and exception details never
 * appear here.
 *
 * @param status processing status
 * @param reason fixed reason category
 */
public record ReplyDiagnosis(ReplyStatus status, ReplyReason reason)
{
    public ReplyDiagnosis
    {
        status = status == null ? ReplyStatus.SKIPPED : status;
        reason = reason == null ? ReplyReason.NONE : reason;
    }

    public static ReplyDiagnosis of(ReplyStatus status)
    {
        return new ReplyDiagnosis(status, ReplyReason.NONE);
    }

    public static ReplyDiagnosis of(ReplyStatus status, ReplyReason reason)
    {
        return new ReplyDiagnosis(status, reason);
    }

    /**
     * Returns the fixed test-mode label, for example "模型请求中" or "已过滤".
     *
     * @return label
     */
    public String label()
    {
        return status.label();
    }

    /**
     * Returns the safe reason label, empty when there is no reason.
     *
     * @return reason label
     */
    public String reasonLabel()
    {
        return reason.label();
    }

    /**
     * Returns "label · reason" for the diagnostic area.
     *
     * @return display text
     */
    public String displayText()
    {
        return reason == ReplyReason.NONE ? label() : label() + " · " + reason.label();
    }
}
