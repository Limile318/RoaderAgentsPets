package com.roaderagent.core.alert;

import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.SessionRecord;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Applies reminder rules to one event. The rules only decide presentation; they never change
 * session facts, request status or task outcome.
 */
public final class AlertEngine
{
    private final Map<String, Instant> mergeState = new HashMap<>();

    /**
     * Decides whether an event should bubble and whether the badge is visible.
     *
     * @param session session aggregate after the update
     * @param kind event kind
     * @param eventKey stable event key
     * @param isNewPending whether this event created a new pending request
     * @param settings alert settings
     * @param fullscreen retained for compatibility; v0.3.8 no longer suppresses qualified
     *                   reminders for a synthesizable borderless full-screen foreground
     * @return plan
     */
    public synchronized AlertPlan decide(
            SessionRecord session,
            EventKind kind,
            String eventKey,
            boolean isNewPending,
            AlertSettings settings,
            boolean fullscreen,
            Instant now)
    {
        return decide(session, kind, eventKey, isNewPending, settings, fullscreen,
                com.roaderagent.core.util.ProjectKey.of(session.getProjectPath(),
                        session.getProjectName()), now);
    }

    /**
     * Decides whether an event should bubble and whether the badge is visible, including the
     * fine-grained do-not-disturb rules for one trusted project.
     *
     * @param session session aggregate after the update
     * @param kind event kind
     * @param eventKey stable event key
     * @param isNewPending whether this event created a new pending request
     * @param settings alert settings
     * @param fullscreen retained for compatibility; qualified reminders are not suppressed by
     *                   a synthesizable borderless full-screen foreground
     * @param projectKey trusted normalized project key, empty when unknown
     * @param now current time
     * @return plan
     */
    public synchronized AlertPlan decide(
            SessionRecord session,
            EventKind kind,
            String eventKey,
            boolean isNewPending,
            AlertSettings settings,
            boolean fullscreen,
            String projectKey,
            Instant now)
    {
        if (kind.isPendingKind() && !isNewPending)
        {
            return AlertPlan.none();
        }
        AlertPriority priority = priorityOf(kind);
        if (priority == AlertPriority.NONE)
        {
            return AlertPlan.none();
        }
        boolean sourceAction = kind.isPendingKind();
        boolean badge = kind.isPendingKind();

        if (kind == EventKind.PROGRESS)
        {
            String mergeKey = session.getKey().storageKey() + "|progress";
            if (within(mergeKey, now, Duration.ofSeconds(settings.progressMergeSeconds())))
            {
                return new AlertPlan(priority, false, false, "同类进度短期合并", false);
            }
            mergeState.put(mergeKey, now);
            if (!settings.progressAlerts())
            {
                return new AlertPlan(priority, false, false, "进度提醒已关闭", false);
            }
        }
        if (kind == EventKind.ERROR)
        {
            String mergeKey = session.getKey().storageKey() + "|error";
            if (within(mergeKey, now, Duration.ofSeconds(settings.errorMergeSeconds())))
            {
                return new AlertPlan(priority, false, false, "同类错误短期合并", false);
            }
            mergeState.put(mergeKey, now);
        }
        if (kind == EventKind.SESSION_STARTED || kind == EventKind.REQUEST_RESOLVED
                || kind == EventKind.USAGE_SNAPSHOT || kind == EventKind.EXECUTION_STARTED)
        {
            return new AlertPlan(priority, false, false, "仅更新面板与徽标", false);
        }

        if (settings.dndEnabled())
        {
            if (projectKey != null && !projectKey.isBlank()
                    && settings.mutedProjectKeys().contains(projectKey))
            {
                return new AlertPlan(priority, false, badge,
                        "免打扰：该已授权项目已静音，只记录与徽标", sourceAction);
            }
            boolean allowed = settings.allowedDndEventClasses().stream()
                    .anyMatch(name -> name.equalsIgnoreCase(kind.name()));
            boolean permissionBubble = settings.allowPermissionInDnd()
                    && (kind == EventKind.PERMISSION_REQUEST || kind == EventKind.USER_QUESTION);
            if (!allowed && !permissionBubble)
            {
                return new AlertPlan(priority, false, badge, "免打扰：只记录与徽标", sourceAction);
            }
        }
        return new AlertPlan(priority, true, badge, null, sourceAction);
    }

    private boolean within(String key, Instant now, Duration window)
    {
        Instant previous = mergeState.get(key);
        return previous != null && Duration.between(previous, now).compareTo(window) < 0;
    }

    private AlertPriority priorityOf(EventKind kind)
    {
        return switch (kind)
        {
            case PERMISSION_REQUEST, USER_QUESTION -> AlertPriority.HIGH;
            case TURN_STOPPED, TASK_COMPLETED, ERROR, CONNECTION_LOST,
                    EXECUTION_FAILED -> AlertPriority.NORMAL;
            case PROGRESS -> AlertPriority.LOW;
            case EXECUTION_STARTED, SESSION_STARTED, REQUEST_RESOLVED,
                    USAGE_SNAPSHOT -> AlertPriority.NONE;
        };
    }
}
