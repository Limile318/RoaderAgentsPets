package com.roaderagent.core.alert;

import com.roaderagent.core.settings.AppSettings;

/**
 * Snapshot of alert-relevant settings for one decision.
 *
 * @param dndEnabled manual do-not-disturb
 * @param allowPermissionInDnd whether high-priority requests may bubble during DND
 * @param suppressInFullscreen whether a full-screen foreground app suppresses bubbles
 * @param progressAlerts whether low-priority progress may bubble
 * @param errorMergeSeconds error bubble merge window
 * @param progressMergeSeconds progress bubble merge window
 * @param privacyHideProjectNames whether project names must be hidden in reminders
 */
public record AlertSettings(
        boolean dndEnabled,
        boolean allowPermissionInDnd,
        boolean suppressInFullscreen,
        boolean progressAlerts,
        int errorMergeSeconds,
        int progressMergeSeconds,
        boolean privacyHideProjectNames,
        java.util.List<String> allowedDndEventClasses,
        java.util.List<String> mutedProjectKeys)
{
    public AlertSettings
    {
        allowedDndEventClasses = allowedDndEventClasses == null
                ? java.util.List.of() : java.util.List.copyOf(allowedDndEventClasses);
        mutedProjectKeys = mutedProjectKeys == null
                ? java.util.List.of() : java.util.List.copyOf(mutedProjectKeys);
    }

    /**
     * Creates settings from persisted application settings.
     *
     * @param settings app settings
     * @return alert settings
     */
    public static AlertSettings from(AppSettings settings)
    {
        java.util.List<String> allowed = new java.util.ArrayList<>();
        if (settings.allowPermissionInDnd)
        {
            allowed.add("PERMISSION_REQUEST");
            allowed.add("USER_QUESTION");
        }
        for (String kind : settings.dndAllowedEventClasses)
        {
            if (kind != null && !kind.isBlank() && !allowed.contains(kind))
            {
                allowed.add(kind.strip().toUpperCase(java.util.Locale.ROOT));
            }
        }
        java.util.List<String> muted = new java.util.ArrayList<>();
        for (String key : settings.dndMutedProjectKeys)
        {
            if (key != null && !key.isBlank())
            {
                muted.add(key.strip());
            }
        }
        return new AlertSettings(settings.dndEnabled, settings.allowPermissionInDnd,
                settings.suppressInFullscreen, settings.progressAlerts, 60, 30,
                settings.privacyHideProjectNames, allowed, muted);
    }
}
