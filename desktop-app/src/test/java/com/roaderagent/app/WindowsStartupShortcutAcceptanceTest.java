package com.roaderagent.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real-machine startup shortcut check. Disabled by default; enable with
 * {@code ROADERAGENT_STARTUP_ACCEPTANCE=1} and {@code ROADERAGENT_PACKAGED_EXE=<path>} on a
 * disposable Windows account or after confirming the current user has no RoaderAgent startup
 * entry. It touches only the fixed RoaderAgent.lnk in the current user's Startup folder.
 */
@EnabledIfEnvironmentVariable(named = "ROADERAGENT_STARTUP_ACCEPTANCE", matches = "1")
class WindowsStartupShortcutAcceptanceTest
{
    @Test
    void realShellLinkRoundTripAndWindowsStateRead() throws Exception
    {
        String exeValue = System.getenv("ROADERAGENT_PACKAGED_EXE");
        assertNotNull(exeValue, "ROADERAGENT_PACKAGED_EXE is required");
        Path exe = Path.of(exeValue).toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(exe), "packaged exe must exist: " + exe);

        WindowsShortcutBackend backend = new WindowsShortcutBackend();
        StartupShortcutService service = new StartupShortcutService(backend, exe,
                StartupShortcutService.SHORTCUT_NAME);

        StartupShortcutService.Status initial = service.inspect();
        System.out.println("STARTUP_INITIAL " + initial.state() + " " + initial.detail());
        Path link;
        try
        {
            link = backend.startupDirectory().resolve(StartupShortcutService.SHORTCUT_NAME);
        }
        catch (java.io.IOException exception)
        {
            throw new AssertionError("startup folder unavailable", exception);
        }
        if (Files.exists(link))
        {
            // Never overwrite an entry this run did not create.
            System.out.println("STARTUP_SKIP existing entry at " + link);
            return;
        }

        String enabled = service.enable();
        System.out.println("STARTUP_ENABLE " + enabled);
        assertTrue(Files.isRegularFile(link), "link file must exist");
        StartupShortcutService.Status afterEnable = service.inspect();
        assertEquals(StartupShortcutService.State.ENABLED, afterEnable.state());

        String repeated = service.enable();
        System.out.println("STARTUP_ENABLE_AGAIN " + repeated);
        assertEquals(1, countLinks(link.getParent()), "repeated enable keeps one entry");
        assertEquals(StartupShortcutService.State.ENABLED, service.inspect().state());

        ShortcutLink written = backend.read(link);
        assertEquals(exe.toString(), written.targetPath());
        assertTrue(written.arguments().contains(StartupShortcutService.STARTUP_ARGUMENT));
        assertEquals(exe.getParent().toString(), written.workingDirectory());
        assertTrue(written.iconLocation().startsWith(exe.toString()));
        assertEquals(StartupShortcutService.DESCRIPTION, written.description());
        System.out.println("STARTUP_LINK target=" + written.targetPath()
                + " args=" + written.arguments()
                + " workdir=" + written.workingDirectory()
                + " icon=" + written.iconLocation());
        System.out.println("STARTUP_WINDOWS_DISABLED " + backend.windowsDisabled(
                StartupShortcutService.SHORTCUT_NAME));

        String disabled = service.disable();
        System.out.println("STARTUP_DISABLE " + disabled);
        assertFalse(Files.exists(link), "link file must be removed");
        assertEquals(StartupShortcutService.State.DISABLED, service.inspect().state());
    }

    private long countLinks(Path startupDirectory)
    {
        try (Stream<Path> entries = Files.list(startupDirectory))
        {
            List<Path> links = entries
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT)
                            .equals(StartupShortcutService.SHORTCUT_NAME.toLowerCase(Locale.ROOT)))
                    .toList();
            return links.size();
        }
        catch (java.io.IOException exception)
        {
            return -1;
        }
    }
}
