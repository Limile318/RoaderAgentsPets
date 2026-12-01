package com.roaderagent.app;

import com.roaderagent.core.domain.AgentKind;
import com.roaderagent.core.domain.EventKind;
import com.roaderagent.core.domain.InboundEvent;
import com.roaderagent.core.engine.EngineConfig;
import com.roaderagent.core.engine.SessionEngine;
import com.roaderagent.core.protocol.EnvelopeCodec;
import com.roaderagent.core.protocol.EventEnvelope;
import com.roaderagent.core.settings.AppSettings;
import com.roaderagent.core.settings.ConnectorConfig;
import com.roaderagent.core.store.InMemoryStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ingest gate and renderer degradation without touching the user's real agent configuration.
 */
class IngestAndFallbackTest
{
    @TempDir
    Path temporary;

    private AppSettings settings(String token, boolean enabled, List<String> scopes)
    {
        AppSettings settings = AppSettings.defaults();
        ConnectorConfig connector = new ConnectorConfig();
        connector.connectorId = "conn-1";
        connector.agent = "claude";
        connector.hookEnabled = enabled;
        connector.token = token;
        connector.workspaceScopes = scopes;
        settings.connectors.add(connector);
        return settings;
    }

    private byte[] envelope(AgentKind agent, String token, String path)
    {
        EventEnvelope envelope = new EventEnvelope(1, agent.wireName(), "conn-1", "session-1",
                EventKind.PERMISSION_REQUEST.name(), null, "req-1", "dlv-1",
                Instant.now().toString(), 1L, null, "model", "demo", path,
                "工具权限请求：Bash", null, "Bash", null, null, null, null, token);
        try
        {
            return EnvelopeCodec.encode(envelope);
        }
        catch (Exception exception)
        {
            throw new IllegalStateException(exception);
        }
    }

    @Test
    void rejectsWrongTokenDisabledConnectorAndOutOfScopeEvents()
    {
        AppSettings settings = settings("correct", false, List.of());
        SessionEngine engine = new SessionEngine(new InMemoryStore(),
                Clock.fixed(Instant.now(), ZoneOffset.UTC), EngineConfig.defaults());
        HookIngestService service = new HookIngestService(engine, () -> settings, () -> false);

        assertFalse(service.ingest(envelope(AgentKind.CLAUDE_CODE, "correct", "C:\\work\\a")).stored());
        settings.connectors.get(0).hookEnabled = true;
        assertFalse(service.ingest(envelope(AgentKind.CLAUDE_CODE, "wrong", "C:\\work\\a")).stored());
        settings.connectors.get(0).workspaceScopes = List.of("C:\\work\\allowed");
        assertFalse(service.ingest(envelope(AgentKind.CLAUDE_CODE, "correct", "C:\\work\\other")).stored());
        assertTrue(service.ingest(envelope(AgentKind.CLAUDE_CODE, "correct",
                "C:\\work\\allowed\\sub")).stored());
        assertEquals(1, engine.snapshotAll().size());
    }

    @Test
    void highPriorityAlertAndBorderlessFullscreenStillShowsBubble()
    {
        AppSettings settings = settings("token", true, List.of());
        SessionEngine engine = new SessionEngine(new InMemoryStore(),
                Clock.fixed(Instant.now(), ZoneOffset.UTC), EngineConfig.defaults());
        HookIngestService service = new HookIngestService(engine, () -> settings, () -> false);
        HookIngestService.Result normal = service.ingest(envelope(AgentKind.CLAUDE_CODE, "token", "C:\\work\\a"));
        assertTrue(normal.highPriority());
        assertTrue(normal.result().alert().bubbleAllowed());

        AppSettings fullscreen = settings("token", true, List.of());
        SessionEngine second = new SessionEngine(new InMemoryStore(),
                Clock.fixed(Instant.now(), ZoneOffset.UTC), EngineConfig.defaults());
        HookIngestService borderless = new HookIngestService(second, () -> fullscreen, () -> true);
        HookIngestService.Result suppressed = borderless.ingest(envelope(AgentKind.CLAUDE_CODE,
                "token", "C:\\work\\a"));
        assertTrue(suppressed.highPriority());
        assertTrue(suppressed.result().alert().bubbleAllowed());
        assertEquals(1, second.snapshotAll().get(0).activePendingCount());
    }

    @Test
    void missingRendererJarDegradesToUnavailable()
    {
        AtomicReference<RendererSupervisor.State> state = new AtomicReference<>();
        RendererSupervisor supervisor = new RendererSupervisor(
                Path.of(System.getProperty("java.home"), "bin", "javaw.exe"),
                temporary.resolve("missing-renderer.jar"),
                10, 10, 48,
                new RendererSupervisor.Listener()
                {
                    @Override
                    public void onState(RendererSupervisor.State updated, String detail)
                    {
                        state.set(updated);
                    }

                    @Override
                    public void onClick()
                    {
                    }

                    @Override
                    public void onMove(double x, double y)
                    {
                    }

                    @Override
                    public void onDrag(double x, double y)
                    {
                    }

                    @Override
                    public void onEscape()
                    {
                    }

                    @Override
                    public void onSettings()
                    {
                    }

                    @Override
                    public void onBounds(double x, double y, double width, double height,
                            double windowWidth, double windowHeight, double scale, int sizeDip)
                    {
                    }
                },
                message ->
                {
                });
        supervisor.start();
        assertEquals(RendererSupervisor.State.UNAVAILABLE, state.get());
        assertFalse(supervisor.isAvailable());
        supervisor.close();
    }

    @Test
    void scopeCheckIsCaseInsensitiveOnWindowsPaths()
    {
        assertTrue(HookIngestService.withinScope("C:\\Work\\Allowed\\sub", List.of("c:\\work\\allowed")));
    }
}
