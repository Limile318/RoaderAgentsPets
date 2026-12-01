package com.roaderagent.core.domain;

import java.util.Locale;
import java.util.Optional;

/**
 * Supported agents and reserved adapter kinds. Codex CLI, Claude Code and OpenCode are
 * implemented in v1.3; managed adapters are declared so protocol versioning does not change
 * later.
 */
public enum AgentKind
{
    CODEX_CLI("codex", "Codex", true),
    CLAUDE_CODE("claude", "Claude Code", true),
    OPENCODE("opencode", "OpenCode", true),
    CODEX_APP_SERVER("codex-app-server", "Codex App Server", false),
    DEEPSEEK_HARNESS("deepseek-harness", "DeepSeek Harness", false);

    private final String wireName;
    private final String displayName;
    private final boolean p0Supported;

    AgentKind(String wireName, String displayName, boolean p0Supported)
    {
        this.wireName = wireName;
        this.displayName = displayName;
        this.p0Supported = p0Supported;
    }

    /**
     * Returns the stable wire value used by the hook bridge.
     *
     * @return wire name
     */
    public String wireName()
    {
        return wireName;
    }

    /**
     * Returns the user-facing agent name.
     *
     * @return display name
     */
    public String displayName()
    {
        return displayName;
    }

    /**
     * Indicates whether this build implements the adapter.
     *
     * @return true for Codex CLI and Claude Code
     */
    public boolean isP0Supported()
    {
        return p0Supported;
    }

    /**
     * Parses a wire name or enum name case-insensitively.
     *
     * @param value incoming value
     * @return matching agent, or empty for unknown values
     */
    public static Optional<AgentKind> fromWire(String value)
    {
        if (value == null)
        {
            return Optional.empty();
        }
        String normalized = value.strip().toLowerCase(Locale.ROOT);
        for (AgentKind kind : values())
        {
            if (kind.wireName.equals(normalized) || kind.name().toLowerCase(Locale.ROOT).equals(normalized))
            {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }
}
