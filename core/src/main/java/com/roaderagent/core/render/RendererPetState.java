package com.roaderagent.core.render;

import com.roaderagent.core.domain.SessionActivity;

/**
 * Limited animation states. Missing or broken model animations always fall back to these
 * states instead of blocking reminders.
 */
public enum RendererPetState
{
    IDLE("空闲"),
    WORKING("工作中"),
    PENDING("待处理"),
    JUST_FINISHED("刚结束"),
    ICON_ONLY("仅图标");

    private final String displayName;

    RendererPetState(String displayName)
    {
        this.displayName = displayName;
    }

    /**
     * Returns the diagnostic label.
     *
     * @return label
     */
    public String displayName()
    {
        return displayName;
    }

    /**
     * Maps session activity to a limited pet state.
     *
     * @param activity source activity
     * @param pendingCount confirmed open requests
     * @param justFinished true when the turn ended recently
     * @return pet state
     */
    public static RendererPetState from(SessionActivity activity, int pendingCount, boolean justFinished)
    {
        if (pendingCount > 0)
        {
            return PENDING;
        }
        if (justFinished)
        {
            return JUST_FINISHED;
        }
        return switch (activity)
        {
            case RUNNING, WAITING_FOR_USER -> WORKING;
            case TURN_ENDED, IDLE -> IDLE;
            default -> IDLE;
        };
    }
}
