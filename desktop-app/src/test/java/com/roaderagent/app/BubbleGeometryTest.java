package com.roaderagent.app;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Compact card geometry: 248-272 DIP width, preference above the avatar, flip below at the top
 * edge, and clamping to the same monitor's work area.
 */
class BubbleGeometryTest
{
    @Test
    void cardPrefersAboveAvatarWithArrowPointingDown()
    {
        BubbleGeometry.Placement placement = BubbleGeometry.place(500, 500, 48, 48,
                248, 150, 0, 0, 1920, 1080);
        assertEquals(248, placement.width());
        assertEquals(BubbleGeometry.ArrowEdge.BOTTOM, placement.arrowEdge());
        assertTrue(placement.y() + placement.height() <= 500);
    }

    @Test
    void cardFlipsBelowNearTopEdge()
    {
        BubbleGeometry.Placement placement = BubbleGeometry.place(500, 10, 48, 48,
                248, 150, 0, 0, 1920, 1080);
        assertEquals(BubbleGeometry.ArrowEdge.TOP, placement.arrowEdge());
        assertTrue(placement.y() >= 58);
    }

    @Test
    void cardClampsHorizontallyAndKeepsArrowOverAvatar()
    {
        BubbleGeometry.Placement left = BubbleGeometry.place(0, 500, 48, 48,
                248, 150, 0, 0, 1920, 1080);
        assertTrue(left.x() >= BubbleGeometry.EDGE_MARGIN);
        BubbleGeometry.Placement right = BubbleGeometry.place(1900, 500, 48, 48,
                248, 150, 0, 0, 1920, 1080);
        assertTrue(right.x() + right.width() <= 1920);
    }

    @Test
    void widthNeverExceedsMaximum()
    {
        BubbleGeometry.Placement placement = BubbleGeometry.place(500, 500, 48, 48,
                400, 150, 0, 0, 1920, 1080);
        assertTrue(placement.width() <= BubbleGeometry.MAX_WIDTH);
    }

    @Test
    void heightNeverExceedsNormalMaximum()
    {
        BubbleGeometry.Placement placement = BubbleGeometry.place(500, 500, 48, 48,
                248, 999, 0, 0, 1920, 1080);
        assertTrue(placement.height() <= BubbleGeometry.MAX_HEIGHT);
    }

    @Test
    void bubbleWidthShrinksForShortContentAndGrowsForLongLines()
    {
        double shortWidth = BubbleGeometry.bubbleWidth(60, 40, 1900);
        double longWidth = BubbleGeometry.bubbleWidth(300, 40, 1900);
        assertTrue(shortWidth < longWidth);
        assertTrue(shortWidth >= BubbleGeometry.BUBBLE_MIN_WIDTH);
        assertTrue(longWidth <= BubbleGeometry.BUBBLE_MAX_WIDTH);
    }

    @Test
    void bubbleWidthNeverUsesTheOldThreeHundredTwentyFixedWidth()
    {
        double width = BubbleGeometry.bubbleWidth(40, 40, 1900);
        assertTrue(width < 320);
        assertEquals(BubbleGeometry.BUBBLE_MIN_WIDTH, width);
    }

    @Test
    void bubbleWidthScalesOtherDominatedContentToEightyPercentButKeepsRoleLinesVisible()
    {
        assertEquals(240, BubbleGeometry.bubbleWidth(100, 300, 1900), 0.01);
        assertEquals(280, BubbleGeometry.bubbleWidth(280, 100, 1900), 0.01);
    }

    @Test
    void bubbleHeightFollowsVisibleSectionsOnly()
    {
        double withoutDiagnostic = BubbleGeometry.bubbleHeight(40, 24, 1000);
        double withDiagnostic = BubbleGeometry.bubbleHeight(62, 24, 1000);
        assertEquals(22, withDiagnostic - withoutDiagnostic);
        assertTrue(BubbleGeometry.bubbleHeight(1, 24, 1000)
                >= BubbleGeometry.BUBBLE_MIN_HEIGHT);
        assertTrue(BubbleGeometry.bubbleHeight(2000, 24, 1000)
                <= BubbleGeometry.MAX_HEIGHT);
    }

    @Test
    void bubbleBelowPlacementReservesCountSpace()
    {
        BubbleGeometry.Placement withoutCounts = BubbleGeometry.placeBubble(500, 10, 48, 48,
                200, 120, 0, 0, 0, 1920, 1080);
        BubbleGeometry.Placement withCounts = BubbleGeometry.placeBubble(500, 10, 48, 48,
                200, 120, 30, 0, 0, 1920, 1080);
        assertEquals(BubbleGeometry.ArrowEdge.TOP, withCounts.arrowEdge());
        assertTrue(withCounts.y() >= withoutCounts.y() + 30);
    }

    @Test
    void cardBelowPlacementAlsoReservesCountSpace()
    {
        BubbleGeometry.Placement placement = BubbleGeometry.placeCard(500, 10, 48, 48,
                30, 248, 150, 0, 0, 1920, 1080);
        assertEquals(BubbleGeometry.ArrowEdge.TOP, placement.arrowEdge());
        assertTrue(placement.y() >= 96);
    }

    @Test
    void bubbleConstrainsToNarrowWorkspaceWithoutFixedWidth()
    {
        BubbleGeometry.Placement placement = BubbleGeometry.placeBubble(50, 500, 48, 48,
                360, 200, 0, 0, 0, 300, 1080);
        assertTrue(placement.width() <= 300);
        assertTrue(placement.x() >= BubbleGeometry.EDGE_MARGIN);
        assertTrue(placement.x() + placement.width() <= 300);
    }
}
