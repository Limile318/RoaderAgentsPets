package com.roaderagent.app;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Shell-link operations used by {@link StartupShortcutService}. The interface keeps the
 * Windows COM implementation replaceable so the state rules can be tested without touching the
 * real startup folder.
 */
public interface ShortcutBackend
{
    /**
     * Returns the current user's Startup known folder.
     *
     * @return startup directory
     * @throws IOException when the folder cannot be resolved
     */
    Path startupDirectory() throws IOException;

    /**
     * Indicates whether a link file exists.
     *
     * @param path link path
     * @return true when present
     */
    boolean exists(Path path);

    /**
     * Reads a link file.
     *
     * @param path link path
     * @return link data
     * @throws IOException when the file cannot be read as a shell link
     */
    ShortcutLink read(Path path) throws IOException;

    /**
     * Writes a new link file, replacing an existing one.
     *
     * @param path target path
     * @param link link data
     * @throws IOException when writing fails
     */
    void write(Path path, ShortcutLink link) throws IOException;

    /**
     * Deletes a link file.
     *
     * @param path link path
     * @throws IOException when deletion fails
     */
    void delete(Path path) throws IOException;

    /**
     * Atomically replaces the link with a prepared link on the same file system.
     *
     * @param prepared verified staged link
     * @param target final link path
     * @throws IOException when the move fails
     */
    void move(Path prepared, Path target) throws IOException;

    /**
     * Reads the Windows startup approval state for one file name.
     *
     * @param fileName link file name
     * @return TRUE when Windows disabled the entry, FALSE when enabled, null when unreadable
     */
    Boolean windowsDisabled(String fileName);
}
