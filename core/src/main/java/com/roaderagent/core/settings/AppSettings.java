package com.roaderagent.core.settings;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Application settings. Defaults follow the PRD: no telemetry, no cloud, no auto-approved
 * requests, and no automatic connector configuration.
 */
public final class AppSettings
{
    public int schemaVersion = 1;
    public boolean dndEnabled;
    public boolean allowPermissionInDnd;
    /** Legacy configuration field retained for compatibility; v0.3.8 never suppresses on
     * synthesizable borderless full screen. */
    public boolean suppressInFullscreen;
    public boolean progressAlerts = true;
    public boolean privacyHideProjectNames;
    public int retentionDays = 14;
    public int pendingExpiryMinutes = 120;
    public String activeRoleCardId = "neutral";
    public String activeModelKey;
    public String pipeName;
    public boolean petVisible = true;
    /** User option: keep the pet above normal windows. Off by default to preserve ordinary level. */
    public boolean petAlwaysOnTop;
    public double petX = -1.0;
    public double petY = -1.0;
    /** Legacy continuous scale; v2.8 reads it only for old configurations. */
    public double petScale = 1.0;
    /** Discrete avatar window size in DIP: 40, 48, 56 or 72. */
    public int petSizeDip = 48;
    /**
     * True after the user explicitly picked the built-in avatar or an imported model. Used only
     * to decide whether the local development sample may auto-bind on first launch.
     */
    public boolean avatarChoiceInitialized;
    public boolean onboardingCompleted;
    /** Event kinds explicitly allowed to bubble while do-not-disturb is enabled. */
    public List<String> dndAllowedEventClasses = new ArrayList<>();
    /** Trusted project keys muted while do-not-disturb is enabled. */
    public List<String> dndMutedProjectKeys = new ArrayList<>();
    /** Context threshold reminders are off by default. */
    public boolean contextThresholdEnabled;
    public int contextThresholdPercent = 80;
    /** Quota threshold reminders are off by default. */
    public boolean quotaThresholdEnabled;
    public int quotaThresholdPercent = 80;
    /** Persisted quota threshold dedup keys, bounded to the recent reset windows. */
    public List<String> thresholdDedupKeys = new ArrayList<>();
    public Instant updatedAt;
    public List<ConnectorConfig> connectors = new ArrayList<>();
    public List<StoredWindowBinding> windowBindings = new ArrayList<>();
    public ModelReplySettings modelReply = new ModelReplySettings();
    /** Editable output filter rules; null means the built-in defaults. */
    public com.roaderagent.core.role.ReplyFilterRules filterRules;
    /** Visible characters per logical line, 1-20. */
    public int maxCharsPerLine = com.roaderagent.core.role.ReplyLimits.DEFAULT_CHARS_PER_LINE;
    /** Maximum logical lines, 1-10. */
    public int maxLines = com.roaderagent.core.role.ReplyLimits.DEFAULT_LINES;
    /** Test-mode diagnostics are off by default. */
    public boolean testMode;

    /**
     * Returns the validated output limits, falling back to 10 x 2 for missing or out-of-range
     * values from older configurations.
     *
     * @return valid limits
     */
    public com.roaderagent.core.role.ReplyLimits replyLimits()
    {
        return com.roaderagent.core.role.ReplyLimits.normalized(maxCharsPerLine, maxLines);
    }

    /**
     * Returns the effective editable rules. A missing configuration uses the built-in copy
     * derived from the wording policy markers.
     *
     * @return normalized rules, never null
     */
    public com.roaderagent.core.role.ReplyFilterRules effectiveFilterRules()
    {
        com.roaderagent.core.role.ReplyFilterRules effective = filterRules == null
                ? com.roaderagent.core.role.ReplyFilterRules.defaults() : filterRules.copy();
        return effective.normalized();
    }

    /**
     * Creates default settings with no connectors enabled.
     *
     * @return defaults
     */
    public static AppSettings defaults()
    {
        return new AppSettings();
    }

    /**
     * Finds a connector by id.
     *
     * @param connectorId connector id
     * @return connector or empty
     */
    public Optional<ConnectorConfig> findConnector(String connectorId)
    {
        if (connectorId == null)
        {
            return Optional.empty();
        }
        return connectors.stream()
                .filter(connector -> connectorId.equals(connector.connectorId))
                .findFirst();
    }

    /**
     * Finds the connector for an agent instance.
     *
     * @param agent agent wire name
     * @return connector or empty
     */
    public Optional<ConnectorConfig> findConnectorForAgent(String agent)
    {
        if (agent == null)
        {
            return Optional.empty();
        }
        return connectors.stream()
                .filter(connector -> agent.equals(connector.agent))
                .findFirst();
    }
}
