package com.roaderagent.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Owns the current-user Windows login startup entry. The entry is one fixed shell link in the
 * per-user Startup folder; the service reads the real file and the Windows approval state
 * instead of caching a separate boolean.
 *
 * <p>All operations are blocking (file and COM). Callers run them on the background I/O
 * executor and publish only the resulting safe status on the JavaFX thread.</p>
 */
public final class StartupShortcutService
{
    /** Fixed link file name owned by this product. */
    public static final String SHORTCUT_NAME = "RoaderAgent.lnk";
    /** Fixed argument that marks a login launch. */
    public static final String STARTUP_ARGUMENT = "--startup";
    /** Fixed description that proves this link belongs to RoaderAgent. */
    public static final String DESCRIPTION = "RoaderAgent 登录启动（本应用创建）";

    /**
     * Confirmable startup states shown by the settings window.
     */
    public enum State
    {
        /** No entry exists. */
        DISABLED,
        /** A valid managed entry exists and Windows has not disabled it. */
        ENABLED,
        /** The entry exists but Windows disabled it. */
        DISABLED_BY_WINDOWS,
        /** The entry exists but its target or arguments are invalid. */
        INVALID_TARGET,
        /** A same-name entry exists that this product does not own. */
        CONFLICT,
        /** This process has no valid packaged GUI entry to point at. */
        UNCONFIGURABLE,
        /** Reading or writing failed. */
        UNKNOWN
    }

    /**
     * Safe status projection.
     *
     * @param state confirmable state
     * @param detail short reason or empty
     */
    public record Status(State state, String detail)
    {
        /**
         * Indicates whether the checkbox should read as selected. An entry that exists but is
         * disabled or invalid stays selected so the user can remove or repair it explicitly.
         *
         * @return true when an entry exists
         */
        public boolean selected()
        {
            return state == State.ENABLED || state == State.DISABLED_BY_WINDOWS
                    || state == State.INVALID_TARGET;
        }

        /**
         * Indicates whether an explicit fault was reported.
         *
         * @return true for a fault state
         */
        public boolean faulted()
        {
            return state == State.DISABLED_BY_WINDOWS || state == State.INVALID_TARGET
                    || state == State.CONFLICT || state == State.UNCONFIGURABLE
                    || state == State.UNKNOWN;
        }

        /**
         * Returns a short human-readable label.
         *
         * @return label
         */
        public String label()
        {
            String text = switch (state)
            {
                case DISABLED -> "关闭";
                case ENABLED -> "已启用";
                case DISABLED_BY_WINDOWS -> "已被 Windows 禁用";
                case INVALID_TARGET -> "启动入口失效";
                case CONFLICT -> "同名启动项冲突";
                case UNCONFIGURABLE -> "当前不是成品安装，无法配置";
                case UNKNOWN -> "状态不可确认";
            };
            return detail == null || detail.isBlank() ? text : text + " · " + detail;
        }
    }

    private final ShortcutBackend backend;
    private final Path executable;
    private final String shortcutName;

    /**
     * Creates a service.
     *
     * @param backend shell-link backend
     * @param executable packaged executable path, null when unavailable
     * @param shortcutName fixed file name
     */
    public StartupShortcutService(ShortcutBackend backend, Path executable, String shortcutName)
    {
        this.backend = backend;
        this.executable = executable;
        this.shortcutName = shortcutName == null || shortcutName.isBlank()
                ? SHORTCUT_NAME : shortcutName;
    }

    /**
     * Resolves the packaged GUI entry for this installation and returns the Windows service.
     *
     * @param paths application paths
     * @return service, never null
     */
    public static StartupShortcutService forCurrentInstall(AppPaths paths)
    {
        return new StartupShortcutService(new WindowsShortcutBackend(), packagedExecutable(paths),
                SHORTCUT_NAME);
    }

    /**
     * Resolves the packaged RoaderAgent.exe. Development runs launched from a jar or classes
     * return null, so the settings window never writes a repository script as a login entry.
     *
     * @param paths application paths
     * @return executable path or null
     */
    public static Path packagedExecutable(AppPaths paths)
    {
        String appPath = System.getProperty("jpackage.app-path");
        if (appPath != null && !appPath.isBlank())
        {
            Path path = Path.of(appPath).toAbsolutePath().normalize();
            if (Files.isRegularFile(path) && path.getFileName().toString()
                    .toLowerCase(Locale.ROOT).endsWith(".exe"))
            {
                return path;
            }
        }
        if (paths == null)
        {
            return null;
        }
        Path adjacent = paths.applicationDirectory().resolve("RoaderAgent.exe");
        if (Files.isRegularFile(adjacent))
        {
            return adjacent.toAbsolutePath().normalize();
        }
        Path parent = paths.applicationDirectory().getParent();
        if (parent != null)
        {
            Path beside = parent.resolve("RoaderAgent.exe");
            if (Files.isRegularFile(beside))
            {
                return beside.toAbsolutePath().normalize();
            }
        }
        return null;
    }

