package com.roaderagent.core.render;

import com.roaderagent.core.domain.EventKind;

/**
 * One trusted reminder event authorized to play a single pet action. The main process creates
 * this only after an event was committed with a non-empty alert plan, so a snapshot refresh or a
 * duplicate delivery cannot replay it.
 *
 * @param eventKey committed event key, used by the renderer as the one-shot id
 * @param kind normalized event kind
 * @param action canonical action name
 * @param priority precedence derived from the action
 * @param atMillis main-process receive time in epoch milliseconds
 */
public record RenderTrigger(String eventKey, EventKind kind, String action, int priority, long atMillis)
{
    /**
     * Creates a trigger from a committed event.
     *
     * @param eventKey event key
     * @param kind event kind
     * @param atMillis receive time
     * @return trigger, or null when the kind must not animate
     */
    public static RenderTrigger fromEvent(String eventKey, EventKind kind, long atMillis)
    {
        String action = PetActions.forKind(kind);
        if (eventKey == null || eventKey.isBlank() || action == null)
        {
            return null;
        }
        return new RenderTrigger(eventKey, kind, action, PetActions.priority(action), atMillis);
    }

    /**
     * Creates a local click trigger. It never opens a reminder by itself.
     *
     * @param eventKey local click event key
     * @param atMillis click time
     * @return click trigger
     */
    public static RenderTrigger click(String eventKey, long atMillis)
    {
        return new RenderTrigger(eventKey, null, PetActions.CLICK,
                PetActions.priority(PetActions.CLICK), atMillis);
    }
}
