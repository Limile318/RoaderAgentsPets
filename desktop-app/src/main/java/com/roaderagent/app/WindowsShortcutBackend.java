package com.roaderagent.app;

import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.KnownFolders;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.platform.win32.Shell32Util;
import com.sun.jna.platform.win32.WinReg;
import com.sun.jna.platform.win32.COM.COMLateBindingObject;
import com.sun.jna.platform.win32.COM.IDispatch;
import com.sun.jna.platform.win32.Variant.VARIANT;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Windows shell-link backend using the current user's known Startup folder, the Shell Link COM
 * automation object and the read-only per-user startup approval registry value.
 *
 * <p>COM is initialised per operation on the calling thread. The backend never touches another
 * user's entries and never changes the Windows approval record.</p>
 */
public final class WindowsShortcutBackend implements ShortcutBackend
{
    private static final String STARTUP_APPROVED_KEY =
            "Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\StartupApproved\\StartupFolder";

    @Override
    public Path startupDirectory() throws IOException
    {
        try
        {
            String path = Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_Startup);
            if (path == null || path.isBlank())
            {
                throw new IOException("startup folder unavailable");
            }
            return Path.of(path);
        }
        catch (RuntimeException exception)
        {
            throw new IOException("cannot resolve startup folder", exception);
        }
    }

    @Override
    public boolean exists(Path path)
    {
        return path != null && Files.isRegularFile(path);
    }

    @Override
    public ShortcutLink read(Path path) throws IOException
    {
        ComScope scope = ComScope.enter();
        try
        {
            WScriptShell shell = new WScriptShell();
            WScriptShortcut shortcut = shell.createShortcut(path.toAbsolutePath().toString());
            return new ShortcutLink(shortcut.targetPath(), shortcut.arguments(),
                    shortcut.workingDirectory(), shortcut.iconLocation(),
                    shortcut.description());
        }
        catch (RuntimeException exception)
        {
            throw new IOException("cannot read shell link", exception);
        }
        finally
        {
            scope.close();
        }
    }

    @Override
    public void write(Path path, ShortcutLink link) throws IOException
    {
        ComScope scope = ComScope.enter();
        try
        {
            WScriptShell shell = new WScriptShell();
            WScriptShortcut shortcut = shell.createShortcut(path.toAbsolutePath().toString());
            shortcut.setTargetPath(link.targetPath());
            shortcut.setArguments(link.arguments());
            shortcut.setWorkingDirectory(link.workingDirectory());
            shortcut.setIconLocation(link.iconLocation());
            shortcut.setDescription(link.description());
            shortcut.save();
        }
        catch (RuntimeException exception)
        {
            throw new IOException("cannot write shell link", exception);
        }
        finally
        {
            scope.close();
        }
    }

    @Override
    public void delete(Path path) throws IOException
    {
        Files.deleteIfExists(path);
    }

    @Override
    public void move(Path prepared, Path target) throws IOException
    {
        try
        {
            Files.move(prepared, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        }
        catch (java.nio.file.AtomicMoveNotSupportedException exception)
        {
            Files.move(prepared, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Override
    public Boolean windowsDisabled(String fileName)
    {
        if (fileName == null || fileName.isBlank())
        {
            return null;
        }
        try
        {
            Map<String, Object> values = Advapi32Util.registryGetValues(
                    WinReg.HKEY_CURRENT_USER, STARTUP_APPROVED_KEY);
            Object value = values.get(fileName);
            if (value == null)
            {
                // Windows only writes this value after the user disables the entry.
                return Boolean.FALSE;
            }
            byte[] data = value instanceof byte[] bytes ? bytes : null;
            if (data == null || data.length == 0)
            {
                return null;
            }
            return (data[0] & 0x01) != 0;
        }
        catch (com.sun.jna.platform.win32.Win32Exception missingKey)
        {
            return Boolean.FALSE;
        }
        catch (RuntimeException exception)
        {
            return null;
        }
    }

    /**
     * Balances {@code CoInitializeEx} on the current thread.
     */
    private static final class ComScope
    {
        private final boolean release;

        private ComScope(boolean release)
        {
            this.release = release;
        }

        static ComScope enter()
        {
            try
            {
                int result = Ole32.INSTANCE.CoInitializeEx(Pointer.NULL,
                        Ole32.COINIT_APARTMENTTHREADED).intValue();
                // S_OK and S_FALSE both require a matching CoUninitialize. RPC_E_CHANGED_MODE
                // means the thread already lives in a different apartment; use it read-only.
                return new ComScope(result == 0 || result == 1);
            }
            catch (RuntimeException exception)
            {
                return new ComScope(false);
            }
        }

        void close()
        {
            if (release)
            {
                try
                {
                    Ole32.INSTANCE.CoUninitialize();
                }
                catch (RuntimeException ignored)
                {
                    // Process teardown will release the apartment.
                }
            }
        }
    }

    private static final class WScriptShell extends COMLateBindingObject
    {
        private WScriptShell()
        {
            super("WScript.Shell", false);
        }

        WScriptShortcut createShortcut(String path)
        {
            VARIANT result = invoke("CreateShortcut", new VARIANT(path));
            Object value = result == null ? null : result.getValue();
            if (value instanceof IDispatch dispatch)
            {
                return new WScriptShortcut(dispatch);
            }
            throw new IllegalStateException("CreateShortcut did not return a dispatch");
        }
    }

    private static final class WScriptShortcut extends COMLateBindingObject
    {
        private WScriptShortcut(IDispatch dispatch)
        {
            super(dispatch);
        }

        String targetPath()
        {
            return getStringProperty("TargetPath");
        }

        String arguments()
        {
            return getStringProperty("Arguments");
        }

        String workingDirectory()
        {
            return getStringProperty("WorkingDirectory");
        }

        String iconLocation()
        {
            return getStringProperty("IconLocation");
        }

        String description()
        {
            return getStringProperty("Description");
        }

        void setTargetPath(String value)
        {
            setProperty("TargetPath", value == null ? "" : value);
        }

        void setArguments(String value)
        {
            setProperty("Arguments", value == null ? "" : value);
        }

        void setWorkingDirectory(String value)
        {
            setProperty("WorkingDirectory", value == null ? "" : value);
        }

        void setIconLocation(String value)
        {
            setProperty("IconLocation", value == null ? "" : value);
        }

        void setDescription(String value)
        {
            setProperty("Description", value == null ? "" : value);
        }

        void save()
        {
            invokeNoReply("Save");
        }
    }
}

