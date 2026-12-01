package com.roaderagent.core.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * One quota window as reported by a source. Quotas belong to an account and a window, not to
 * a session; sessions that share an account and window are marked shared instead of summed.
 *
 * @param accountRef opaque source account reference, null when the source does not identify one
 * @param accountLabel safe account label for display
 * @param windowId stable window identifier, for example a five-hour window or a weekly window
 * @param windowLabel display label for the window
 * @param used used amount in the unit, null when unknown
 * @param limit total amount in the unit, null when unknown
 * @param remaining remaining amount in the unit, null when unknown
 * @param unit unit such as "%", "tokens" or "USD"
 * @param resetAt reset time, null when unknown
 * @param updatedAt observation time
 * @param source data source label
 * @param note limitation or missing-value reason
 * @param shared true when the same account and window were observed for several sessions
 */
public record QuotaWindow(
        String accountRef,
        String accountLabel,
        String windowId,
        String windowLabel,
        Double used,
        Double limit,
        Double remaining,
        String unit,
        Instant resetAt,
        Instant updatedAt,
        String source,
        String note,
        boolean shared)
{
    public QuotaWindow
    {
        if (used != null && used < 0)
        {
            throw new IllegalArgumentException("used must not be negative");
        }
        if (limit != null && limit < 0)
        {
            throw new IllegalArgumentException("limit must not be negative");
        }
        if (remaining != null && remaining < 0)
        {
            throw new IllegalArgumentException("remaining must not be negative");
        }
    }

    /**
     * Returns a copy marked as shared across sessions.
     *
     * @return shared copy
     */
    public QuotaWindow asShared()
    {
        return new QuotaWindow(accountRef, accountLabel, windowId, windowLabel, used, limit, remaining,
                unit, resetAt, updatedAt, source, note, true);
    }

    /**
     * Returns a reliable used percentage only when used and limit share the unit.
     *
     * @return percentage or empty
     */
    public OptionalDouble percentage()
    {
        if (used != null && limit != null && limit > 0)
        {
            return OptionalDouble.of(Math.max(0.0, Math.min(100.0, used / limit * 100.0)));
        }
        return OptionalDouble.empty();
    }

    /**
     * Returns the used percentage including a verifiable conversion from remaining and limit in
     * the same unit and window. Cumulative or cross-window values are never converted.
     *
     * @return used percentage or empty when the basis is not verifiable
     */
    public OptionalDouble usedPercentage()
    {
        OptionalDouble direct = percentage();
        if (direct.isPresent())
        {
            return direct;
        }
        if (remaining != null && limit != null && limit > 0)
        {
            double usedValue = Math.max(0.0, Math.min(limit, limit - remaining));
            return OptionalDouble.of(usedValue / limit * 100.0);
        }
        return OptionalDouble.empty();
    }

    /**
     * Returns a grouping key for shared-account detection. A missing account reference stays
     * unknown and is intentionally not merged with other accounts.
     *
     * @return key or empty when the account is unknown
     */
    public Optional<String> accountWindowKey()
    {
        if (accountRef == null || accountRef.isBlank())
        {
            return Optional.empty();
        }
        String window = windowId == null || windowId.isBlank() ? "unknown-window" : windowId;
        return Optional.of(accountRef + "\u001f" + window);
    }

    /**
     * Returns the panel display text.
     *
     * @return value with unit and window
     */
    public String displayText()
    {
        String window = windowLabel == null || windowLabel.isBlank() ? "额度窗口" : windowLabel;
        if (used == null && remaining == null && limit == null)
        {
            return window + "：未提供";
        }
        StringBuilder builder = new StringBuilder(window).append("：");
        OptionalDouble percent = percentage();
        if (percent.isPresent() && "%".equals(unit))
        {
            builder.append(String.format(java.util.Locale.ROOT, "已用 %.0f%%", used));
        }
        else if (used != null)
        {
            builder.append("已用 ").append(format(used)).append(" ").append(unitOrDefault());
            if (limit != null)
            {
                builder.append(" / ").append(format(limit)).append(" ").append(unitOrDefault());
            }
        }
        else if (remaining != null)
        {
            builder.append("剩余 ").append(format(remaining)).append(" ").append(unitOrDefault());
        }
        if (shared)
        {
            builder.append("（同账户多会话共享）");
        }
        return builder.toString();
    }

    private static String format(double value)
    {
        if (Math.abs(value - Math.rint(value)) < 0.0001)
        {
            return Long.toString(Math.round(value));
        }
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    private String unitOrDefault()
    {
        return unit == null || unit.isBlank() ? "单位未知" : unit;
    }
}
