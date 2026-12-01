package com.roaderagent.core;

import com.roaderagent.core.model.ArkModelLibrary;
import com.roaderagent.core.model.FrameAction;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.model.ModelImportReport;
import com.roaderagent.core.render.AnimationSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v2.8 atlas contract: the local Ray sample imports as 21 frames with the manifest's millisecond
 * timing, the atlas is copied into the managed root, and broken timing degrades to one visible
 * first frame instead of inventing a playback rate.
 */
class AtlasManifestTest
{
    @TempDir
    Path temporary;

    @Test
    void raySampleImports21FramesAnd2700MsLoop() throws Exception
    {
        Path sample = Path.of("..", "characters", "models", "ray", "animations");
        if (!Files.isDirectory(sample))
        {
            return;
        }
        ArkModelLibrary library = new ArkModelLibrary(temporary.resolve("library"));
        ModelImportReport report = library.importPath(sample);
        assertFalse(report.entries.isEmpty(), report.failures.toString());
        ModelEntry entry = report.entries.get(0);
        assertEquals(ModelEntry.FORMAT_ATLAS_PNG, entry.effectiveFormat());
        assertTrue(entry.isAnimationCapable(), entry.validationNote);
        assertTrue(entry.validationNote.contains("21"));
        assertTrue(entry.validationNote.contains("2700"));
        assertTrue(Files.isRegularFile(Path.of(entry.previewImage)));
        assertTrue(Path.of(entry.previewImage).startsWith(temporary.resolve("library")));

        FrameAction idle = entry.animation.idle().orElseThrow();
        assertEquals(21, idle.frames().size());
        assertEquals(2700, idle.totalDurationMs());
        assertEquals(21, idle.frameDurationsMs().size());
        assertEquals(List.of(150, 150, 150, 150, 150, 150, 40, 60, 90, 60, 60, 140,
                150, 150, 150, 150, 150, 150, 150, 150, 150),
                idle.frameDurationsMs());
        assertEquals(160, idle.frames().get(0).width());
        assertEquals(144, idle.frames().get(0).height());
        assertEquals(0, idle.frames().get(0).x());
        assertEquals(0, idle.frames().get(0).y());
        assertEquals(800, idle.frames().get(5).x());
        assertEquals(0, idle.frames().get(5).y());
        assertEquals(960, idle.frames().get(6).x());
        assertEquals(0, idle.frames().get(6).y());
        assertEquals(960, idle.frames().get(20).x());
        assertEquals(288, idle.frames().get(20).y());

        AnimationSpec spec = AnimationSpec.frame(entry, "idle", null, 0, 4);
        assertTrue(spec.runtimeAvailable());
        assertEquals(21, spec.actions().get(0).frames().size());
        assertEquals(2700, spec.totalDurationMs());
    }

    @Test
    void brokenDurationKeepsFirstFrameAsStaticPreview() throws Exception
    {
        Path source = temporary.resolve("source");
        Files.createDirectories(source);
        Path png = Path.of("..", "characters", "models", "ray", "animations",
                "idle-floating-blink.png");
        if (!Files.isRegularFile(png))
        {
            return;
        }
        Files.copy(png, source.resolve("idle.png"));
        String manifest = """
                {
                  "schemaVersion": 1,
                  "characterId": "broken",
                  "animationId": "idle",
                  "atlas": "idle.png",
                  "frameWidth": 160,
                  "frameHeight": 144,
                  "columns": 7,
                  "rows": 3,
                  "frameCount": 21,
                  "frameOrder": "row-major",
                  "loop": true,
                  "durationMs": 2700,
                  "frameDurationsMs": [150]
                }
                """;
        Path json = source.resolve("broken.json");
        Files.writeString(json, manifest, StandardCharsets.UTF_8);
        ArkModelLibrary library = new ArkModelLibrary(temporary.resolve("library2"));
        ModelImportReport report = library.importPath(json);
        ModelEntry entry = report.entries.get(0);
        assertTrue(entry.loadable);
        assertTrue(entry.isStaticPreview());
        assertFalse(entry.isAnimationCapable());
        assertNotNull(entry.previewFrame);
        assertEquals(160, entry.previewFrame.width());
        assertEquals(144, entry.previewFrame.height());

        AnimationSpec spec = AnimationSpec.firstFrame(entry, entry.validationNote, 1);
        assertTrue(spec.runtimeAvailable());
        assertEquals(1, spec.actions().get(0).frames().size());
        assertTrue(spec.note().contains("首帧"));
    }

    @Test
    void atlasOutsideManifestDirectoryIsRejected() throws Exception
    {
        Path source = temporary.resolve("source3");
        Files.createDirectories(source);
        String manifest = """
                {
                  "schemaVersion": 1,
                  "characterId": "bad",
                  "animationId": "idle",
                  "atlas": "../escape.png",
                  "frameWidth": 16,
                  "frameHeight": 16,
                  "columns": 1,
                  "rows": 1,
                  "frameCount": 1,
                  "frameOrder": "row-major",
                  "loop": true,
                  "durationMs": 100,
                  "frameDurationsMs": [100]
                }
                """;
        Path json = source.resolve("bad.json");
        Files.writeString(json, manifest, StandardCharsets.UTF_8);
        ArkModelLibrary library = new ArkModelLibrary(temporary.resolve("library3"));
        ModelImportReport report = library.importPath(json);
        ModelEntry entry = report.entries.get(0);
        assertFalse(entry.loadable);
        assertEquals(ModelEntry.CAPABILITY_NONE, entry.effectiveCapability());
        assertTrue(report.failures.stream().anyMatch(line -> line.contains("路径")));
    }
}
