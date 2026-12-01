package com.roaderagent.bridge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;

/**
 * Opt-in, bounded bridge diagnostics. It is disabled unless the operator creates a marker file
 * next to the log. It never records argv values, hook payloads, tokens or project paths.
 */
final class BridgeDebugLog
{
    private static final long MAX_BYTES = 64 * 1024;

    private BridgeDebugLog()
    {
    }

    static void write(String message)
    {
        try
        {
            Path directory = directory();
            if (directory == null)
            {
                return;
            }
            Path marker = directory.resolve("bridge-debug.on");
            if (!Files.isRegularFile(marker))
            {
                return;
            }
            Path log = directory.resolve("bridge-debug.log");
            if (Files.isRegularFile(log) && Files.size(log) > MAX_BYTES)
            {
                Files.writeString(log, "", StandardCharsets.UTF_8,
                        StandardOpenOption.TRUNCATE_EXISTING);
            }
            String line = Instant.now() + " pid=" + ProcessHandle.current().pid()
                    + " " + message + System.lineSeparator();
            Files.writeString(log, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        catch (Exception ignored)
        {
            // Diagnostics must never change hook behavior.
        }
    }

    private static Path directory()
    {
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData == null || localAppData.isBlank())
        {
            return null;
        }
        Path directory = Path.of(localAppData, "RoaderAgent");
        try
        {
            Files.createDirectories(directory);
            return directory;
        }
        catch (Exception exception)
        {
            return null;
        }
    }
}
