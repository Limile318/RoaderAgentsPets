package com.roaderagent.renderer;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;

import java.util.List;

/**
 * Small User32 subset for transparent hit regions and non-activating windows.
 */
final class RendererWin
{
    private static final int GWL_EXSTYLE = -20;
    private static final int WS_EX_TRANSPARENT = 0x00000020;
    private static final int WS_EX_TOOLWINDOW = 0x00000080;
    private static final int WS_EX_NOACTIVATE = 0x08000000;
    private static final int WS_EX_LAYERED = 0x00080000;
    private static final int SWP_NOSIZE = 0x0001;
    private static final int SWP_NOMOVE = 0x0002;
    private static final int SWP_NOACTIVATE = 0x0010;
    private static final int SWP_SHOWWINDOW = 0x0040;
    private static final int HWND_TOPMOST = -1;
    private static final int HWND_NOTOPMOST = -2;

    private RendererWin()
    {
    }

    interface User32 extends com.sun.jna.Library
    {
        User32 INSTANCE = Native.load("user32", User32.class);

        Pointer FindWindowW(WString className, WString windowName);

        long GetWindowLongPtrW(Pointer handle, int index);

        long SetWindowLongPtrW(Pointer handle, int index, long value);

        boolean GetCursorPos(POINT point);

        boolean GetWindowRect(Pointer handle, RECT rect);

        boolean SetWindowPos(Pointer handle, Pointer insertAfter, int x, int y, int width,
                int height, int flags);
    }

    /**
     * POINT structure.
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
     * Applies no-activate and tool-window styles.
     *
     * @param title unique window title
     * @return handle or null
     */
    static Pointer applyBaseStyles(String title)
    {
        try
        {
            Pointer handle = User32.INSTANCE.FindWindowW(null, new WString(title));
            if (handle == null)
            {
                return null;
            }
            long style = User32.INSTANCE.GetWindowLongPtrW(handle, GWL_EXSTYLE);
            style |= WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW | WS_EX_LAYERED;
            User32.INSTANCE.SetWindowLongPtrW(handle, GWL_EXSTYLE, style);
            return handle;
        }
        catch (Throwable throwable)
        {
            return null;
        }
    }

    /**
     * Toggles click-through for the transparent margin.
     *
     * @param handle window handle
     * @param clickThrough true to pass clicks to the window below
     * @return true when the style changed
     */
    static boolean setClickThrough(Pointer handle, boolean clickThrough)
    {
        if (handle == null)
        {
            return false;
        }
        try
        {
            long style = User32.INSTANCE.GetWindowLongPtrW(handle, GWL_EXSTYLE);
            long updated = clickThrough ? (style | WS_EX_TRANSPARENT) : (style & ~WS_EX_TRANSPARENT);
            if (updated == style)
            {
                return false;
            }
            User32.INSTANCE.SetWindowLongPtrW(handle, GWL_EXSTYLE, updated);
            return true;
        }
        catch (Throwable throwable)
        {
            return false;
        }
    }

    /**
     * Explicitly sets or clears the native topmost flag. JavaFX may skip the native call when
     * its internal flag already matches, leaving a stale WS_EX_TOPMOST after an external tool
     * or a previous elevation, which makes the pet stay above full-screen applications while
     * the panel is covered.
     *
     * @param handle window handle
     * @param topmost true for a short trusted elevation, false for the normal window level
     * @return true when the call succeeded
     */
    static boolean setTopmost(Pointer handle, boolean topmost)
    {
        if (handle == null)
        {
            return false;
        }
        try
        {
            return User32.INSTANCE.SetWindowPos(handle,
                    new Pointer(topmost ? HWND_TOPMOST : HWND_NOTOPMOST),
                    0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE);
        }
        catch (Throwable throwable)
        {
            return false;
        }
    }

    /**
     * Raises the window to the top of the normal z-order without activating it or making it
     * topmost. Used only after an explicit user request to show the pet.
     *
     * @param handle window handle
     * @return true when the call succeeded
     */
    static boolean bringToFrontNoActivate(Pointer handle)
    {
        if (handle == null)
        {
            return false;
        }
        try
        {
            return User32.INSTANCE.SetWindowPos(handle, null, 0, 0, 0, 0,
                    SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_SHOWWINDOW);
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
    static POINT cursor()
    {
        try
        {
            POINT point = new POINT();
            if (User32.INSTANCE.GetCursorPos(point))
            {
                return point;
            }
        }
        catch (Throwable throwable)
        {
            return null;
        }
        return null;
    }

    /**
     * Returns the window rectangle in physical screen pixels.
     *
     * @param handle window handle
     * @return rectangle or null
     */
    static RECT bounds(Pointer handle)
    {
        if (handle == null)
        {
            return null;
        }
        try
        {
            RECT rect = new RECT();
            if (User32.INSTANCE.GetWindowRect(handle, rect))
            {
                return rect;
            }
        }
        catch (Throwable throwable)
        {
            return null;
        }
        return null;
    }
}
