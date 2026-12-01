package com.roaderagent.core.domain;

import com.roaderagent.core.util.TextSanitizer;

/**
 * Identity of a session: agent, connector instance and the source's native session id.
 * Project names, window titles and paths are deliberately not part of this key.
 *
 * @param agent agent kind
 * @param connectorId stable authorized connector instance id
 * @param nativeSessionId source session id
 */
public record SessionKey(AgentKind agent, String connectorId, String nativeSessionId)
{
    public SessionKey
    {
        if (agent == null)
        {
            throw new IllegalArgumentException("agent is required");
        }
        if (connectorId == null || connectorId.isBlank())
        {
            throw new IllegalArgumentException("connectorId is required");
        }
        if (nativeSessionId == null || nativeSessionId.isBlank())
        {
            throw new IllegalArgumentException("nativeSessionId is required");
        }
        connectorId = TextSanitizer.singleLine(connectorId, 120);
        nativeSessionId = TextSanitizer.singleLine(nativeSessionId, 200);
    }

    /**
     * Returns a stable storage key.
     *
     * @return agent and ids joined by a separator that cannot occur in sanitized ids
     */
    public String storageKey()
    {
        return agent.wireName() + "\u001f" + connectorId + "\u001f" + nativeSessionId;
    }

    /**
     * Returns a short human-readable session identifier for the panel.
     *
     * @return at most eight characters of the native id
     */
    public String shortSessionId()
    {
        return TextSanitizer.shortId(nativeSessionId);
    }
}
