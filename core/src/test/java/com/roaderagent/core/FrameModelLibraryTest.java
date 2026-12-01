package com.roaderagent.core;

import com.roaderagent.core.model.ArkModelLibrary;
import com.roaderagent.core.model.FrameAction;
import com.roaderagent.core.model.FrameModelLibrary;
import com.roaderagent.core.model.ModelEntry;
import com.roaderagent.core.model.ModelImportReport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v2.0 frame package validation: sequence and atlas frames, per-action isolation, skin
 * capability, path safety and stable ZIP import identity.
 */
class FrameModelLibraryTest
{
    @TempDir
    Path temporary;

    @Test
    void importsSequenceAndAtlasFramesWithVerifiedRegions() throws Exception
    {
        Path root = Files.createDirectories(temporary.resolve("sequence"));
        writePng(root.resolve("frames/idle-0.png"), 32, 40, new Color(0, 128, 255, 120));
        writePng(root.resolve("frames/idle-1.png"), 32, 40, new Color(0, 128, 255, 120));
        writePng(root.resolve("atlas.png"), 64, 32, new Color(255, 128, 0, 120));
        writeManifest(root, """
                {
                  "schemaVersion": 1,
                  "name": "测试角色",
                  "group": "原创",
                  "skins": [
                    {
                      "id": "default",
                      "name": "默认",
                      "actions": {
                        "idle": {
                          "fps": 6, "loop": true, "anchor": {"x": 16, "y": 40},
                          "frames": [{"file": "frames/idle-0.png"}, {"file": "frames/idle-1.png"}]
                        },
                        "work": {
                          "fps": 9, "loop": false, "anchor": {"x": 16, "y": 32},
                          "frames": [
                            {"file": "atlas.png", "x": 0, "y": 0, "width": 32, "height": 32},
                            {"file": "atlas.png", "x": 32, "y": 0, "width": 32, "height": 32}
                          ]
                        }
                      }
                    }
                  ]
                }
                """);
        ModelImportReport report = new FrameModelLibrary().scan(root, "目录", root.toString());
        assertEquals(1, report.entries.size());
        ModelEntry entry = report.entries.get(0);
        assertTrue(entry.isAnimationCapable());
        assertEquals(ModelEntry.FORMAT_FRAME_PNG, entry.effectiveFormat());
        assertEquals(ModelEntry.CAPABILITY_ANIMATION, entry.effectiveCapability());
        assertTrue(report.failures.isEmpty(), report.failures.toString());
        assertEquals(2, entry.animation.actions().size());
        FrameAction idle = FrameAction.find(entry.animation.actions(), "idle").orElseThrow();
        assertEquals(32, idle.frames().get(0).width());
        assertEquals(40, idle.frames().get(0).height());
        assertTrue(idle.loop());
        FrameAction work = FrameAction.find(entry.animation.actions(), "work").orElseThrow();
        assertTrue(work.loop(), "work is a looping action by contract");
        assertEquals(32, work.frames().get(1).width());
        assertEquals(32, work.frames().get(1).x());
        assertEquals(9, work.fps());
    }

    @Test
    void brokenActionDoesNotHideUsableIdle() throws Exception
    {
        Path root = Files.createDirectories(temporary.resolve("bad-action"));
        writePng(root.resolve("idle.png"), 16, 16, Color.WHITE);
        writeManifest(root, """
                {
                  "schemaVersion": 1,
                  "name": "半坏角色",
                  "skins": [{
                    "id": "default",
                    "name": "默认",
                    "actions": {
                      "idle": {"fps": 4, "loop": true, "anchor": {"x": 8, "y": 16},
                        "frames": [{"file": "idle.png"}]},
                      "work": {"fps": 0, "loop": false, "anchor": {"x": 8, "y": 16},
                        "frames": [{"file": "idle.png"}]}
                    }
                  }]
                }
                """);
        ModelImportReport report = new FrameModelLibrary().scan(root, "目录", root.toString());
        ModelEntry entry = report.entries.get(0);
        assertTrue(entry.isAnimationCapable());
        FrameAction work = FrameAction.find(entry.animation.actions(), "work").orElseThrow();
        assertFalse(work.isAvailable());
        assertTrue(work.error().contains("fps"));
        assertTrue(report.failures.stream().anyMatch(line -> line.contains("work")));
    }

