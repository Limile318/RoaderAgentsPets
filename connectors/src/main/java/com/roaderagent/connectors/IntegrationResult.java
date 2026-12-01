package com.roaderagent.connectors;

import java.util.List;

/**
 * Result of enabling, disabling or inspecting a connector configuration.
 *
 * @param status status
 * @param message safe message for the settings panel
 * @param backupPath backup file path, null when no write occurred
 * @param warnings limitations that must be shown to the user
 * @param changedEntries number of configuration entries added or removed
 */
public record IntegrationResult(
        Status status,
        String message,
        String backupPath,
        List<String> warnings,
        int changedEntries)
{
    /**
     * Integration status.
     */
    public enum Status
    {
        ENABLED,
        ALREADY_ENABLED,
        DISABLED,
        NOT_FOUND,
        CONFLICT,
        INVALID_CONFIG,
        UNSUPPORTED,
        FAILED
    }

    /**
     * Creates a result without warnings.
     *
     * @param status status
     * @param message message
     * @param backupPath backup path
     * @param changed number of changed entries
     * @return result
     */
    public static IntegrationResult of(Status status, String message, String backupPath, int changed)
    {
        return new IntegrationResult(status, message, backupPath, List.of(), changed);
    }

    /**
     * Returns a combined message with warnings.
     *
     * @return message plus warnings
     */
    public String fullMessage()
    {
        if (warnings.isEmpty())
        {
            return message;
        }
        return message + "；提示：" + String.join("；", warnings);
    }
}
