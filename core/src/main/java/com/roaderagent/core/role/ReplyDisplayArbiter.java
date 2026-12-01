package com.roaderagent.core.role;

import com.roaderagent.core.alert.AlertPriority;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pure state machine for the single reply display slot. It owns the monotonic token, event-key
 * de-duplication, priority replacement, the 60-second model budget and late-callback
 * adjudication. The JavaFX layer only asks whether it may paint and with which token.
 *
 * <p>The slot also protects the first qualified permission request. While that request owns the
 * bubble, later permission requests are counted by the engine but never queued, generated or
 * displayed, and other reminder kinds cannot replace the permission bubble. Releasing the slot
 * does not replay any of the counted requests because each one is remembered as handled.</p>
 *
 * <p>All methods are synchronized because a background worker may record completion while the
 * FX thread resolves a deadline.</p>
 */
public final class ReplyDisplayArbiter
{
    /** Model generation budget from request registration to a complete final result. */
    public static final long MODEL_BUDGET_NANOS = 60_000_000_000L;
    private static final int MAX_HANDLED_EVENTS = 1024;

    /**
     * What the caller should do with the new event.
     */
    public enum Begin
    {
        WAIT,
        SHOW_NOW,
        IGNORE_DUPLICATE,
        IGNORE_LOWER,
        /** A permission bubble is already held; count only, never queue or generate. */
        IGNORE_PERMISSION_BUSY,
        /** A non-permission reminder arrived while the permission bubble is held. */
        IGNORE_PERMISSION_HOLD,
        IGNORE_NO_DISPLAY
    }

    /**
     * Current slot. A committed slot may be on screen; a waiting slot must stay hidden.
     *
     * @param token unique monotonic display token
     * @param eventKey source event key
     * @param priority alert priority
     * @param startNanos request registration time
     * @param deadlineNanos start plus the model budget
     * @param committed true after one final wording commit
     */
    public record Slot(long token, String eventKey, AlertPriority priority, long startNanos,
            long deadlineNanos, boolean committed)
    {
    }

    /**
     * Begin decision. {@code replacedToken} is non-zero when a previous slot must be cancelled
     * or hidden.
     *
     * @param action action for the caller
     * @param slot new or current slot, null when ignored
     * @param replacedToken previous token to cancel, 0 when none
     */
    public record Decision(Begin action, Slot slot, long replacedToken)
    {
    }

    private final Map<String, Long> handled = new LinkedHashMap<>();
    private Slot current;
    private long nextToken = 1;
    private long permissionHolderToken;

    /**
     * Registers a non-permission event.
     *
     * @param eventKey stable source event key
     * @param priority alert priority
     * @param canDisplay whether a bubble may be shown at all
     * @param waitForModel whether the final wording needs a model result
     * @param nowNanos current monotonic time
     * @return decision
     */
    public synchronized Decision begin(String eventKey, AlertPriority priority,
            boolean canDisplay, boolean waitForModel, long nowNanos)
    {
        return begin(eventKey, priority, canDisplay, waitForModel, nowNanos, false);
    }

    /**
     * Registers a new event.
     *
     * @param eventKey stable source event key
     * @param priority alert priority
     * @param canDisplay whether a bubble may be shown at all
     * @param waitForModel whether the final wording needs a model result
     * @param nowNanos current monotonic time
     * @param permissionRequest true for a verified permission request that may hold the bubble
     * @return decision
     */
    public synchronized Decision begin(String eventKey, AlertPriority priority,
            boolean canDisplay, boolean waitForModel, long nowNanos,
            boolean permissionRequest)
    {
        if (eventKey == null || eventKey.isBlank())
        {
            return new Decision(Begin.IGNORE_NO_DISPLAY, null, 0);
        }
        if (handled.containsKey(eventKey))
        {
            return new Decision(Begin.IGNORE_DUPLICATE, current, 0);
        }
        if (!canDisplay || priority == null || priority == AlertPriority.NONE)
        {
            remember(eventKey);
            return new Decision(Begin.IGNORE_NO_DISPLAY, null, 0);
        }
        if (permissionRequest && permissionHolderToken != 0)
        {
            // The first qualified request keeps the bubble and its target. Later valid
            // requests are counted by the engine only; remembering the event key also makes a
            // replay after the slot was released a duplicate instead of a new reminder.
            remember(eventKey);
            return new Decision(Begin.IGNORE_PERMISSION_BUSY, current, 0);
        }
        long replaced = 0;
        if (current != null)
        {
            if (current.token() == permissionHolderToken && !permissionRequest)
            {
                // A non-permission reminder never replaces the protected permission bubble.
                remember(eventKey);
                return new Decision(Begin.IGNORE_PERMISSION_HOLD, current, 0);
            }
            if (priority.sortOrder() > current.priority().sortOrder())
            {
                return new Decision(Begin.IGNORE_LOWER, current, 0);
            }
            replaced = current.token();
        }
        Slot slot = new Slot(nextToken++, eventKey, priority, nowNanos,
                nowNanos + MODEL_BUDGET_NANOS, false);
        current = slot;
        if (permissionRequest)
        {
            permissionHolderToken = slot.token();
        }
        remember(eventKey);
        return new Decision(waitForModel ? Begin.WAIT : Begin.SHOW_NOW, slot, replaced);
    }

