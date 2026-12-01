package com.roaderagent.core;

import com.roaderagent.core.model.ArkModelLibrary;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.model.ModelImportReport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Imports the repository's user-owned Spine 3.8 sample when it is present. This proves static
 * atlas preview, group/skin preservation and the explicit "not animatable" boundary; the sample
 * and its exported frames remain outside the redistributable package.
 */
class SampleSpineImportTest
{
    @TempDir
    Path temporary;

    @Test
    void userOwnedSpine38SampleGetsStaticPreviewOnly() throws Exception
    {        Path sample = Path.of("..", "characters", "models", "ray");
        if (!Files.isDirectory(sample) || !hasSpineFiles(sample))
        {
            return;
        }
        ArkModelLibrary library = new ArkModelLibrary(temporary.resolve("library"));
        ModelImportReport report = library.importPath(sample);
        assertFalse(report.entries.isEmpty(), "the sample must produce at least one skin");
        ModelEntry entry = report.entries.get(0);
        assertEquals("build_char_4117_ray", entry.skin);
        assertTrue(entry.loadable, entry.validationNote);
        assertTrue(entry.isStaticPreview());
        assertFalse(entry.isAnimationCapable());
        assertNotNull(entry.previewImage);
        assertTrue(Files.isRegularFile(Path.of(entry.previewImage)));
        assertEquals(1, entry.textureFiles.size());
        assertTrue(entry.animationNote.contains("Spine 3.8"));
        assertTrue(entry.licenseNote.contains("用户自备"));
    }

    private boolean hasSpineFiles(Path sample) throws Exception
    {
        try (var stream = Files.walk(sample, 4))
        {
            return stream.anyMatch(path -> {
                String name = path.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                return name.endsWith(".skel") || name.endsWith(".atlas");
            });
        }
    }
}
