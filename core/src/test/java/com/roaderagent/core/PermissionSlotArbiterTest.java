package com.roaderagent.core;

import com.roaderagent.core.alert.AlertPriority;
import com.roaderagent.core.role.ReplyDisplayArbiter;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v0.4.0 P0: the first qualified permission request owns the bubble. Later requests are counted
 * only, never queued, generated or replayed, and non-permission reminders cannot replace it.
 */
class PermissionSlotArbiterTest
{
    private static final long START = 1_000_000_000L;

    @Test
    void firstPermissionBecomesHolderAndLaterRequestsAreCountedOnly()
    {
        ReplyDisplayArbiter arbiter = new ReplyDisplayArbiter();
        ReplyDisplayArbiter.Decision first = arbiter.begin("perm-1", AlertPriority.HIGH, true,
                true, START, true);
        assertEquals(ReplyDisplayArbiter.Begin.WAIT, first.action());
        assertEquals(first.slot().token(), arbiter.permissionHolderToken());
        long deadline = first.slot().deadlineNanos();

        ReplyDisplayArbiter.Decision second = arbiter.begin("perm-2", AlertPriority.HIGH, true,
                true, START + 1_000_000L, true);
        assertEquals(ReplyDisplayArbiter.Begin.IGNORE_PERMISSION_BUSY, second.action());
        assertEquals(first.slot().token(), arbiter.permissionHolderToken(),
                "the holder keeps the bubble and its target");
        assertEquals(deadline, arbiter.current().deadlineNanos(),
                "a counted-only request must not extend the current window");
        assertFalse(arbiter.wasHandled("never-seen"));
        assertTrue(arbiter.wasHandled("perm-2"),
                "the counted request must not regain eligibility later");
    }

    @Test
    void nonPermissionReminderCannotReplaceThePermissionBubble()
    {
        ReplyDisplayArbiter arbiter = new ReplyDisplayArbiter();
        arbiter.begin("perm-1", AlertPriority.HIGH, true, false, START, true);
        ReplyDisplayArbiter.Decision error = arbiter.begin("error-1", AlertPriority.HIGH, true,
                false, START + 1, false);
        assertEquals(ReplyDisplayArbiter.Begin.IGNORE_PERMISSION_HOLD, error.action());
        assertEquals("perm-1", arbiter.current().eventKey());
    }

    @Test
    void releaseDoesNotReplayCountedRequestsAndNewPermissionCanShow()
    {
        ReplyDisplayArbiter arbiter = new ReplyDisplayArbiter();
        ReplyDisplayArbiter.Decision first = arbiter.begin("perm-1", AlertPriority.HIGH, true,
                false, START, true);
        arbiter.begin("perm-2", AlertPriority.HIGH, true, false, START + 1, true);
        arbiter.release(first.slot().token());
        assertEquals(0, arbiter.permissionHolderToken());
        assertEquals(null, arbiter.current());

        ReplyDisplayArbiter.Decision replay = arbiter.begin("perm-2", AlertPriority.HIGH, true,
                false, START + 2, true);
        assertEquals(ReplyDisplayArbiter.Begin.IGNORE_DUPLICATE, replay.action());

        ReplyDisplayArbiter.Decision fresh = arbiter.begin("perm-3", AlertPriority.HIGH, true,
                true, START + 3, true);
        assertEquals(ReplyDisplayArbiter.Begin.WAIT, fresh.action());
        assertNotEquals(0, arbiter.permissionHolderToken());
        assertEquals(fresh.slot().token(), arbiter.permissionHolderToken());
    }

    @Test
    void permissionReplacesAnUnrelatedWaitingSlotAndBecomesHolder()
    {
        ReplyDisplayArbiter arbiter = new ReplyDisplayArbiter();
        ReplyDisplayArbiter.Decision stop = arbiter.begin("stop-1", AlertPriority.NORMAL, true,
                true, START, false);
        assertEquals(ReplyDisplayArbiter.Begin.WAIT, stop.action());
        ReplyDisplayArbiter.Decision permission = arbiter.begin("perm-1", AlertPriority.HIGH,
                true, true, START + 1, true);
        assertEquals(ReplyDisplayArbiter.Begin.WAIT, permission.action());
        assertEquals(stop.slot().token(), permission.replacedToken());
        assertEquals(permission.slot().token(), arbiter.permissionHolderToken());
    }

    @Test
    void suppressedPermissionNeverBecomesHolderButStaysDeduplicated()
    {
        ReplyDisplayArbiter arbiter = new ReplyDisplayArbiter();
        ReplyDisplayArbiter.Decision suppressed = arbiter.begin("perm-1", AlertPriority.HIGH,
                false, true, START, true);
        assertEquals(ReplyDisplayArbiter.Begin.IGNORE_NO_DISPLAY, suppressed.action());
        assertEquals(0, arbiter.permissionHolderToken());
        ReplyDisplayArbiter.Decision retry = arbiter.begin("perm-1", AlertPriority.HIGH, true,
                true, START + 1, true);
        assertEquals(ReplyDisplayArbiter.Begin.IGNORE_DUPLICATE, retry.action(),
                "an unshown suppressed event is not replayed after the suppression ends");
    }

    @Test
    void invalidateClearsHolderSoLaterRealEventCanRemind()
    {
        ReplyDisplayArbiter arbiter = new ReplyDisplayArbiter();
        ReplyDisplayArbiter.Decision first = arbiter.begin("perm-1", AlertPriority.HIGH, true,
                true, START, true);
        arbiter.invalidate();
        assertEquals(0, arbiter.permissionHolderToken());
        assertNotEquals(first.slot().token(), arbiter.permissionHolderToken());
        ReplyDisplayArbiter.Decision next = arbiter.begin("perm-2", AlertPriority.HIGH, true,
                true, START + 1, true);
        assertEquals(ReplyDisplayArbiter.Begin.WAIT, next.action());
    }
}