    @Test
    void skinWithoutIdleIsNotOfferedForAnimation() throws Exception
    {
        Path root = Files.createDirectories(temporary.resolve("no-idle"));
        writePng(root.resolve("work.png"), 16, 16, Color.WHITE);
        writeManifest(root, """
                {
                  "schemaVersion": 1,
                  "name": "没有待机",
                  "skins": [{
                    "id": "default",
                    "name": "默认",
                    "actions": {
                      "work": {"fps": 4, "loop": true, "anchor": {"x": 8, "y": 16},
                        "frames": [{"file": "work.png"}]}
                    }
                  }]
                }
                """);
        ModelImportReport report = new FrameModelLibrary().scan(root, "目录", root.toString());
        ModelEntry entry = report.entries.get(0);
        assertFalse(entry.isAnimationCapable());
        assertNull(entry.animation);
        assertEquals(ModelEntry.CAPABILITY_STATIC_PREVIEW, entry.effectiveCapability());
        assertTrue(entry.validationNote.contains("idle"));
    }

    @Test
    void pathTraversalAndInconsistentFrameSizesAreRejectedPerAction() throws Exception
    {
        Path root = Files.createDirectories(temporary.resolve("unsafe"));
        writePng(root.resolve("a.png"), 16, 16, Color.WHITE);
        writePng(root.resolve("b.png"), 32, 32, Color.WHITE);
        Files.writeString(temporary.resolve("outside.png"), "not a png");
        writeManifest(root, """
                {
                  "schemaVersion": 1,
                  "name": "不安全",
                  "skins": [{
                    "id": "default",
                    "name": "默认",
                    "actions": {
                      "idle": {"fps": 4, "loop": true, "anchor": {"x": 8, "y": 16},
                        "frames": [{"file": "../outside.png"}]},
                      "click": {"fps": 4, "loop": false, "anchor": {"x": 8, "y": 16},
                        "frames": [{"file": "a.png"}, {"file": "b.png"}]}
                    }
                  }]
                }
                """);
        ModelImportReport report = new FrameModelLibrary().scan(root, "目录", root.toString());
        ModelEntry entry = report.entries.get(0);
        assertFalse(entry.isAnimationCapable());
        assertTrue(report.failures.stream().anyMatch(line -> line.contains("路径")));
        assertTrue(report.failures.stream().anyMatch(line -> line.contains("尺寸")));
    }

    @Test
    void arkLibraryRecognizesFrameZipAndReusesStableKey() throws Exception
    {
        Path packageRoot = Files.createDirectories(temporary.resolve("zip-source"));
        writePng(packageRoot.resolve("frames/idle-0.png"), 16, 16, Color.WHITE);
        writeManifest(packageRoot, """
                {
                  "schemaVersion": 1,
                  "name": "ZIP 角色",
                  "skins": [{
                    "id": "default",
                    "name": "默认",
                    "actions": {
                      "idle": {"fps": 4, "loop": true, "anchor": {"x": 8, "y": 16},
                        "frames": [{"file": "frames/idle-0.png"}]}
                    }
                  }]
                }
                """);
        Path zip = temporary.resolve("model.zip");
        zipDirectory(packageRoot, zip);
        ArkModelLibrary library = new ArkModelLibrary(temporary.resolve("library"));
        ModelImportReport first = library.importPath(zip);
        assertTrue(first.entries.get(0).isAnimationCapable());
        String firstKey = first.entries.get(0).key;
        ModelImportReport second = library.importPath(zip);
        assertEquals(firstKey, second.entries.get(0).key,
                "the normalized source path and skin id must reuse the index key");
    }

    private void writeManifest(Path root, String json) throws Exception
    {
        Files.writeString(root.resolve(FrameModelLibrary.MANIFEST_NAME), json,
                StandardCharsets.UTF_8);
    }

    private void writePng(Path file, int width, int height, Color color) throws Exception
    {
        Files.createDirectories(file.getParent());
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(color);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        ImageIO.write(image, "png", file.toFile());
    }

    private void zipDirectory(Path root, Path zip) throws Exception
    {
        try (ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(zip)))
        {
            try (var stream = Files.walk(root))
            {
                for (Path path : stream.filter(Files::isRegularFile).toList())
                {
                    String name = root.relativize(path).toString().replace('\\', '/');
                    output.putNextEntry(new ZipEntry(name));
                    Files.copy(path, output);
                    output.closeEntry();
                }
            }
        }
    }
}
