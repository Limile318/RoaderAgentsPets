package com.roaderagent.app;

import com.roaderagent.core.locate.WindowGateway;
import com.roaderagent.core.locate.WindowSnapshot;
import com.sun.jna.Callback;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import javafx.stage.Stage;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Windows window operations, foreground activation and full-screen detection. Activation is
 * attempted only after the caller has verified the window; failures are returned instead of
 * being forced with keyboard simulation or thread-input tricks.
 */
public final class WindowsDesktop implements WindowGateway
{
    private static final int SW_RESTORE = 9;
    private static final int SW_SHOW = 5;
    private static final int SW_SHOWNOACTIVATE = 4;
    private static final int GWL_EXSTYLE = -20;
    private static final int WS_EX_NOACTIVATE = 0x08000000;
    private static final int WS_EX_TOOLWINDOW = 0x00000080;
    private static final int WS_EX_APPWINDOW = 0x00040000;
    private static final int WS_EX_LAYERED = 0x00080000;
    private static final int MONITOR_DEFAULTTONEAREST = 2;
    private static final int SWP_NOSIZE = 0x0001;
    private static final int SWP_NOMOVE = 0x0002;
    private static final int SWP_NOZORDER = 0x0004;
    private static final int SWP_NOACTIVATE = 0x0010;
    private static final int SWP_FRAMECHANGED = 0x0020;
    private static final int VK_LBUTTON = 0x01;
    private static final int VK_RBUTTON = 0x02;
    private static final int HWND_TOPMOST = -1;
    private static final int HWND_NOTOPMOST = -2;
    private static final int SWP_SHOWWINDOW = 0x0040;

    private final User32 user32 = User32.INSTANCE;

    @Override
    public Optional<WindowSnapshot> findWindow(long handle)
    {
        if (handle == 0L)
        {
            return Optional.empty();
        }
        Pointer pointer = new Pointer(handle);
        try
        {
            if (!user32.IsWindow(pointer))
            {
                return Optional.empty();
            }
            return Optional.of(snapshot(pointer));
        }
        catch (Throwable throwable)
        {
            return Optional.empty();
        }
    }

    @Override
    public List<WindowSnapshot> listWindows()
    {
        List<WindowSnapshot> windows = new ArrayList<>();
        try
        {
            user32.EnumWindows((handle, parameter) ->
            {
                try
                {
                    if (!user32.IsWindowVisible(handle))
                    {
                        return true;
                    }
                    WindowSnapshot snapshot = snapshot(handle);
                    if (snapshot.title() != null && !snapshot.title().isBlank()
                            && !snapshot.title().startsWith("RoaderAgentPet-")
                            && windows.size() < 300)
                    {
                        windows.add(snapshot);
                    }
                }
                catch (Throwable ignored)
                {
                    // A window can disappear during enumeration.
                }
                return true;
            }, null);
        }
        catch (Throwable throwable)
        {
            return windows;
        }
        return windows;
    }

    @Override
    public boolean activate(long handle)
    {
        try
        {
            Pointer pointer = new Pointer(handle);
            if (!user32.IsWindow(pointer))
            {
                return false;
            }
            if (user32.IsIconic(pointer))
            {
                user32.ShowWindow(pointer, SW_RESTORE);
            }
            boolean activated = user32.SetForegroundWindow(pointer);
            if (!activated)
            {
                user32.ShowWindow(pointer, SW_SHOW);
                activated = user32.SetForegroundWindow(pointer);
            }
            return activated;
        }
        catch (Throwable throwable)
        {
            return false;
        }
    }

    @Override
    public void flash(long handle)
    {
        try
        {
            user32.FlashWindow(new Pointer(handle), true);
        }
        catch (Throwable ignored)
        {
            // Flashing is best effort.
        }
    }

    @Override
    public Optional<Instant> processStart(long pid)
    {
        return ProcessHandle.of(pid).flatMap(handle -> handle.info().startInstant());
    }

