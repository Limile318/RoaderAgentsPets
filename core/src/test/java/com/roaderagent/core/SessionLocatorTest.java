package com.roaderagent.core;

import com.roaderagent.core.locate.LocateResult;
import com.roaderagent.core.locate.SessionLocator;
import com.roaderagent.core.locate.WindowBinding;
import com.roaderagent.core.locate.WindowGateway;
import com.roaderagent.core.locate.WindowSnapshot;
import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.ConnectionState;
import com.roaderagent.core.domain.ContextInfo;
import com.roaderagent.core.domain.ModelInfo;
import com.roaderagent.core.domain.SessionActivity;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.domain.SessionSnapshot;
import com.roaderagent.core.domain.TaskOutcome;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Window activation requires a verified session, not a project or title guess.
 */
class SessionLocatorTest
{
    private static final Instant START = Instant.parse("2026-11-29T09:00:00Z");
    private static final Instant BOUND = Instant.parse("2026-11-29T10:00:00Z");
    private static final SessionKey KEY = new SessionKey(AgentKind.CLAUDE_CODE, "conn", "session-1234");

    private static final class FakeGateway implements WindowGateway
    {
        private WindowSnapshot window;
        private boolean activateResult = true;
        private boolean activateCalled;
        private boolean flashCalled;

        @Override
        public Optional<WindowSnapshot> findWindow(long handle)
        {
            return window != null && window.handle() == handle ? Optional.of(window) : Optional.empty();
        }

        @Override
        public List<WindowSnapshot> listWindows()
        {
            return window == null ? List.of() : List.of(window);
        }

        @Override
        public boolean activate(long handle)
        {
            activateCalled = true;
            return activateResult;
        }

        @Override
        public void flash(long handle)
        {
            flashCalled = true;
        }

        @Override
        public Optional<Instant> processStart(long pid)
        {
            return window == null ? Optional.empty() : Optional.ofNullable(window.processStart());
        }
    }

    private WindowSnapshot window(String title)
    {
        return new WindowSnapshot(0x1234L, 4242L, START, title, true, false, "WindowsTerminal.exe");
    }

    private WindowBinding binding()
    {
        return new WindowBinding(KEY, 0x1234L, 4242L, START, BOUND, "test");
    }

    private SessionSnapshot snapshot()
    {
        return new SessionSnapshot(KEY, "demo", "C:\\work\\demo", SessionActivity.WAITING_FOR_USER,
                TaskOutcome.UNKNOWN, null, ConnectionState.CONNECTED, BOUND, null, BOUND, BOUND,
                ModelInfo.unknown("x"), ContextInfo.unknown("x"), List.of(), List.of(), List.of(),
                0, 0, new com.roaderagent.core.domain.DiscoveryInfo());
    }

    @Test
    void verifiedWindowIsActivated()
    {
        FakeGateway gateway = new FakeGateway();
        gateway.window = window("Claude Code - session-1234 - demo");
        LocateResult result = new SessionLocator(gateway).locate(snapshot(), binding());
        assertEquals(LocateResult.Status.ACTIVATED, result.status());
        assertTrue(gateway.activateCalled);
        assertFalse(gateway.flashCalled);
    }

    @Test
    void titleWithoutSessionIdOnlyReturnsCopyableInfo()
    {
        FakeGateway gateway = new FakeGateway();
        gateway.window = window("Claude Code - demo");
        LocateResult result = new SessionLocator(gateway).locate(snapshot(), binding());
        assertEquals(LocateResult.Status.INFO_ONLY, result.status());
        assertFalse(gateway.activateCalled);
        assertTrue(result.copyableInfo().stream().anyMatch(line -> line.contains("session-1234")));
    }

    @Test
    void missingWindowAndProcessMismatchNeverActivate()
    {
        FakeGateway missing = new FakeGateway();
        LocateResult missingResult = new SessionLocator(missing).locate(snapshot(), binding());
        assertEquals(LocateResult.Status.INFO_ONLY, missingResult.status());
        assertFalse(missing.activateCalled);

        FakeGateway changedPid = new FakeGateway();
        changedPid.window = new WindowSnapshot(0x1234L, 9999L, START,
                "Claude Code - session-1234", true, false, "WindowsTerminal.exe");
        LocateResult pidResult = new SessionLocator(changedPid).locate(snapshot(), binding());
        assertEquals(LocateResult.Status.INFO_ONLY, pidResult.status());
        assertFalse(changedPid.activateCalled);

        FakeGateway changedStart = new FakeGateway();
        changedStart.window = new WindowSnapshot(0x1234L, 4242L, START.plusSeconds(30),
                "Claude Code - session-1234", true, false, "WindowsTerminal.exe");
        LocateResult startResult = new SessionLocator(changedStart).locate(snapshot(), binding());
        assertEquals(LocateResult.Status.INFO_ONLY, startResult.status());
        assertFalse(changedStart.activateCalled);
    }

    @Test
    void deniedForegroundActivationReturnsFailureAndFlashes()
    {
        FakeGateway gateway = new FakeGateway();
        gateway.window = window("Claude Code - session-1234");
        gateway.activateResult = false;
        LocateResult result = new SessionLocator(gateway).locate(snapshot(), binding());
        assertEquals(LocateResult.Status.FAILED, result.status());
        assertTrue(gateway.flashCalled);
        assertTrue(result.copyableInfo().stream().anyMatch(line -> line.contains("session-1234")));
    }

    @Test
    void noBindingNeverActivates()
    {
        FakeGateway gateway = new FakeGateway();
        gateway.window = window("Claude Code - session-1234");
        LocateResult result = new SessionLocator(gateway).locate(snapshot(), null);
        assertEquals(LocateResult.Status.INFO_ONLY, result.status());
        assertFalse(gateway.activateCalled);
    }

    @Test
    void bindingWithoutProcessStartCannotActivate()
    {
        FakeGateway gateway = new FakeGateway();
        gateway.window = window("Claude Code - session-1234");
        WindowBinding binding = new WindowBinding(KEY, 0x1234L, 4242L, null, BOUND, "test");
        LocateResult result = new SessionLocator(gateway).locate(snapshot(), binding);
        assertEquals(LocateResult.Status.INFO_ONLY, result.status());
        assertFalse(gateway.activateCalled);
    }
}
