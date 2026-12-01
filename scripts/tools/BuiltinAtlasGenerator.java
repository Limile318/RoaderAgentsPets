import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Generates the bundled v2.8 pixel avatar atlas and its manifest. The drawing is original,
 * deterministic geometry with no third-party assets. Run with JDK 21:
 *
 * <pre>
 * java scripts/tools/BuiltinAtlasGenerator.java pet-renderer/src/main/resources/builtin
 * </pre>
 */
public final class BuiltinAtlasGenerator
{
    private static final int LOGICAL = 32;
    private static final int PIXEL = 2;
    private static final int FRAME = LOGICAL * PIXEL;
    private static final int COLUMNS = 4;
    private static final int ROWS = 2;
    private static final int FRAMES = 8;
    private static final int[] DURATIONS = {240, 220, 200, 220, 220, 180, 260, 260};

    private BuiltinAtlasGenerator()
    {
    }

    public static void main(String[] args) throws IOException
    {
        Path output = Path.of(args.length > 0 ? args[0] : "pet-renderer/src/main/resources/builtin");
        Files.createDirectories(output);
        BufferedImage atlas = new BufferedImage(COLUMNS * FRAME, ROWS * FRAME,
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = atlas.createGraphics();
        graphics.setColor(new Color(0, 0, 0, 0));
        graphics.fillRect(0, 0, atlas.getWidth(), atlas.getHeight());
        int[] offsets = {0, 0, -1, -1, -2, -2, -1, 0};
        for (int index = 0; index < FRAMES; index++)
        {
            int column = index % COLUMNS;
            int row = index / COLUMNS;
            drawFrame(graphics, column * FRAME, row * FRAME, offsets[index], index == 5);
        }
        graphics.dispose();
        Path png = output.resolve("avatar.png");
        ImageIO.write(atlas, "png", png.toFile());

        int total = 0;
        StringBuilder durations = new StringBuilder();
        for (int duration : DURATIONS)
        {
            total += duration;
            if (durations.length() > 0)
            {
                durations.append(", ");
            }
            durations.append(duration);
        }
        String manifest = "{\n"
                + "  \"schemaVersion\": 1,\n"
                + "  \"characterId\": \"roader-pixel\",\n"
                + "  \"animationId\": \"idle-float-blink\",\n"
                + "  \"name\": \"Roader 原创像素头像\",\n"
                + "  \"author\": \"RoaderAgent project\",\n"
                + "  \"license\": \"CC0-1.0 (original project pixel art)\",\n"
                + "  \"source\": \"scripts/tools/BuiltinAtlasGenerator.java\",\n"
                + "  \"usage\": \"builtin\",\n"
                + "  \"atlas\": \"avatar.png\",\n"
                + "  \"frameWidth\": " + FRAME + ",\n"
                + "  \"frameHeight\": " + FRAME + ",\n"
                + "  \"columns\": " + COLUMNS + ",\n"
                + "  \"rows\": " + ROWS + ",\n"
                + "  \"frameCount\": " + FRAMES + ",\n"
                + "  \"frameOrder\": \"row-major\",\n"
                + "  \"loop\": true,\n"
                + "  \"fps\": 8,\n"
                + "  \"durationMs\": " + total + ",\n"
                + "  \"frameDurationsMs\": [" + durations + "]\n"
                + "}\n";
        Files.writeString(output.resolve("avatar.json"), manifest, StandardCharsets.UTF_8);
        System.out.println("WROTE " + png + " " + atlas.getWidth() + "x" + atlas.getHeight()
                + " frames=" + FRAMES + " durationMs=" + total);
    }

    private static void drawFrame(Graphics2D graphics, int originX, int originY, int floatY,
            boolean blink)
    {
        int baseY = originY + floatY * PIXEL;
        // Ears.
        rect(graphics, originX, baseY, 10, 7, 4, 6, "#1e3a4a");
        rect(graphics, originX, baseY, 20, 7, 4, 6, "#1e3a4a");
        rect(graphics, originX, baseY, 11, 8, 2, 4, "#5eead4");
        rect(graphics, originX, baseY, 21, 8, 2, 4, "#5eead4");
        // Head outline and face.
        rect(graphics, originX, baseY, 8, 10, 18, 18, "#1e3a4a");
        rect(graphics, originX, baseY, 9, 11, 16, 16, "#7dd3c7");
        rect(graphics, originX, baseY, 10, 12, 14, 5, "#a7f3d0");
        // Eyes.
        if (blink)
        {
            rect(graphics, originX, baseY, 12, 18, 3, 1, "#10233a");
            rect(graphics, originX, baseY, 19, 18, 3, 1, "#10233a");
        }
        else
        {
            rect(graphics, originX, baseY, 12, 16, 3, 5, "#10233a");
            rect(graphics, originX, baseY, 19, 16, 3, 5, "#10233a");
            rect(graphics, originX, baseY, 13, 17, 1, 1, "#f8fafc");
            rect(graphics, originX, baseY, 20, 17, 1, 1, "#f8fafc");
        }
        // Cheeks and body.
        rect(graphics, originX, baseY, 10, 22, 2, 1, "#fda4af");
        rect(graphics, originX, baseY, 22, 22, 2, 1, "#fda4af");
        rect(graphics, originX, baseY, 11, 28, 12, 3, "#1e3a4a");
        rect(graphics, originX, baseY, 12, 28, 10, 2, "#38b2a3");
        // Tiny feet and antenna light.
        rect(graphics, originX, baseY, 11, 30, 4, 2, "#1e3a4a");
        rect(graphics, originX, baseY, 19, 30, 4, 2, "#1e3a4a");
        rect(graphics, originX, baseY, 16, 6, 2, 2, "#fbbf24");
    }

    private static void rect(Graphics2D graphics, int originX, int originY, int x, int y,
            int width, int height, String color)
    {
        graphics.setColor(Color.decode(color));
        graphics.fillRect(originX + x * PIXEL, originY + y * PIXEL, width * PIXEL, height * PIXEL);
    }
}