    /**
     * Detects whether a full-screen foreground application covers its monitor.
     *
     * @return true for a full-screen app, false for the desktop shell or a normal window
     */
    public boolean isFullscreen()
    {
        try
        {
            Pointer foreground = user32.GetForegroundWindow();
            if (foreground == null)
            {
                return false;
            }
            String className = className(foreground);
            if ("Progman".equals(className) || "WorkerW".equals(className)
                    || "Shell_TrayWnd".equals(className) || "RoaderAgentPet".equals(className))
            {
                return false;
            }
            RECT window = new RECT();
            if (!user32.GetWindowRect(foreground, window))
            {
                return false;
            }
            Pointer monitor = user32.MonitorFromWindow(foreground, MONITOR_DEFAULTTONEAREST);
            if (monitor == null)
            {
                return false;
            }
            MONITORINFO info = new MONITORINFO();
            info.cbSize = info.size();
            info.write();
            if (!user32.GetMonitorInfoW(monitor, info))
            {
                return false;
            }
            RECT screen = info.rcMonitor;
            return window.left <= screen.left + 2 && window.top <= screen.top + 2
                    && window.right >= screen.right - 2 && window.bottom >= screen.bottom - 2;
        }
        catch (Throwable throwable)
        {
            return false;
        }
    }

    /**
     * Marks a stage as a tool window so Windows does not create a separate taskbar entry or
     * treat it as another application. The stage remains focusable for Esc and click-outside.
     *
     * @param stage shown stage
     */
    public void applyToolWindow(Stage stage)
    {
        try
        {
            Pointer handle = user32.FindWindowW(null, new WString(stage.getTitle()));
            if (handle == null)
            {
                return;
            }
            long style = user32.GetWindowLongPtrW(handle, GWL_EXSTYLE);
            style |= WS_EX_TOOLWINDOW;
            style &= ~WS_EX_APPWINDOW;
            user32.SetWindowLongPtrW(handle, GWL_EXSTYLE, style);
            user32.SetWindowPos(handle, null, 0, 0, 0, 0,
                    SWP_NOMOVE | SWP_NOSIZE | SWP_FRAMECHANGED);
        }
        catch (Throwable ignored)
        {
            // The panel still works if the style change is blocked; it may show a taskbar item.
        }
    }

    /**
     * Applies no-activate and tool-window styles to a JavaFX stage and shows it without focus.
     *
     * @param stage shown stage
     */
    public void applyNoActivate(Stage stage)
    {
        try
        {
            Pointer handle = user32.FindWindowW(null, new WString(stage.getTitle()));
            if (handle == null)
            {
                return;
            }
            long style = user32.GetWindowLongPtrW(handle, GWL_EXSTYLE);
            style |= WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW | WS_EX_LAYERED;
            user32.SetWindowLongPtrW(handle, GWL_EXSTYLE, style);
            user32.ShowWindow(handle, SW_SHOWNOACTIVATE);
        }
        catch (Throwable ignored)
        {
            // JavaFX still shows the bubble; it may take focus on systems where JNA is blocked.
        }
    }

    /**
     * Applies the same no-activate topmost level to the bubble as the avatar/count window.
     *
     * @param stage shown bubble stage
     * @param topmost true for the topmost band, false to restore the normal level
     */
    public void setNoActivateTopmost(Stage stage, boolean topmost)
    {
        try
        {
            Pointer handle = user32.FindWindowW(null, new WString(stage.getTitle()));
            if (handle == null)
            {
                return;
            }
            long style = user32.GetWindowLongPtrW(handle, GWL_EXSTYLE);
            style |= WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW | WS_EX_LAYERED;
            user32.SetWindowLongPtrW(handle, GWL_EXSTYLE, style);
            user32.SetWindowPos(handle, new Pointer(topmost ? HWND_TOPMOST : HWND_NOTOPMOST),
                    0, 0, 0, 0,
                    SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_SHOWWINDOW);
        }
        catch (Throwable ignored)
        {
            // JavaFX alwaysOnTop remains as a best-effort fallback.
        }
    }

    /**
     * Raises a no-activate bubble above the separately elevated avatar and count window.
     *
     * @param stage shown bubble stage
     */
    public void raiseNoActivateTopmost(Stage stage)
    {
        setNoActivateTopmost(stage, true);
    }

    /**
     * Returns the foreground window's process id. Used only while the tray menu is open to
     * detect an external application or the taskbar taking the foreground.
     *
     * @return process id, 0 when unavailable
     */
    public int foregroundProcessId()
    {
        try
        {
            Pointer foreground = user32.GetForegroundWindow();
            if (foreground == null)
            {
                return 0;
            }
            IntByReference pid = new IntByReference();
            user32.GetWindowThreadProcessId(foreground, pid);
            return pid.getValue();
        }
        catch (Throwable throwable)
        {
            return 0;
        }
    }

