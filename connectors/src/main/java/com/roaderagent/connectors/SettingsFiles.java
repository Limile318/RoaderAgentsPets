package com.roaderagent.connectors;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Atomic JSON read/write helpers with timestamped backups. A failed parse never writes.
 */
final class SettingsFiles
{
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private SettingsFiles()
    {
    }

    static Path backup(Path file) throws IOException
    {
        if (!Files.exists(file))
        {
            return null;
        }
        Path directory = file.getParent();
        String name = file.getFileName().toString() + ".roaderagent-backup-" + STAMP.format(Instant.now());
        Path target = directory.resolve(name);
        int suffix = 1;
        while (Files.exists(target))
        {
            target = directory.resolve(name + "-" + suffix);
            suffix++;
        }
        Files.copy(file, target, StandardCopyOption.COPY_ATTRIBUTES);
        return target;
    }

    static void writeAtomic(Path file, byte[] content) throws IOException
    {
        Path directory = file.getParent();
        if (directory != null)
        {
            Files.createDirectories(directory);
        }
        Path temporary = Files.createTempFile(directory, file.getFileName().toString(), ".tmp");
        try
        {
            Files.write(temporary, content);
            try
            {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            }
            catch (IOException atomicFailure)
            {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        finally
        {
            Files.deleteIfExists(temporary);
        }
    }

    static byte[] toBytes(com.fasterxml.jackson.databind.JsonNode node) throws IOException
    {
        return com.roaderagent.core.util.Json.mapper()
                .writerWithDefaultPrettyPrinter()
                .writeValueAsString(node)
                .getBytes(StandardCharsets.UTF_8);
    }

    static String read(Path file) throws IOException
    {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF')
        {
            return text.substring(1);
        }
        return text;
    }
}