    /**
     * Marks a slot committed immediately, for the local-only path.
     *
     * @param token display token
     * @return true when this token was still waiting
     */
    public synchronized boolean markCommitted(long token)
    {
        if (!isWaiting(token))
        {
            return false;
        }
        current = new Slot(current.token(), current.eventKey(), current.priority(),
                current.startNanos(), current.deadlineNanos(), true);
        return true;
    }

    /**
     * Adjudicates a background completion by its recorded completion time. A result that
     * completed before the deadline is accepted even when the FX thread consumes it later; a
     * result at or after 60 seconds is treated as a timeout.
     *
     * @param token display token
     * @param completedAtNanos monotonic completion time recorded by the worker
     * @return true when the result may be displayed
     */
    public synchronized boolean complete(long token, long completedAtNanos)
    {
        if (!isWaiting(token))
        {
            return false;
        }
        if (completedAtNanos - current.startNanos() >= MODEL_BUDGET_NANOS)
        {
            return false;
        }
        markCommitted(token);
        return true;
    }

    /**
     * Resolves a deadline. The caller passes the current monotonic time; the boundary exactly at
     * 60 seconds counts as a timeout.
     *
     * @param token display token
     * @param nowNanos current monotonic time
     * @return true when this token timed out and must now commit the local fallback once
     */
    public synchronized boolean timeout(long token, long nowNanos)
    {
        if (!isWaiting(token) || nowNanos < current.deadlineNanos())
        {
            return false;
        }
        markCommitted(token);
        return true;
    }

    /**
     * Releases the current slot after the bubble hides. The event stays de-duplicated.
     *
     * @param token displayed token
     */
    public synchronized void release(long token)
    {
        if (current != null && current.token() == token)
        {
            current = null;
        }
        if (permissionHolderToken == token)
        {
            permissionHolderToken = 0;
        }
    }

    /**
     * Invalidates the current slot, for example when the settings changed or the panel opened.
     *
     * @return the invalidated token, 0 when no slot was current
     */
    public synchronized long invalidate()
    {
        long token = current == null ? 0 : current.token();
        current = null;
        permissionHolderToken = 0;
        return token;
    }

    /**
     * Indicates whether a token is still the current waiting slot.
     *
     * @param token display token
     * @return true when waiting
     */
    public synchronized boolean isWaiting(long token)
    {
        return current != null && current.token() == token && !current.committed();
    }

    /**
     * Returns the current slot, or null.
     *
     * @return current slot
     */
    public synchronized Slot current()
    {
        return current;
    }

    /**
     * Returns the token that currently holds the permission bubble.
     *
     * @return holder token, 0 when no permission holder exists
     */
    public synchronized long permissionHolderToken()
    {
        return permissionHolderToken;
    }

    /**
     * Indicates whether an event key was already registered.
     *
     * @param eventKey event key
     * @return true when handled
     */
    public synchronized boolean wasHandled(String eventKey)
    {
        return eventKey != null && handled.containsKey(eventKey);
    }

    private void remember(String eventKey)
    {
        handled.put(eventKey, nextToken);
        while (handled.size() > MAX_HANDLED_EVENTS)
        {
            Iterator<String> iterator = handled.keySet().iterator();
            if (!iterator.hasNext())
            {
                break;
            }
            iterator.next();
            iterator.remove();
        }
    }
}
