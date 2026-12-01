package com.roaderagent.renderer;

import com.fasterxml.jackson.databind.JsonNode;
import com.roaderagent.core.util.Json;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The release renderer jar must contain the original transparent character and its manifest.
 * The test runs without a JavaFX toolkit by reading the same classpath resources.
 */
class BuiltinAssetTest
{
    @Test
    void bundledV28AtlasDeclaresVerifiedFramesAndDurations() throws Exception
    {
        JsonNode root;
        try (InputStream input = getClass().getResourceAsStream("/builtin/avatar.json"))
        {
            assertNotNull(input, "v2.8 builtin atlas manifest must be packaged");
            root = Json.mapper().readTree(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertEquals(1, root.path("schemaVersion").asInt());
        assertEquals("roader-pixel", root.path("characterId").asText());
        assertEquals("avatar.png", root.path("atlas").asText());
        int frameWidth = root.path("frameWidth").asInt();
        int frameHeight = root.path("frameHeight").asInt();
        int columns = root.path("columns").asInt();
        int rows = root.path("rows").asInt();
        int frameCount = root.path("frameCount").asInt();
        assertTrue(frameCount >= 2 && frameCount <= columns * rows);
        int durationTotal = 0;
        assertEquals(frameCount, root.path("frameDurationsMs").size());
        for (JsonNode duration : root.path("frameDurationsMs"))
        {
            assertTrue(duration.asInt() > 0);
            durationTotal += duration.asInt();
        }
        assertEquals(durationTotal, root.path("durationMs").asInt());

        try (InputStream input = getClass().getResourceAsStream("/builtin/avatar.png"))
        {
            assertNotNull(input, "v2.8 builtin atlas PNG must be packaged");
            BufferedImage image = ImageIO.read(input);
            assertNotNull(image);
            assertEquals(frameWidth * columns, image.getWidth());
            assertEquals(frameHeight * rows, image.getHeight());
            boolean transparent = false;
            boolean visible = false;
            for (int y = 0; y < image.getHeight() && !(transparent && visible); y++)
            {
                for (int x = 0; x < image.getWidth(); x++)
                {
                    int alpha = (image.getRGB(x, y) >>> 24) & 0xFF;
                    transparent |= alpha == 0;
                    visible |= alpha > 200;
                }
            }
            assertTrue(transparent, "the built-in atlas must keep a transparent margin");
            assertTrue(visible, "the built-in atlas must have opaque pixels");
        }
    }

    @Test
    void bundledManifestDeclaresEveryActionWithTransparentPngFrames() throws Exception
    {
        JsonNode root;
        try (InputStream input = getClass().getResourceAsStream("/builtin/roader-model.json"))
        {
            assertNotNull(input, "builtin manifest must be packaged in the renderer jar");
            root = Json.mapper().readTree(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
        assertEquals(1, root.path("schemaVersion").asInt());
        assertEquals("Roader 原创几何角色", root.path("name").asText());
        JsonNode actions = root.path("skins").get(0).path("actions");
        assertTrue(actions.has("idle"));
        assertTrue(actions.path("idle").path("loop").asBoolean());
        assertTrue(actions.path("work").path("loop").asBoolean());
        assertTrue(actions.has("pending"));
        assertTrue(actions.has("question"));
        assertTrue(actions.has("finished"));
        assertTrue(actions.has("error"));
        assertTrue(actions.has("progress"));
        assertTrue(actions.has("click"));

        Set<String> files = new HashSet<>();
        for (var actionsIterator = actions.fields(); actionsIterator.hasNext(); )
        {
            var action = actionsIterator.next();
            int frameCount = action.getValue().path("frames").size();
            assertTrue(frameCount >= 1, action.getKey() + " must have frames");
            for (JsonNode frame : action.getValue().path("frames"))
            {
                String file = frame.path("file").asText();
                files.add(file);
                try (InputStream input = getClass().getResourceAsStream("/builtin/" + file))
                {
                    assertNotNull(input, "missing bundled frame " + file);
                    BufferedImage image = ImageIO.read(input);
                    assertNotNull(image, "unreadable bundled frame " + file);
                    assertTrue(image.getWidth() > 0 && image.getHeight() > 0);
                }
            }
        }
        assertTrue(files.size() >= 30, "expected a distinct frame set, got " + files.size());
    }

    @Test
    void bundledFramesCarryBothTransparentAndVisiblePixels() throws Exception
    {
        try (InputStream input = getClass().getResourceAsStream("/builtin/frames/idle-0.png"))
        {
            assertNotNull(input);
            BufferedImage image = ImageIO.read(input);
            assertNotNull(image);
            boolean transparent = false;
            boolean visible = false;
            for (int y = 0; y < image.getHeight() && !(transparent && visible); y++)
            {
                for (int x = 0; x < image.getWidth(); x++)
                {
                    int alpha = (image.getRGB(x, y) >>> 24) & 0xFF;
                    transparent |= alpha == 0;
                    visible |= alpha > 200;
                }
            }
            assertTrue(transparent, "the built-in character must have a transparent margin");
            assertTrue(visible, "the built-in character must have opaque body pixels");
        }
    }
}