    /**
     * Reads the actual current-user startup state.
     *
     * @return status
     */
    public Status inspect()
    {
        Path link;
        try
        {
            link = linkPath();
        }
        catch (IOException | RuntimeException exception)
        {
            return new Status(State.UNKNOWN, "无法读取当前用户启动文件夹");
        }
        if (!backend.exists(link))
        {
            return executable == null
                    ? new Status(State.UNCONFIGURABLE, "未找到 RoaderAgent.exe")
                    : new Status(State.DISABLED, "");
        }
        ShortcutLink data;
        try
        {
            data = backend.read(link);
        }
        catch (IOException | RuntimeException exception)
        {
            return new Status(State.INVALID_TARGET, "启动项无法读取");
        }
        if (!owned(data))
        {
            return new Status(State.CONFLICT, "同名启动项不属于本应用，未修改");
        }
        if (data.targetPath() == null || data.targetPath().isBlank()
                || !Files.isRegularFile(Path.of(data.targetPath())))
        {
            return new Status(State.INVALID_TARGET, "启动项目标已不存在");
        }
        if (executable != null && !samePath(Path.of(data.targetPath()), executable))
        {
            return new Status(State.INVALID_TARGET, "启动项指向其他位置");
        }
        Boolean disabled = backend.windowsDisabled(shortcutName);
        if (disabled == null)
        {
            return new Status(State.UNKNOWN, "系统启用状态不可确认");
        }
        if (disabled)
        {
            return new Status(State.DISABLED_BY_WINDOWS,
                    "请在 Windows 设置 > 应用 > 启动中重新启用");
        }
        return new Status(State.ENABLED, "");
    }

    /**
     * Enables or removes the entry. Repeated calls are idempotent.
     *
     * @param enabled true to create or repair, false to remove
     * @return safe result detail
     */
    public String setEnabled(boolean enabled)
    {
        return enabled ? enable() : disable();
    }

    /**
     * Creates or repairs the entry from the current packaged executable.
     *
     * @return safe result detail
     */
    public String enable()
    {
        if (executable == null || !Files.isRegularFile(executable))
        {
            return "当前不是成品安装，无法写入登录启动项";
        }
        Path link;
        Path prepared = null;
        try
        {
            link = linkPath();
            if (backend.exists(link))
            {
                ShortcutLink existing = backend.read(link);
                if (!owned(existing))
                {
                    return "同名启动项不属于本应用，未修改";
                }
            }
            Files.createDirectories(link.getParent());
            Path staging = link.getParent().getParent();
            if (staging == null || !Files.isDirectory(staging))
            {
                staging = link.getParent();
            }
            prepared = staging.resolve("roaderagent-startup-" + System.nanoTime() + ".lnk");
            ShortcutLink desired = new ShortcutLink(executable.toAbsolutePath().normalize()
                    .toString(), STARTUP_ARGUMENT, executable.toAbsolutePath().normalize()
                    .getParent().toString(),
                    executable.toAbsolutePath().normalize() + ",0",
                    DESCRIPTION);
            backend.write(prepared, desired);
            ShortcutLink written = backend.read(prepared);
            if (!samePath(Path.of(written.targetPath() == null ? "" : written.targetPath()),
                    executable) || !containsStartupArgument(written.arguments()))
            {
                deleteQuietly(prepared);
                return "启动项写入后复核失败，未替换";
            }
            try
            {
                backend.move(prepared, link);
            }
            catch (IOException exception)
            {
                deleteQuietly(prepared);
                throw exception;
            }
            prepared = null;
            Status after = inspect();
            if (after.state() == State.DISABLED_BY_WINDOWS)
            {
                return after.label();
            }
            if (!after.selected() || after.state() != State.ENABLED)
            {
                return after.label();
            }
            return "已启用：登录当前 Windows 用户后静默启动";
        }
        catch (IOException | RuntimeException exception)
        {
            if (prepared != null)
            {
                deleteQuietly(prepared);
            }
            return "写入启动项失败：" + exception.getClass().getSimpleName();
        }
    }

    /**
     * Removes the entry only when it is verifiably owned by this product.
     *
     * @return safe result detail
     */
    public String disable()
    {
        Path link;
        try
        {
            link = linkPath();
            if (!backend.exists(link))
            {
                return "已关闭：当前没有本应用启动项";
            }
            ShortcutLink existing = backend.read(link);
            if (!owned(existing))
            {
                return "同名启动项不属于本应用，未删除";
            }
            backend.delete(link);
            return backend.exists(link) ? "删除启动项失败" : "已关闭登录启动";
        }
        catch (IOException | RuntimeException exception)
        {
            return "删除启动项失败：" + exception.getClass().getSimpleName();
        }
    }

    private boolean owned(ShortcutLink link)
    {
        return link != null && DESCRIPTION.equals(link.description())
                && containsStartupArgument(link.arguments());
    }

    private boolean containsStartupArgument(String arguments)
    {
        return arguments != null && arguments.toLowerCase(Locale.ROOT)
                .contains(STARTUP_ARGUMENT.toLowerCase(Locale.ROOT));
    }

    private boolean samePath(Path first, Path second)
    {
        return first.toAbsolutePath().normalize().toString()
                .equalsIgnoreCase(second.toAbsolutePath().normalize().toString());
    }

    private Path linkPath() throws IOException
    {
        return backend.startupDirectory().resolve(shortcutName);
    }

    private void deleteQuietly(Path path)
    {
        try
        {
            backend.delete(path);
        }
        catch (IOException ignored)
        {
            // Best effort; the caller already reported the primary failure.
        }
    }
}
