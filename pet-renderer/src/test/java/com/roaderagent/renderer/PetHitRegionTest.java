package com.roaderagent.renderer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PetHitRegionTest
{
    private static final double DPI_150_UNITS_PER_PIXEL = 2.0 / 3.0;

    @Test
    void cursorAtVisiblePetCenterIsInsideAt150PercentDpi()
    {
        // The visible window is 360x435 physical pixels for a 240x290 scene at 150% scaling.
        assertTrue(PetHitRegion.isInsidePet(2213, 762, 2033, 545,
                DPI_150_UNITS_PER_PIXEL, DPI_150_UNITS_PER_PIXEL));
    }

    @Test
    void cursorInsideWindowButOutsideBodyRemainsClickThrough()
    {
        assertFalse(PetHitRegion.isInsidePet(2037, 549, 2033, 545,
                DPI_150_UNITS_PER_PIXEL, DPI_150_UNITS_PER_PIXEL));
    }

    @Test
    void cursorAtBodyCenterIsInsideAt100PercentDpi()
    {
        assertTrue(PetHitRegion.isInsidePet(120, 145, 0, 0, 1.0, 1.0));
    }

    @Test
    void cursorOutsideTheWindowIsNeverInside()
    {
        assertFalse(PetHitRegion.isInsidePet(-30, -30, 0, 0, 1.0, 1.0));
    }

    @Test
    void invalidPixelRatioIsNeverInside()
    {
        assertFalse(PetHitRegion.isInsidePet(120, 145, 0, 0, 0.0, 1.0));
    }

    @Test
    void badgeIsAnIndependentVisibleHitArea()
    {
        assertTrue(PetHitRegion.isInsideBadge(204, 30, 204, 30, 16));
        assertFalse(PetHitRegion.isInsideBadge(180, 30, 204, 30, 16));
    }

    @Test
    void transparentFrameMarginsAreNotClickable()
    {
        assertTrue(PetHitRegion.isVisibleAlpha(255));
        assertTrue(PetHitRegion.isVisibleAlpha(9));
        assertTrue(PetHitRegion.isVisibleAlpha(1));
        assertFalse(PetHitRegion.isVisibleAlpha(0));
    }

    @Test
    void framePointMapsToPixelAndRejectsOutsideRegion()
    {
        int[] inside = PetHitRegion.toPixel(30, 40, 10, 10, 0.5, 100, 100);
        assertTrue(inside != null);
        assertTrue(inside[0] == 40 && inside[1] == 60);
        assertFalse(PetHitRegion.toPixel(5, 5, 10, 10, 0.5, 100, 100) != null);
        assertFalse(PetHitRegion.toPixel(70, 40, 10, 10, 0.5, 100, 100) != null);
    }
}
