package com.roaderagent.core.discovery;

import com.roaderagent.core.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Bounded, current-user registration directory. Writes use a temporary file plus atomic
 * replacement. Reads reject reparse points, oversized files and paths outside the root.
 */
public final class RegistrationStore
{
    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_RECORDS = 256;
    public static final long MAX_FILE_BYTES = 8 * 1024;

    private final Path root;

    public RegistrationStore(Path root)
    {
        this.root = root.toAbsolutePath().normalize();
    }

    public Path root()
    {
        return root;
    }

    /**
     * Writes or replaces one record. The filename is derived from connector and native session
     * so a resume/compact update replaces the same registration.
     *
     * @param record record
     * @throws IOException when the root is unsafe or the write fails
     */
    public void write(RegistrationRecord record) throws IOException
    {
        validate(record);
        ensureSafeRoot();
        byte[] bytes = Json.mapper().writeValueAsBytes(record);
        if (bytes.length > MAX_FILE_BYTES)
        {
            throw new IOException("registration exceeds size limit");
        }
        Path target = root.resolve(fileName(record.connectorId, record.nativeSessionId));
        if (!isInsideRoot(target))
        {
            throw new IOException("registration path escapes root");
        }
        Path temporary = root.resolve(".tmp-" + ProcessHandle.current().pid() + "-"
                + System.nanoTime());
        Files.write(temporary, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        try
        {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        }
        finally
        {
            Files.deleteIfExists(temporary);
        }
        trimCount();
    }

    /**
     * Removes a registration only when it still describes the same process instance. A reused
     * PID or a late exit from an older instance must not remove a newer registration.
     *
     * @param agent agent wire name
     * @param connectorId connector id
     * @param nativeSessionId native session id
     * @param pid process id
     * @param processStartedAt process creation time
     * @return true when a matching record was removed
     */
    public boolean removeMatching(
            String agent,
            String connectorId,
            String nativeSessionId,
            Long pid,
            Instant processStartedAt) throws IOException
    {
        Path file = root.resolve(fileName(connectorId, nativeSessionId));
        if (!isSafeRegularFile(file))
        {
            return false;
        }
        RegistrationRecord record = read(file);
        if (record == null || !agent.equals(record.agent) || !connectorId.equals(record.connectorId)
                || !nativeSessionId.equals(record.nativeSessionId))
        {
            return false;
        }
        if (pid != null && record.pid != null && !pid.equals(record.pid))
        {
            return false;
        }
        Instant storedStart = record.processStartedAt();
        if (processStartedAt != null && storedStart != null && !processStartedAt.equals(storedStart))
        {
            return false;
        }
        return Files.deleteIfExists(file);
    }

    /**
     * Lists valid records. Invalid entries are ignored, never thrown, so one corrupt file does
     * not block discovery.
     *
     * @return records, at most {@link #MAX_RECORDS}
     */
    public List<RegistrationRecord> list()
    {
        List<RegistrationRecord> records = new ArrayList<>();
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
        {
            return records;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root, "*.json"))
        {
            for (Path file : stream)
            {
                if (records.size() >= MAX_RECORDS)
                {
                    break;
                }
                if (!isSafeRegularFile(file))
                {
                    continue;
                }
                RegistrationRecord record = read(file);
                if (record != null)
                {
                    records.add(record);
                }
            }
        }
        catch (IOException exception)
        {
            return List.of();
        }
        return records;
    }

