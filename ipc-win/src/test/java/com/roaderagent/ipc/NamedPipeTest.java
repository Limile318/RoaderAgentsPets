package com.roaderagent.ipc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real Windows named-pipe round trip. This proves the bridge transport, not real agent CLI
 * integration.
 */
@EnabledOnOs(OS.WINDOWS)
class NamedPipeTest
{
    @Test
    void localMessageRoundTrip() throws Exception
    {
        CountDownLatch received = new CountDownLatch(1);
        AtomicReference<String> payload = new AtomicReference<>();
        String name = "roaderagent-test-" + System.nanoTime();
        try (NamedPipeServer server = new NamedPipeServer(name,
                bytes -> payload.set(new String(bytes, StandardCharsets.UTF_8)),
                message -> System.err.println("pipe: " + message)))
        {
            server.start();
            boolean sent = NamedPipeClient.send(name,
                    "{\"hello\":\"world\"}".getBytes(StandardCharsets.UTF_8), Duration.ofMillis(800));
            assertTrue(sent, "client should connect to the local pipe");
            assertTrue(received.getCount() == 1);
            long deadline = System.currentTimeMillis() + 3000;
            while (payload.get() == null && System.currentTimeMillis() < deadline)
            {
                Thread.sleep(20);
            }
            assertEquals("{\"hello\":\"world\"}", payload.get());
        }
    }

    @Test
    void missingPipeFailsFast() throws Exception
    {
        long start = System.nanoTime();
        boolean sent = NamedPipeClient.send("roaderagent-absent-" + System.nanoTime(),
                "x".getBytes(StandardCharsets.UTF_8), Duration.ofMillis(250));
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000L;
        assertFalse(sent);
        assertTrue(elapsedMillis < 1500, "missing pipe must not block the agent");
    }

    @Test
    void oversizedPayloadIsRejectedWithoutConnecting()
    {
        boolean sent = NamedPipeClient.send("roaderagent-size",
                new byte[NamedPipeServer.MAX_PAYLOAD_BYTES + 1], Duration.ofMillis(100));
        assertFalse(sent);
    }
}
