package com.roaderagent.acceptance;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.app.CredentialStore;
import com.roaderagent.connectors.opencode.OpenCodeClient;
import com.roaderagent.connectors.opencode.OpenCodeEndpoint;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ConnectorConfig;
import com.roaderagent.core.store.StoreSnapshot;
import com.roaderagent.storage.SqliteStore;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Operator-run real-machine probe for the OpenCode 2.4.2 event shape. It uses the local
 * RoaderAgent data directory only when explicitly enabled, prints event type names (never
 * prompts or payloads) and records whether the current service actually emits trusted
 * execution, waiting and completion events. Without the flag it is skipped, so CI never
 * presents simulation as real acceptance.
 */
class OpenCodeRealEventShapeTest
{
    private static java.util.List<String> names(JsonNode node)
    {
        if (node == null || !node.isObject())
        {
            return java.util.List.of();
        }
        java.util.List<String> result = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(result::add);
        return result;
    }

    @Test
    void printRealEventTypesForManualAcceptance() throws Exception
    {
        String dataDirectory = System.getenv("ROADERAGENT_LIVE_DATA");
        assumeTrue(dataDirectory != null && !dataDirectory.isBlank(),
                "set ROADERAGENT_LIVE_DATA to the real RoaderAgent data directory");
        long seconds = 45;
        String secondsText = System.getenv("ROADERAGENT_LIVE_SECONDS");
        if (secondsText != null && !secondsText.isBlank())
        {
            seconds = Math.max(5, Math.min(180, Long.parseLong(secondsText)));
        }
        Path data = Path.of(dataDirectory);
        SqliteStore store = new SqliteStore(data.resolve("roaderagent.sqlite"));
        store.initialize();
        try
        {
            StoreSnapshot snapshot = store.loadSnapshot(1);
            AppSettings settings = snapshot.settings();
            ConnectorConfig connector = settings.findConnectorForAgent("opencode").orElseThrow();
            String password = new CredentialStore(data.resolve("credentials"))
                    .load(connector.credentialRef);
            OpenCodeEndpoint endpoint = OpenCodeEndpoint.parse(connector.endpoint);
            OpenCodeClient client = new OpenCodeClient(endpoint, password);
            System.out.println("OPENCODE_REAL version=" + client.info().path("version").asText()
                    + " active-before=" + client.active().size());
            List<String> types = new ArrayList<>();
            AtomicBoolean stop = new AtomicBoolean();
            long end = System.currentTimeMillis() + seconds * 1000L;
            Thread timer = new Thread(() ->
            {
                while (System.currentTimeMillis() < end && !stop.get())
                {
                    try
                    {
                        Thread.sleep(250);
                    }
                    catch (InterruptedException exception)
                    {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                stop.set(true);
            }, "opencode-live-probe-timer");
            timer.setDaemon(true);
            timer.start();
            try
            {
                client.subscribe(event ->
                {
                    String type = event.path("type").asText("");
                    synchronized (types)
                    {
                        types.add(type);
                    }
                    JsonNode payload = event.path("data");
                    String session = payload.path("sessionID").asText(
                            payload.path("form").path("sessionID").asText(""));
                    StringBuilder shape = new StringBuilder();
                    if ("session.created".equals(type))
                    {
                        shape.append(" eventKeys=").append(String.join(",", names(event)));
                        shape.append(" dataKeys=").append(String.join(",", names(payload)));
                        shape.append(" infoKeys=").append(String.join(",", names(payload.path("info"))));
                        shape.append(" locationKeys=")
                                .append(String.join(",", names(payload.path("info").path("location"))));
                    }
                    System.out.println("OPENCODE_REAL_EVENT " + type + " session=" + session + shape);
                }, stop::get);
            }
            catch (Exception exception)
            {
                System.out.println("OPENCODE_REAL_STREAM_END " + exception.getMessage());
            }
            System.out.println("OPENCODE_REAL active-after=" + client.active().size()
                    + " event-types=" + String.join(",", types));
        }
        finally
        {
            store.close();
        }
    }
}
