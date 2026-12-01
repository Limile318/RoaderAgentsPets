package com.roaderagent.app;

import com.sun.jna.platform.win32.Crypt32Util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * Current-user DPAPI credential store. Only encrypted blobs are written; plaintext is never
 * persisted, logged or copied into diagnostics. A failure is reported instead of falling back
 * to cleartext storage.
 */
public final class CredentialStore
{
    private final Path directory;

    public CredentialStore(Path directory)
    {
        this.directory = directory.toAbsolutePath().normalize();
    }

    /**
     * Saves or replaces a secret under an opaque reference.
     *
     * @param reference credential reference, never a secret
     * @param secret secret text
     * @throws IOException when encryption or the atomic write fails
     */
    public void save(String reference, String secret) throws IOException
    {
        if (reference == null || reference.isBlank() || secret == null || secret.isBlank())
        {
            throw new IOException("credential reference or secret is empty");
        }
        Files.createDirectories(directory);
        byte[] encrypted;
        try
        {
            encrypted = Crypt32Util.cryptProtectData(secret.getBytes(StandardCharsets.UTF_8));
        }
        catch (RuntimeException exception)
        {
            throw new IOException("DPAPI encryption failed", exception);
        }
        Path target = file(reference);
        Path temporary = directory.resolve(".tmp-" + ProcessHandle.current().pid() + "-"
                + System.nanoTime());
        Files.write(temporary, encrypted, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        try
        {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        }
        finally
        {
            Files.deleteIfExists(temporary);
        }
    }

    /**
     * Loads and decrypts a secret.
     *
     * @param reference credential reference
     * @return secret or null when absent or unreadable
     */
    public String load(String reference)
    {
        if (reference == null || reference.isBlank())
        {
            return null;
        }
        Path file = file(reference);
        try
        {
            BasicFileAttributes attributes = Files.readAttributes(file,
                    BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isRegularFile() || attributes.isSymbolicLink()
                    || attributes.isOther() || attributes.size() > 64 * 1024)
            {
                return null;
            }
            byte[] encrypted = Files.readAllBytes(file);
            byte[] plain = Crypt32Util.cryptUnprotectData(encrypted);
            String secret = new String(plain, StandardCharsets.UTF_8);
            return secret.isBlank() ? null : secret;
        }
        catch (Exception exception)
        {
            return null;
        }
    }

    /**
     * Deletes a credential.
     *
     * @param reference credential reference
     * @return true when removed
     */
    public boolean delete(String reference)
    {
        if (reference == null || reference.isBlank())
        {
            return false;
        }
        try
        {
            return Files.deleteIfExists(file(reference));
        }
        catch (IOException exception)
        {
            return false;
        }
    }

    /**
     * Indicates whether a credential blob exists.
     *
     * @param reference reference
     * @return true when present
     */
    public boolean exists(String reference)
    {
        return reference != null && !reference.isBlank()
                && Files.isRegularFile(file(reference), LinkOption.NOFOLLOW_LINKS);
    }

    private Path file(String reference)
    {
        String safe = reference.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safe.length() > 80)
        {
            safe = safe.substring(0, 80);
        }
        return directory.resolve(safe + ".bin");
    }
}
