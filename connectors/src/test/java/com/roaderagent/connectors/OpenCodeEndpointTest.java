package com.roaderagent.connectors;

import com.roaderagent.connectors.opencode.OpenCodeEndpoint;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Loopback-only endpoint validation.
 */
class OpenCodeEndpointTest
{
    @Test
    void acceptsLoopbackHttpAndHttps()
    {
        assertEquals("http://127.0.0.1:28894",
                OpenCodeEndpoint.parse("http://127.0.0.1:28894").displayText());
        assertEquals("http://localhost:4096",
                OpenCodeEndpoint.parse(" http://localhost:4096/ ").displayText());
        assertEquals("http://[::1]:4096",
                OpenCodeEndpoint.parse("http://[::1]:4096").displayText());
    }

    @Test
    void rejectsRemoteCredentialsPathAndSchemes()
    {
        assertThrows(IllegalArgumentException.class,
                () -> OpenCodeEndpoint.parse("http://192.168.1.5:28894"));
        assertThrows(IllegalArgumentException.class,
                () -> OpenCodeEndpoint.parse("http://user:pass@127.0.0.1:28894"));
        assertThrows(IllegalArgumentException.class,
                () -> OpenCodeEndpoint.parse("http://127.0.0.1:28894/api"));
        assertThrows(IllegalArgumentException.class,
                () -> OpenCodeEndpoint.parse("ftp://127.0.0.1:28894"));
        assertThrows(IllegalArgumentException.class,
                () -> OpenCodeEndpoint.parse("https://example.com"));
    }

    @Test
    void resolvesOnlyRelativeApiPaths()
    {
        OpenCodeEndpoint endpoint = OpenCodeEndpoint.parse("http://127.0.0.1:28894");
        assertEquals("http://127.0.0.1:28894/api/info",
                endpoint.resolve("/api/info").toString());
        assertTrue(OpenCodeEndpoint.isLoopback("127.8.9.10"));
        assertTrue(!OpenCodeEndpoint.isLoopback("10.0.0.1"));
    }
}
