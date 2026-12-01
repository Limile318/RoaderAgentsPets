package com.roaderagent.core.render;

import com.roaderagent.core.domain.EventKind;

/**
 * Canonical desktop-pet actions and their reminder precedence. Only trusted reminder events
 * authorize a one-shot action; ordinary snapshots, heartbeats and replayed deliveries never do.
 */
public final class PetActions
{
    public static final String IDLE = "idle";
    public static final String WORK = "work";
    public static final String PENDING = "pending";
    public static final String QUESTION = "question";
    public static final String FINISHED = "finished";
    public static final String ERROR = "error";
    public static final String PROGRESS = "progress";
    public static final String CLICK = "click";

    private PetActions()
    {
    }

    /**
     * Maps a trusted reminder kind to an action.
     *
     * @param kind event kind
     * @return action name or null when the kind must not animate
     */
    public static String forKind(EventKind kind)
    {
        if (kind == null)
        {
            return null;
        }
        return switch (kind)
        {
            case PERMISSION_REQUEST -> PENDING;
            case USER_QUESTION -> QUESTION;
            case TURN_STOPPED, TASK_COMPLETED -> FINISHED;
            case ERROR, CONNECTION_LOST, EXECUTION_FAILED -> ERROR;
            case PROGRESS -> PROGRESS;
            case EXECUTION_STARTED, SESSION_STARTED, REQUEST_RESOLVED, USAGE_SNAPSHOT -> null;
        };
    }

    /**
     * Returns the reminder precedence: permission/question &gt; error &gt; finished &gt; progress
     * &gt; click.
     *
     * @param action action name
     * @return priority, 0 for normal looping states
     */
    public static int priority(String action)
    {
        if (action == null)
        {
            return 0;
        }
        return switch (action)
        {
            case PENDING, QUESTION -> 5;
            case ERROR -> 4;
            case FINISHED -> 3;
            case PROGRESS -> 2;
            case CLICK -> 1;
            default -> 0;
        };
    }

    /**
     * Returns the looping action for a normal snapshot.
     *
     * @param working true when a trusted session is working
     * @return work or idle
     */
    public static String baseAction(boolean working)
    {
        return working ? WORK : IDLE;
    }

    /**
     * Indicates whether an action loops.
     *
     * @param action action name
     * @return true for idle and work
     */
    public static boolean loops(String action)
    {
        return IDLE.equals(action) || WORK.equals(action);
    }
}
