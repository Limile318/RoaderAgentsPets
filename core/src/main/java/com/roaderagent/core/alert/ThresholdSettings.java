package com.roaderagent.core.alert;

/**
 * User-enabled metric thresholds. Both default to off; percentages are constrained to 1-100.
 *
 * @param contextEnabled whether context usage may raise a reminder
 * @param contextPercent context threshold percentage
 * @param quotaEnabled whether quota usage may raise a reminder
 * @param quotaPercent quota threshold percentage
 */
public record ThresholdSettings(
        boolean contextEnabled,
        int contextPercent,
        boolean quotaEnabled,
        int quotaPercent)
{
    public ThresholdSettings
    {
        contextPercent = clamp(contextPercent);
        quotaPercent = clamp(quotaPercent);
    }

    /**
     * Returns disabled thresholds.
     *
     * @return settings
     */
    public static ThresholdSettings disabled()
    {
        return new ThresholdSettings(false, 80, false, 80);
    }

    private static int clamp(int value)
    {
        return Math.max(1, Math.min(100, value));
    }
}
