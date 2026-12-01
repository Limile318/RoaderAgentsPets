package com.roaderagent.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v0.4.0 P0: login startup state comes from the real entry file plus the Windows approval
 * state. Enabling is idempotent, removal only touches this product's entry, and invalid,
 * disabled or conflicting states are reported instead of being silently overwritten.
 */
class StartupShortcutServiceTest
{
    @TempDir
    Path temp;

    private Path executable() throws IOException
    {
        Path exe = temp.resolve("RoaderAgent").resolve("RoaderAgent.exe");
        Files.createDirectories(exe.getParent());
        Files.writeString(exe, "stub");
        return exe;
    }

    private StartupShortcutService service(ShortcutBackend backend, Path executable)
    {
        return new StartupShortcutService(backend, executable, StartupShortcutService.SHORTCUT_NAME);
    }

    @Test
    void cleanStateIsOffAndEnablingIsIdempotent() throws Exception
    {
        FakeBackend backend = new FakeBackend(temp.resolve("Startup"));
        Path exe = executable();
        StartupShortcutService service = service(backend, exe);
        assertEquals(StartupShortcutService.State.DISABLED, service.inspect().state());

        service.enable();
        StartupShortcutService.Status enabled = service.inspect();
        assertEquals(StartupShortcutService.State.ENABLED, enabled.state());
        assertTrue(enabled.selected());
        assertEquals(1, backend.links.size());

        service.enable();
        assertEquals(1, backend.links.size(), "repeated enable keeps one entry");
        assertEquals(exe.toAbsolutePath().normalize().toString(),
                backend.links.values().iterator().next().targetPath());
        assertTrue(backend.links.values().iterator().next().arguments()
                .contains(StartupShortcutService.STARTUP_ARGUMENT));
    }

    @Test
    void disablingRemovesOnlyTheOwnedEntry() throws Exception
    {
        FakeBackend backend = new FakeBackend(temp.resolve("Startup"));
        StartupShortcutService service = service(backend, executable());
        service.enable();
        service.disable();
        assertEquals(StartupShortcutService.State.DISABLED, service.inspect().state());
        assertTrue(backend.links.isEmpty());
    }

    @Test
    void windowsDisabledStateIsReportedAndNotOverwritten() throws Exception
    {
        FakeBackend backend = new FakeBackend(temp.resolve("Startup"));
        Path exe = executable();
        StartupShortcutService service = service(backend, exe);
        service.enable();
        backend.windowsDisabled = true;
        StartupShortcutService.Status status = service.inspect();
        assertEquals(StartupShortcutService.State.DISABLED_BY_WINDOWS, status.state());
        assertTrue(status.selected());
        assertTrue(status.label().contains("Windows"));
    }

    @Test
    void missingTargetIsInvalidAndCanBeRepaired() throws Exception
    {
        FakeBackend backend = new FakeBackend(temp.resolve("Startup"));
        Path exe = executable();
        StartupShortcutService service = service(backend, exe);
        service.enable();
        Files.delete(exe);
        assertEquals(StartupShortcutService.State.INVALID_TARGET, service.inspect().state());

        Files.writeString(exe, "restored");
        assertEquals(StartupShortcutService.State.ENABLED, service.inspect().state());
        service.enable();
        assertEquals(StartupShortcutService.State.ENABLED, service.inspect().state());
    }

    @Test
    void sameNameForeignEntryIsAConflictAndIsNotDeleted() throws Exception
    {
        FakeBackend backend = new FakeBackend(temp.resolve("Startup"));
        Path exe = executable();
        backend.links.put(backend.startupDirectory().resolve(
                StartupShortcutService.SHORTCUT_NAME),
                new ShortcutLink(exe.toString(), "--startup", temp.toString(), exe.toString(),
                        "另一个产品"));
        StartupShortcutService service = service(backend, exe);
        assertEquals(StartupShortcutService.State.CONFLICT, service.inspect().state());
        assertTrue(service.disable().contains("不属于本应用"));
        assertEquals(1, backend.links.size());
        assertTrue(service.enable().contains("不属于本应用"));
        assertEquals(1, backend.links.size());
    }

    @Test
    void developmentRunWithoutPackagedExecutableIsNotConfigurable() throws Exception
    {
        FakeBackend backend = new FakeBackend(temp.resolve("Startup"));
        StartupShortcutService service = service(backend, null);
        assertEquals(StartupShortcutService.State.UNCONFIGURABLE, service.inspect().state());
        assertTrue(service.enable().contains("无法写入"));
        assertTrue(backend.links.isEmpty());
    }

    @Test
    void writeFailureIsReportedAndLeavesPreviousEntry() throws Exception
    {
        FakeBackend backend = new FakeBackend(temp.resolve("Startup"));
        StartupShortcutService service = service(backend, executable());
        service.enable();
        backend.failWrites = true;
        String detail = service.enable();
        assertTrue(detail.contains("写入启动项失败"), detail);
        assertEquals(1, backend.links.size());
        assertEquals(StartupShortcutService.State.ENABLED, service.inspect().state());
    }

    @Test
    void unknownApprovalStateIsNotReportedAsEnabled() throws Exception
    {
        FakeBackend backend = new FakeBackend(temp.resolve("Startup"));
        StartupShortcutService service = service(backend, executable());
        service.enable();
        backend.windowsDisabled = null;
        StartupShortcutService.Status status = service.inspect();
        assertEquals(StartupShortcutService.State.UNKNOWN, status.state());
        assertFalse(status.label().isBlank());
    }

    /**
     * In-memory shell-link backend. It replaces COM so the state machine is tested without
     * touching the real per-user startup folder.
     */
    private static final class FakeBackend implements ShortcutBackend
    {
        private final Path startupDirectory;
        private final Map<Path, ShortcutLink> links = new LinkedHashMap<>();
        private Boolean windowsDisabled = Boolean.FALSE;
        private boolean failWrites;

        private FakeBackend(Path startupDirectory)
        {
            this.startupDirectory = startupDirectory;
        }

        @Override
        public Path startupDirectory() throws IOException
        {
            Files.createDirectories(startupDirectory);
            return startupDirectory;
        }

        @Override
        public boolean exists(Path path)
        {
            return links.containsKey(path.toAbsolutePath().normalize());
        }

        @Override
        public ShortcutLink read(Path path) throws IOException
        {
            ShortcutLink link = links.get(path.toAbsolutePath().normalize());
            if (link == null)
            {
                throw new IOException("missing link");
            }
            return link;
        }

        @Override
        public void write(Path path, ShortcutLink link) throws IOException
        {
            if (failWrites)
            {
                throw new IOException("write blocked");
            }
            links.put(path.toAbsolutePath().normalize(), link);
        }

        @Override
        public void delete(Path path)
        {
            links.remove(path.toAbsolutePath().normalize());
        }

        @Override
        public void move(Path prepared, Path target)
        {
            ShortcutLink link = links.remove(prepared.toAbsolutePath().normalize());
            assertNotNull(link);
            links.put(target.toAbsolutePath().normalize(), link);
        }

        @Override
        public Boolean windowsDisabled(String fileName)
        {
            return windowsDisabled;
        }
    }
}