    /**
     * Deletes records older than a cutoff.
     *
     * @param cutoff cutoff time
     * @return number deleted
     */
    public int deleteExpired(Instant cutoff)
    {
        int deleted = 0;
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
        {
            return 0;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root, "*.json"))
        {
            for (Path file : stream)
            {
                if (!isSafeRegularFile(file))
                {
                    continue;
                }
                RegistrationRecord record = read(file);
                if (record != null && record.registeredAt() != null
                        && record.registeredAt().isBefore(cutoff))
                {
                    if (Files.deleteIfExists(file))
                    {
                        deleted++;
                    }
                }
            }
        }
        catch (IOException ignored)
        {
            return deleted;
        }
        return deleted;
    }

    private RegistrationRecord read(Path file)
    {
        try
        {
            BasicFileAttributes attributes = Files.readAttributes(file,
                    BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attributes.size() <= 0 || attributes.size() > MAX_FILE_BYTES)
            {
                return null;
            }
            byte[] bytes = Files.readAllBytes(file);
            RegistrationRecord record = Json.mapper().readValue(bytes, RegistrationRecord.class);
            if (record == null || record.schemaVersion != SCHEMA_VERSION
                    || record.agent == null || record.connectorId == null
                    || record.nativeSessionId == null)
            {
                return null;
            }
            return record;
        }
        catch (Exception exception)
        {
            return null;
        }
    }

    private void validate(RegistrationRecord record) throws IOException
    {
        if (record == null || record.agent == null || record.agent.isBlank()
                || record.connectorId == null || record.connectorId.isBlank()
                || record.nativeSessionId == null || record.nativeSessionId.isBlank()
                || record.registeredAt == null)
        {
            throw new IOException("registration is missing required identity fields");
        }
        record.schemaVersion = SCHEMA_VERSION;
    }

    private void ensureSafeRoot() throws IOException
    {
        if (Files.exists(root, LinkOption.NOFOLLOW_LINKS))
        {
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
            {
                throw new IOException("registration root is not a directory");
            }
            if (Files.isSymbolicLink(root) || Files.readAttributes(root,
                    BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isOther())
            {
                throw new IOException("registration root is a reparse point");
            }
        }
        else
        {
            Files.createDirectories(root);
        }
    }

    private boolean isSafeRegularFile(Path file)
    {
        try
        {
            BasicFileAttributes attributes = Files.readAttributes(file,
                    BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return attributes.isRegularFile() && !attributes.isSymbolicLink()
                    && !attributes.isOther() && attributes.size() <= MAX_FILE_BYTES;
        }
        catch (IOException exception)
        {
            return false;
        }
    }

    private boolean isInsideRoot(Path path)
    {
        Path normalized = path.toAbsolutePath().normalize();
        return normalized.getParent() != null && normalized.getParent().equals(root);
    }

    private void trimCount()
    {
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root, "*.json"))
        {
            stream.forEach(files::add);
        }
        catch (IOException exception)
        {
            return;
        }
        if (files.size() <= MAX_RECORDS)
        {
            return;
        }
        files.sort((left, right) ->
        {
            try
            {
                return Files.getLastModifiedTime(left).compareTo(Files.getLastModifiedTime(right));
            }
            catch (IOException exception)
            {
                return 0;
            }
        });
        for (int index = 0; index < files.size() - MAX_RECORDS; index++)
        {
            try
            {
                Files.deleteIfExists(files.get(index));
            }
            catch (IOException ignored)
            {
                // Keep going; count is best effort.
            }
        }
    }

    private String fileName(String connectorId, String nativeSessionId)
    {
        return safe(connectorId) + "-" + digest(nativeSessionId) + ".json";
    }

    private String safe(String value)
    {
        return value.replaceAll("[^A-Za-z0-9._-]", "_").substring(0, Math.min(40, value.length()));
    }

    private String digest(String value)
    {
        try
        {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(
                    value.getBytes(StandardCharsets.UTF_8)), 0, 12);
        }
        catch (Exception exception)
        {
            return Integer.toHexString(value.hashCode());
        }
    }

    /**
     * Returns the default per-user registration root.
     *
     * @return path
     */
    public static Path defaultRoot()
    {
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData != null && !localAppData.isBlank())
        {
            return Path.of(localAppData, "RoaderAgent", "registrations");
        }
        return Path.of(System.getProperty("user.home"), ".roaderagent", "registrations");
    }
}
