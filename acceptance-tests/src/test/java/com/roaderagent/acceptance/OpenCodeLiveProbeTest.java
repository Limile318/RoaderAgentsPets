package com.roaderagent.acceptance;

import com.roaderagent.connectors.opencode.OpenCodeClient;
import com.roaderagent.connectors.opencode.OpenCodeDiscovery;
import com.roaderagent.connectors.opencode.OpenCodeEndpoint;
import com.roaderagent.connectors.opencode.OpenCodeException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Live local OpenCode probe. It never reads another tool's private credential store: if the
 * user has not supplied a password via the environment, the expected result is an authenticated
 * rejection from the running service, which still verifies discovery and loopback reachability.
 */
class OpenCodeLiveProbeTest
{
    @Test
    void officialDiscoveryAndAuthenticationBoundary()
    {
        String configured = System.getenv("ROADERAGENT_OPENCODE_ENDPOINT");
        OpenCodeEndpoint endpoint;
        String source;
        if (configured != null && !configured.isBlank())
        {
            endpoint = OpenCodeEndpoint.parse(configured);
            source = "explicit";
        }
        else
        {
            OpenCodeDiscovery.Result result = new OpenCodeDiscovery().discover();
            assumeTrue(result.isRunning(), "no running OpenCode service on this machine");
            endpoint = result.endpoint();
            source = "opencode service status";
        }
        String password = System.getenv("ROADERAGENT_OPENCODE_PASSWORD");
        OpenCodeClient client = new OpenCodeClient(endpoint, password == null ? "" : password);
        if (password == null || password.isBlank())
        {
            OpenCodeException exception = org.junit.jupiter.api.Assertions.assertThrows(
                    OpenCodeException.class, client::info);
            assertEquals(OpenCodeException.Category.AUTH, exception.category());
            System.out.println("OPENCODE_LIVE source=" + source + " endpoint="
                    + endpoint.displayText() + " auth=required");
            return;
        }
        try
        {
            String version = client.info().path("version").asText("");
            assertTrue(version.startsWith("2."));
            System.out.println("OPENCODE_LIVE source=" + source + " endpoint="
                    + endpoint.displayText() + " version=" + version
                    + " active=" + client.active().size()
                    + " listed=" + client.sessions(5).size());
        }
        catch (OpenCodeException exception)
        {
            throw new AssertionError("authenticated OpenCode probe failed: " + exception.getMessage());
        }
    }
}
