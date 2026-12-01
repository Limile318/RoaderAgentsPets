package com.roaderagent.app;

/**
 * Shared workspace geometry for the compact card and the automatic bubble. It prefers the space
 * above the avatar, flips below when the top edge would leave the monitor, clamps horizontally
 * and reports which edge the arrow must sit on.
 *
 * <p>The information panel keeps its own 248-272 DIP policy. The reply bubble has a separate,
 * content-driven policy with no fixed 320 DIP width or 200 DIP content height.</p>
 */
final class BubbleGeometry
{
    static final double DEFAULT_WIDTH = 248;
    static final double MAX_WIDTH = 360;
    static final double MAX_HEIGHT = 340;
    static final double GAP = 8;
    static final double EDGE_MARGIN = 6;
    static final double ARROW_SIZE = 7;

    /** The bubble may shrink to a single short line and one action; the arrow still fits. */
    static final double BUBBLE_MIN_WIDTH = 96;
    static final double BUBBLE_MIN_HEIGHT = 44;
    /** Preferred width cap for the bubble. */
    static final double BUBBLE_MAX_WIDTH = 360;
    /** Reply bubbles shrink non-role-driven width to 80% while keeping every role line visible. */
    static final double BUBBLE_WIDTH_SCALE = 0.8;

    private BubbleGeometry()
    {
    }

    /**
     * Places a card near the avatar inside one monitor's visual bounds.
     *
     * @param avatarX avatar window x in DIP
     * @param avatarY avatar window y in DIP
     * @param avatarWidth avatar window width in DIP
     * @param avatarHeight avatar window height in DIP
     * @param desiredWidth requested card width
     * @param desiredHeight requested card height
     * @param screenMinX visual bounds left
     * @param screenMinY visual bounds top
     * @param screenMaxX visual bounds right
     * @param screenMaxY visual bounds bottom
     * @return placement
     */
    static Placement place(double avatarX, double avatarY, double avatarWidth,
            double avatarHeight, double desiredWidth, double desiredHeight,
            double screenMinX, double screenMinY, double screenMaxX, double screenMaxY)
    {
        return place(avatarX, avatarY, avatarWidth, avatarHeight, desiredWidth, desiredHeight,
                0, 160, 64, MAX_WIDTH, MAX_HEIGHT,
                screenMinX, screenMinY, screenMaxX, screenMaxY);
    }

    /**
     * Places the content-driven reply bubble. The caller measures the visible sections first;
     * this method only constrains them to the monitor and reserves space for the count block
     * below the avatar when the bubble has to flip down.
     *
     * @param avatarX avatar window x in DIP
     * @param avatarY avatar window y in DIP
     * @param avatarWidth avatar window width in DIP
     * @param avatarHeight avatar window height in DIP
     * @param desiredWidth measured natural width including padding
     * @param desiredHeight measured natural height including padding and arrow
     * @param belowReserve extra space below the avatar (count rows)
     * @param screenMinX visual bounds left
     * @param screenMinY visual bounds top
     * @param screenMaxX visual bounds right
     * @param screenMaxY visual bounds bottom
     * @return placement
     */
    static Placement placeBubble(double avatarX, double avatarY, double avatarWidth,
            double avatarHeight, double desiredWidth, double desiredHeight, double belowReserve,
            double screenMinX, double screenMinY, double screenMaxX, double screenMaxY)
    {
        return place(avatarX, avatarY, avatarWidth, avatarHeight, desiredWidth, desiredHeight,
                belowReserve, BUBBLE_MIN_WIDTH, BUBBLE_MIN_HEIGHT, BUBBLE_MAX_WIDTH, MAX_HEIGHT,
                screenMinX, screenMinY, screenMaxX, screenMaxY);
    }

    /**
     * Returns the bubble width for measured content. Both a short line and a short action row
     * may shrink the window; the widest visible item wins.
     *
     * @param widestRoleLine measured widest logical line including role padding
     * @param widestOther measured widest fact/source/diagnostic/action row including padding
     * @param availableWidth available monitor width minus margins
     * @return preferred width
     */
    static double bubbleWidth(double widestRoleLine, double widestOther, double availableWidth)
    {
        double natural = Math.max(BUBBLE_MIN_WIDTH, Math.max(widestRoleLine, widestOther));
        double constrained = Math.min(BUBBLE_MAX_WIDTH, Math.max(1, availableWidth));
        double allowed = Math.min(natural, constrained);
        double scaled = allowed * BUBBLE_WIDTH_SCALE;
        double roleFloor = Math.min(widestRoleLine, constrained);
        double minFloor = Math.min(BUBBLE_MIN_WIDTH, constrained);
        return Math.max(minFloor, Math.max(roleFloor, scaled));
    }

