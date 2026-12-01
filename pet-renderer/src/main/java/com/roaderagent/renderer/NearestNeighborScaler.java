package com.roaderagent.renderer;

import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.PixelReader;
import javafx.scene.image.WritableImage;

/**
 * Explicit nearest-neighbour resampling from a source atlas region to the physical pixel size
 * used on screen. The JavaFX ImageView then displays that image 1:1 in device pixels, which keeps
 * pixel edges stable across 100/125/150% Windows scaling.
 */
final class NearestNeighborScaler
{
    private NearestNeighborScaler()
    {
    }

    /**
     * Resamples one atlas region.
     *
     * @param source decoded atlas
     * @param sourceX region left
     * @param sourceY region top
     * @param sourceWidth region width
     * @param sourceHeight region height
     * @param targetWidth physical target width
     * @param targetHeight physical target height
     * @return resampled image
     */
    static Image scale(Image source, int sourceX, int sourceY, int sourceWidth, int sourceHeight,
            int targetWidth, int targetHeight)
    {
        int width = Math.max(1, targetWidth);
        int height = Math.max(1, targetHeight);
        WritableImage target = new WritableImage(width, height);
        PixelReader reader = source.getPixelReader();
        if (reader == null)
        {
            return target;
        }
        int[] pixels = new int[width * height];
        for (int y = 0; y < height; y++)
        {
            int sourceYIndex = sourceY + (int) ((long) y * sourceHeight / height);
            for (int x = 0; x < width; x++)
            {
                int sourceXIndex = sourceX + (int) ((long) x * sourceWidth / width);
                pixels[y * width + x] = reader.getArgb(sourceXIndex, sourceYIndex);
            }
        }
        target.getPixelWriter().setPixels(0, 0, width, height,
                PixelFormat.getIntArgbInstance(), pixels, 0, width);
        return target;
    }
}
