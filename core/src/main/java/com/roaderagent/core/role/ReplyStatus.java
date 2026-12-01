package com.roaderagent.core.role;

/**
 * Fixed processing states used by the test-mode diagnostic area.
 */
public enum ReplyStatus
{
    REQUESTING("模型请求中"),
    ACCEPTED("模型回复通过"),
    FILTERED("已过滤"),
    FALLBACK("已回退"),
    SKIPPED("未请求"),
    TIMEOUT("模型回复超时（60 秒）");

    private final String label;

    ReplyStatus(String label)
    {
        this.label = label;
    }

    public String label()
    {
        return label;
    }
}
