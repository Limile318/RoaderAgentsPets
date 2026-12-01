package com.roaderagent.core.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;

/**
 * Context usage with explicit provenance. A percentage is computed only from a native
 * percentage or from used and capacity expressed in the same unit. Cumulative tokens are a
 * separate field and are never treated as context occupancy.
 *
 * @param usedTokens tokens currently in context, null when unknown
 * @param capacityTokens context capacity, null when unknown
 * @param nativePercent percentage supplied by the source, null when unknown
 * @param cumulativeTokens cumulative tokens supplied by the source, null when unknown
 * @param unit unit for used and capacity, for example "tokens"
 * @param source data source label
 * @param updatedAt observation time, null when never observed
 * @param note missing-value reason or basis explanation
 */
public record ContextInfo(
        Long usedTokens,
        Long capacityTokens,
        Double nativePercent,
        Long cumulativeTokens,
        String unit,
        String source,
        Instant updatedAt,
        String note)
{
    public ContextInfo
    {
        if (usedTokens != null && usedTokens < 0)
        {
            throw new IllegalArgumentException("usedTokens must not be negative");
        }
        if (capacityTokens != null && capacityTokens < 0)
        {
            throw new IllegalArgumentException("capacityTokens must not be negative");
        }
        if (cumulativeTokens != null && cumulativeTokens < 0)
        {
            throw new IllegalArgumentException("cumulativeTokens must not be negative");
        }
        if (nativePercent != null && (nativePercent < 0 || nativePercent > 100))
        {
            throw new IllegalArgumentException("nativePercent must be between 0 and 100");
        }
    }

    /**
     * Unknown context usage with an explicit reason.
     *
     * @param reason why the value is unavailable
     * @return unknown metric
     */
    public static ContextInfo unknown(String reason)
    {
        return new ContextInfo(null, null, null, null, null, "未提供", null, reason);
    }

    /**
     * Indicates whether any context metric is present.
     *
     * @return true when at least one value is known
     */
    public boolean hasAnyValue()
    {
        return usedTokens != null || capacityTokens != null || nativePercent != null || cumulativeTokens != null;
    }

    /**
     * Returns a reliable percentage. Used and capacity must both be present, and capacity
     * must be positive.
     *
     * @return percentage or empty when the basis is incomplete
     */
    public OptionalDouble percentage()
    {
        if (nativePercent != null)
        {
            return OptionalDouble.of(nativePercent);
        }
        if (usedTokens != null && capacityTokens != null && capacityTokens > 0)
        {
            double ratio = usedTokens.doubleValue() / capacityTokens.doubleValue() * 100.0;
            return OptionalDouble.of(Math.max(0.0, Math.min(100.0, ratio)));
        }
        return OptionalDouble.empty();
    }

    /**
     * Returns the panel text for the context area.
     *
     * @return human-readable text with unit and source
     */
    public String displayText()
    {
        OptionalDouble percent = percentage();
        if (percent.isPresent())
        {
            String base = String.format(java.util.Locale.ROOT, "%.1f%%", percent.getAsDouble());
            if (usedTokens != null && capacityTokens != null)
            {
                base += "（" + usedTokens + " / " + capacityTokens + " " + unitOrDefault() + "）";
            }
            return base;
        }
        if (usedTokens != null)
        {
            String text = usedTokens + " " + unitOrDefault();
            if (capacityTokens == null)
            {
                text += "（容量未提供）";
            }
            return text;
        }
        if (cumulativeTokens != null)
        {
            return "累计 " + cumulativeTokens + " tokens（非上下文占用）";
        }
        if (capacityTokens != null)
        {
            return "容量 " + capacityTokens + " " + unitOrDefault() + "（用量未提供）";
        }
        return "未提供";
    }

    /**
     * Returns the basis explanation, which is shown next to the value.
     *
     * @return short explanation
     */
    public String basisText()
    {
        if (nativePercent != null)
        {
            return "来源原生百分比";
        }
        if (usedTokens != null && capacityTokens != null && capacityTokens > 0)
        {
            return "用量与容量同口径";
        }
        if (usedTokens != null)
        {
            return "仅用量，无法计算占比";
        }
        if (cumulativeTokens != null)
        {
            return "仅累计 token";
        }
        return "未提供";
    }

    /**
     * Returns the unit or a neutral fallback.
     *
     * @return unit text
     */
    public String unitOrDefault()
    {
        return unit == null || unit.isBlank() ? "tokens" : unit;
    }

    /**
     * Returns the observation time if known.
     *
     * @return updated time
     */
    public Optional<Instant> updatedTime()
    {
        return Optional.ofNullable(updatedAt);
    }

    /**
     * Returns cumulative tokens when known.
     *
     * @return cumulative value
     */
    public OptionalLong cumulative()
    {
        return cumulativeTokens == null ? OptionalLong.empty() : OptionalLong.of(cumulativeTokens);
    }

    /**
     * Returns used tokens when known.
     *
     * @return used value
     */
    public OptionalLong used()
    {
        return usedTokens == null ? OptionalLong.empty() : OptionalLong.of(usedTokens);
    }

    /**
     * Returns capacity tokens when known.
     *
     * @return capacity value
     */
    public OptionalLong capacity()
    {
        return capacityTokens == null ? OptionalLong.empty() : OptionalLong.of(capacityTokens);
    }
}
