package com.roaderagent.connectors;

import com.roaderagent.connectors.opencode.OpenCodeDiscovery;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Official status discovery parsing. The client never starts a stopped service.
 */
class OpenCodeDiscoveryTest
{
    @Test
    void runningSingleLineUrlIsAccepted()
    {
        OpenCodeDiscovery.Result result = OpenCodeDiscovery.parseOutput(
                "http://127.0.0.1:28894\n", 0);
        assertTrue(result.isRunning());
        assertEquals("http://127.0.0.1:28894", result.endpoint().displayText());
    }

    @Test
    void stoppedIsNotStartedImplicitly()
    {
        OpenCodeDiscovery.Result result = OpenCodeDiscovery.parseOutput("stopped", 0);
        assertEquals(OpenCodeDiscovery.Status.STOPPED, result.status());
        assertFalse(result.isRunning());
    }

    @Test
    void remoteOrMalformedOutputIsRejected()
    {
        assertEquals(OpenCodeDiscovery.Status.UNAVAILABLE,
                OpenCodeDiscovery.parseOutput("http://10.0.0.2:28894", 0).status());
        assertEquals(OpenCodeDiscovery.Status.UNAVAILABLE,
                OpenCodeDiscovery.parseOutput("error: boom", 0).status());
        assertEquals(OpenCodeDiscovery.Status.UNAVAILABLE,
                OpenCodeDiscovery.parseOutput("http://127.0.0.1:1", 1).status());
    }
}
