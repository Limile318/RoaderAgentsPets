package com.roaderagent.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v0.4.x path stability: generated Codex hooks point at a stable per-user bridge copy, not at
 * the repository or app-image directory.
 */
class ManagedHookBridgeTest
{
    @TempDir
    Path temp;

    private byte[] bytes(String value)
    {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void copiesSourceIntoTheManagedDirectory() throws Exception
    {
        Path source = temp.resolve("dist/roaderagent-hook-bridge-all.jar");
        Files.createDirectories(source.getParent());
        Files.write(source, bytes("bridge-v1"));
        Path managedDirectory = temp.resolve("data/hook-bridge");

        Path installed = ManagedHookBridge.install(source, managedDirectory);

        assertEquals(managedDirectory.resolve("roaderagent-hook-bridge-all.jar")
                .toAbsolutePath().normalize(), installed);
        assertTrue(Files.isRegularFile(installed));
        assertArrayEquals(bytes("bridge-v1"), Files.readAllBytes(installed));
    }

    @Test
    void replacesTheCopyWhenTheSourceChanges() throws Exception
    {
        Path source = temp.resolve("dist/roaderagent-hook-bridge-all.jar");
        Files.createDirectories(source.getParent());
        Files.write(source, bytes("bridge-v1"));
        Path managedDirectory = temp.resolve("data/hook-bridge");
        Path installed = ManagedHookBridge.install(source, managedDirectory);
        assertArrayEquals(bytes("bridge-v1"), Files.readAllBytes(installed));

        Files.write(source, bytes("bridge-v2"));
        Files.setLastModifiedTime(source, FileTime.fromMillis(
                System.currentTimeMillis() + 2_000));

        Path updated = ManagedHookBridge.install(source, managedDirectory);
        assertArrayEquals(bytes("bridge-v2"), Files.readAllBytes(updated));
    }

    @Test
    void missingSourceDoesNotCreateACopy() throws Exception
    {
        Path managedDirectory = temp.resolve("data/hook-bridge");
        Path missing = temp.resolve("missing/roaderagent-hook-bridge-all.jar");

        assertNull(ManagedHookBridge.install(null, managedDirectory));
        assertEquals(missing, ManagedHookBridge.install(missing, managedDirectory));
        assertFalse(Files.exists(managedDirectory.resolve("roaderagent-hook-bridge-all.jar")));
    }

    @Test
    void alreadyManagedPathIsNeverTruncated() throws Exception
    {
        Path managedDirectory = temp.resolve("data/hook-bridge");
        Files.createDirectories(managedDirectory);
        Path managed = managedDirectory.resolve("roaderagent-hook-bridge-all.jar");
        Files.write(managed, bytes("bridge-current"));

        Path installed = ManagedHookBridge.install(managed, managedDirectory);

        assertEquals(managed.toAbsolutePath().normalize(), installed);
        assertArrayEquals(bytes("bridge-current"), Files.readAllBytes(installed));
    }

    @Test
    void existingCopyWithSameSizeAndNewerTimeIsReused() throws Exception
    {
        Path source = temp.resolve("dist/roaderagent-hook-bridge-all.jar");
        Files.createDirectories(source.getParent());
        Files.write(source, bytes("bridge-v1"));
        Path managedDirectory = temp.resolve("data/hook-bridge");
        Path installed = ManagedHookBridge.install(source, managedDirectory);
        Files.setLastModifiedTime(installed, FileTime.fromMillis(
                System.currentTimeMillis() + 5_000));

        Path again = ManagedHookBridge.install(source, managedDirectory);

        assertEquals(installed, again);
        assertArrayEquals(bytes("bridge-v1"), Files.readAllBytes(again));
    }
}
