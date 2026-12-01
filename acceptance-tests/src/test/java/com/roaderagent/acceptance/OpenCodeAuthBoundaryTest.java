package com.roaderagent.acceptance;

import com.roaderagent.app.CredentialStore;
import com.roaderagent.app.OpenCodeService;
import com.roaderagent.connectors.opencode.OpenCodeDiscovery;
import com.roaderagent.connectors.opencode.OpenCodeSessionView;
import com.roaderagent.core.domain.DiscoveryInfo;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.domain.SessionKey;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ConnectorConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A running OpenCode service without a user-granted credential must become AUTH_REQUIRED, not
 * be silently treated as connected.
 */
class OpenCodeAuthBoundaryTest
{
    @TempDir
    Path temporary;

    @Test
    void missingCredentialShowsAuthRequired() throws Exception
    {
        OpenCodeDiscovery.Result discovery = new OpenCodeDiscovery().discover();
        assumeTrue(discovery.isRunning(), "no running OpenCode service");
        AppSettings settings = AppSettings.defaults();
        ConnectorConfig connector = new ConnectorConfig();
        connector.connectorId = "conn-auth";
        connector.agent = "opencode";
        connector.hookEnabled = true;
        connector.endpoint = discovery.endpoint().displayText();
        connector.credentialRef = "missing";
        settings.connectors.add(connector);
        AtomicReference<OpenCodeService.Status> status = new AtomicReference<>();
        OpenCodeService service = new OpenCodeService(() -> settings,
                new CredentialStore(temporary), null, new OpenCodeService.Bridge()
                {
                    @Override
                    public void applyOpenCodeSnapshot(OpenCodeSessionView view, DiscoveryInfo info,
                            boolean createIfMissing)
                    {
                    }

                    @Override
                    public void ingestOpenCode(InboundEvent event, boolean quiet)
                    {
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
            long deadline = System.currentTimeMillis() + 8000;
            while (System.currentTimeMillis() < deadline
                    && (status.get() == null
                    || status.get().state() != OpenCodeService.State.AUTH_REQUIRED))
            {
                Thread.sleep(100);
            }
            assertEquals(OpenCodeService.State.AUTH_REQUIRED, status.get().state(),
                    status.get().detail());
            System.out.println("OPENCODE_AUTH_BOUNDARY state=AUTH_REQUIRED endpoint="
                    + discovery.endpoint().displayText());
        }
        finally
        {
            service.close();
        }
    }
}