    /**
     * Returns whether a mouse button is currently down. Read-only; it never injects input.
     *
     * @param primary true for the left button, false for the right button
     * @return true when down
     */
    public boolean isMouseButtonDown(boolean primary)
    {
        try
        {
            return (user32.GetAsyncKeyState(primary ? VK_LBUTTON : VK_RBUTTON) & 0x8000) != 0;
        }
        catch (Throwable throwable)
        {
            return false;
        }
    }

    /**
     * Returns the cursor position in physical screen pixels.
     *
     * @return point or null
     */
    public java.awt.Point cursorScreenPoint()
    {
        try
        {
            POINT point = new POINT();
            if (user32.GetCursorPos(point))
            {
                return new java.awt.Point(point.x, point.y);
            }
        }
        catch (Throwable throwable)
        {
            return null;
        }
        return null;
    }

    private WindowSnapshot snapshot(Pointer handle)
    {
        IntByReference pid = new IntByReference();
        user32.GetWindowThreadProcessId(handle, pid);
        long processId = Integer.toUnsignedLong(pid.getValue());
        String title = title(handle);
        boolean visible = user32.IsWindowVisible(handle);
        boolean minimized = user32.IsIconic(handle);
        Instant start = processStart(processId).orElse(null);
        String processName = ProcessHandle.of(processId)
                .flatMap(process -> process.info().command())
                .map(path ->
                {
                    int slash = Math.max(path.lastIndexOf('\\'), path.lastIndexOf('/'));
                    return slash >= 0 ? path.substring(slash + 1) : path;
                })
                .orElse(null);
        return new WindowSnapshot(Pointer.nativeValue(handle), processId, start, title,
                visible, minimized, processName);
    }

    private String title(Pointer handle)
    {
        com.sun.jna.Memory buffer = new com.sun.jna.Memory(2048);
        int length = user32.GetWindowTextW(handle, buffer, 1024);
        return length <= 0 ? "" : buffer.getWideString(0);
    }

    private String className(Pointer handle)
    {
        com.sun.jna.Memory buffer = new com.sun.jna.Memory(512);
        int length = user32.GetClassNameW(handle, buffer, 256);
        return length <= 0 ? "" : buffer.getWideString(0);
    }

    interface User32 extends Library
    {
        User32 INSTANCE = Native.load("user32", User32.class);

        Pointer GetForegroundWindow();

        boolean EnumWindows(WndEnumProc callback, Pointer parameter);

        boolean IsWindow(Pointer handle);

        boolean IsWindowVisible(Pointer handle);

        boolean IsIconic(Pointer handle);

        int GetWindowThreadProcessId(Pointer handle, IntByReference pid);

        int GetWindowTextW(Pointer handle, Pointer buffer, int maxCount);

        int GetClassNameW(Pointer handle, Pointer buffer, int maxCount);

        boolean GetWindowRect(Pointer handle, RECT rect);

        Pointer MonitorFromWindow(Pointer handle, int flags);

        boolean GetMonitorInfoW(Pointer monitor, MONITORINFO info);

        boolean ShowWindow(Pointer handle, int command);

        boolean SetForegroundWindow(Pointer handle);

        boolean FlashWindow(Pointer handle, boolean invert);

        Pointer FindWindowW(WString className, WString windowName);

        long GetWindowLongPtrW(Pointer handle, int index);

        long SetWindowLongPtrW(Pointer handle, int index, long value);

        boolean SetWindowPos(Pointer handle, Pointer insertAfter, int x, int y, int width,
                int height, int flags);

        short GetAsyncKeyState(int key);

        boolean GetCursorPos(POINT point);
    }

    /**
     * POINT structure in physical screen pixels.
     */
    public static class POINT extends Structure
    {
        public int x;
        public int y;

        @Override
        protected List<String> getFieldOrder()
        {
            return List.of("x", "y");
        }
    }

    interface WndEnumProc extends Callback
    {
        boolean callback(Pointer handle, Pointer parameter);
    }

    /**
     * RECT structure.
     */
    public static class RECT extends Structure
    {
        public int left;
        public int top;
        public int right;
        public int bottom;

        @Override
        protected List<String> getFieldOrder()
        {
            return List.of("left", "top", "right", "bottom");
        }
    }

    /**
     * MONITORINFO structure.
     */
    public static class MONITORINFO extends Structure
    {
        public int cbSize;
        public RECT rcMonitor = new RECT();
        public RECT rcWork = new RECT();
        public int dwFlags;

        @Override
        protected List<String> getFieldOrder()
        {
            return List.of("cbSize", "rcMonitor", "rcWork", "dwFlags");
        }
    }
}
