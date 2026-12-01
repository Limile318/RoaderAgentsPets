package com.roaderagent.core.role;

import java.util.List;
import java.util.Locale;

/**
 * Wording guard for desktop-pet lines. A role line may describe what was observed, but it must
 * not tell the user what to do, promise future monitoring, or turn a normal turn end into a
 * failure. This keeps the reminder a status signal; the factual area and source controls remain
 * the only place that explains the next step.
 */
public final class ReplyWordingPolicy
{
    private static final List<String> DIRECTIVE_MARKERS = List.of(
            "你可以", "您可以", "请你", "请您", "建议", "建议你", "记得", "别忘了", "最好", "应该",
            "先去看看", "先去看", "先看", "先核对", "去看看", "去看", "看一下", "看下", "看看",
            "回到", "返回", "打开", "点击", "点一下", "点个头", "处理", "操作", "核对",
            "试一下", "试一试", "盯着", "我会", "我先", "我继续", "我帮你", "我来", "速度",
            "往前走");

    private static final List<String> FAILURE_MARKERS = List.of(
            "失败", "错误", "出错", "异常", "问题", "崩溃", "报错", "不对劲", "故障");

    private ReplyWordingPolicy()
    {
    }

    /**
     * Returns the built-in operation-instruction markers. The editable common rule list starts
     * from an independent copy of this list.
     *
     * @return immutable marker list
     */
    public static List<String> directiveMarkers()
    {
        return DIRECTIVE_MARKERS;
    }

    /**
     * Returns the built-in failure markers. They are bound to normal turn-end wording only.
     *
     * @return immutable marker list
     */
    public static List<String> failureMarkers()
    {
        return FAILURE_MARKERS;
    }

    /**
     * Folds text for literal, case-insensitive containment matching.
     *
     * @param text candidate text
     * @return locale-independent folded text
     */
    public static String fold(String text)
    {
        return text == null ? "" : text.toLowerCase(Locale.ROOT);
    }

    /**
     * Indicates whether a line contains an operation instruction or a future promise.
     *
     * @param text candidate line
     * @return true when the line should be rejected
     */
    public static boolean containsDirective(String text)
    {
        if (text == null || text.isBlank())
        {
            return false;
        }
        String folded = fold(text);
        return DIRECTIVE_MARKERS.stream().anyMatch(folded::contains);
    }

    /**
     * Indicates whether a line describes a failure. Used only for normal turn-end wording.
     *
     * @param text candidate line
     * @return true when the line contains failure wording
     */
    public static boolean containsFailureWording(String text)
    {
        if (text == null || text.isBlank())
        {
            return false;
        }
        String folded = fold(text);
        return FAILURE_MARKERS.stream().anyMatch(folded::contains);
    }
}
