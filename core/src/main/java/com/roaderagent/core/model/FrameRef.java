package com.roaderagent.core.model;

/**
 * One verified frame region inside a PNG file.
 *
 * <p>Sequence frames use the full image, so {@code x} and {@code y} are zero and
 * {@code width}/{@code height} equal the decoded image size. Atlas frames carry the rectangle
 * declared by the manifest. The renderer only receives regions that were checked against the
 * decoded image during import.</p>
 *
 * @param file absolute path to a validated PNG
 * @param x left edge inside the image in pixels
 * @param y top edge inside the image in pixels
 * @param width region width in pixels
 * @param height region height in pixels
 */
public record FrameRef(String file, int x, int y, int width, int height)
{
    public FrameRef
    {
        if (file == null || file.isBlank())
        {
            throw new IllegalArgumentException("frame file is required");
        }
        if (x < 0 || y < 0 || width <= 0 || height <= 0)
        {
            throw new IllegalArgumentException("frame region must be non-negative with positive size");
        }
    }

    /**
     * Indicates whether this frame uses the complete image.
     *
     * @return true when the region starts at the origin
     */
    public boolean isWholeImage()
    {
        return x == 0 && y == 0;
    }
}
