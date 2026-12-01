package com.roaderagent.app;

import com.roaderagent.core.domain.AccessState;
import com.roaderagent.core.domain.ConnectionState;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.PendingRecord;
import com.roaderagent.core.domain.PendingStatus;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.engine.SessionEngine;

import java.util.EnumMap;
import java.util.Map;

/**
 * Resolves one reminder event to the original Agent conversation and performs the local switch
 * only when a native, verifiable entry exists.
 *
 * <p>The navigator never guesses from a title, project path, recency or session name. A source
 * adapter is registered only for a capability that has been verified against the target client
 * version. When the current installation has no such capability the result is
 * {@link Status#NOT_VERIFIABLE}, the foreground application is left untouched and the caller
 * shows the short failure hint.</p>
 *
 * <p>All evidence stays in the main process: session ids, project paths and window handles are
 * never sent to the model, the renderer or the log.</p>
 */
public final class OriginalConversationNavigator
{
    /** Final status of one view attempt. */
    public enum Status
    {
        /** The original conversation was selected and the switch was verified. */
        OPENED,
        /** No verified native entry exists for this source/version. */
        NOT_VERIFIABLE,
        /** The source adapter exists but does not support this client surface. */
        NOT_SUPPORTED,
        /** The target session or request is no longer valid. */
        STALE,
        /** Windows or the client rejected the switch. */
        REJECTED
    }

    /**
     * One verified view attempt.
     *
     * @param status final status
     * @param message short user-facing hint, blank when opened
     */
    public record Result(Status status, String message)
    {
        /**
         * Creates a successful result.
         *
         * @return opened result
         */
        public static Result opened()
        {
            return new Result(Status.OPENED, "");
        }

        /**
         * Creates a failure result with the standard short hint.
         *
         * @param status failure status
         * @return failure result
         */
        public static Result failed(Status status)
        {
            return new Result(status, "暂时无法打开原对话");
        }

        /**
         * Indicates whether the original conversation is now selected.
         *
         * @return true when opened
         */
        public boolean isOpened()
        {
            return status == Status.OPENED;
        }
    }

    /**
     * Immutable local target bound to one bubble.
     *
     * @param key source session identity
     * @param projectPath canonical project path for scope checks, may be null
     * @param turnId current turn id, may be null
     * @param requestId native request id, may be null
     * @param eventKey committed event key
     * @param kind committed event kind
     */
    public record Target(SessionKey key, String projectPath, String turnId, String requestId,
            String eventKey, EventKind kind)
    {
    }

    /**
     * A verified native entry for one agent type. Implementations must verify that the selected
     * surface really carries the target conversation before reporting success.
     */
    @FunctionalInterface
    public interface Opener
    {
        Result open(Target target);
    }

    private final Map<com.roaderagent.core.domain.AgentKind, Opener> openers;
    private final SessionEngine engine;

    /**
     * Creates a navigator for explicit source adapters.
     *
     * @param engine engine used to revalidate the local session target, may be null in tests
     * @param openers verified openers by agent type
     */
    public OriginalConversationNavigator(SessionEngine engine,
            Map<com.roaderagent.core.domain.AgentKind, Opener> openers)
    {
        this.engine = engine;
        this.openers = openers == null
                ? new EnumMap<>(com.roaderagent.core.domain.AgentKind.class)
                : new EnumMap<>(openers);
    }

    /**
     * Creates the production navigator for this build.
     *
     * <p>Neither Codex CLI 0.172.0 nor OpenCode 2.4.x exposes a verified interface that selects a
     * specific existing conversation inside a shared terminal window. Opening a second client or
     * matching a window by title would not prove the target, so both adapters report
     * {@code NOT_VERIFIABLE} until such an entry is validated on the target versions.</p>
     *
     * @param engine local engine
     * @return navigator
     */
    public static OriginalConversationNavigator production(SessionEngine engine)
    {
        Map<com.roaderagent.core.domain.AgentKind, Opener> openers =
                new EnumMap<>(com.roaderagent.core.domain.AgentKind.class);
        return new OriginalConversationNavigator(engine, openers);
    }

    /**
     * Revalidates the local target, then uses a verified native entry when one is available.
     * Must be called off the JavaFX thread.
     *
     * @param target local event target
     * @return result
     */
    public Result open(Target target)
    {
        if (target == null || target.key() == null)
        {
            return Result.failed(Status.STALE);
        }
        if (!targetStillValid(target))
        {
            return Result.failed(Status.STALE);
        }
        Opener opener = openers.get(target.key().agent());
        if (opener == null)
        {
            return Result.failed(Status.NOT_VERIFIABLE);
        }
        try
        {
            Result result = opener.open(target);
            return result == null ? Result.failed(Status.NOT_VERIFIABLE) : result;
        }
        catch (RuntimeException exception)
        {
            // A native failure must never redirect to another conversation or change counts.
            return Result.failed(Status.REJECTED);
        }
    }

    /**
     * Revalidates that the session is still a trusted current source and that an open request
     * still exists when the event was a permission request.
     *
     * @param target local target
     * @return true when the target may still be located
     */
    public boolean targetStillValid(Target target)
    {
        if (engine == null)
        {
            return true;
        }
        SessionSnapshot snapshot = engine.snapshot(target.key());
        if (snapshot == null)
        {
            return false;
        }
        if (snapshot.connection() == ConnectionState.DISCONNECTED)
        {
            return false;
        }
        if (snapshot.discovery() != null
                && (snapshot.discovery().accessState == AccessState.SOURCE_UNAVAILABLE
                || snapshot.discovery().accessState == AccessState.DISABLED))
        {
            return false;
        }
        if (target.kind() == EventKind.PERMISSION_REQUEST
                || target.kind() == EventKind.USER_QUESTION)
        {
            return hasOpenRequest(snapshot, target.requestId());
        }
        return true;
    }

    private boolean hasOpenRequest(SessionSnapshot snapshot, String requestId)
    {
        if (requestId == null || requestId.isBlank())
        {
            // Id-less requests are tracked by the pending lifecycle itself; the caller already
            // rechecks the pending key.
            return true;
        }
        for (PendingRecord pending : snapshot.pendings())
        {
            if (pending.getStatus() == PendingStatus.ACTIVE
                    && requestId.equals(pending.getRequestId()))
            {
                return true;
            }
        }
        return false;
    }
}
