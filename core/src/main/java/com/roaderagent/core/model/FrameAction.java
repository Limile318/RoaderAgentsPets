package com.roaderagent.core.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * One action of a frame-based model skin. Actions are normalized at import time: {@code idle}
 * and {@code work} always loop, every other action plays once. A broken action keeps its error
 * and is not offered to the renderer, while the remaining actions stay usable.
 *
 * <p>An action can carry either a fixed frame rate (legacy frame packages) or a verified
 * per-frame duration list (v2.8 atlas manifests). The renderer prefers the duration list when it
 * has exactly one positive value per frame and otherwise derives milliseconds from
 * {@link #fps()}.</p>
 *
 * @param name action name as declared by the manifest
 * @param fps playback rate, 1-30
 * @param loop normalized loop flag
 * @param anchorX anchor x inside the frame in pixels
 * @param anchorY anchor y inside the frame in pixels
 * @param frames verified frames in playback order
 * @param frameDurationsMs per-frame dwell times in milliseconds, empty when only fps is known
 * @param error per-action rejection reason, null when usable
 */
public record FrameAction(
        String name,
        int fps,
        boolean loop,
        int anchorX,
        int anchorY,
        List<FrameRef> frames,
        List<Integer> frameDurationsMs,
        String error)
{
    public FrameAction
    {
        frames = frames == null ? List.of() : List.copyOf(frames);
        frameDurationsMs = frameDurationsMs == null ? List.of() : List.copyOf(frameDurationsMs);
    }

    /**
     * Creates an action that only declares a frame rate. Kept for old imports and tests.
     *
     * @param name action name
     * @param fps playback rate
     * @param loop loop flag
     * @param anchorX anchor x
     * @param anchorY anchor y
     * @param frames verified frames
     * @param error rejection reason, null when usable
     */
    public FrameAction(String name, int fps, boolean loop, int anchorX, int anchorY,
            List<FrameRef> frames, String error)
    {
        this(name, fps, loop, anchorX, anchorY, frames, List.of(), error);
    }

    /**
     * Creates a rejected action that only carries a diagnostic.
     *
     * @param name action name
     * @param error reason
     * @return rejected action
     */
    public static FrameAction rejected(String name, String error)
    {
        return new FrameAction(name, 1, false, 0, 0, List.of(), List.of(), error);
    }

    /**
     * Indicates whether the action can be played.
     *
     * @return true when frames are present and no error was recorded
     */
    public boolean isAvailable()
    {
        return (error == null || error.isBlank()) && !frames.isEmpty();
    }

    /**
     * Returns the canonical loop rule for an action name.
     *
     * @param name action name
     * @return true for idle and work
     */
    public static boolean canonicalLoop(String name)
    {
        String normalized = name == null ? "" : name.toLowerCase(Locale.ROOT);
        return normalized.equals("idle") || normalized.equals("work");
    }

    /**
     * Returns the frame size, or an empty string when the action has no frames.
     *
     * @return "widthxheight"
     */
    public String sizeText()
    {
        if (frames.isEmpty())
        {
            return "无帧";
        }
        FrameRef first = frames.get(0);
        return first.width() + "x" + first.height();
    }

    /**
     * Returns the action with any unusable frames removed. Used by the renderer when it has to
     * degrade a request without inventing pixels.
     *
     * @return usable frames
     */
    public List<FrameRef> usableFrames()
    {
        return isAvailable() ? new ArrayList<>(frames) : List.of();
    }

    /**
     * Indicates whether a complete per-frame timing list is present.
     *
     * @return true when one positive duration exists per frame
     */
    public boolean hasPerFrameDurations()
    {
        if (frameDurationsMs.size() != frames.size())
        {
            return false;
        }
        for (Integer duration : frameDurationsMs)
        {
            if (duration == null || duration <= 0)
            {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns the duration of one frame, preferring the verified list.
     *
     * @param index frame index
     * @return positive duration in milliseconds
     */
    public int durationMsAt(int index)
    {
        if (hasPerFrameDurations())
        {
            return frameDurationsMs.get(index);
        }
        return Math.max(16, 1000 / Math.max(1, fps));
    }

    /**
     * Returns the total loop duration used by the renderer.
     *
     * @return total milliseconds, at least 1
     */
    public long totalDurationMs()
    {
        long total = 0;
        for (int index = 0; index < frames.size(); index++)
        {
            total += durationMsAt(index);
        }
        return Math.max(1, total);
    }

    /**
     * Returns the verified duration list for IPC, or an empty list when only fps is known.
     *
     * @return durations in milliseconds
     */
    public List<Integer> verifiedDurations()
    {
        return hasPerFrameDurations() ? frameDurationsMs : List.of();
    }

    /**
     * Finds an action by name, ignoring case.
     *
     * @param actions actions to search
     * @param name requested name
     * @return matching action
     */
    public static Optional<FrameAction> find(List<FrameAction> actions, String name)
    {
        if (actions == null || name == null)
        {
            return Optional.empty();
        }
        String normalized = name.toLowerCase(Locale.ROOT);
        return actions.stream()
                .filter(action -> action.name() != null
                        && action.name().toLowerCase(Locale.ROOT).equals(normalized))
                .findFirst();
    }
}