    /**
     * Returns the bubble height for measured sections. Empty sections contribute zero.
     *
     * @param sections measured heights of the visible sections plus their gaps
     * @param padding vertical padding
     * @param availableHeight available monitor height minus margins
     * @return window height; larger content scrolls inside
     */
    static double bubbleHeight(double sections, double padding, double availableHeight)
    {
        double natural = Math.max(BUBBLE_MIN_HEIGHT, sections + padding + ARROW_SIZE);
        double constrained = Math.min(MAX_HEIGHT,
                Math.max(BUBBLE_MIN_HEIGHT, availableHeight));
        return Math.min(natural, constrained);
    }

    /**
     * Places the compact Agent panel near the avatar. Count text below the avatar is reserved
     * when the panel has to flip below, so the always-on-top pet window never covers it.
     *
     * @param avatarX avatar window x in DIP
     * @param avatarY avatar window y in DIP
     * @param avatarWidth avatar window width in DIP
     * @param avatarHeight avatar window height in DIP
     * @param belowReserve count-block height below the avatar
     * @param desiredWidth requested panel width
     * @param desiredHeight requested panel height
     * @param screenMinX visual bounds left
     * @param screenMinY visual bounds top
     * @param screenMaxX visual bounds right
     * @param screenMaxY visual bounds bottom
     * @return placement
     */
    static Placement placeCard(double avatarX, double avatarY, double avatarWidth,
            double avatarHeight, double belowReserve, double desiredWidth, double desiredHeight,
            double screenMinX, double screenMinY, double screenMaxX, double screenMaxY)
    {
        return place(avatarX, avatarY, avatarWidth, avatarHeight, desiredWidth, desiredHeight,
                belowReserve, 160, 64, MAX_WIDTH, MAX_HEIGHT,
                screenMinX, screenMinY, screenMaxX, screenMaxY);
    }

    private static Placement place(double avatarX, double avatarY, double avatarWidth,
            double avatarHeight, double desiredWidth, double desiredHeight, double belowReserve,
            double minWidth, double minHeight, double maxWidth, double maxHeight,
            double screenMinX, double screenMinY, double screenMaxX, double screenMaxY)
    {
        double availableWidth = Math.max(minWidth, screenMaxX - screenMinX - EDGE_MARGIN * 2);
        double width = Math.max(minWidth, Math.min(Math.min(maxWidth, desiredWidth),
                availableWidth));
        double availableHeight = Math.max(minHeight, screenMaxY - screenMinY - EDGE_MARGIN * 2);
        double height = Math.max(minHeight, Math.min(Math.min(maxHeight, desiredHeight),
                availableHeight));

        double centerX = avatarX + avatarWidth / 2.0;
        double x = centerX - width / 2.0;
        x = Math.max(screenMinX + EDGE_MARGIN,
                Math.min(screenMaxX - width - EDGE_MARGIN, x));

        double aboveY = avatarY - height - GAP;
        double belowY = avatarY + avatarHeight + Math.max(0, belowReserve) + GAP;
        boolean above = aboveY >= screenMinY + EDGE_MARGIN;
        double y;
        ArrowEdge arrow;
        if (above)
        {
            y = aboveY;
            arrow = ArrowEdge.BOTTOM;
        }
        else if (belowY + height <= screenMaxY - EDGE_MARGIN)
        {
            y = belowY;
            arrow = ArrowEdge.TOP;
        }
        else
        {
            // Neither side fits fully; use the larger vertical space and pin the card inside.
            double spaceAbove = avatarY - screenMinY;
            double spaceBelow = screenMaxY - (avatarY + avatarHeight);
            if (spaceAbove >= spaceBelow)
            {
                y = Math.max(screenMinY + EDGE_MARGIN, aboveY);
                arrow = ArrowEdge.BOTTOM;
            }
            else
            {
                y = Math.min(screenMaxY - height - EDGE_MARGIN, belowY);
                arrow = ArrowEdge.TOP;
            }
        }
        y = Math.max(screenMinY + EDGE_MARGIN,
                Math.min(screenMaxY - height - EDGE_MARGIN, y));

        // Keep the arrow over the avatar even after the card is clamped horizontally.
        double arrowOffset = Math.max(ARROW_SIZE + 8,
                Math.min(width - ARROW_SIZE - 8, centerX - x));
        return new Placement(x, y, width, height, arrow, arrowOffset);
    }

    /**
     * Arrow edge pointing at the avatar.
     */
    enum ArrowEdge
    {
        TOP,
        BOTTOM
    }

    /**
     * Result of placement.
     *
     * @param x card x
     * @param y card y
     * @param width card width
     * @param height card height
     * @param arrowEdge edge carrying the arrow
     * @param arrowOffset arrow centre from the card's left edge
     */
    record Placement(double x, double y, double width, double height, ArrowEdge arrowEdge,
            double arrowOffset)
    {
    }
}
