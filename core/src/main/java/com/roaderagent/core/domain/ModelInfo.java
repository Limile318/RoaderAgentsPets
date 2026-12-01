package com.roaderagent.core.domain;

import java.time.Instant;

/**
 * Model information exactly as reported by the source.
 *
 * @param modelId source model identifier, null when not reported
 * @param source human-readable data source
 * @param updatedAt when the source value was observed
 * @param note limitation or missing-value reason
 */
public record ModelInfo(String modelId, String source, Instant updatedAt, String note)
{
    /**
     * Unknown model value with an explicit reason.
     *
     * @param reason why the value is unavailable
     * @return unknown metric
     */
    public static ModelInfo unknown(String reason)
    {
        return new ModelInfo(null, "未提供", null, reason);
    }

    /**
     * Indicates whether the source provided a model identifier.
     *
     * @return true when a non-blank value is present
     */
    public boolean isPresent()
    {
        return modelId != null && !modelId.isBlank();
    }

    /**
     * Returns the display value without inventing a model name.
     *
     * @return model id or "未提供"
     */
    public String displayValue()
    {
        return isPresent() ? modelId : "未提供";
    }
}
