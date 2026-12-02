package com.roaderagent.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Keeps the hook bridge in a stable per-user location. Codex stores the hook command as an
 * absolute path, so pointing it at a build or installation directory breaks every hook after the
 * repository or app-image is moved. The desktop process copies the current bridge to the managed
 * data directory and rewrites the command to that fixed path.
 *
 * <p>The copy is replaced atomically and only when the source differs. If replacement fails,
 * the caller keeps the previous path so a running bridge is never truncated.</p>
 */
final class ManagedHookBridge
{
    private static final String FILE_NAME = "roaderagent-hook-bridge-all.jar";

    private ManagedHookBridge()
    {
    }

    /**
     * Returns the managed bridge path, copying the source when needed.
     *
     * @param source bridge shipped beside the running application, may be null
     * @param managedDirectory stable per-user directory
     * @return managed jar path, or the source when it cannot be prepared
     * @throws IOException when the copy or replacement fails
     */
    static Path install(Path source, Path managedDirectory) throws IOException
    {
        if (source == null || !Files.isRegularFile(source))
        {
            return source;
        }
        Path managed = managedDirectory.toAbsolutePath().normalize().resolve(FILE_NAME);
        Path normalizedSource = source.toAbsolutePath().normalize();
        if (normalizedSource.equals(managed))
        {
            return managed;
        }
        Files.createDirectories(managed.getParent());
        boolean needsCopy = !Files.isRegularFile(managed)
                || Files.size(managed) != Files.size(normalizedSource)
                || Files.getLastModifiedTime(managed)
                .compareTo(Files.getLastModifiedTime(normalizedSource)) < 0;
        if (!needsCopy)
        {
            return managed;
        }
        Path prepared = managed.resolveSibling(FILE_NAME + ".tmp-" + System.nanoTime());
        try
        {
            Files.copy(normalizedSource, prepared, StandardCopyOption.REPLACE_EXISTING);
            try
            {
                Files.move(prepared, managed, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            }
            catch (java.nio.file.AtomicMoveNotSupportedException exception)
            {
                Files.move(prepared, managed, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        catch (IOException exception)
        {
            // A bridge may hold the current jar open. Keep the stable path when a previous copy
            // exists instead of rewriting hooks back to the movable installation directory.
            if (Files.isRegularFile(managed))
            {
                return managed;
            }
            throw exception;
        }
        finally
        {
            try
            {
                Files.deleteIfExists(prepared);
            }
            catch (IOException ignored)
            {
                // Best effort; the staged file is only used for the atomic replacement.
            }
        }
        return managed;
    }
}
