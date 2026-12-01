package com.roaderagent.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.connectors.opencode.OpenCodeClient;
import com.roaderagent.connectors.opencode.OpenCodeDiscovery;
import com.roaderagent.connectors.opencode.OpenCodeEndpoint;
import com.roaderagent.connectors.opencode.OpenCodeMapper;
import com.roaderagent.connectors.opencode.OpenCodeSessionView;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Read-only acceptance probe for a running OpenCode 2.4.x service. The password is read from
 * stdin or {@code ROADERAGENT_OPENCODE_PASSWORD} and is never printed. It prints only endpoint,
 * version, capabilities, counts and safe session fields.
 */
public final class OpenCodeProbeMain
{
    private OpenCodeProbeMain()
    {
    }

    /**
     * Runs the probe.
     *
     * @param args optional endpoint; otherwise official status discovery is used
     * @throws Exception when the probe cannot run
     */
    public static void main(String[] args) throws Exception
    {
        OpenCodeEndpoint endpoint;
        String discovery = "explicit";
        if (args.length > 0 && !args[0].isBlank())
        {
            endpoint = OpenCodeEndpoint.parse(args[0]);
        }
        else
        {
            OpenCodeDiscovery.Result result = new OpenCodeDiscovery().discover();
            if (!result.isRunning())
            {
                System.out.println("PROBE_OPENCODE status=" + result.status()
                        + " detail=" + result.detail());
                System.exit(2);
                return;
            }
            endpoint = result.endpoint();
            discovery = "opencode service status";
        }
        String password = System.getenv("ROADERAGENT_OPENCODE_PASSWORD");
        if (password == null)
        {
            System.out.print("password: ");
            BufferedReader reader = new BufferedReader(new InputStreamReader(System.in,
                    StandardCharsets.UTF_8));
            password = reader.readLine();
        }
        if (password == null)
        {
            password = "";
        }
        OpenCodeClient client = new OpenCodeClient(endpoint, password);
        try
        {
            JsonNode info = client.info();
            System.out.println("PROBE_OPENCODE discovery=" + discovery
                    + " endpoint=" + endpoint.displayText()
                    + " version=" + info.path("version").asText("")
                    + " pid=" + info.path("pid").asLong(0)
                    + " capabilities=" + info.path("capabilities"));
        }
        catch (Exception exception)
        {
            System.out.println("PROBE_OPENCODE discovery=" + discovery
                    + " endpoint=" + endpoint.displayText()
                    + " error=" + exception.getClass().getSimpleName()
                    + " detail=" + exception.getMessage());
            System.exit(3);
            return;
        }
        JsonNode active = client.active();
        JsonNode sessions = client.sessions(10);
        List<OpenCodeSessionView> views = new OpenCodeMapper().sessions(sessions, active);
        System.out.println("PROBE_OPENCODE active=" + active.size()
                + " listed=" + sessions.size() + " mapped=" + views.size());
        int index = 0;
        for (OpenCodeSessionView view : views)
        {
            if (index++ >= 3)
            {
                break;
            }
            int permissions = client.permissions(view.id()).size();
            int forms = client.forms(view.id()).size();
            System.out.println("PROBE_SESSION id=" + shortId(view.id())
                    + " active=" + view.activeSession()
                    + " model=" + view.model()
                    + " project=" + view.projectName()
                    + " pendingPermissions=" + permissions
                    + " pendingForms=" + forms
                    + " cumulativeTokens="
                    + (view.context() == null ? "unknown" : view.context().cumulativeTokens()));
        }
        AtomicBoolean stop = new AtomicBoolean();
        AtomicReference<InputStream> stream = new AtomicReference<>();
        Thread closer = new Thread(() ->
        {
            try
            {
                Thread.sleep(2000);
                stop.set(true);
                InputStream input = stream.get();
                if (input != null)
                {
                    input.close();
                }
            }
            catch (Exception ignored)
            {
                // Probe only.
            }
        }, "opencode-probe-closer");
        closer.setDaemon(true);
        closer.start();
        try
        {
            client.subscribe(event -> System.out.println("PROBE_EVENT type="
                    + event.path("type").asText("")), stop::get, stream::set);
            System.out.println("PROBE_OPENCODE sse=opened");
        }
        catch (Exception exception)
        {
            System.out.println("PROBE_OPENCODE sse=error " + exception.getClass().getSimpleName());
        }
    }

    private static String shortId(String id)
    {
        if (id == null)
        {
            return "";
        }
        return id.length() <= 12 ? id : id.substring(0, 12);
    }
}
