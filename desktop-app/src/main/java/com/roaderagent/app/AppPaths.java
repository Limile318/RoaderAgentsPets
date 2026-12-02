package com.roaderagent.app;

import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Filesystem locations for the desktop process. All data stays in the current user's local
 * application data directory; tests and smoke runs can override it.
 */
public final class AppPaths
{
    private final Path dataDirectory;
    private final Path databaseFile;
    private final Path libDirectory;

    private AppPaths(Path dataDirectory)
    {
        this.dataDirectory = dataDirectory.toAbsolutePath().normalize();
        this.databaseFile = this.dataDirectory.resolve("roaderagent.sqlite");
        this.libDirectory = this.dataDirectory.resolve("models");
    }

    /**
     * Resolves paths from arguments and environment.
     *
     * @param dataDirectoryOverride command-line override, may be null
     * @return paths
     */
    public static AppPaths resolve(String dataDirectoryOverride)
    {
        Path directory;
        if (dataDirectoryOverride != null && !dataDirectoryOverride.isBlank())
        {
            directory = Path.of(dataDirectoryOverride);
        }
        else
        {
            String environment = System.getenv("ROADERAGENT_DATA_DIR");
            if (environment != null && !environment.isBlank())
            {
                directory = Path.of(environment);
            }
            else
            {
                String localAppData = System.getenv("LOCALAPPDATA");
                directory = localAppData == null || localAppData.isBlank()
                        ? Path.of(System.getProperty("user.home"), ".roaderagent")
                        : Path.of(localAppData, "RoaderAgent");
            }
        }
        return new AppPaths(directory);
    }

    /**
     * Ensures directories exist.
     *
     * @throws java.io.IOException when a directory cannot be created
     */
    public void ensureDirectories() throws java.io.IOException
    {
        Files.createDirectories(dataDirectory);
        Files.createDirectories(libDirectory);
        Files.createDirectories(dataDirectory.resolve("backups"));
        Files.createDirectories(registrationDirectory());
        Files.createDirectories(credentialsDirectory());
        Files.createDirectories(dataDirectory.resolve("jna"));
        Files.createDirectories(hookBridgeDirectory());
    }

    public Path dataDirectory()
    {
        return dataDirectory;
    }

    public Path databaseFile()
    {
        return databaseFile;
    }

    public Path modelsDirectory()
    {
        return libDirectory;
    }

    public Path backupDirectory()
    {
        return dataDirectory.resolve("backups");
    }

    public Path instanceLockFile()
    {
        return dataDirectory.resolve("instance.lock");
    }

    /**
     * Directory used by the bridge to register sessions while the pet is closed. It stays
     * inside the current user's application data directory.
     *
     * @return registration directory
     */
    public Path registrationDirectory()
    {
        return dataDirectory.resolve("registrations");
    }

    /**
     * Stable per-user directory for the hook bridge. Codex stores an absolute command, so this
     * location must not depend on the repository or app-image path.
     *
     * @return managed hook bridge directory
     */
    public Path hookBridgeDirectory()
    {
        return dataDirectory.resolve("hook-bridge");
    }

    /**
     * Stable per-user hook bridge jar path used in generated hook commands.
     *
     * @return managed hook bridge jar
     */
    public Path managedHookBridgeJar()
    {
        return hookBridgeDirectory().resolve("roaderagent-hook-bridge-all.jar");
    }

    /**
     * Directory holding DPAPI-protected credential blobs. Plain-text secrets are never written.
     *
     * @return credential directory
     */
    public Path credentialsDirectory()
    {
        return dataDirectory.resolve("credentials");
    }

    /**
     * Locates the hook bridge jar.
     *
     * @param override command-line override
     * @return jar path
     */
    public Path hookBridgeJar(String override)
    {
        if (override != null && !override.isBlank())
        {
            return Path.of(override).toAbsolutePath().normalize();
        }
        Path beside = applicationDirectory().resolve("roaderagent-hook-bridge-all.jar");
        if (Files.isRegularFile(beside))
        {
            return beside;
        }
        Path workingDirectory = Path.of(System.getProperty("user.dir"))
                .resolve("hook-bridge").resolve("build").resolve("libs")
                .resolve("roaderagent-hook-bridge-all.jar");
        if (Files.isRegularFile(workingDirectory))
        {
            return workingDirectory.toAbsolutePath().normalize();
        }
        Path classes = applicationDirectory().resolveSibling("hook-bridge")
                .resolve("build").resolve("libs").resolve("roaderagent-hook-bridge-all.jar");
        return classes.toAbsolutePath().normalize();
    }

    /**
     * Locates the renderer jar.
     *
     * @param override command-line override
     * @return jar path
     */
    public Path rendererJar(String override)
    {
        if (override != null && !override.isBlank())
        {
            return Path.of(override).toAbsolutePath().normalize();
        }
        Path beside = applicationDirectory().resolve("roaderagent-pet-renderer-all.jar");
        if (Files.isRegularFile(beside))
        {
            return beside;
        }
        Path workingDirectory = Path.of(System.getProperty("user.dir"))
                .resolve("pet-renderer").resolve("build").resolve("libs")
                .resolve("roaderagent-pet-renderer-all.jar");
        if (Files.isRegularFile(workingDirectory))
        {
            return workingDirectory.toAbsolutePath().normalize();
        }
        Path classes = applicationDirectory().resolveSibling("pet-renderer")
                .resolve("build").resolve("libs").resolve("roaderagent-pet-renderer-all.jar");
        return classes.toAbsolutePath().normalize();
    }

    /**
     * Returns the directory containing the running jar or classes.
     *
     * @return application directory
     */
    public Path applicationDirectory()
    {
        try
        {
            Path location = Path.of(AppPaths.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            return Files.isDirectory(location) ? location : location.getParent();
        }
        catch (URISyntaxException | RuntimeException exception)
        {
            return Path.of(System.getProperty("user.dir"));
        }
    }
}
