package com.roaderagent.core.role;

/**
 * Fixed reason categories. They are safe to show in the bubble and settings page; no raw error
 * text or service response is carried.
 */
public enum ReplyReason
{
    NONE(""),
    RULE_HIT("命中规则"),
    FACT_MISMATCH("事实不符"),
    INCOMPLETE("句子不完整"),
    INVALID_FORMAT("格式无效"),
    LENGTH_EXCEEDED("长度超限"),
    AUTH("鉴权失败"),
    RATE_LIMIT("服务限流"),
    NETWORK("网络不可用"),
    TIMEOUT("超时"),
    CONFIG("当前配置不可用"),
    QUEUE_FULL("请求队列已满"),
    DUPLICATE("同一事件已处理"),
    BUDGET_UNVERIFIED("供应商预算无法核实"),
    CONTEXT_BUDGET("输入预算超限"),
    EXTRACTION_LIMIT("单条取数超限"),
    ENHANCEMENT_OFF("增强未开启"),
    DISABLED("模型回复未启用");

    private final String label;

    ReplyReason(String label)
    {
        this.label = label;
    }

    public String label()
    {
        return label;
    }

    /**
     * Maps a display-validation rejection to the fixed diagnostic reason.
     *
     * @param reason validator reason
     * @return shared reason
     */
    public static ReplyReason fromValidation(ReplyLinePolicy.Reason reason)
    {
        if (reason == null)
        {
            return NONE;
        }
        return switch (reason)
        {
            case RULE_HIT -> RULE_HIT;
            case FACT_MISMATCH -> FACT_MISMATCH;
            case INCOMPLETE -> INCOMPLETE;
            case INVALID_FORMAT -> INVALID_FORMAT;
            case LENGTH_EXCEEDED -> LENGTH_EXCEEDED;
            case CONFIG_INVALID -> CONFIG;
            default -> NONE;
        };
    }
}
