package com.roaderagent.acceptance;

import com.roaderagent.app.CredentialStore;
import com.roaderagent.app.OpenCodeService;
import com.roaderagent.connectors.opencode.OpenCodeEndpoint;
import com.roaderagent.connectors.opencode.OpenCodeSessionView;
import com.roaderagent.core.domain.DiscoveryInfo;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ConnectorConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Real OpenCode service connection through the main-process OpenCodeService. It is skipped
 * unless the operator supplies an explicit authorized endpoint and password.
 */
class OpenCodeServiceLiveTest
{
    @TempDir
    Path temporary;

    @Test
    void authenticatedServiceConnectsAndPullsSnapshot() throws Exception
    {
        String endpointText = System.getenv("ROADERAGENT_OPENCODE_ENDPOINT");
        String password = System.getenv("ROADERAGENT_OPENCODE_PASSWORD");
        assumeTrue(endpointText != null && !endpointText.isBlank(),
                "no authorized OpenCode endpoint supplied");
        assumeTrue(password != null && !password.isBlank(),
                "no user-granted OpenCode password supplied");
        OpenCodeEndpoint endpoint = OpenCodeEndpoint.parse(endpointText);
        AppSettings settings = AppSettings.defaults();
        ConnectorConfig connector = new ConnectorConfig();
        connector.connectorId = "conn-live";
        connector.agent = "opencode";
        connector.hookEnabled = true;
        connector.endpoint = endpoint.displayText();
        connector.credentialRef = "test-live";
        settings.connectors.add(connector);
        CredentialStore credentials = new CredentialStore(temporary);
        credentials.save("test-live", password);
        AtomicReference<OpenCodeService.Status> status = new AtomicReference<>();
        List<OpenCodeSessionView> snapshots = new CopyOnWriteArrayList<>();
        List<InboundEvent> events = new CopyOnWriteArrayList<>();
        OpenCodeService service = new OpenCodeService(() -> settings, credentials, null,
                new OpenCodeService.Bridge()
                {
                    @Override
                    public void applyOpenCodeSnapshot(OpenCodeSessionView view, DiscoveryInfo info,
                            boolean createIfMissing)
                    {
                        if (createIfMissing)
                        {
                            snapshots.add(view);
                        }
                    }

                    @Override
                    public void ingestOpenCode(InboundEvent event, boolean quiet)
                    {
                        events.add(event);
                    }

                    @Override
                    public void reconcileOpenCode(SessionKey key, Set<String> requestIds)
                    {
                    }

                    @Override
                    public void touchOpenCode(SessionKey key)
                    {
                    }

                    @Override
                    public void openCodeSourceUnavailable(String connectorId, String note)
                    {
                    }

                    @Override
                    public void openCodeAlive(String connectorId)
                    {
                    }

                    @Override
                    public void openCodeIdle(String connectorId, boolean idle)
                    {
                    }

                    @Override
                    public void onOpenCodeStatus(OpenCodeService.Status next)
                    {
                        status.set(next);
                    }
                }, ignored ->
                {
                });
        try
        {
            service.start();
            long deadline = System.currentTimeMillis() + 15_000;
            while (System.currentTimeMillis() < deadline
                    && (status.get() == null
                    || status.get().state() != OpenCodeService.State.CONNECTED))
            {
                Thread.sleep(100);
            }
            assertNotNull(status.get());
            assertEquals(OpenCodeService.State.CONNECTED, status.get().state(),
                    status.get().detail());
            assertTrue(status.get().version().startsWith("2."));
            System.out.println("OPENCODE_SERVICE_LIVE state=CONNECTED version="
                    + status.get().version() + " sessions=" + snapshots.size()
                    + " events=" + events.size());
        }
        finally
        {
            service.close();
        }
    }
}
