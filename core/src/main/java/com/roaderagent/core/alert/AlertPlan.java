package com.roaderagent.core.alert;

/**
 * Bubble and badge decision for an event.
 *
 * @param priority priority
 * @param bubbleAllowed whether a bubble may be shown
 * @param badge true when the pending badge must be visible
 * @param suppressionReason reason for a suppressed bubble
 * @param sourceActionRequired true when the user must act in the original agent
 */
public record AlertPlan(
        AlertPriority priority,
        boolean bubbleAllowed,
        boolean badge,
        String suppressionReason,
        boolean sourceActionRequired)
{
    /**
     * Plan that never shows anything (duplicate or late event).
     *
     * @return empty plan
     */
    public static AlertPlan none()
    {
        return new AlertPlan(AlertPriority.NONE, false, false, null, false);
    }
}
