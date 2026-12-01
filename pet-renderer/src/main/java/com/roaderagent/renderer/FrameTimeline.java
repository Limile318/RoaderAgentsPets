package com.roaderagent.renderer;

import java.util.List;

/**
 * Pure cumulative frame timing for the v2.8 atlas player.
 *
 * <p>The player computes one increasing elapsed time from the start of the current loop and asks
 * for the frame whose cumulative end is greater than the current phase. Late JavaFX pulses
 * therefore skip frames instead of accumulating delay. The class has no JavaFX dependency so the
 * 21-frame / 2700 ms sample can be verified headlessly.</p>
 */
final class FrameTimeline
{
    private final int[] durationsMs;
    private final long totalMs;

    /**
     * Creates a timeline from positive per-frame durations.
     *
     * @param durationsMs durations in milliseconds
     * @param fallbackFps frame rate used when the list is empty or incomplete
     * @param frameCount expected frame count
     */
    FrameTimeline(List<Integer> durationsMs, int fallbackFps, int frameCount)
    {
        int count = Math.max(0, frameCount);
        this.durationsMs = new int[count];
        int fallback = Math.max(16, 1000 / Math.max(1, fallbackFps));
        long total = 0;
        List<Integer> source = durationsMs;
        boolean valid = source != null && source.size() == count;
        if (valid)
        {
            for (Integer value : source)
            {
                if (value == null || value <= 0)
                {
                    valid = false;
                    break;
                }
            }
        }
        for (int index = 0; index < count; index++)
        {
            int duration = valid ? source.get(index) : fallback;
            this.durationsMs[index] = duration;
            total += duration;
        }
        this.totalMs = Math.max(1, total);
    }

    /**
     * Returns the frame index for an elapsed phase.
     *
     * @param elapsedMs monotonic milliseconds since the loop start
     * @return zero-based frame index
     */
    int frameAt(long elapsedMs)
    {
        if (durationsMs.length == 0)
        {
            return 0;
        }
        long phase = Math.floorMod(elapsedMs, totalMs);
        long cumulative = 0;
        for (int index = 0; index < durationsMs.length; index++)
        {
            cumulative += durationsMs[index];
            if (phase < cumulative)
            {
                return index;
            }
        }
        return durationsMs.length - 1;
    }

    /**
     * Returns the total loop duration.
     *
     * @return milliseconds
     */
    long totalMs()
    {
        return totalMs;
    }

    /**
     * Returns the duration of one frame.
     *
     * @param index frame index
     * @return milliseconds
     */
    int durationAt(int index)
    {
        if (durationsMs.length == 0)
        {
            return 1;
        }
        return durationsMs[Math.max(0, Math.min(index, durationsMs.length - 1))];
    }

    /**
     * Returns the number of frames.
     *
     * @return frame count
     */
    int frameCount()
    {
        return durationsMs.length;
    }
}
