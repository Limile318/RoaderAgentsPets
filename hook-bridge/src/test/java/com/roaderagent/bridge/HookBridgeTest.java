package com.roaderagent.bridge;

import com.roaderagent.core.protocol.EnvelopeCodec;
import com.roaderagent.core.protocol.EventEnvelope;
import com.roaderagent.core.discovery.RegistrationStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bridge behavior: read-only, bounded, silent on stdout for hook events, and no approval JSON.
 */
class HookBridgeTest
{
    @TempDir
    Path temporary;

    private BridgeOptions options(boolean statusline)
    {
        return BridgeOptions.parse(new String[]{
                "--agent", "claude", "--connector", "conn-1", "--pipe", "pipe-test",
                "--token", "secret", "--marker", "roaderagent-hook-bridge",
                "--mode", statusline ? "statusline" : "event"
        });
    }

    private BridgeRunner runner(BridgeOptions options, AtomicReference<byte[]> captured,
            boolean send, ByteArrayOutputStream stdout, ByteArrayOutputStream stderr)
    {
        EventSender sender = (payload, timeout) ->
        {
            if (send)
            {
                captured.set(payload);
            }
            return send;
        };
        return new BridgeRunner(options, sender, new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
    }

    @Test
    void permissionEventIsSentAndStdoutStaysEmpty() throws Exception
    {
        AtomicReference<byte[]> captured = new AtomicReference<>();
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int code = runner(options(false), captured, true, stdout, stderr).run("""
                {"hook_event_name":"PermissionRequest","session_id":"session-1","cwd":"C:\\\\work\\\\demo",
                 "tool_name":"Bash","tool_use_id":"call-1"}
                """.getBytes(StandardCharsets.UTF_8));
        assertEquals(0, code);
        assertEquals("", stdout.toString(StandardCharsets.UTF_8));
        assertFalse(stdout.toString(StandardCharsets.UTF_8).contains("permissionDecision"));
        EventEnvelope envelope = EnvelopeCodec.decode(captured.get());
        assertEquals("PERMISSION_REQUEST", envelope.eventKind());
        assertEquals("secret", envelope.token());
        assertEquals("conn-1", envelope.connectorId());
    }

    @Test
    void statuslinePrintsOnlyStatusTextAndSendsUsage() throws Exception
    {
        AtomicReference<byte[]> captured = new AtomicReference<>();
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int code = runner(options(true), captured, true, stdout, stderr).run("""
                {"session_id":"session-1","cwd":"C:\\\\work\\\\demo",
                 "model":{"id":"claude-opus-4"},
                 "context_window":{"used_percentage":42,"context_window_size":200000},
                 "rate_limits":{"five_hour":{"used_percentage":20}}}
                """.getBytes(StandardCharsets.UTF_8));
        assertEquals(0, code);
        String output = stdout.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("上下文 42%"));
        assertTrue(output.contains("5h 20%"));
        assertFalse(output.contains("permission"));
        EventEnvelope envelope = EnvelopeCodec.decode(captured.get());
        assertEquals("USAGE_SNAPSHOT", envelope.eventKind());
        assertNotNull(envelope.context());
    }

    @Test
    void unavailablePipeReturnsQuicklyWithoutBlocking()
    {
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        long start = System.nanoTime();
        int code = runner(options(false), new AtomicReference<>(), false, stdout, stderr).run("""
                {"hook_event_name":"Stop","session_id":"session-1","cwd":"C:\\\\work\\\\demo"}
                """.getBytes(StandardCharsets.UTF_8));
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000L;
        assertEquals(0, code);
        assertEquals("", stdout.toString(StandardCharsets.UTF_8));
        assertTrue(elapsedMillis < 2500, "failure must return quickly");
    }

    @Test
    void sessionStartWritesRegistrationWithoutSqlite() throws Exception
    {
        BridgeOptions options = BridgeOptions.parse(new String[]{
                "--agent", "codex", "--connector", "conn-1", "--pipe", "pipe-test",
                "--token", "secret", "--registration-root", temporary.toString(),
                "--marker", "roaderagent-hook-bridge"
        });
        AtomicReference<byte[]> captured = new AtomicReference<>();
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int code = runner(options, captured, true, stdout, stderr).run("""
                {"hook_event_name":"SessionStart","session_id":"session-1",
                 "cwd":"C:\\\\work\\\\demo"}
                """.getBytes(StandardCharsets.UTF_8));
        assertEquals(0, code);
        assertEquals("", stdout.toString(StandardCharsets.UTF_8));
        RegistrationStore store = new RegistrationStore(temporary);
        assertEquals(1, store.list().size());
        assertEquals("session-1", store.list().get(0).nativeSessionId);
        assertFalse(java.nio.file.Files.exists(temporary.resolve("roaderagent.sqlite")));
    }

    @Test
    void invalidAndOversizedInputIsIgnored()
    {
        AtomicReference<byte[]> captured = new AtomicReference<>();
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        BridgeRunner runner = runner(options(false), captured, true, stdout, stderr);
        assertEquals(0, runner.run("{not json".getBytes(StandardCharsets.UTF_8)));
        assertEquals(0, runner.run(new byte[300 * 1024]));
        assertEquals(null, captured.get());
    }
}
