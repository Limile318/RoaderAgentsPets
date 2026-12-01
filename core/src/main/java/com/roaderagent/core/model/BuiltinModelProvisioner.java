package com.roaderagent.core.model;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Copies the bundled avatar resources from the application classpath into the current user's
 * managed model cache and validates them with the same atlas importer used for user imports.
 * The rendered package never reads the source repository or an absolute development path.
 */
public final class BuiltinModelProvisioner
{
    private static final int MAX_RESOURCE_BYTES = 64 * 1024 * 1024;

    private BuiltinModelProvisioner()
    {
    }

    /**
     * Prepares all four bundled entries.
     *
     * @param classLoader class loader that contains the built-in resources
     * @param managedRoot current user managed model directory
     * @param frameLibrary existing frame/atlas library
     * @return entries in fixed order; an unavailable entry keeps its stable key and a safe note
     */
    public static List<ModelEntry> prepare(ClassLoader classLoader, Path managedRoot,
            FrameModelLibrary frameLibrary)
    {
        List<ModelEntry> entries = new ArrayList<>();
        for (BuiltinModelIndex.Builtin builtin : BuiltinModelIndex.entries())
        {
            entries.add(prepareOne(classLoader, managedRoot, frameLibrary, builtin));
        }
        return entries;
    }

    private static ModelEntry prepareOne(ClassLoader classLoader, Path managedRoot,
            FrameModelLibrary frameLibrary, BuiltinModelIndex.Builtin builtin)
    {
        ModelEntry fallback = fallbackEntry(builtin);
        try
        {
            String base = BuiltinModelIndex.RESOURCE_ROOT + "/" + builtin.id() + "/";
            byte[] manifest = read(classLoader, base + BuiltinModelIndex.MANIFEST_RESOURCE);
            byte[] atlas = read(classLoader, base + BuiltinModelIndex.ATLAS_RESOURCE);
            if (manifest.length == 0 || atlas.length == 0)
            {
                fallback.validationNote = "内置资源缺失：manifest 或 PNG 不在 classpath";
                fallback.capability = ModelEntry.CAPABILITY_NONE;
                return fallback;
            }
            Path target = managedRoot.toAbsolutePath().normalize()
                    .resolve("builtin").resolve(builtin.id()).normalize();
            Files.createDirectories(target.resolve("animations"));
            Path manifestFile = target.resolve("animations/idle-floating-blink.json");
            Path atlasFile = target.resolve("animations/idle-floating-blink.png");
            Files.write(manifestFile, manifest);
            Files.write(atlasFile, atlas);
            FrameModelLibrary.AtlasResult result = frameLibrary.importAtlasManifest(
                    manifestFile, managedRoot, target);
            ModelEntry entry = result.entry();
            entry.key = BuiltinModelIndex.keyOf(builtin);
            entry.displayName = builtin.displayName();
            entry.group = "内置动态头像";
            entry.skin = builtin.animationId();
            entry.source = "RoaderAgent 内置资源";
            entry.licenseNote = builtin.licenseNote();
            entry.implicit = true;
            FrameFingerprint.stamp(entry);
            return entry;
        }
        catch (IOException | RuntimeException exception)
        {
            fallback.validationNote = "内置资源准备失败：" + exception.getClass().getSimpleName();
            fallback.capability = ModelEntry.CAPABILITY_NONE;
            return fallback;
        }
    }

    private static ModelEntry fallbackEntry(BuiltinModelIndex.Builtin builtin)
    {
        ModelEntry entry = new ModelEntry();
        entry.key = BuiltinModelIndex.keyOf(builtin);
        entry.displayName = builtin.displayName();
        entry.group = "内置动态头像";
        entry.skin = builtin.animationId();
        entry.format = ModelEntry.FORMAT_ATLAS_PNG;
        entry.capability = ModelEntry.CAPABILITY_NONE;
        entry.loadable = false;
        entry.source = "RoaderAgent 内置资源";
        entry.licenseNote = builtin.licenseNote();
        entry.implicit = true;
        return entry;
    }

    private static byte[] read(ClassLoader classLoader, String resource) throws IOException
    {
        try (InputStream input = classLoader.getResourceAsStream(resource))
        {
            if (input == null)
            {
                return new byte[0];
            }
            byte[] bytes = input.readNBytes(MAX_RESOURCE_BYTES);
            return bytes.length >= MAX_RESOURCE_BYTES ? new byte[0] : bytes;
        }
    }

    /**
     * Copies a bundled resource into a temporary file. Kept for tests that need a real manifest
     * path without the managed cache.
     *
     * @param classLoader resource loader
     * @param resource resource path
     * @param target destination
     * @throws IOException when the resource is missing or cannot be written
     */
    public static void copyResource(ClassLoader classLoader, String resource, Path target)
            throws IOException
    {
        byte[] bytes = read(classLoader, resource);
        if (bytes.length == 0)
        {
            throw new IOException("missing resource");
        }
        if (target.getParent() != null)
        {
            Files.createDirectories(target.getParent());
        }
        Files.write(target, bytes);
    }

    /**
     * Replaces an existing file only when the content differs. Kept as a small utility for
     * future versioned cache upgrades.
     *
     * @param source source file
     * @param target target file
     * @throws IOException when reading or writing fails
     */
    public static void copyIfChanged(Path source, Path target) throws IOException
    {
        if (Files.isRegularFile(target) && Files.size(target) == Files.size(source))
        {
            return;
        }
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
    }
}
