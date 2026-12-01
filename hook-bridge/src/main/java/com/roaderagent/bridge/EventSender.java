package com.roaderagent.bridge;

import java.time.Duration;

/**
 * Sends one encoded envelope to the desktop process. Implementations must be bounded and must
 * never return a decision to the agent.
 */
@FunctionalInterface
public interface EventSender
{
    /**
     * Sends bytes.
     *
     * @param payload envelope bytes
     * @param timeout total timeout
     * @return true when accepted for delivery
     */
    boolean send(byte[] payload, Duration timeout);
}
