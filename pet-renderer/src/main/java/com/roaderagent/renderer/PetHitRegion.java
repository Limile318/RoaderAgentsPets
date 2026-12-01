package com.roaderagent.renderer;

/**
 * Pure geometry for the pet's per-pixel hit region.
 *
 * <p>Win32 reports the cursor and the window rectangle in physical pixels, while the JavaFX
 * scene is laid out in base units. The caller converts physical pixels to base units with the
 * window-to-scene ratio so the ellipse stays attached to the visible pet on every monitor
 * scale. Keeping the math free of JavaFX and JNA makes it testable without a window.</p>
 */
final class PetHitRegion
{
    private static final double BODY_CENTER_X = 120;
    private static final double BODY_CENTER_Y = 145;
    private static final double BODY_RADIUS_X = 88;
    private static final double BODY_RADIUS_Y = 105;

    private PetHitRegion()
    {
    }

    /**
     * Tests whether a physical cursor position is inside the pet body.
     *
     * @param cursorX cursor x in physical pixels
     * @param cursorY cursor y in physical pixels
     * @param windowLeft window left edge in physical pixels
     * @param windowTop window top edge in physical pixels
     * @param unitsPerPixelX scene units per physical pixel on the x axis
     * @param unitsPerPixelY scene units per physical pixel on the y axis
     * @return true when the cursor is inside the body or its click margin
     */
    static boolean isInsidePet(double cursorX, double cursorY, double windowLeft,
            double windowTop, double unitsPerPixelX, double unitsPerPixelY)
    {
        if (unitsPerPixelX <= 0 || unitsPerPixelY <= 0)
        {
            return false;
        }
        double localX = (cursorX - windowLeft) * unitsPerPixelX;
        double localY = (cursorY - windowTop) * unitsPerPixelY;
        double normalizedX = (localX - BODY_CENTER_X) / BODY_RADIUS_X;
        double normalizedY = (localY - BODY_CENTER_Y) / BODY_RADIUS_Y;
        return normalizedX * normalizedX + normalizedY * normalizedY <= 1.0;
    }

    /**
     * Tests a scene point against the vector fallback body.
     *
     * @param localX scene x
     * @param localY scene y
     * @return true when inside the vector body
     */
    static boolean isInsideVector(double localX, double localY)
    {
        double normalizedX = (localX - BODY_CENTER_X) / BODY_RADIUS_X;
        double normalizedY = (localY - BODY_CENTER_Y) / BODY_RADIUS_Y;
        return normalizedX * normalizedX + normalizedY * normalizedY <= 1.0;
    }

    /**
     * Tests a scene point against the default icon body.
     *
     * @param localX scene x
     * @param localY scene y
     * @param sizeDip canvas size in DIP
     * @return true when inside the default icon
     */
    static boolean isInsideDefaultIcon(double localX, double localY, int sizeDip)
    {
        double centerX = sizeDip / 2.0;
        double centerY = sizeDip / 2.0 + 2;
        double radiusX = Math.max(4, sizeDip * 0.27);
        double radiusY = Math.max(5, sizeDip * 0.33);
        double normalizedX = (localX - centerX) / radiusX;
        double normalizedY = (localY - centerY) / radiusY;
        return normalizedX * normalizedX + normalizedY * normalizedY <= 1.0;
    }

    /**
     * Tests whether a point is inside the independently clickable badge.
     *
     * @param localX scene x
     * @param localY scene y
     * @param centerX badge center x in scene units
     * @param centerY badge center y in scene units
     * @param radius badge radius in scene units
     * @return true when inside the badge
     */
    static boolean isInsideBadge(double localX, double localY, double centerX, double centerY,
            double radius)
    {
        if (radius <= 0)
        {
            return false;
        }
        double dx = localX - centerX;
        double dy = localY - centerY;
        return dx * dx + dy * dy <= radius * radius;
    }

    /**
     * Converts a scene point to image pixel coordinates for a frame drawn with a uniform scale
     * and a fixed anchor. It returns null when the point lies outside the drawn image.
     *
     * @param localX scene x
     * @param localY scene y
     * @param layoutX image layout x in scene units
     * @param layoutY image layout y in scene units
     * @param scale scene units per image pixel
     * @param frameWidth decoded frame width in pixels
     * @param frameHeight decoded frame height in pixels
     * @return pixel coordinates {x,y} or null
     */
    static int[] toPixel(double localX, double localY, double layoutX, double layoutY,
            double scale, int frameWidth, int frameHeight)
    {
        if (scale <= 0 || frameWidth <= 0 || frameHeight <= 0)
        {
            return null;
        }
        double pixelX = (localX - layoutX) / scale;
        double pixelY = (localY - layoutY) / scale;
        if (pixelX < 0 || pixelY < 0 || pixelX >= frameWidth || pixelY >= frameHeight)
        {
            return null;
        }
        return new int[]{(int) Math.floor(pixelX), (int) Math.floor(pixelY)};
    }

    /**
     * Alpha threshold used for hit testing. A fully transparent margin passes clicks through,
     * while anti-aliased edge pixels remain draggable.
     *
     * @param alpha 0-255 alpha value
     * @return true when the pixel is considered visible
     */
    static boolean isVisibleAlpha(int alpha)
    {
        return alpha > 0;
    }
}
