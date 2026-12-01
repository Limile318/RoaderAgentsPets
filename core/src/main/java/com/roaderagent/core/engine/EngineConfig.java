package com.roaderagent.core.engine;

/**
 * Bounded retention and freshness settings for the session engine.
 *
 * @param recentEventsPerSession events kept in a session snapshot
 * @param maxDedupKeys maximum restored deduplication keys
 * @param pendingExpiryMinutes local pending retention window
 * @param staleAfterMinutes freshness threshold that marks a session as "not recently heard"
 * @param maxEventsPerSession total retained events per session for trimming
 */
public record EngineConfig(
        int recentEventsPerSession,
        int maxDedupKeys,
        int pendingExpiryMinutes,
        int staleAfterMinutes,
        int maxEventsPerSession)
{
    /**
     * Defaults aligned with the PRD's local-first behavior.
     *
     * @return defaults
     */
    public static EngineConfig defaults()
    {
        return new EngineConfig(50, 50000, 120, 15, 500);
    }
}
