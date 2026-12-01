package com.roaderagent.app;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Renderer IPC whitelist: the fixed right-click "settings" event reaches the settings entry
 * exactly once and never masquerades as a click or drag.
 */
class RendererSettingsEventTest
{
    @Test
    void settingsEventDispatchesOnlyTheSettingsCallback()
    {
        AtomicInteger settings = new AtomicInteger();
        AtomicInteger clicks = new AtomicInteger();
        AtomicInteger drags = new AtomicInteger();
        RendererSupervisor supervisor = new RendererSupervisor(
                Path.of(System.getProperty("java.home"), "bin", "javaw.exe"),
                Path.of("missing-renderer.jar"),
                0, 0, 48,
                new RendererSupervisor.Listener()
                {
                    @Override
                    public void onState(RendererSupervisor.State state, String detail)
                    {
                    }

                    @Override
                    public void onClick()
                    {
                        clicks.incrementAndGet();
                    }

                    @Override
                    public void onMove(double x, double y)
                    {
                    }

                    @Override
                    public void onDrag(double x, double y)
                    {
                        drags.incrementAndGet();
                    }

                    @Override
                    public void onEscape()
                    {
                    }

                    @Override
                    public void onSettings()
                    {
                        settings.incrementAndGet();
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
        supervisor.handleEvent("settings");
        assertEquals(1, settings.get());
        assertEquals(0, clicks.get());
        assertEquals(0, drags.get());
        supervisor.close();
    }
}
