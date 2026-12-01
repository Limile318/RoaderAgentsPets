package com.roaderagent.renderer;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cumulative v2.8 timing: 21 frames with the Ray sample's per-frame list must total 2700 ms,
 * start at frame 0, reach the short blink frame at the top of the float and wrap cleanly.
 */
class FrameTimelineTest
{
    private static final List<Integer> RAY_DURATIONS = List.of(150, 150, 150, 150, 150, 150, 40,
            60, 90, 60, 60, 140, 150, 150, 150, 150, 150, 150, 150, 150, 150);

    @Test
    void raySampleTotals2700MsAndStartsAtFrameZero()
    {
        FrameTimeline timeline = new FrameTimeline(RAY_DURATIONS, 8, 21);
        assertEquals(2700, timeline.totalMs());
        assertEquals(0, timeline.frameAt(0));
        assertEquals(0, timeline.frameAt(149));
        assertEquals(1, timeline.frameAt(150));
        assertEquals(6, timeline.frameAt(900));
        assertEquals(6, timeline.frameAt(939));
        assertEquals(7, timeline.frameAt(940));
        assertEquals(20, timeline.frameAt(2699));
        assertEquals(0, timeline.frameAt(2700));
        assertEquals(0, timeline.frameAt(5400));
    }

    @Test
    void latenessSkipsFramesWithoutAccumulatingDelay()
    {
        FrameTimeline timeline = new FrameTimeline(RAY_DURATIONS, 8, 21);
        // A 700 ms late pulse lands where the wall-clock phase says, not one frame later.
        assertEquals(4, timeline.frameAt(700));
        assertEquals(8, timeline.frameAt(1000));
    }

    @Test
    void invalidDurationsFallBackToFrameRate()
    {
        FrameTimeline timeline = new FrameTimeline(List.of(100, 0, 100), 10, 3);
        assertEquals(3, timeline.frameCount());
        assertEquals(300, timeline.totalMs());
        assertEquals(0, timeline.frameAt(0));
        assertEquals(1, timeline.frameAt(100));
        assertEquals(2, timeline.frameAt(200));
    }

    @Test
    void pingPongFrameRateIsBounded()
    {
        FrameTimeline timeline = new FrameTimeline(List.of(), 1000, 2);
        assertTrue(timeline.totalMs() >= 32);
    }
}
